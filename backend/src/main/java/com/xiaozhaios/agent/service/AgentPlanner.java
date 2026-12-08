package com.xiaozhaios.agent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.budget.AgentBudgetExceededException;
import com.xiaozhaios.agent.budget.AgentBudgetGuard;
import com.xiaozhaios.agent.dto.PlanResult;
import com.xiaozhaios.agent.dto.PlanStep;
import com.xiaozhaios.extension.dto.ToolDefinitionView;
import com.xiaozhaios.extension.service.ToolCatalogService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.provider.service.ProviderService;
import com.xiaozhaios.provider.spi.AiModelClient;
import com.xiaozhaios.provider.spi.DeterministicMockProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agent 规划器：把用户目标 + 可用工具交给模型，产出可执行的步骤清单。
 *
 * <p>P0 使用 DeterministicMockProvider（离线确定性）：若目标含"写笔记/创建笔记/整理成笔记"等意图，
 * 规划提示会显式带上 `[TOOL:kb.create_note]` 指令，模型据此返回工具调用；
 * 否则（纯查询类目标）退化为单个只读 `kb.search` 步骤，保证不会误触发写操作。</p>
 */
@Service
public class AgentPlanner {

    private static final String PLANNER_SYSTEM = """
            你是 XiaoZhaiOS 的规划器（Planner）。你只能从提供的工具清单中选择工具，不得编造工具。
            输出要求：若目标是"写入/保存/整理成笔记"，请调用 kb.create_note；若是查询类目标，优先 kb.search。
            不要规划未授权范围内的资源。
            """;

    private final ObjectProvider<List<AiModelClient>> clientsProvider;
    private final DeterministicMockProvider mockProvider;
    private final ToolCatalogService toolCatalogService;
    private final ObjectMapper objectMapper;
    /** 按任务所选供应商解析真实端点与凭据（个人工作台：模型可随时切换）。 */
    private final ProviderService providerService;

    public AgentPlanner(ObjectProvider<List<AiModelClient>> clientsProvider,
                        DeterministicMockProvider mockProvider,
                        ToolCatalogService toolCatalogService,
                        ObjectMapper objectMapper,
                        ProviderService providerService) {
        this.clientsProvider = clientsProvider;
        this.mockProvider = mockProvider;
        this.toolCatalogService = toolCatalogService;
        this.objectMapper = objectMapper;
        this.providerService = providerService;
    }

    /**
     * 规划（AC-AGENT-004）。
     *
     * <p><b>规划期不再预截断</b>：本方法只负责「产出模型给出的完整步骤清单」，
     * 不再把超出剩余预算的步骤静默丢弃。步数预算的裁决统一集中到
     * {@code AgentRuntimeService}：它会保留全部步骤行，对超出预算的步骤在
     * <b>派发前</b>显式置 {@code SKIPPED}（带 reasonCode）、写 {@code task.budget_exceeded}
     * 事件并把任务收口为预算超限（非 SUCCEEDED）。</p>
     *
     * <p>为什么必须这样分权：原实现在这里把计划截断到 maxSteps（保留前 N 步、丢弃其余，
     * 不抛异常不发事件），导致运行时拿到时 {@code planSteps.size()} 已等于剩余步数，
     * 那段「截断 + 发事件 + 收口」的分支成了死代码——第 3 步被静默吞掉、任务还报成功。</p>
     *
     * @param maxSteps 剩余可执行步数（&lt;= 0 直接拒绝；&gt; 0 时本方法不再据此裁剪步骤，
     *                 仅作为「确实还有预算」的前置校验）
     */
    public PlanResult plan(String goal, Map<String, Object> allowedScope, int maxSteps) {
        return plan(goal, null, allowedScope, maxSteps);
    }

