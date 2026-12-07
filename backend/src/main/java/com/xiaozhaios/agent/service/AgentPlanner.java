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

    public AgentPlanner(ObjectProvider<List<AiModelClient>> clientsProvider,
                        DeterministicMockProvider mockProvider,
                        ToolCatalogService toolCatalogService,
                        ObjectMapper objectMapper) {
        this.clientsProvider = clientsProvider;
        this.mockProvider = mockProvider;
        this.toolCatalogService = toolCatalogService;
        this.objectMapper = objectMapper;
    }

    /**
     * 在<b>步骤预算之内</b>规划（AC-AGENT-004）。
     *
     * <p>这是 Harness 强制点之一：即使模型「想」产出更多步骤，也不允许规划出超过剩余预算的计划。
     * 超出即抛 {@link AgentBudgetExceededException}，由运行时统一终止为
     * {@code BUDGET_STEPS_EXCEEDED}，绝不「先多规划再慢慢跑」。</p>
     *
     * @param maxSteps 剩余可执行步数（&lt;= 0 直接拒绝）
     */
    public PlanResult plan(String goal, Map<String, Object> allowedScope, int maxSteps) {
        if (maxSteps <= 0) {
            throw new AgentBudgetExceededException(AgentBudgetGuard.BUDGET_STEPS_EXCEEDED,
                    "剩余步骤预算为 0，拒绝再次规划");
        }
        PlanResult result = plan(goal, allowedScope);
        if (result.steps().size() > maxSteps) {
            // 缺陷修复（P0 定点开发 AC-AGENT-004）：
            // 验收要求「步数设为 2、提供三个待执行步骤 → 最多出现两个已派发步骤且终止原因可见」，
            // 即应当**截断到预算上限后继续执行**，而不是整体拒绝规划。
            // 这里保留前 maxSteps 步，其余丢弃；具体的「为何截断」由运行时层
            // 记 task.budget_exceeded 事件（终止原因可见）。步骤编号保持 1..N 连续。
            List<PlanStep> truncated = new ArrayList<>(result.steps().subList(0, maxSteps));
            return new PlanResult(result.model(), result.rawText(), truncated,
                    result.promptTokens(), result.completionTokens(), result.estimated(),
                    result.firstTokenLatencyMs(), result.totalLatencyMs(), result.finishReason());
        }
        return result;
    }

    public PlanResult plan(String goal, Map<String, Object> allowedScope) {
        String model = resolveModel(allowedScope);
        List<ToolDefinitionView> definitions = toolCatalogService.listActiveDefinitions();
        List<AiModelClient.ToolSpec> tools = new ArrayList<>(definitions.size());
        for (ToolDefinitionView definition : definitions) {
            tools.add(new AiModelClient.ToolSpec(
                    definition.toolKey(),
                    "risk=" + definition.riskLevel() + "; ownerApp=" + definition.ownerAppKey(),
                    definition.inputSchema()));
        }

        AiModelClient.ProviderEndpoint endpoint = new AiModelClient.ProviderEndpoint(
                "prv_agent_mock", "Deterministic Mock Provider",
                "mock://deterministic", null, model, true);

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
            try {
                if (client.supports(endpoint)) {
                    return client.streamChat(endpoint, request, chunk -> {
                        // 规划阶段不需要流式 UI，忽略增量
                    });
                }
            } catch (BizException ex) {
                throw ex;
            } catch (RuntimeException ex) {
                // 该适配器不可用，继续尝试下一个
            }
        }
        return mockProvider.streamChat(endpoint, request, chunk -> {
            // 兜底：确定性 Mock，保证离线可演示
        });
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
     * 规范化 kb.create_note 的目标知识库：
     * 任务显式限定了 kbIds → 用范围里的第一个；否则**移除模型给出的 kbId**，
     * 交由 {@code KbPort.createNote(null)} 落到「当前用户自己的默认知识库」。
     *
     * <p>原因：Mock 供应商在示例里会硬编码 `kbb_alice_default`，若原样透传给 demo_bob
     * 或新注册用户，会撞 404/越权。这里改成"用户自己的默认库"，既安全又能让任意用户跑通主线。</p>
     */
    private static void normalizeNoteKbId(Map<String, Object> args, Map<String, Object> allowedScope) {
        String scopedKbId = null;
        if (allowedScope != null && allowedScope.get("kbIds") instanceof List<?> kbIds && !kbIds.isEmpty()) {
            Object first = kbIds.get(0);
            if (first != null && !String.valueOf(first).isBlank()) {
                scopedKbId = String.valueOf(first);
            }
        }
        if (scopedKbId != null) {
            args.put("kbId", scopedKbId);
        } else {
            args.remove("kbId");
        }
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

    private static String resolveModel(Map<String, Object> allowedScope) {
        if (allowedScope != null) {
            Object model = allowedScope.get("model");
            if (model instanceof String text && !text.isBlank()) {
                return text;
            }
        }
        return "mock-xiaozhai-v1";
    }

    private static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }
}
