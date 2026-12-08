package com.xiaozhaios.agent.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.budget.AgentBudgetCheck;
import com.xiaozhaios.agent.budget.AgentBudgetExceededException;
import com.xiaozhaios.agent.budget.AgentBudgetGuard;
import com.xiaozhaios.agent.budget.AgentBudgetPolicy;
import com.xiaozhaios.agent.budget.AgentLoopDetector;
import com.xiaozhaios.agent.budget.AgentUsage;
import com.xiaozhaios.agent.budget.AgentUsageRecorder;
import com.xiaozhaios.agent.dto.PlanResult;
import com.xiaozhaios.agent.dto.PlanStep;
import com.xiaozhaios.agent.entity.AgentPlan;
import com.xiaozhaios.agent.entity.AgentRun;
import com.xiaozhaios.agent.entity.AgentStep;
import com.xiaozhaios.agent.entity.AuthApproval;
import com.xiaozhaios.agent.entity.ToolInvocationAttempt;
import com.xiaozhaios.agent.mapper.AgentPlanMapper;
import com.xiaozhaios.agent.mapper.AgentRunMapper;
import com.xiaozhaios.agent.mapper.AgentStepMapper;
import com.xiaozhaios.agent.mapper.AuthApprovalMapper;
import com.xiaozhaios.agent.mapper.ToolInvocationAttemptMapper;
import com.xiaozhaios.agent.support.AgentAppGate;
import com.xiaozhaios.agent.support.ApprovalFingerprint;
import com.xiaozhaios.agent.tool.BuiltinToolExecutor;
import com.xiaozhaios.agent.tool.ToolArgumentValidator;
import com.xiaozhaios.agent.tool.ToolResult;
import com.xiaozhaios.agent.tool.ToolVerificationException;
import com.xiaozhaios.extension.dto.ToolDefinitionView;
import com.xiaozhaios.extension.service.ToolCatalogService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.AuditPort;
import com.xiaozhaios.kernel.port.in.AuthzPort;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.task.entity.TaskRun;
import com.xiaozhaios.task.mapper.TaskRunMapper;
import com.xiaozhaios.task.service.TaskEventService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Agent 执行状态机（agent_run / agent_plan / agent_step / tool_invocation_attempt）。
 *
 * <p>核心不变量：</p>
 * <ol>
 *   <li>任何写操作执行前先经 {@link AuthzPort#assertGrantActive} 实时校验授权；</li>
 *   <li>MEDIUM/HIGH 风险动作先落 {@code auth_approval(PENDING)} 并挂起 WAITING_APPROVAL；</li>
 *   <li>审批通过后**重新计算参数指纹**并与审批单比对，再经
 *       {@link AuthzPort#verifyAndConsumeApproval} 原子消费；</li>
 *   <li>写操作结束必须重读产物核验，核验通过才置 SUCCEEDED；</li>
 *   <li>无法确认副作用的异常一律进入 PENDING_RECONCILE，等待人工核对，**绝不盲目重试**。</li>
 * </ol>
 */
@Service
public class AgentRuntimeService {

    private static final Logger log = LoggerFactory.getLogger(AgentRuntimeService.class);

    /** 本执行节点标识（写入 task_run.lease_owner，用于租约归属判定）。 */
    public static final String NODE_ID = "agent-node-" + UUID.randomUUID().toString().substring(0, 8);

    /** 租约有效期（秒）：节点崩溃后其它节点需等租约过期才能接管。 */
    public static final int LEASE_TTL_SECONDS = 120;

    /** 等待审批期间的重试退避（秒），避免空转刷库。 */
    private static final int APPROVAL_RECHECK_SECONDS = 5;

    /** 审批单有效期（分钟）。 */
    private static final int APPROVAL_TTL_MINUTES = 15;

    /** sys_audit_event.target_id 的列宽上限（VARCHAR(128)），写入前必须截断。 */
    private static final int AUDIT_TARGET_ID_MAX = 128;
    /** sys_audit_event.action 的列宽（VARCHAR(64)）。 */
    private static final int AUDIT_ACTION_MAX = 64;
    /** sys_audit_event.reason_code 的列宽（VARCHAR(64)）。 */
    private static final int AUDIT_REASON_MAX = 64;
    /** sys_audit_event.actor_id 的列宽（VARCHAR(36)）。 */
    private static final int AUDIT_ACTOR_ID_MAX = 36;

    private static final Set<String> TERMINAL_RUN_STATUS =
            Set.of("SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED");

    private static final Set<String> DONE_STEP_STATUS =
            Set.of("SUCCEEDED", "SKIPPED", "CANCELLED", "FAILED");

    private final TaskRunMapper taskRunMapper;
    private final TaskEventService eventService;
    private final AgentRunMapper agentRunMapper;
    private final AgentPlanMapper agentPlanMapper;
    private final AgentStepMapper agentStepMapper;
    private final ToolInvocationAttemptMapper attemptMapper;
    private final AuthApprovalMapper approvalMapper;
    private final AgentPlanner planner;
    private final BuiltinToolExecutor toolExecutor;
    private final ToolCatalogService toolCatalogService;
    private final ObjectProvider<AuthzPort> authzPortProvider;
    private final ObjectProvider<AuditPort> auditPortProvider;
    private final ObjectMapper objectMapper;
    /** AC-AGENT-004：模型用量落库（ai_model_usage）。 */
    private final AgentUsageRecorder usageRecorder;
    /** AC-EXT-001：应用级启用闸门。 */
    private final AgentAppGate appGate;

    public AgentRuntimeService(TaskRunMapper taskRunMapper,
                               TaskEventService eventService,
                               AgentRunMapper agentRunMapper,
                               AgentPlanMapper agentPlanMapper,
                               AgentStepMapper agentStepMapper,
                               ToolInvocationAttemptMapper attemptMapper,
                               AuthApprovalMapper approvalMapper,
                               AgentPlanner planner,
                               BuiltinToolExecutor toolExecutor,
                               ToolCatalogService toolCatalogService,
                               ObjectProvider<AuthzPort> authzPortProvider,
                               ObjectProvider<AuditPort> auditPortProvider,
                               ObjectMapper objectMapper,
                               AgentUsageRecorder usageRecorder,
                               AgentAppGate appGate) {
        this.taskRunMapper = taskRunMapper;
        this.eventService = eventService;
        this.agentRunMapper = agentRunMapper;
        this.agentPlanMapper = agentPlanMapper;
        this.agentStepMapper = agentStepMapper;
        this.attemptMapper = attemptMapper;
        this.approvalMapper = approvalMapper;
        this.planner = planner;
        this.toolExecutor = toolExecutor;
        this.toolCatalogService = toolCatalogService;
        this.authzPortProvider = authzPortProvider;
        this.auditPortProvider = auditPortProvider;
        this.objectMapper = objectMapper;
        this.usageRecorder = usageRecorder;
        this.appGate = appGate;
    }

    /** 步骤调度控制流。 */
    private enum Control {
        CONTINUE,
        PARKED,
        STOP
    }

    // ==================================================================
    // 入口（调用方已持有 task_run 的 DB 租约）
    // ==================================================================

    public void execute(String taskRunId) {
        TaskRun run = taskRunMapper.selectById(taskRunId);
        if (run == null) {
            return;
        }
        if (TERMINAL_RUN_STATUS.contains(run.getStatus())) {
            return;
        }
        if ("CANCEL".equals(run.getInterruptRequested())) {
            cancelRun(run);
            return;
        }
        if ("PAUSE".equals(run.getInterruptRequested())) {
            pauseRun(run);
            return;
        }

        AgentRun agentRun = ensureAgentRun(run);
        if (agentRun == null) {
            failRun(run, "AGENT_RUN_MISSING", "无法建立 Agent 执行实例");
            return;
        }
        String agentStatus = agentRun.getStatus() == null ? "PENDING" : agentRun.getStatus();

        if (TERMINAL_RUN_STATUS.contains(agentStatus)) {
            // 对账：Agent 已终态但任务未终态（例如进程在写任务终态前崩溃）
            finalizeRun(run, agentRun);
            return;
        }
        if ("PAUSED".equals(agentStatus)) {
            parkQuietly(run, "PAUSED");
            return;
        }
        if ("WAITING_CLARIFICATION".equals(agentStatus)) {
            parkQuietly(run, "WAITING_CLARIFICATION");
            return;
        }

        // ============================================================
        // AC-AGENT-004 预算闸门（进入规划 / 派发之前的第一道判定）
        // 只要还有未完成步骤，就先判定预算是否已耗尽；耗尽立即终止，
        // **绝不**继续派发模型请求或工具请求。
        // 已经全部完成的执行不在此拦截，让它走 finalizeRun 正常结案。
        // ============================================================
        if (hasRemainingWork(agentRun)) {
            AgentBudgetCheck gate = evaluateBudget(agentRun, List.of(), 1);
            if (gate.exceeded()) {
                terminateByBudget(run, agentRun, gate);
                return;
            }
        }

        if ("PENDING".equals(agentStatus) || "PLANNING".equals(agentStatus)) {
            if (!plan(run, agentRun)) {
                return;
            }
            agentRun = agentRunMapper.selectById(agentRun.getAgentRunId());
            if (agentRun == null) {
                return;
            }
        }
        runSteps(run, agentRun);
    }

    // ==================================================================
    // 规划
    // ==================================================================

    private boolean plan(TaskRun run, AgentRun agentRun) {
        LocalDateTime now = utcNow();
        agentRun.setStatus("PLANNING");
        if (agentRun.getStartedAt() == null) {
            agentRun.setStartedAt(now);
        }
        agentRun.setUpdatedAt(now);
        agentRunMapper.updateById(agentRun);

        int planVersion = agentRun.getCurrentPlanVersion() == null ? 1 : agentRun.getCurrentPlanVersion();

        // 规划幂等：同版本计划已存在则直接复用，避免执行器重试时撞 uk_agent_plan_run_ver
        AgentPlan existingPlan = agentPlanMapper.selectOne(new LambdaQueryWrapper<AgentPlan>()
                .eq(AgentPlan::getAgentRunId, agentRun.getAgentRunId())
                .eq(AgentPlan::getPlanVersion, planVersion)
                .last("LIMIT 1"));
        if (existingPlan != null
                && !agentStepMapper.selectByPlan(agentRun.getAgentRunId(), planVersion).isEmpty()) {
            agentRun.setStatus("RUNNING");
            agentRun.setUpdatedAt(utcNow());
            agentRunMapper.updateById(agentRun);
            return true;
        }

        PlanResult result;
        AgentBudgetPolicy policy = AgentBudgetPolicy.from(agentRun);
        // AC-AGENT-004：模型调用前再判定一次预算（超时 / 模型调用次数 / 步数），
        // 预算已耗尽时**不发起模型请求**，直接以预算原因终止。
        AgentBudgetCheck prePlanGate = evaluateBudget(agentRun, List.of(), 1);
        if (prePlanGate.exceeded()) {
            terminateByBudget(run, agentRun, prePlanGate);
            return false;
        }
        try {
            // 把「剩余可执行步数」传给规划器仅用于「是否还有预算可规划」的前置判断；
            // 规划器不再据此裁剪步骤清单（详见 AgentPlanner.plan 的说明）——
            // 超出剩余预算的尾部步骤由 runSteps 的逐派发预算判定显式终止并留痕。
            int remainingSteps = policy.remainingSteps(usedSteps(agentRun));
            result = planner.plan(agentRun.getGoalText(), agentRun.getOwnerId(),
                    agentRun.getAllowedScope(), remainingSteps);
        } catch (AgentBudgetExceededException ex) {
            terminateByBudget(run, agentRun, AgentBudgetCheck.exceeded(
                    ex.getReasonCode(), ex.getMessage(),
                    loadUsage(agentRun, 1).toSnapshot(policy)));
            return false;
        } catch (BizException ex) {
            failRun(run, ex.getErrorCode().name(), "规划失败：" + ex.getMessage());
            return false;
        }

        // AC-AGENT-004 第 4 项：累计 token 用量 + 落 ai_model_usage 明细（含估算费用）
        recordPlanUsage(run, agentRun, policy, result);

        List<PlanStep> planSteps = result.steps();
        if (planSteps.isEmpty()) {
            failRun(run, "PLAN_EMPTY", "模型未产出任何可执行步骤");
            return false;
        }
        // ============================================================
        // 缺陷修复（P0 定点开发 AC-AGENT-004）：规划期**不再截断**计划。
        //
        // 旧实现：这里把 planSteps 截断到 remainingSteps，只把前 N 步落库、其余静默丢弃，
        // 并顺手发一条 task.budget_exceeded 事件。由于 AgentPlanner 早先也做了同样的预截断，
        // 运行时拿到的 planSteps.size() 早已等于剩余步数，这段截断分支在 planSteps 注入路径下
        // 成了死代码——第 3 步根本不进库，skipped=0、无事件、任务还报 SUCCEEDED。
        //
        // 新口径：把**完整**步骤清单（含超预算的尾部步骤）全部落库为 agent_step，
        // 由 runSteps 的「逐派发预算判定」显式执行前 maxSteps 步；一旦剩余步骤无法派发，
        // 走 terminateByBudget：把未完成的尾部步骤全部置 SKIPPED（带 reasonCode）、
        // 写 task.budget_exceeded 事件、任务收口为 PARTIAL/FAILED（预算超限，绝不 SUCCEEDED）。
        // 这样「超限」这件事在运行期由 AgentRuntimeService 统一判定并留痕，终止原因可见。
        // ============================================================

        List<Map<String, Object>> stepsJson = new ArrayList<>();
        for (PlanStep step : planSteps) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("stepNo", step.stepNo());
            item.put("toolKey", step.toolKey());
            item.put("toolVersion", step.toolVersion());
            item.put("args", step.args());
            item.put("summary", step.summary());
            stepsJson.add(item);
        }
        AgentPlan plan = new AgentPlan();
        plan.setPlanId(IdGenerator.nextId("pln_"));
        plan.setOwnerId(agentRun.getOwnerId());
        plan.setAgentRunId(agentRun.getAgentRunId());
        plan.setPlanVersion(planVersion);
        plan.setSteps(stepsJson);
        plan.setChangeReason(agentRun.getTerminalReason());
        plan.setCreatedAt(now);
        agentPlanMapper.insert(plan);

        for (PlanStep step : planSteps) {
            AgentStep entity = new AgentStep();
            entity.setStepId(IdGenerator.nextId("stp_"));
            entity.setOwnerId(agentRun.getOwnerId());
            entity.setAgentRunId(agentRun.getAgentRunId());
            entity.setPlanVersion(planVersion);
            entity.setStepNo(step.stepNo());
            entity.setStatus("PENDING");
            entity.setToolKey(step.toolKey());
            entity.setToolVersion(step.toolVersion());
            entity.setArgs(step.args());
            entity.setCreatedAt(now);
            entity.setUpdatedAt(now);
            agentStepMapper.insert(entity);
        }

        agentRun.setStatus("RUNNING");
        // used_model_calls 已由 recordPlanUsage 累加并落库，这里不再重复 +1
        agentRun.setTerminalReason(null);
        agentRun.setUpdatedAt(now);
        agentRunMapper.updateById(agentRun);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("agentRunId", agentRun.getAgentRunId());
        payload.put("planVersion", planVersion);
        payload.put("model", result.model());
        payload.put("steps", stepsJson);
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "plan.updated", payload);
        return true;
    }

    // ==================================================================
    // 步骤执行
    // ==================================================================

    private void runSteps(TaskRun run, AgentRun agentRun) {
        int planVersion = agentRun.getCurrentPlanVersion() == null ? 1 : agentRun.getCurrentPlanVersion();
        List<AgentStep> steps = agentStepMapper.selectByPlan(agentRun.getAgentRunId(), planVersion);
        if (steps.isEmpty()) {
            failRun(run, "PLAN_EMPTY", "计划版本 " + planVersion + " 无步骤");
            return;
        }

        // AC-AGENT-004：预算策略 + 跨计划版本的「同工具同参数」连续重复统计
        AgentBudgetPolicy policy = AgentBudgetPolicy.from(agentRun);
        List<AgentStep> allSteps = agentStepMapper.selectList(new LambdaQueryWrapper<AgentStep>()
                .eq(AgentStep::getAgentRunId, agentRun.getAgentRunId()));
        Map<String, Integer> repeats = AgentLoopDetector.consecutiveRepeatCounts(objectMapper, allSteps);

        TaskRun current = run;
        for (AgentStep step : steps) {
            if (DONE_STEP_STATUS.contains(step.getStatus())) {
                continue;
            }
            TaskRun fresh = taskRunMapper.selectById(current.getTaskRunId());
            if (fresh == null) {
                return;
            }
            if ("CANCEL".equals(fresh.getInterruptRequested())) {
                cancelRun(fresh);
                return;
            }
            if ("PAUSE".equals(fresh.getInterruptRequested())) {
                pauseRun(fresh);
                return;
            }
            // AC-AGENT-004：每一次派发之前都重新判定预算（步数/模型调用/工具总数/费用/超时/死循环），
            // 命中即终止，**不会**再走到 dispatch → executeStep → toolExecutor.execute。
            int streak = repeats.getOrDefault(step.getStepId(), 1);
            AgentBudgetCheck gate = evaluateBudget(agentRun, allSteps, streak);
            if (gate.exceeded()) {
                terminateByBudget(fresh, agentRun, gate);
                return;
            }
            Control control = dispatch(fresh, agentRun, step);
            if (control != Control.CONTINUE) {
                return;
            }
            current = fresh;
            taskRunMapper.renewLease(current.getTaskRunId(), NODE_ID,
                    utcNow().plusSeconds(LEASE_TTL_SECONDS), utcNow());
        }
        finalizeRun(current, agentRun);
    }

    private Control dispatch(TaskRun run, AgentRun agentRun, AgentStep step) {
        Map<String, Object> args = step.getArgs() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(step.getArgs());
        // 外部（MCP）工具必须按 owner 判定可见性：全局表里存在 ≠ 当前用户可用。
        // 不可见时按「工具未注册」处理（统一 404 隐身），绝不放行到执行层。
        // 内置工具（kb.* / file.* / task.*）不经过该判定，保持原有查找路径不变。
        ToolDefinitionView definition = toolCatalogService.findActive(step.getToolKey(), step.getToolVersion());
        if (definition != null
                && com.xiaozhaios.extension.spi.ToolVisibilityPort.isExternalToolKey(step.getToolKey())
                && !toolCatalogService.isVisibleTo(run.getOwnerId(), step.getToolKey(), definition.toolVersion())) {
            definition = null;
        }
        if (definition == null) {
            failStep(run, step, "TOOL_NOT_FOUND", "工具未在目录中注册：" + step.getToolKey());
            return Control.CONTINUE;
        }
        if (!toolCatalogService.isEnabledForUser(run.getOwnerId(), step.getToolKey(), definition.toolVersion())) {
            skipStep(run, step, "TOOL_DISABLED_BY_USER");
            return Control.CONTINUE;
        }

        // AC-EXT-002：参数 JSON-Schema 类型校验（必填/类型/枚举/边界），派发前拦截。
        // 只在「真的要执行」的位置校验：PENDING 与审批恢复两条路径都覆盖，
        // 校验失败按 DENY 记账并让步骤 FAILED，绝不带非法参数去执行工具。
        if ("PENDING".equals(step.getStatus()) || "WAITING_APPROVAL".equals(step.getStatus())) {
            try {
                ToolArgumentValidator.validate(step.getToolKey(), definition.inputSchema(), args);
            } catch (BizException ex) {
                failStep(run, step, "ARGUMENT_SCHEMA_INVALID", ex.getMessage());
                audit(run, step, "DENY", "ARGUMENT_SCHEMA_INVALID",
                        Map.of("errorMessage", String.valueOf(ex.getMessage()),
                                "toolKey", String.valueOf(step.getToolKey())));
                return Control.CONTINUE;
            }
        }

        // AC-EXT-001：应用级启停与工具级启停是两套独立状态，必须同时满足。
        // 用户停用「知识库」应用后，即使 kb.create_note 工具本身仍 enabled，
        // 也必须拦在这里（不执行写入 → 步骤 SKIPPED + step.skipped(APP_DISABLED) + 审计 DENY）。
        if (!appGate.isAppEnabledForTool(run.getOwnerId(), definition)) {
            skipStep(run, step, "APP_DISABLED");
            return Control.CONTINUE;
        }

        String actionType = step.getToolKey();
        String targetId = resolveTargetId(actionType, args);
        // 安全审计 M-3：原实现把 targetVersion 恒置 null，导致审批单的
        // 「目标版本漂移」校验完全退化（verifyAndConsumeApproval 里 Objects.equals(null, null) 恒真）。
        // 现在从参数里取出调用方声明的目标版本：有值就进审批指纹与消费比对，
        // 没有就保持 null（对于"新建"类动作本来就没有既有版本可漂移）。
        Long targetVersion = resolveTargetVersion(args);

        // 崩溃恢复：DISPATCHED 表示上次执行在此步中断，必须依据回执决定去向
        if ("DISPATCHED".equals(step.getStatus())) {
            return recoverDispatchedStep(run, agentRun, step);
        }

        if ("WAITING_APPROVAL".equals(step.getStatus())) {
            return resumeWithApproval(run, agentRun, step, definition, args, actionType, targetId, targetVersion);
        }
        if ("PENDING_RECONCILE".equals(step.getStatus())) {
            markTaskReconcile(run, step, "STEP_WAITING_RECONCILE", "步骤等待人工核对");
            return Control.STOP;
        }
        if (!"PENDING".equals(step.getStatus())) {
            return Control.CONTINUE;
        }

        // 1) 授权实时校验（绝不绕过）
        try {
            assertGrant(run, definition, args);
        } catch (BizException ex) {
            if (ex.getErrorCode() == ErrorCode.GRANT_REQUIRED_OR_REVOKED) {
                parkForClarification(run, agentRun, step, definition, ex);
                return Control.STOP;
            }
            failStep(run, step, ex.getErrorCode().name(), ex.getMessage());
            return Control.CONTINUE;
        }

        // 2) 高风险动作：先创建审批单并挂起，绝不直接执行
        if (definition.requiresApproval()) {
            createApprovalAndPark(run, agentRun, step, definition, args, actionType, targetId, targetVersion);
            return Control.PARKED;
        }

        // 3) 低风险动作直接执行
        return executeStep(run, agentRun, step, definition, args);
    }

    /**
     * 处理上次中断时停留在 DISPATCHED 的步骤：只依据已落库回执决定，绝不盲目重放。
     */
    private Control recoverDispatchedStep(TaskRun run, AgentRun agentRun, AgentStep step) {
        ToolInvocationAttempt latest = attemptMapper.selectLatest(step.getStepId());
        if (latest == null) {
            // 没有回执 = 不知道是否已产生副作用
            markTaskReconcile(run, step, "UNKNOWN_EFFECT", "步骤中断且无回执，需人工核对");
            return Control.STOP;
        }
        if ("SUCCEEDED".equals(latest.getReceiptStatus())) {
            step.setStatus("SUCCEEDED");
            step.setFinishedAt(utcNow());
            step.setUpdatedAt(utcNow());
            if (step.getArtifactRef() == null) {
                step.setArtifactRef(latest.getReceiptBody());
            }
            agentStepMapper.updateById(step);
            eventService.append(run.getOwnerId(), run.getTaskRunId(), "step.succeeded", stepPayload(step));
            return Control.CONTINUE;
        }
        if (latest.getReceiptStatus() == null) {
            markTaskReconcile(run, step, "UNKNOWN_EFFECT", "步骤中断且回执在途，需人工核对");
            return Control.STOP;
        }
        // FAILED / UNKNOWN_EFFECT：判失败，不重试
        step.setStatus("FAILED");
        step.setFinishedAt(utcNow());
        step.setArtifactRef(errorRef(latest.getReceiptStatus(), "上次执行失败，未自动重试"));
        step.setUpdatedAt(utcNow());
        agentStepMapper.updateById(step);
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "step.failed", stepPayload(step));
        return Control.CONTINUE;
    }

    /**
     * 审批恢复路径：PENDING → 继续等待；REJECTED/EXPIRED → 步骤失败；APPROVED → 重新计算指纹 +
     * 原子消费审批 + 执行工具。
     */
    private Control resumeWithApproval(TaskRun run, AgentRun agentRun, AgentStep step,
                                       ToolDefinitionView definition, Map<String, Object> args,
                                       String actionType, String targetId, Long targetVersion) {
        AuthApproval approval = step.getApprovalId() == null ? null : approvalMapper.selectById(step.getApprovalId());
        if (approval == null) {
            failStep(run, step, "APPROVAL_MISSING", "关联审批单不存在");
            return Control.CONTINUE;
        }
        String status = approval.getStatus();

        // AC-AGENT-004：审批一旦裁决（非 PENDING）就结清「人工审批等待时长」，
        // 让超时预算只统计真正的机器执行时间，而不是人类思考时间。
        if (!"PENDING".equals(status)) {
            endApprovalWait(agentRun);
            agentRunMapper.updateById(agentRun);
        }

        if ("PENDING".equals(status)) {
            LocalDateTime now = utcNow();
            if (approval.getExpiresAt() != null && approval.getExpiresAt().isBefore(now)) {
                approvalMapper.expireIfPending(approval.getApprovalId(), now);
                failStep(run, step, "APPROVAL_EXPIRED", "审批超时未裁决，未执行写入");
                eventService.append(run.getOwnerId(), run.getTaskRunId(), "approval.expired",
                        approvalPayload(approval));
                return Control.CONTINUE;
            }
            parkForApprovalWait(run, agentRun);
            return Control.PARKED;
        }

        if ("REJECTED".equals(status) || "EXPIRED".equals(status) || "INVALIDATED".equals(status)) {
            failStep(run, step, "APPROVAL_REJECTED", "审批被拒绝或失效，未执行写入");
            eventService.append(run.getOwnerId(), run.getTaskRunId(), "approval.rejected",
                    approvalPayload(approval));
            audit(run, step, "DENY", "APPROVAL_REJECTED", Map.of("approvalId", approval.getApprovalId()));
            return Control.CONTINUE;
        }

        if ("APPROVED".equals(status)) {
            // ============================================================
            // AC-EXT-001：应用级闸门必须在「消费审批 → 执行写入」之前复核。
            // 场景：任务挂起等审批期间，用户把「知识库」应用停用了；
            // 此时批准也不能写入（批准的是「当时那个动作」，应用停用后该动作不再被允许）。
            // 审批单同时置 INVALIDATED，避免重新启用应用后被重放。
            // ============================================================
            if (!appGate.isAppEnabledForTool(run.getOwnerId(), definition)) {
                approvalMapper.invalidateIfUnconsumed(approval.getApprovalId(), utcNow());
                // skipStep 内部已写 DENY 审计，这里不重复写
                skipStep(run, step, "APP_DISABLED");
                return Control.CONTINUE;
            }

            // ============================================================
            // 安全修复（P0 集成验证 AC-AUTH-003，严重）：
            // 授权必须在「消费审批 → 执行写入」之前**再校验一次**。
            // 原缺陷：授权只在步骤 PENDING 首次派发时校验（见上方 :355-365）；
            // 步骤一旦进入 WAITING_APPROVAL，走本分支时只做「重算指纹 → 消费审批 →
            // executeStep」，全路径**没有再次 assertGrant**。于是「先挂起等审批、
            // 期间把授权撤销、再批准」可以绕过授权检查真实写库——实测复现两次。
            // 修复：在消费审批之前强制 assertGrant；失败则挂起等待补充授权，
            // 绝不消费审批单（避免一次性审批被无效操作吃掉）。
            // ============================================================
            try {
                assertGrant(run, definition, args);
            } catch (BizException ex) {
                if (ex.getErrorCode() == ErrorCode.GRANT_REQUIRED_OR_REVOKED) {
                    audit(run, step, "DENY", "GRANT_REVOKED_BEFORE_APPROVAL",
                            Map.of("approvalId", approval.getApprovalId()));
                    parkForClarification(run, agentRun, step, definition, ex);
                    return Control.STOP;
                }
                failStep(run, step, ex.getErrorCode().name(), ex.getMessage());
                return Control.CONTINUE;
            }
            // 关键：用「当前步骤参数」重新计算指纹，与审批单存储值比对，检测是否被篡改
            String recomputed = ApprovalFingerprint.compute(objectMapper, actionType, targetId, targetVersion, args);
            if (approval.getCanonicalParamsHash() != null
                    && !approval.getCanonicalParamsHash().equals(recomputed)) {
                failStep(run, step, "APPROVAL_MISMATCH",
                        "审批参数指纹不匹配：审批单与实际执行参数不一致，疑似被篡改");
                eventService.append(run.getOwnerId(), run.getTaskRunId(), "approval.mismatch",
                        Map.of("approvalId", approval.getApprovalId(),
                                "expectedHash", approval.getCanonicalParamsHash(),
                                "actualHash", recomputed));
                audit(run, step, "DENY", "APPROVAL_MISMATCH",
                        Map.of("approvalId", approval.getApprovalId()));
                return Control.CONTINUE;
            }
            try {
                authz().verifyAndConsumeApproval(run.getOwnerId(), approval.getApprovalId(),
                        actionType, targetId, targetVersion, recomputed);
            } catch (BizException ex) {
                failStep(run, step, "APPROVAL_MISMATCH", "审批核验失败：" + ex.getMessage());
                audit(run, step, "DENY", "APPROVAL_MISMATCH",
                        Map.of("approvalId", approval.getApprovalId()));
                return Control.CONTINUE;
            }
            step.setIdempotencyKey(recomputed);
            step.setUpdatedAt(utcNow());
            agentStepMapper.updateById(step);
            eventService.append(run.getOwnerId(), run.getTaskRunId(), "approval.consumed",
                    Map.of("approvalId", approval.getApprovalId(),
                            "stepId", step.getStepId(),
                            "canonicalParamsHash", recomputed));
            return executeStep(run, agentRun, step, definition, args);
        }

        if ("CONSUMED".equals(status)) {
            ToolInvocationAttempt latest = attemptMapper.selectLatest(step.getStepId());
            if (latest != null && "SUCCEEDED".equals(latest.getReceiptStatus())) {
                step.setStatus("SUCCEEDED");
                step.setFinishedAt(utcNow());
                step.setUpdatedAt(utcNow());
                agentStepMapper.updateById(step);
                eventService.append(run.getOwnerId(), run.getTaskRunId(), "step.succeeded", stepPayload(step));
                return Control.CONTINUE;
            }
            markTaskReconcile(run, step, "APPROVAL_ALREADY_CONSUMED", "审批已消费但步骤未结案，需人工核对");
            return Control.STOP;
        }

        // 未知审批状态：保守处理，挂起等待人工
        markTaskReconcile(run, step, "APPROVAL_UNKNOWN_STATE", "审批状态未知：" + status);
        return Control.STOP;
    }

    /**
     * 真正执行工具：先落「在途回执」，执行后回写回执；写操作失败且无法判定副作用时进入人工核对。
     */
    private Control executeStep(TaskRun run, AgentRun agentRun, AgentStep step,
                                ToolDefinitionView definition, Map<String, Object> args) {
        // ============================================================
        // AC-AGENT-004 最后一道闸门（关键验收点）：
        // 即使调用链上游漏判（审批恢复、崩溃恢复、未来新增入口），
        // 这里也绝不在预算耗尽时派发工具请求。
        // ============================================================
        AgentBudgetPolicy budgetPolicy = AgentBudgetPolicy.from(agentRun);
        AgentBudgetCheck gate = evaluateBudget(agentRun, List.of(), 1);
        if (gate.exceeded()) {
            terminateByBudget(run, agentRun, gate);
            return Control.STOP;
        }

        // 先记账再派发：即便进程在此之后崩溃，used_steps 也已经落库，重启后不会少算
        agentRun.setUsedSteps(usedSteps(agentRun) + 1);
        agentRun.setUpdatedAt(utcNow());
        agentRunMapper.updateById(agentRun);

        LocalDateTime startedAt = utcNow();
        int attemptNo = Optional.ofNullable(attemptMapper.selectMaxAttemptNo(step.getStepId())).orElse(0) + 1;
        ToolInvocationAttempt attempt = new ToolInvocationAttempt();
        attempt.setAttemptId(IdGenerator.nextId("att_"));
        attempt.setOwnerId(run.getOwnerId());
        attempt.setStepId(step.getStepId());
        attempt.setAttemptNo(attemptNo);
        attempt.setToolKey(step.getToolKey());
        attempt.setToolVersion(definition.toolVersion());
        attempt.setSanitizedArgs(BuiltinToolExecutor.sanitizeArgs(args));
        attempt.setReceiptStatus(null); // 在途
        attempt.setStartedAt(startedAt);
        attempt.setCreatedAt(startedAt);
        attempt.setUpdatedAt(startedAt);
        attemptMapper.insert(attempt);

        step.setStatus("DISPATCHED");
        step.setDispatchedAt(startedAt);
        step.setUpdatedAt(startedAt);
        agentStepMapper.updateById(step);

        Map<String, Object> dispatchedPayload = stepPayload(step);
        dispatchedPayload.put("attemptNo", attemptNo);
        dispatchedPayload.put("riskLevel", definition.riskLevel());
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "step.dispatched", dispatchedPayload);

        long begin = System.currentTimeMillis();
        try {
            ToolResult result = toolExecutor.execute(run.getOwnerId(), run.getTaskRunId(),
                    run.getGrantIds(), step.getToolKey(), args);
            long latencyMs = Math.max(1L, System.currentTimeMillis() - begin);

            attempt.setReceiptStatus("SUCCEEDED");
            attempt.setReceiptBody(result.body());
            attempt.setLatencyMs(latencyMs);
            attempt.setFinishedAt(utcNow());
            attempt.setUpdatedAt(utcNow());
            attemptMapper.updateById(attempt);

            step.setStatus("SUCCEEDED");
            step.setFinishedAt(utcNow());
            step.setArtifactRef(result.artifact());
            step.setUpdatedAt(utcNow());
            agentStepMapper.updateById(step);

            // used_steps 已在派发前记账（见方法开头），此处不再重复累加

            Map<String, Object> payload = stepPayload(step);
            payload.put("latencyMs", latencyMs);
            payload.put("result", result.body());
            eventService.append(run.getOwnerId(), run.getTaskRunId(), "step.succeeded", payload);
            audit(run, step, "ALLOW", null, result.body());
            return Control.CONTINUE;
        } catch (ToolVerificationException ex) {
            // 写入可能已发生，但重读核验不通过 → 不允许置 SUCCEEDED
            closeAttemptFailed(attempt, "VERIFICATION_FAILED", ex.getMessage(), begin);
            step.setStatus("FAILED");
            step.setArtifactRef(errorRef("VERIFICATION_FAILED", ex.getMessage()));
            step.setFinishedAt(utcNow());
            step.setUpdatedAt(utcNow());
            agentStepMapper.updateById(step);
            Map<String, Object> payload = stepPayload(step);
            payload.put("reason", ex.getMessage());
            eventService.append(run.getOwnerId(), run.getTaskRunId(), "step.verification_failed", payload);
            audit(run, step, "ERROR", "VERIFICATION_FAILED",
                    Map.of("errorMessage", String.valueOf(ex.getMessage())));
            return Control.CONTINUE;
        } catch (BizException ex) {
            closeAttemptFailed(attempt, ex.getErrorCode().name(), ex.getMessage(), begin);
            step.setStatus("FAILED");
            step.setArtifactRef(errorRef(ex.getErrorCode().name(), ex.getMessage()));
            step.setFinishedAt(utcNow());
            step.setUpdatedAt(utcNow());
            agentStepMapper.updateById(step);
            Map<String, Object> payload = stepPayload(step);
            payload.put("errorCode", ex.getErrorCode().name());
            payload.put("reason", ex.getMessage());
            eventService.append(run.getOwnerId(), run.getTaskRunId(), "step.failed", payload);
            audit(run, step, ex.getErrorCode() == ErrorCode.GRANT_REQUIRED_OR_REVOKED ? "DENY" : "ERROR",
                    ex.getErrorCode().name(), Map.of("errorMessage", String.valueOf(ex.getMessage())));
            return Control.CONTINUE;
        } catch (RuntimeException ex) {
            log.warn("工具执行异常 tool={} step={}", step.getToolKey(), step.getStepId(), ex);
            if (definition.writeOperation()) {
                // 写操作 + 未知异常：副作用未知，必须人工核对，绝不重试
                attempt.setReceiptStatus("UNKNOWN_EFFECT");
                attempt.setReceiptBody(errorRef("UNKNOWN_EFFECT", String.valueOf(ex.getMessage())));
                attempt.setLatencyMs(Math.max(1L, System.currentTimeMillis() - begin));
                attempt.setFinishedAt(utcNow());
                attempt.setUpdatedAt(utcNow());
                attemptMapper.updateById(attempt);

                step.setArtifactRef(errorRef("UNKNOWN_EFFECT", String.valueOf(ex.getMessage())));
                step.setUpdatedAt(utcNow());
                agentStepMapper.updateById(step);
                markTaskReconcile(run, step, "UNKNOWN_EFFECT",
                        "写操作异常且无法确认是否已生效，已转人工核对（不自动重试）");
                return Control.STOP;
            }
            closeAttemptFailed(attempt, "TOOL_ERROR", ex.getMessage(), begin);
            step.setStatus("FAILED");
            step.setArtifactRef(errorRef("TOOL_ERROR", ex.getMessage()));
            step.setFinishedAt(utcNow());
            step.setUpdatedAt(utcNow());
            agentStepMapper.updateById(step);
            eventService.append(run.getOwnerId(), run.getTaskRunId(), "step.failed",
                    Map.of("stepId", step.getStepId(), "reason", String.valueOf(ex.getMessage())));
            audit(run, step, "ERROR", "TOOL_ERROR", Map.of("errorMessage", String.valueOf(ex.getMessage())));
            return Control.CONTINUE;
        }
    }

    private void closeAttemptFailed(ToolInvocationAttempt attempt, String errorCode, String message, long begin) {
        attempt.setReceiptStatus("FAILED");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", errorCode);
        body.put("errorMessage", message);
        attempt.setReceiptBody(body);
        attempt.setLatencyMs(Math.max(1L, System.currentTimeMillis() - begin));
        attempt.setFinishedAt(utcNow());
        attempt.setUpdatedAt(utcNow());
        attemptMapper.updateById(attempt);
    }

    // ==================================================================
    // 审批 / 澄清 / 核对 挂起
    // ==================================================================

    private void createApprovalAndPark(TaskRun run, AgentRun agentRun, AgentStep step,
                                       ToolDefinitionView definition, Map<String, Object> args,
                                       String actionType, String targetId, Long targetVersion) {
        LocalDateTime now = utcNow();
        String fingerprint = ApprovalFingerprint.compute(objectMapper, actionType, targetId, targetVersion, args);

        AuthApproval approval = new AuthApproval();
        approval.setApprovalId(IdGenerator.nextId("apr_"));
        approval.setOwnerId(run.getOwnerId());
        approval.setTaskRunId(run.getTaskRunId());
        approval.setStepId(step.getStepId());
        approval.setActionType(actionType);
        approval.setTargetId(targetId);
        approval.setTargetVersion(targetVersion);
        approval.setDestination(null);
        approval.setCanonicalParamsHash(fingerprint);
        approval.setImpactSummary(buildImpactSummary(run, definition, args, targetId));
        approval.setStatus("PENDING");
        approval.setExpiresAt(now.plusMinutes(APPROVAL_TTL_MINUTES));
        approval.setCreatedAt(now);
        approval.setUpdatedAt(now);
        approvalMapper.insert(approval);

        step.setStatus("WAITING_APPROVAL");
        step.setApprovalId(approval.getApprovalId());
        step.setIdempotencyKey(fingerprint);
        step.setUpdatedAt(now);
        agentStepMapper.updateById(step);

        agentRun.setStatus("WAITING_APPROVAL");
        // AC-AGENT-004：开始累计人工审批等待时长（不计入执行超时预算）
        beginApprovalWait(agentRun);
        agentRun.setUpdatedAt(now);
        agentRunMapper.updateById(agentRun);

        run.setStatus("RUNNING");
        run.setSubStatus("WAITING_APPROVAL");
        run.setLeaseExpiresAt(now);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("approvalId", approval.getApprovalId());
        payload.put("stepId", step.getStepId());
        payload.put("taskRunId", run.getTaskRunId());
        payload.put("actionType", actionType);
        payload.put("targetId", targetId);
        payload.put("targetVersion", targetVersion);
        payload.put("canonicalParamsHash", fingerprint);
        payload.put("riskLevel", definition.riskLevel());
        payload.put("impactSummary", approval.getImpactSummary());
        payload.put("expiresAt", approval.getExpiresAt().toString());
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "approval.required", payload);
        audit(run, step, "ALLOW", "APPROVAL_REQUIRED",
                Map.of("approvalId", approval.getApprovalId(), "actionType", actionType));
    }

    private void parkForApprovalWait(TaskRun run, AgentRun agentRun) {
        LocalDateTime now = utcNow();
        agentRun.setStatus("WAITING_APPROVAL");
        // AC-AGENT-004：等待审批期间不计入执行超时（重复进入不会重置起点）
        beginApprovalWait(agentRun);
        agentRun.setUpdatedAt(now);
        agentRunMapper.updateById(agentRun);

        run.setStatus("RUNNING");
        run.setSubStatus("WAITING_APPROVAL");
        // 退避：等待期用较短租约，避免每 2 秒空转一次
        run.setLeaseExpiresAt(now.plusSeconds(APPROVAL_RECHECK_SECONDS));
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);
    }

    private void parkForClarification(TaskRun run, AgentRun agentRun, AgentStep step,
                                      ToolDefinitionView definition, BizException ex) {
        LocalDateTime now = utcNow();
        agentRun.setStatus("WAITING_CLARIFICATION");
        agentRun.setTerminalReason("GRANT_REQUIRED_OR_REVOKED");
        agentRun.setUpdatedAt(now);
        agentRunMapper.updateById(agentRun);

        run.setStatus("RUNNING");
        run.setSubStatus("WAITING_CLARIFICATION");
        run.setLeaseExpiresAt(now);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("stepId", step.getStepId());
        payload.put("toolKey", step.getToolKey());
        payload.put("reasonCode", ex.getErrorCode().name());
        payload.put("reason", ex.getMessage());
        payload.put("requiredResourceDomain", definition.resourceDomain());
        payload.put("requiredActionScope", definition.writeOperation() ? "WRITE" : "READ");
        payload.put("grantIds", run.getGrantIds() == null ? List.of() : run.getGrantIds());
        payload.put("hint", "请通过 POST /api/v1/tasks/runs/{taskRunId}/clarification 补充授权后继续");
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "task.clarification_required", payload);
        audit(run, step, "DENY", "GRANT_REQUIRED_OR_REVOKED",
                Map.of("toolKey", step.getToolKey()));
    }

    private void markTaskReconcile(TaskRun run, AgentStep step, String reasonCode, String message) {
        LocalDateTime now = utcNow();
        if (!"PENDING_RECONCILE".equals(step.getStatus())) {
            step.setStatus("PENDING_RECONCILE");
            step.setUpdatedAt(now);
            agentStepMapper.updateById(step);
        }
        run.setStatus("PENDING_RECONCILE");
        run.setSubStatus("RECOVERING");
        run.setLeaseExpiresAt(now);
        run.setErrorCode(reasonCode);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("stepId", step.getStepId());
        payload.put("reasonCode", reasonCode);
        payload.put("message", message);
        payload.put("hint", "通过 POST /api/v1/tasks/runs/{taskRunId}/reconcile 提交人工核对结论，系统不会自动重试未知写入");
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "step.reconcile_required", payload);
    }

    private void parkQuietly(TaskRun run, String subStatus) {
        run.setSubStatus(subStatus);
        run.setLeaseExpiresAt(utcNow());
        run.setUpdatedAt(utcNow());
        taskRunMapper.updateById(run);
    }

    // ==================================================================
    // 暂停 / 取消 / 结案
    // ==================================================================

    private void pauseRun(TaskRun run) {
        LocalDateTime now = utcNow();
        run.setStatus("RUNNING");
        run.setSubStatus("PAUSED");
        run.setLeaseExpiresAt(now);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        AgentRun agentRun = findAgentRun(run.getTaskRunId());
        if (agentRun != null) {
            agentRun.setStatus("PAUSED");
            agentRun.setUpdatedAt(now);
            agentRunMapper.updateById(agentRun);
        }
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "task.paused",
                Map.of("reason", "USER_PAUSE"));
    }

    private void cancelRun(TaskRun run) {
        LocalDateTime now = utcNow();
        run.setStatus("CANCELLED");
        run.setSubStatus(null);
        run.setLeaseExpiresAt(null);
        run.setFinishedAt(now);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        AgentRun agentRun = findAgentRun(run.getTaskRunId());
        if (agentRun != null) {
            List<AgentStep> steps = agentStepMapper.selectByPlan(agentRun.getAgentRunId(),
                    agentRun.getCurrentPlanVersion() == null ? 1 : agentRun.getCurrentPlanVersion());
            for (AgentStep step : steps) {
                if (!DONE_STEP_STATUS.contains(step.getStatus())) {
                    step.setStatus("CANCELLED");
                    step.setFinishedAt(now);
                    step.setUpdatedAt(now);
                    agentStepMapper.updateById(step);
                }
            }
            agentRun.setStatus("CANCELLED");
            agentRun.setFinishedAt(now);
            agentRun.setTerminalReason("USER_CANCEL");
            agentRun.setUpdatedAt(now);
            agentRunMapper.updateById(agentRun);
        }
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "task.cancelled",
                Map.of("reason", "USER_CANCEL"));
        auditSimple(run, "CANCELLED", "USER_CANCEL");
    }

    private void finalizeRun(TaskRun run, AgentRun agentRun) {
        int planVersion = agentRun.getCurrentPlanVersion() == null ? 1 : agentRun.getCurrentPlanVersion();
        List<AgentStep> steps = agentStepMapper.selectByPlan(agentRun.getAgentRunId(), planVersion);

        int succeeded = 0;
        int failed = 0;
        int skipped = 0;
        int cancelled = 0;
        int pending = 0;
        int reconcile = 0;
        String firstError = null;
        List<Map<String, Object>> artifacts = new ArrayList<>();

        for (AgentStep step : steps) {
            switch (step.getStatus()) {
                case "SUCCEEDED" -> {
                    succeeded++;
                    if (step.getArtifactRef() != null && step.getArtifactRef().get("kind") != null) {
                        artifacts.add(step.getArtifactRef());
                    }
                }
                case "FAILED" -> {
                    failed++;
                    if (firstError == null && step.getArtifactRef() != null) {
                        Object code = step.getArtifactRef().get("errorCode");
                        firstError = code == null ? "STEP_FAILED" : String.valueOf(code);
                    }
                }
                case "SKIPPED" -> skipped++;
                case "CANCELLED" -> cancelled++;
                case "PENDING_RECONCILE" -> reconcile++;
                default -> pending++;
            }
        }

        if (reconcile > 0 || pending > 0) {
            run.setStatus("PENDING_RECONCILE");
            run.setSubStatus("RECOVERING");
            run.setLeaseExpiresAt(utcNow());
            run.setUpdatedAt(utcNow());
            taskRunMapper.updateById(run);
            return;
        }

        // ============================================================
        // 终态判定（缺陷修复 DEF-014：零产物却谎报 SUCCEEDED）
        //
        // 原实现只在 failed==0 && cancelled==0 时判 SUCCEEDED，**完全无视 skipped**：
        // 工具被停用 / 应用被停用 / 授权被撤销时步骤全部 SKIPPED、artifacts=[]，
        // 任务却报告「成功」——这是最致命的假成功。
        //
        // 现口径（与验收标准一致）：
        //   1) 有成功步骤，且没有失败/取消/跳过 → SUCCEEDED（真成功）
        //   2) 全被跳过、无失败无取消 → PARTIAL + STEP_SKIPPED_ALL
        //   3) 有成功步骤但伴随失败/取消/跳过 → PARTIAL
        //   4) 其余 → FAILED
        // ============================================================
        String terminal;
        String terminalReason;
        if (succeeded > 0 && failed == 0 && cancelled == 0 && skipped == 0) {
            terminal = "SUCCEEDED";
            terminalReason = "COMPLETED";
        } else if (succeeded == 0 && failed == 0 && cancelled == 0) {
            // 只剩 skipped：什么都没做，绝不能算成功
            terminal = "PARTIAL";
            terminalReason = "STEP_SKIPPED_ALL";
        } else if (succeeded > 0) {
            terminal = "PARTIAL";
            terminalReason = firstError == null ? "PARTIAL" : firstError;
        } else {
            terminal = "FAILED";
            terminalReason = firstError == null ? "STEP_FAILED" : firstError;
        }

        LocalDateTime now = utcNow();
        run.setStatus(terminal);
        run.setSubStatus(null);
        run.setLeaseExpiresAt(null);
        run.setFinishedAt(now);
        run.setErrorCode("SUCCEEDED".equals(terminal) ? null : terminalReason);
        run.setArtifacts(artifacts);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        agentRun.setStatus(terminal);
        agentRun.setFinishedAt(now);
        agentRun.setTerminalReason(terminalReason);
        agentRun.setUpdatedAt(now);
        agentRunMapper.updateById(agentRun);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskRunId", run.getTaskRunId());
        payload.put("agentRunId", agentRun.getAgentRunId());
        payload.put("status", terminal);
        payload.put("planVersion", planVersion);
        payload.put("succeeded", succeeded);
        payload.put("failed", failed);
        payload.put("skipped", skipped);
        payload.put("cancelled", cancelled);
        payload.put("artifacts", artifacts);
        payload.put("terminalReason", terminalReason);
        if (firstError != null) {
            payload.put("errorCode", firstError);
        }
        if (!"SUCCEEDED".equals(terminal)) {
            payload.put("errorCode", terminalReason);
        }
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "task.completed", payload);
        auditSimple(run, "SUCCEEDED".equals(terminal) ? "ALLOW" : "ERROR", terminal);
    }

    private void failRun(TaskRun run, String errorCode, String message) {
        LocalDateTime now = utcNow();
        run.setStatus("FAILED");
        run.setSubStatus(null);
        run.setLeaseExpiresAt(null);
        run.setErrorCode(errorCode);
        run.setFinishedAt(now);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        AgentRun agentRun = findAgentRun(run.getTaskRunId());
        if (agentRun != null) {
            agentRun.setStatus("FAILED");
            agentRun.setFinishedAt(now);
            agentRun.setTerminalReason(errorCode);
            agentRun.setUpdatedAt(now);
            agentRunMapper.updateById(agentRun);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", "FAILED");
        payload.put("errorCode", errorCode);
        payload.put("message", message);
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "task.completed", payload);
        auditSimple(run, "ERROR", errorCode);
    }

    private void failStep(TaskRun run, AgentStep step, String errorCode, String message) {
        LocalDateTime now = utcNow();
        step.setStatus("FAILED");
        step.setArtifactRef(errorRef(errorCode, message));
        step.setFinishedAt(now);
        step.setUpdatedAt(now);
        agentStepMapper.updateById(step);
        Map<String, Object> payload = stepPayload(step);
        payload.put("errorCode", errorCode);
        payload.put("reason", message);
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "step.failed", payload);
        // 缺陷修复（P0 集成验证）：审批被拒（APPROVAL_REJECTED）时，审批分支本身已写过
        // 一条 decision=DENY 的审计；这里不再叠加通用 ERROR 审计，避免同一动作出现
        // DENY + ERROR 两条记录、让审计流读起来像"两次不同结果"。
        if (!"APPROVAL_REJECTED".equals(errorCode)) {
            audit(run, step, "ERROR", errorCode, Map.of("errorMessage", String.valueOf(message)));
        }
    }

    private void skipStep(TaskRun run, AgentStep step, String reasonCode) {
        LocalDateTime now = utcNow();
        step.setStatus("SKIPPED");
        step.setArtifactRef(errorRef(reasonCode, "步骤被跳过"));
        step.setFinishedAt(now);
        step.setUpdatedAt(now);
        agentStepMapper.updateById(step);
        Map<String, Object> payload = stepPayload(step);
        payload.put("reasonCode", reasonCode);
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "step.skipped", payload);
        // 被闸门拦下的步骤必须留审计（AC-AGENT-002 / AC-EXT-001）：
        // 此前只发事件不写审计，审计流里看不到「为什么这一步没执行」。
        audit(run, step, "DENY", reasonCode, Map.of("reasonCode", reasonCode,
                "toolKey", String.valueOf(step.getToolKey())));
    }

    // ==================================================================
    // AC-AGENT-004 执行预算：判定 / 记账 / 终止
    // ==================================================================

    /** 是否还有未完成（需要继续消耗预算）的步骤。 */
    private boolean hasRemainingWork(AgentRun agentRun) {
        int planVersion = agentRun.getCurrentPlanVersion() == null ? 1 : agentRun.getCurrentPlanVersion();
        List<AgentStep> steps = agentStepMapper.selectByPlan(agentRun.getAgentRunId(), planVersion);
        if (steps.isEmpty()) {
            return true; // 还没规划，仍需要消耗一次模型调用
        }
        for (AgentStep step : steps) {
            if (!DONE_STEP_STATUS.contains(step.getStatus())) {
                return true;
            }
        }
        return false;
    }

    /** 预算判定入口：所有派发点都走这里，口径唯一。 */
    private AgentBudgetCheck evaluateBudget(AgentRun agentRun, List<AgentStep> steps, int consecutiveRepeat) {
        AgentBudgetPolicy policy = AgentBudgetPolicy.from(agentRun);
        AgentUsage usage = loadUsage(agentRun, consecutiveRepeat);
        return AgentBudgetGuard.evaluate(policy, usage, effectiveStartedAt(agentRun), utcNow());
    }

    /**
     * 汇总当前累计用量：
     * steps / modelCalls 取 DB 列（重启天然恢复），toolCalls 取实际派发回执数，
     * tokens / cost 取 {@code allowed_scope_json.budgetUsage} 的累计镜像。
     */
    private AgentUsage loadUsage(AgentRun agentRun, int consecutiveRepeat) {
        Map<String, Object> usage = budgetUsage(agentRun);
        long toolCalls;
        try {
            toolCalls = attemptMapper.countByAgentRunId(agentRun.getAgentRunId());
        } catch (RuntimeException ex) {
            // 拿不到回执数时退化为「已执行步骤数」，仍能兜住无限循环
            log.warn("统计工具调用次数失败 agentRunId={}", agentRun.getAgentRunId(), ex);
            toolCalls = usedSteps(agentRun);
        }
        return new AgentUsage(
                usedSteps(agentRun),
                usedModelCalls(agentRun),
                toolCalls,
                longOf(usage.get(AgentBudgetPolicy.USAGE_PROMPT_TOKENS)),
                longOf(usage.get(AgentBudgetPolicy.USAGE_COMPLETION_TOKENS)),
                decimalOf(usage.get(AgentBudgetPolicy.USAGE_COST)),
                consecutiveRepeat);
    }

    /**
     * 执行时钟的起点：{@code started_at} 后移「人工审批等待时长」。
     *
     * <p>语义：{@code budget_timeout_sec} 约束的是<b>机器执行时间</b>，
     * 不把人类审批思考时间算进去——否则审批单 15 分钟有效期 > 默认 5 分钟超时，
     * 用户稍晚批准就必然超时，反而破坏审批流。</p>
     */
    private LocalDateTime effectiveStartedAt(AgentRun agentRun) {
        LocalDateTime startedAt = agentRun.getStartedAt() != null
                ? agentRun.getStartedAt() : agentRun.getCreatedAt();
        if (startedAt == null) {
            return null;
        }
        long waitMs = longOf(budgetUsage(agentRun).get("approvalWaitMs"));
        return waitMs > 0 ? startedAt.plus(Duration.ofMillis(waitMs)) : startedAt;
    }

    /** 取（必要时创建）可写的累计用量 Map。 */
    private Map<String, Object> budgetUsage(AgentRun agentRun) {
        Map<String, Object> scope = agentRun.getAllowedScope();
        if (scope == null) {
            scope = new LinkedHashMap<>();
            agentRun.setAllowedScope(scope);
        }
        Object raw = scope.get(AgentBudgetPolicy.SCOPE_USAGE_KEY);
        Map<String, Object> usage = new LinkedHashMap<>();
        if (raw instanceof Map<?, ?> map) {
            map.forEach((key, value) -> usage.put(String.valueOf(key), value));
        }
        scope.put(AgentBudgetPolicy.SCOPE_USAGE_KEY, usage);
        return usage;
    }

    /** 进入「等待人工审批」：开始计时（重复调用不会重置起点）。 */
    private void beginApprovalWait(AgentRun agentRun) {
        Map<String, Object> usage = budgetUsage(agentRun);
        if (usage.get("approvalWaitStartedAt") == null) {
            usage.put("approvalWaitStartedAt", System.currentTimeMillis());
        }
    }

    /** 离开「等待人工审批」：把本次等待时长累加进 approvalWaitMs。 */
    private void endApprovalWait(AgentRun agentRun) {
        Map<String, Object> usage = budgetUsage(agentRun);
        Object started = usage.remove("approvalWaitStartedAt");
        if (started == null) {
            return;
        }
        long waited = Math.max(0L, System.currentTimeMillis() - longOf(started));
        usage.put("approvalWaitMs", longOf(usage.get("approvalWaitMs")) + waited);
    }

    /**
     * 记录一次规划期模型调用的用量：累计 token / 费用，并落一条 {@code ai_model_usage} 明细。
     */
    private void recordPlanUsage(TaskRun run, AgentRun agentRun,
                                 AgentBudgetPolicy policy, PlanResult result) {
        long promptTokens = result.promptTokens() == null ? 0L : Math.max(0L, result.promptTokens());
        long completionTokens = result.completionTokens() == null
                ? 0L : Math.max(0L, result.completionTokens());
        BigDecimal cost = policy.estimateCost(result.promptTokens(), result.completionTokens());

        Map<String, Object> usage = budgetUsage(agentRun);
        usage.put(AgentBudgetPolicy.USAGE_PROMPT_TOKENS,
                longOf(usage.get(AgentBudgetPolicy.USAGE_PROMPT_TOKENS)) + promptTokens);
        usage.put(AgentBudgetPolicy.USAGE_COMPLETION_TOKENS,
                longOf(usage.get(AgentBudgetPolicy.USAGE_COMPLETION_TOKENS)) + completionTokens);
        usage.put(AgentBudgetPolicy.USAGE_COST,
                decimalOf(usage.get(AgentBudgetPolicy.USAGE_COST)).add(cost));
        usage.put(AgentBudgetPolicy.USAGE_CURRENCY, policy.costCurrency());

        agentRun.setUsedModelCalls(usedModelCalls(agentRun) + 1);
        agentRun.setUpdatedAt(utcNow());
        agentRunMapper.updateById(agentRun);

        try {
            usageRecorder.recordModelCall(run.getOwnerId(), run.getTaskRunId(),
                    providerIdOf(agentRun), result.model(),
                    result.promptTokens(), result.completionTokens(),
                    cost, policy.costCurrency(), result.estimated(),
                    result.firstTokenLatencyMs(), result.totalLatencyMs(),
                    result.finishReason() == null ? "stop" : result.finishReason());
        } catch (RuntimeException ex) {
            // 会计数据写失败不阻断执行，但必须留痕
            log.warn("模型用量落库失败 taskRunId={}", run.getTaskRunId(), ex);
        }
    }

    /**
     * 预算超限终止：把剩余步骤全部置 SKIPPED（绝不派发），任务落 PARTIAL/FAILED，
     * 并把 {@code terminal_reason} 写成预算原因码。
     */
    private void terminateByBudget(TaskRun run, AgentRun agentRun, AgentBudgetCheck check) {
        LocalDateTime now = utcNow();
        int planVersion = agentRun.getCurrentPlanVersion() == null ? 1 : agentRun.getCurrentPlanVersion();
        List<AgentStep> steps = agentStepMapper.selectByPlan(agentRun.getAgentRunId(), planVersion);

        int succeeded = 0;
        List<Map<String, Object>> artifacts = new ArrayList<>();
        for (AgentStep step : steps) {
            String status = step.getStatus();
            if (DONE_STEP_STATUS.contains(status)) {
                if ("SUCCEEDED".equals(status)) {
                    succeeded++;
                    if (step.getArtifactRef() != null && step.getArtifactRef().get("kind") != null) {
                        artifacts.add(step.getArtifactRef());
                    }
                }
                continue;
            }
            step.setStatus("SKIPPED");
            step.setArtifactRef(errorRef(check.reasonCode(), check.message()));
            step.setFinishedAt(now);
            step.setUpdatedAt(now);
            agentStepMapper.updateById(step);
            Map<String, Object> skipped = stepPayload(step);
            skipped.put("reasonCode", check.reasonCode());
            skipped.put("reason", check.message());
            eventService.append(run.getOwnerId(), run.getTaskRunId(), "step.skipped", skipped);
        }

        String terminal = succeeded > 0 ? "PARTIAL" : "FAILED";

        run.setStatus(terminal);
        run.setSubStatus(null);
        run.setLeaseExpiresAt(null);
        run.setErrorCode(check.reasonCode());
        run.setFinishedAt(now);
        run.setArtifacts(artifacts);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        agentRun.setStatus(terminal);
        agentRun.setFinishedAt(now);
        agentRun.setTerminalReason(check.reasonCode());
        agentRun.setUpdatedAt(now);
        agentRunMapper.updateById(agentRun);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskRunId", run.getTaskRunId());
        payload.put("agentRunId", agentRun.getAgentRunId());
        payload.put("status", terminal);
        payload.put("errorCode", check.reasonCode());
        payload.put("reasonCode", check.reasonCode());
        payload.put("message", check.message());
        payload.put("usage", check.usageSnapshot());
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "task.budget_exceeded", payload);

        Map<String, Object> completed = new LinkedHashMap<>();
        completed.put("taskRunId", run.getTaskRunId());
        completed.put("agentRunId", agentRun.getAgentRunId());
        completed.put("status", terminal);
        completed.put("errorCode", check.reasonCode());
        completed.put("artifacts", artifacts);
        completed.put("succeeded", succeeded);
        completed.put("budgetExceeded", true);
        eventService.append(run.getOwnerId(), run.getTaskRunId(), "task.completed", completed);

        auditSimple(run, "ERROR", check.reasonCode());
    }

    private static int usedSteps(AgentRun agentRun) {
        return agentRun.getUsedSteps() == null ? 0 : agentRun.getUsedSteps();
    }

    private static int usedModelCalls(AgentRun agentRun) {
        return agentRun.getUsedModelCalls() == null ? 0 : agentRun.getUsedModelCalls();
    }

    private static String providerIdOf(AgentRun agentRun) {
        Map<String, Object> scope = agentRun.getAllowedScope();
        if (scope != null) {
            Object providerId = scope.get("providerId");
            if (providerId instanceof String text && !text.isBlank()) {
                return text;
            }
        }
        return "prv_agent_mock";
    }

    private static long longOf(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException ignored) {
                return 0L;
            }
        }
        return 0L;
    }

    private static BigDecimal decimalOf(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Number number) {
            return BigDecimal.valueOf(number.doubleValue());
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return new BigDecimal(text.trim());
            } catch (NumberFormatException ignored) {
                return BigDecimal.ZERO;
            }
        }
        return BigDecimal.ZERO;
    }

    // ==================================================================
    // 辅助
    // ==================================================================

    private AgentRun ensureAgentRun(TaskRun run) {
        AgentRun existing = findAgentRun(run.getTaskRunId());
        if (existing != null) {
            return existing;
        }
        LocalDateTime now = utcNow();
        AgentRun created = new AgentRun();
        created.setAgentRunId(IdGenerator.nextId("agr_"));
        created.setOwnerId(run.getOwnerId());
        created.setTaskRunId(run.getTaskRunId());
        created.setGoalText("（该任务未记录目标，按恢复流程处理）");
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("kbIds", List.of());
        scope.put("fileIds", List.of());
        created.setAllowedScope(scope);
        created.setStatus("PENDING");
        created.setCurrentPlanVersion(1);
        created.setBudgetMaxSteps(10);
        created.setBudgetMaxModelCalls(20);
        created.setBudgetTimeoutSec(300);
        created.setUsedSteps(0);
        created.setUsedModelCalls(0);
        created.setCreatedAt(now);
        created.setUpdatedAt(now);
        agentRunMapper.insert(created);

        eventService.append(run.getOwnerId(), run.getTaskRunId(), "task.started",
                Map.of("agentRunId", created.getAgentRunId(), "nodeId", NODE_ID));
        return created;
    }

    private AgentRun findAgentRun(String taskRunId) {
        return agentRunMapper.selectOne(new LambdaQueryWrapper<AgentRun>()
                .eq(AgentRun::getTaskRunId, taskRunId)
                .last("LIMIT 1"));
    }

    private void assertGrant(TaskRun run, ToolDefinitionView definition, Map<String, Object> args) {
        List<String> grantIds = run.getGrantIds() == null ? List.of() : run.getGrantIds();
        String scopeRef = resolveScopeRef(definition.toolKey(), args);
        String actionScope = definition.writeOperation() ? "WRITE" : "READ";
        authz().assertGrantActive(run.getOwnerId(), grantIds, definition.resourceDomain(),
                scopeRef, actionScope, null);
    }

    private AuthzPort authz() {
        AuthzPort port = authzPortProvider.getIfAvailable();
        if (port == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "授权模块尚未就绪（AuthzPort 未注册），拒绝执行");
        }
        return port;
    }

    private void audit(TaskRun run, AgentStep step, String decision, String reasonCode,
                       Map<String, Object> meta) {
        AuditPort port = auditPortProvider.getIfAvailable();
        if (port == null) {
            return;
        }
        String rawTargetId = resolveTargetId(step.getToolKey(),
                step.getArgs() == null ? Map.of() : step.getArgs());
        String auditTargetId = auditTargetRef(rawTargetId);
        try {
            Map<String, Object> sanitized = meta == null ? new LinkedHashMap<>() : new LinkedHashMap<>(meta);
            // DEF-018：被截断时把「可追溯信息」写进 sanitized_meta（JSON 容量足够，
            // 但 Sys AuditService 会把字符串值再截到 200 字符，所以这里给的是片段 + 哈希）。
            if (!java.util.Objects.equals(rawTargetId, auditTargetId)) {
                Map<String, Object> trace = targetTraceMeta(rawTargetId);
                trace.forEach(sanitized::putIfAbsent);
            }
            port.recordEvent(new AuditPort.AuditCommand(
                    run.getOwnerId(), "AGENT", auditActor(NODE_ID), "agent",
                    auditField(step.getToolKey(), AUDIT_ACTION_MAX), "tool", auditTargetId,
                    decision, auditField(reasonCode, AUDIT_REASON_MAX), sanitized,
                    run.getTaskRunId(), step.getStepId()));
        } catch (RuntimeException ex) {
            // 审计失败不阻断主流程，但**绝不静默**：error 级别 + 带上 targetId 原值，便于事后补救。
            log.error("审计写入失败（已做长度保护，理论上不应发生） taskRunId={} stepId={} "
                            + "action={} decision={} targetIdLen={} targetId={}",
                    run.getTaskRunId(), step.getStepId(), step.getToolKey(), decision,
                    rawTargetId == null ? 0 : rawTargetId.length(), rawTargetId, ex);
        }
    }

    /**
     * 审计 target_id 的长度保护。
     *
     * <p>缺陷修复 DEF-018（由 agent-task 的隔离实例实测发现）：{@code sys_audit_event.target_id}
     * 只有 {@code VARCHAR(128)}，而 {@link #resolveTargetId} 对未知工具会退化成首个非空参数
     * （例如 {@code query} 或很长的标题），一旦超过 128 字符，MySQL 严格模式直接抛
     * {@code Data truncation: Data too long for column 'target_id'}——
     * 异常被审计兜底 catch 吞掉，结果是<b>整条审计丢失</b>（业务不受影响，所以极隐蔽）。</p>
     *
     * <p>修复口径：<b>先截断保证写得进去</b>；完整信息不丢——见 {@link #targetTraceMeta}。</p>
     */
    private static String auditTargetRef(String targetId) {
        return auditField(targetId, AUDIT_TARGET_ID_MAX);
    }

    /**
     * 被截断的 targetId 的可追溯信息（写进 {@code sanitized_meta_json}）。
     *
     * <p>为什么不是「完整值」：{@code AuditService.sanitize()} 会把每个字符串值截到 200 字符，
     * 直接塞完整值仍然会丢。所以给三样够用的东西：</p>
     * <ul>
     *   <li>{@code targetIdSha256} —— 64 位 hash，任何长度都能精确比对；</li>
     *   <li>{@code targetIdPreview} —— 前 120 字符，人眼可读地定位；</li>
     *   <li>{@code targetIdTail} —— 末 40 字符（复合标识常把关键 ID 放尾部）；</li>
     *   <li>{@code targetIdLength} —— 原始长度，便于判断是否异常输入。</li>
     * </ul>
     */
    private static Map<String, Object> targetTraceMeta(String rawTargetId) {
        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("targetIdTruncated", true);
        trace.put("targetIdLength", rawTargetId.length());
        trace.put("targetIdPreview", rawTargetId.substring(0, Math.min(120, rawTargetId.length())));
        trace.put("targetIdTail", rawTargetId.substring(Math.max(0, rawTargetId.length() - 40)));
        trace.put("targetIdSha256", IdGenerator.sha256Hex(rawTargetId));
        return trace;
    }

    /** 按列宽截断审计字段（null/空原样返回）。 */
    private static String auditField(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }

    /** actor_id 只有 VARCHAR(36)，NODE_ID 目前 19 字符；这里做通用保护，避免将来加长后溢出。 */
    private static String auditActor(String actorId) {
        return auditField(actorId, AUDIT_ACTOR_ID_MAX);
    }

    private void auditSimple(TaskRun run, String decision, String reasonCode) {
        AuditPort port = auditPortProvider.getIfAvailable();
        if (port == null) {
            return;
        }
        try {
            port.recordEvent(new AuditPort.AuditCommand(
                    run.getOwnerId(), "AGENT", NODE_ID, "task", "task.lifecycle",
                    "task_run", run.getTaskRunId(), decision, reasonCode,
                    new LinkedHashMap<>(Map.of("status", String.valueOf(run.getStatus()))),
                    run.getTaskRunId(), null));
        } catch (RuntimeException ex) {
            log.warn("审计写入失败 taskRunId={}", run.getTaskRunId(), ex);
        }
    }

    private Map<String, Object> stepPayload(AgentStep step) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("stepId", step.getStepId());
        payload.put("stepNo", step.getStepNo());
        payload.put("toolKey", step.getToolKey());
        payload.put("status", step.getStatus());
        payload.put("artifact", step.getArtifactRef());
        return payload;
    }

    private Map<String, Object> approvalPayload(AuthApproval approval) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("approvalId", approval.getApprovalId());
        payload.put("stepId", approval.getStepId());
        payload.put("actionType", approval.getActionType());
        payload.put("targetId", approval.getTargetId());
        payload.put("status", approval.getStatus());
        payload.put("canonicalParamsHash", approval.getCanonicalParamsHash());
        return payload;
    }

    private static Map<String, Object> errorRef(String errorCode, String message) {
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("errorCode", errorCode);
        ref.put("errorMessage", message == null ? "" : message);
        return ref;
    }

    private static String buildImpactSummary(TaskRun run, ToolDefinitionView definition,
                                             Map<String, Object> args, String targetId) {
        Object title = args.get("title");
        StringBuilder summary = new StringBuilder();
        summary.append("Agent 将在您的私有资源上执行高风险写操作：")
                .append(definition.toolKey())
                .append("（风险等级 ").append(definition.riskLevel()).append("）");
        if (title != null) {
            summary.append("，标题「").append(title).append("」");
        }
        summary.append("，目标 ").append("*".equals(targetId) ? "你的默认知识库" : targetId)
                .append("，任务 ").append(run.getTaskRunId())
                .append("。批准后该操作会被执行一次并记录审计；拒绝则不会产生任何写入。");
        return summary.toString();
    }

    private static String resolveTargetId(String toolKey, Map<String, Object> args) {
        if (args == null) {
            return "*";
        }
        String[] candidates = switch (toolKey == null ? "" : toolKey) {
            case "kb.create_note" -> new String[]{"kbId"};
            case "kb.read_doc" -> new String[]{"docId"};
            case "file.read_meta" -> new String[]{"fileId"};
            case "task.create_todo" -> new String[]{"title"};
            default -> new String[]{"kbId", "docId", "fileId", "query"};
        };
        for (String key : candidates) {
            Object value = args.get(key);
            if (value != null && !String.valueOf(value).isBlank()) {
                return String.valueOf(value);
            }
        }
        return "*";
    }

    private static String resolveScopeRef(String toolKey, Map<String, Object> args) {
        if (toolKey == null || "kb.search".equals(toolKey) || "task.create_todo".equals(toolKey)) {
            return "*";
        }
        String targetId = resolveTargetId(toolKey, args);
        return "*".equals(targetId) ? "*" : targetId;
    }

    /**
     * 解析"目标版本"，供审批防漂移校验使用（安全审计 M-3）。
     *
     * <p>约定：调用参数里若声明了 {@code version / expectedVersion / targetVersion}
     * 之一，就把它当作<b>这次操作期望的目标版本</b>。审批单会把它写进
     * {@code auth_approval.target_version}，并在消费时逐字比对——
     * 于是"批准时对象是 v3，执行时已经变成 v4"这种漂移能被拦下。</p>
     *
     * <p>没有声明版本（例如新建笔记、检索）时返回 null：这类动作本来就没有
     * 既有版本可比，强行编一个版本号反而会让指纹不稳定、审批永远对不上。</p>
     */
    private static Long resolveTargetVersion(Map<String, Object> args) {
        if (args == null) {
            return null;
        }
        for (String key : new String[]{"targetVersion", "version", "expectedVersion"}) {
            Object value = args.get(key);
            if (value == null) {
                continue;
            }
            if (value instanceof Number number) {
                return number.longValue();
            }
            try {
                return Long.parseLong(String.valueOf(value).trim());
            } catch (NumberFormatException ignored) {
                // 非数值版本（例如语义化版本 "1.2.3"）不参与数值比对，忽略
            }
        }
        return null;
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