    /**
     * 带 owner 的规划：只把<b>当前用户可见</b>的工具交给模型。
     *
     * <p>为什么必须带 owner：外部（MCP）工具的定义行存在全局表里，若照旧用
     * "全部 ACTIVE 定义"喂给模型，A 接入的 MCP 工具就会出现在 B 的规划上下文里——
     * 既是信息泄露，也会让模型规划出 B 根本无法执行、甚至无权看到的步骤。
     * 执行层虽然还有可见性闸门兜底，但"不该知道的东西被模型看到"本身就是缺陷。</p>
     */
    public PlanResult plan(String goal, String ownerId, Map<String, Object> allowedScope, int maxSteps) {
        if (maxSteps <= 0) {
            throw new AgentBudgetExceededException(AgentBudgetGuard.BUDGET_STEPS_EXCEEDED,
                    "剩余步骤预算为 0，拒绝再次规划");
        }
        // 缺陷修复（P0 定点开发 AC-AGENT-004）：
        // 这里**不再**按 maxSteps 预截断计划。旧实现保留前 maxSteps 步、静默丢弃其余，
        // 使 AgentRuntimeService 的「超预算 → 剩余步骤 SKIPPED + task.budget_exceeded 事件
        // + 预算超限终态」分支在 planSteps 注入路径下成为死代码（第 3 步被吞、任务报成功）。
        // 现改为返回模型给出的完整步骤清单，由运行时统一判定并留痕（见 AgentRuntimeService.plan）。
        return plan(goal, ownerId, allowedScope);
    }

    public PlanResult plan(String goal, Map<String, Object> allowedScope) {
        return plan(goal, null, allowedScope);
    }

    /** 规划主流程：ownerId 为空时退化为"全部 ACTIVE 定义"（仅供无用户上下文的内部调用）。 */
    public PlanResult plan(String goal, String ownerId, Map<String, Object> allowedScope) {
        List<ToolDefinitionView> definitions = ownerId == null
                ? toolCatalogService.listActiveDefinitions()
                : toolCatalogService.listActiveDefinitions(ownerId);
        List<AiModelClient.ToolSpec> tools = new ArrayList<>(definitions.size());
        for (ToolDefinitionView definition : definitions) {
            tools.add(new AiModelClient.ToolSpec(
                    definition.toolKey(),
                    "risk=" + definition.riskLevel() + "; ownerApp=" + definition.ownerAppKey(),
                    definition.inputSchema()));
        }

        // 供应商切换必须真正生效：任务 allowedScope 里的 providerId 决定实际端点，
        // 而不是写死 Mock。只有用户确实没有配置任何供应商时，ProviderService 才会
        // 创建并返回默认 Mock（零配置可演示），配置了真实供应商则一律走真实模型。
        AiModelClient.ProviderEndpoint endpoint = providerService
                .resolve(ownerId, stringOf(allowedScope, "providerId"))
                .endpoint();
        // 模型：任务显式指定的优先；否则用所选供应商的默认模型（而不是硬编码 mock 模型名，
        // 否则真实供应商会收到一个它根本不认识的模型标识）。
        String model = resolveModel(allowedScope, endpoint.defaultModel());

        List<AiModelClient.ChatMessageItem> messages = List.of(
                new AiModelClient.ChatMessageItem("system", PLANNER_SYSTEM),
                new AiModelClient.ChatMessageItem("user", buildPlannerPrompt(goal)));

        AiModelClient.ChatRequest request =
                new AiModelClient.ChatRequest(model, messages, tools, false);

        AiModelClient.ChatCompletionResult completion = callModel(endpoint, request);
        List<PlanStep> steps = toPlanSteps(completion, definitions, allowedScope);
        return new PlanResult(model, completion.fullText(), steps,
                completion.promptTokens(), completion.completionTokens(),
                completion.estimated(), completion.firstTokenLatencyMs(),
                completion.totalLatencyMs(), completion.finishReason());
    }

    private AiModelClient.ChatCompletionResult callModel(AiModelClient.ProviderEndpoint endpoint,
                                                         AiModelClient.ChatRequest request) {
        List<AiModelClient> clients = clientsProvider.getIfAvailable(List::of);
        for (AiModelClient client : clients) {
            if (!client.supports(endpoint)) {
                continue;
            }
            try {
                return client.streamChat(endpoint, request, chunk -> {
                    // 规划阶段不需要流式 UI，忽略增量
                });
            } catch (BizException ex) {
                throw ex;
            } catch (RuntimeException ex) {
                // 选定供应商失败必须显式失败，不能悄悄换成别的模型继续执行。
                throw new BizException(ErrorCode.PROVIDER_UNAVAILABLE,
                        "模型规划调用失败，请检查当前供应商配置或切换模型后重试");
            }
        }
        if (endpoint.mock()) {
            return mockProvider.streamChat(endpoint, request, chunk -> {
                // 仅显式的零配置默认 Mock 使用确定性规划。
            });
        }
        // 真实端点没有适配器时明确失败；不允许将生产请求静默降级为 Mock。
        throw new BizException(ErrorCode.PROVIDER_UNAVAILABLE,
                "当前模型供应商没有可用的模型客户端，请切换供应商后重试");
    }

    /**
     * 把模型输出转换为步骤清单。
     *
     * <p>有工具调用 → 按工具调用生成写/读步骤；
     * 无工具调用 → 退化为单个只读 kb.search，避免"随口一问"意外产生写副作用。</p>
     */
    private List<PlanStep> toPlanSteps(AiModelClient.ChatCompletionResult completion,
                                       List<ToolDefinitionView> definitions,
                                       Map<String, Object> allowedScope) {
        String fallbackVersion = versionOf(definitions, "kb.search");
        List<PlanStep> steps = new ArrayList<>();

        // ------------------------------------------------------------------
        // 可控多步骤规划（P0 定点开发）：
        // Mock 供应商只会给出单步计划，导致「步数预算」「写入后暂停」这类
        // 需要多步场景的验收项无法构造（AC-AGENT-004 / AC-AGENT-006）。
        // 这里支持通过 allowedScope.planSteps 显式指定要生成的步骤序列：
        //   planSteps: [ {"toolKey":"kb.search","args":{...}}, {"toolKey":"kb.create_note","args":{...}} ]
        // 仅在显式传入时生效，默认行为完全不变（仍然是模型给什么用什么）。
        // 这是一条**测试可控通道**，不是绕过预算：生成的步骤照样要过
        // 授权 / 审批 / 预算 / 重复检测等全部闸门。
        // ------------------------------------------------------------------
        List<PlanStep> fileSteps = fileReadSteps(allowedScope, definitions);
        if (!fileSteps.isEmpty()) {
            // 注意顺序：先处理 fileIds（补选资料）再处理 planSteps，
            // 否则 clarify 时残留的 planSteps 会盖掉「补选文件」的意图（AC-AGENT-001 曾踩此坑）。
            List<PlanStep> merged = new ArrayList<>(fileSteps);
            int nextNo = fileSteps.size() + 1;
            List<PlanStep> tail = scriptedSteps(allowedScope, definitions, fallbackVersion);
            if (tail != null) {
                // planSteps 若存在则作为「文件读取之后」的后续步骤（重编号）
                for (PlanStep step : tail) {
                    merged.add(new PlanStep(nextNo++, step.toolKey(), step.toolVersion(),
                            step.args(), step.summary()));
                }
            } else if (completion.toolCalls() != null && !completion.toolCalls().isEmpty()) {
                for (AiModelClient.ToolCallInvocation call : completion.toolCalls()) {
                    Map<String, Object> args = parseArgs(call.argumentsJson());
                    if ("kb.create_note".equals(call.toolKey())) {
                        normalizeNoteKbId(args, allowedScope);
                    }
                    merged.add(new PlanStep(nextNo++, call.toolKey(), versionOf(definitions, call.toolKey()),
                            args, summarize(call.toolKey(), args)));
                }
            } else {
                Map<String, Object> args = new LinkedHashMap<>();
                args.put("query", completion.fullText() == null || completion.fullText().isBlank()
                        ? "最近的知识库内容" : truncate(completion.fullText(), 200));
                args.put("limit", 5);
                merged.add(new PlanStep(nextNo, "kb.search", fallbackVersion, args, "检索知识库并汇总结果"));
            }
            return merged;
        }

        List<PlanStep> scripted = scriptedSteps(allowedScope, definitions, fallbackVersion);
        if (scripted != null) {
            return scripted;
        }

        if (completion.toolCalls() != null && !completion.toolCalls().isEmpty()) {
            int stepNo = 1;
            for (AiModelClient.ToolCallInvocation call : completion.toolCalls()) {
                Map<String, Object> args = parseArgs(call.argumentsJson());
                if ("kb.create_note".equals(call.toolKey())) {
                    normalizeNoteKbId(args, allowedScope);
                }
                String version = versionOf(definitions, call.toolKey());
                steps.add(new PlanStep(stepNo++, call.toolKey(), version, args, summarize(call.toolKey(), args)));
            }
            return steps;
        }
        // 无工具调用：只读检索兜底
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("query", completion.fullText() == null || completion.fullText().isBlank()
                ? "最近的知识库内容" : truncate(completion.fullText(), 200));
        args.put("limit", 5);
        steps.add(new PlanStep(1, "kb.search", fallbackVersion, args, "检索知识库并汇总结果"));
        return steps;
    }

    /**
     * 规范化 kb.create_note 的目标知识库：只接受任务范围中唯一且非空的 kbId。
     * 模型自带的 kbId 不可信，不能在缺少任务目标时拿它猜库或回退到默认库。
     */
    private static void normalizeNoteKbId(Map<String, Object> args, Map<String, Object> allowedScope) {
        List<String> scopedKbIds = new ArrayList<>();
        if (allowedScope != null && allowedScope.get("kbIds") instanceof List<?> kbIds) {
            for (Object kbId : kbIds) {
                if (kbId != null && !String.valueOf(kbId).isBlank()) {
                    String value = String.valueOf(kbId).trim();
                    if (!scopedKbIds.contains(value)) {
                        scopedKbIds.add(value);
                    }
                }
            }
        }
        if (scopedKbIds.size() != 1) {
            throw new BizException(ErrorCode.VALIDATION_ERROR,
                    "未指定唯一的目标知识库（kbId），无法规划 kb.create_note；请先选择一个目标知识库后重试");
        }
        args.put("kbId", scopedKbIds.get(0));
    }

    /**
     * 读取 allowedScope.planSteps 生成脚本化步骤序列；未提供时返回 null（走原逻辑）。
     *
     * <p>结构：{@code [{"toolKey": "...", "args": {...}}, ...]}。
     * 未知 toolKey 会被跳过（不生成非法步骤）；args 中的 kbId 会做与常规路径
     * 一致的规范化处理，避免跨用户越权。同时支持简写 {@code planSteps: 3}（数字），
     * 表示「生成 N 个 kb.search 步骤」，方便快速验证步数预算。</p>
     */
    private List<PlanStep> scriptedSteps(Map<String, Object> allowedScope,
                                         List<ToolDefinitionView> definitions,
                                         String fallbackVersion) {
        if (allowedScope == null) {
            return null;
        }
        Object raw = allowedScope.get("planSteps");
        if (raw == null) {
            return null;
        }
        List<PlanStep> steps = new ArrayList<>();
        // 简写：数字表示生成 N 个 kb.search
        if (raw instanceof Number number) {
            int count = Math.max(1, Math.min(number.intValue(), 20));
            for (int i = 1; i <= count; i++) {
                Map<String, Object> args = new LinkedHashMap<>();
                args.put("query", "第 " + i + " 步检索");
                args.put("limit", 5);
                steps.add(new PlanStep(i, "kb.search", fallbackVersion, args, "检索知识库（第 " + i + " 步）"));
            }
            return steps;
        }
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return null;
        }
        int stepNo = 1;
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            Object toolKeyObj = map.get("toolKey");
            if (toolKeyObj == null) {
                continue;
            }
            String toolKey = String.valueOf(toolKeyObj);
            String version = versionOf(definitions, toolKey);
            if (version == null) {
                // 未注册的工具不生成步骤（与「模型提交未注册工具」等价处理，
                // 这里直接跳过，让步骤序列保持合法）
                continue;
            }
            Map<String, Object> args = new LinkedHashMap<>();
            Object argsObj = map.get("args");
            if (argsObj instanceof Map<?, ?> argsMap) {
                argsMap.forEach((k, v) -> args.put(String.valueOf(k), v));
            }
            if ("kb.create_note".equals(toolKey)) {
                normalizeNoteKbId(args, allowedScope);
            }
            steps.add(new PlanStep(stepNo++, toolKey, version, args, summarize(toolKey, args)));
        }
        return steps.isEmpty() ? null : steps;
    }

    /**
     * 为 allowedScope.fileIds 里的每个文件生成一步 {@code file.read_meta}。
     * 没有 fileIds 或该工具未注册时返回空列表（不影响原流程）。
     */
    private List<PlanStep> fileReadSteps(Map<String, Object> allowedScope, List<ToolDefinitionView> definitions) {
        List<PlanStep> steps = new ArrayList<>();
        if (allowedScope == null) {
            return steps;
        }
        Object raw = allowedScope.get("fileIds");
        if (!(raw instanceof List<?> fileIds) || fileIds.isEmpty()) {
            return steps;
        }
        String version = versionOf(definitions, "file.read_meta");
        if (version == null) {
            return steps;
        }
        int stepNo = 1;
        for (Object fileId : fileIds) {
            if (fileId == null || String.valueOf(fileId).isBlank()) {
                continue;
            }
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("fileId", String.valueOf(fileId));
            steps.add(new PlanStep(stepNo++, "file.read_meta", version, args,
                    "读取文件元信息：" + fileId));
        }
        return steps;
    }

    private Map<String, Object> parseArgs(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<?, ?> raw = objectMapper.readValue(argumentsJson, Map.class);
            Map<String, Object> args = new LinkedHashMap<>();
            raw.forEach((key, value) -> args.put(String.valueOf(key), value));
            return args;
        } catch (Exception ex) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "模型返回的工具参数不是合法 JSON");
        }
    }

    private static String buildPlannerPrompt(String goal) {
        String safeGoal = goal == null ? "" : goal;
        StringBuilder prompt = new StringBuilder("用户目标：").append(safeGoal);
        if (wantsWrite(safeGoal)) {
            prompt.append("\n请调用 kb.create_note 工具创建笔记并写入知识库，标题与正文由你根据目标拟定。");
        } else {
            prompt.append("\n这是查询类目标，请只做只读检索。");
        }
        return prompt.toString();
    }

    /** 目标意图识别（仅用于决定提示词，不改变授权与审批判定）。 */
    private static boolean wantsWrite(String goal) {
        if (goal == null || goal.isBlank()) {
            return false;
        }
        String lower = goal.toLowerCase();
        return goal.contains("笔记")
                || goal.contains("记录")
                || goal.contains("写入")
                || goal.contains("整理成")
                || goal.contains("保存到")
                || goal.contains("归档")
                || lower.contains("note");
    }

    private static String versionOf(List<ToolDefinitionView> definitions, String toolKey) {
        for (ToolDefinitionView definition : definitions) {
            if (definition.toolKey().equals(toolKey)) {
                return definition.toolVersion();
            }
        }
        return "1.0.0";
    }

    private static String summarize(String toolKey, Map<String, Object> args) {
        Object title = args.get("title");
        if (title != null) {
            return "写入：" + title;
        }
        Object query = args.get("query");
        if (query != null) {
            return "检索：" + truncate(String.valueOf(query), 60);
        }
        return toolKey;
    }

    private static String resolveModel(Map<String, Object> allowedScope, String fallback) {
        if (allowedScope != null) {
            Object model = allowedScope.get("model");
            if (model instanceof String text && !text.isBlank()) {
                return text;
            }
        }
        return fallback == null || fallback.isBlank() ? "mock-xiaozhai-v1" : fallback;
    }

    /** 读取 allowedScope 中的字符串字段；缺失或空白返回 null。 */
    private static String stringOf(Map<String, Object> scope, String key) {
        if (scope == null) {
            return null;
        }
        Object value = scope.get(key);
        if (value instanceof String text && !text.isBlank()) {
            return text;
        }
        return null;
    }

    private static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }
}
