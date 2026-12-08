package com.xiaozhaios.task.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.xiaozhaios.agent.entity.AgentRun;
import com.xiaozhaios.agent.entity.AgentStep;
import com.xiaozhaios.agent.entity.ToolInvocationAttempt;
import com.xiaozhaios.agent.mapper.AgentRunMapper;
import com.xiaozhaios.agent.mapper.AgentStepMapper;
import com.xiaozhaios.agent.mapper.ToolInvocationAttemptMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.AuditPort;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.kernel.web.TraceIdFilter;
import com.xiaozhaios.task.dto.ClarificationRequest;
import com.xiaozhaios.task.dto.CreateAgentTaskRequest;
import com.xiaozhaios.task.dto.ReconcileRequest;
import com.xiaozhaios.task.dto.SwitchProviderRequest;
import com.xiaozhaios.task.dto.TaskRunView;
import com.xiaozhaios.task.entity.TaskRun;
import com.xiaozhaios.task.mapper.TaskRunMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 后台任务服务：任务快照、暂停/恢复/取消、人工核对、澄清补充、模型切换。
 *
 * <p>调度本身不在本类：真正的执行由 {@code TaskLeaseScheduler} 通过 DB 租约抢占后
 * 交给 {@code AgentRuntimeService}。本类只做「改状态 + 发事件」，不直接执行业务副作用。</p>
 */
@Service
public class TaskRunService {

    private static final Set<String> TERMINAL = Set.of("SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED");
    private static final Set<String> RECONCILE_OUTCOMES =
            Set.of("CONFIRMED_APPLIED", "CONFIRMED_NOT_APPLIED", "ABANDON");
    /** task_run.source_type 的合法枚举（见 schema.sql 注释）。 */
    private static final Set<String> ALLOWED_SOURCE_TYPES = Set.of("CHAT_AGENT", "MANUAL", "IMPORT");

    private final TaskRunMapper taskRunMapper;
    private final AgentRunMapper agentRunMapper;
    private final AgentStepMapper agentStepMapper;
    private final ToolInvocationAttemptMapper attemptMapper;
    private final TaskEventService eventService;
    private final ObjectProvider<AuditPort> auditPortProvider;
    /** planSteps 注入通道是否可用（默认关闭；生产 profile 下恒为 false）。 */
    private final boolean planStepsInjectionAllowed;

    public TaskRunService(TaskRunMapper taskRunMapper,
                          AgentRunMapper agentRunMapper,
                          AgentStepMapper agentStepMapper,
                          ToolInvocationAttemptMapper attemptMapper,
                          TaskEventService eventService,
                          ObjectProvider<AuditPort> auditPortProvider,
                          Environment environment,
                          @Value("${xiaozhai.task.plan-steps-injection-enabled:false}")
                          boolean planStepsInjectionEnabled) {
        this.taskRunMapper = taskRunMapper;
        this.agentRunMapper = agentRunMapper;
        this.agentStepMapper = agentStepMapper;
        this.attemptMapper = attemptMapper;
        this.eventService = eventService;
        this.auditPortProvider = auditPortProvider;
        boolean production = environment != null
                && environment.acceptsProfiles(Profiles.of("prod", "production"));
        this.planStepsInjectionAllowed = PlanStepsInjectionPolicy.isAllowed(production, planStepsInjectionEnabled);
    }

    // ==================================================================
    // 查询
    // ==================================================================

    public Map<String, Object> listRuns(String ownerId, String status, String cursor, Integer limit) {
        int pageSize = limit == null ? 20 : Math.max(1, Math.min(100, limit));
        int offset = parseCursor(cursor);

        LambdaQueryWrapper<TaskRun> countWrapper = new LambdaQueryWrapper<TaskRun>()
                .eq(TaskRun::getOwnerId, ownerId);
        if (status != null && !status.isBlank()) {
            countWrapper.eq(TaskRun::getStatus, status.trim().toUpperCase());
        }
        long total = taskRunMapper.selectCount(countWrapper);

        LambdaQueryWrapper<TaskRun> queryWrapper = new LambdaQueryWrapper<TaskRun>()
                .eq(TaskRun::getOwnerId, ownerId);
        if (status != null && !status.isBlank()) {
            queryWrapper.eq(TaskRun::getStatus, status.trim().toUpperCase());
        }
        queryWrapper.orderByDesc(TaskRun::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + offset);

        List<TaskRun> rows = taskRunMapper.selectList(queryWrapper);
        List<TaskRunView> items = new ArrayList<>(rows.size());
        for (TaskRun row : rows) {
            items.add(buildView(row));
        }
        boolean hasMore = offset + pageSize < total;

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("nextCursor", hasMore ? String.valueOf(offset + pageSize) : null);
        body.put("hasMore", hasMore);
        body.put("total", total);
        return body;
    }

    public TaskRunView getRun(String ownerId, String taskRunId) {
        return buildView(loadOwnedRun(ownerId, taskRunId));
    }

    // ==================================================================
    // 暂停 / 恢复 / 取消
    // ==================================================================

    public TaskRunView pause(String ownerId, String taskRunId) {
        TaskRun run = loadOwnedRun(ownerId, taskRunId);
        if (TERMINAL.contains(run.getStatus())) {
            throw new BizException(ErrorCode.CONFLICT, "任务已结束，无法暂停");
        }
        LocalDateTime now = utcNow();
        run.setStatus("RUNNING");
        run.setSubStatus("PAUSED");
        run.setInterruptRequested("PAUSE");
        run.setLeaseExpiresAt(now);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        AgentRun agentRun = findAgentRun(taskRunId);
        if (agentRun != null) {
            agentRun.setStatus("PAUSED");
            agentRun.setUpdatedAt(now);
            agentRunMapper.updateById(agentRun);
        }
        eventService.append(ownerId, taskRunId, "task.paused", Map.of("reason", "USER_PAUSE"));
        audit(ownerId, taskRunId, null, "task.pause", "ALLOW", null);
        return buildView(run);
    }

    public TaskRunView resume(String ownerId, String taskRunId) {
        TaskRun run = loadOwnedRun(ownerId, taskRunId);
        if (TERMINAL.contains(run.getStatus())) {
            throw new BizException(ErrorCode.CONFLICT, "任务已结束，无法恢复");
        }
        if ("PENDING_RECONCILE".equals(run.getStatus())) {
            throw new BizException(ErrorCode.CONFLICT,
                    "任务存在无法确认的写入，请先调用 /reconcile 提交人工核对结论");
        }
        LocalDateTime now = utcNow();
        run.setStatus("QUEUED");
        run.setSubStatus(null);
        run.setInterruptRequested(null);
        run.setLeaseExpiresAt(null);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        AgentRun agentRun = findAgentRun(taskRunId);
        if (agentRun != null) {
            int version = agentRun.getCurrentPlanVersion() == null ? 1 : agentRun.getCurrentPlanVersion();
            boolean planned = !agentStepMapper.selectByPlan(agentRun.getAgentRunId(), version).isEmpty();
            if (!planned || "PENDING".equals(agentRun.getStatus())) {
                // 尚未规划（例如任务刚入队就被暂停）：恢复后需要重新规划
                agentRun.setStatus("PENDING");
            } else if ("PAUSED".equals(agentRun.getStatus())) {
                agentRun.setStatus("RUNNING");
            }
            agentRun.setUpdatedAt(now);
            agentRunMapper.updateById(agentRun);
        }
        // 恢复边界一定会重新做授权校验（见 AgentRuntimeService.dispatch）
        eventService.append(ownerId, taskRunId, "task.resumed",
                Map.of("reason", "USER_RESUME", "note", "恢复后每个步骤执行前都会重新校验授权"));
        audit(ownerId, taskRunId, null, "task.resume", "ALLOW", null);
        return buildView(run);
    }

    public TaskRunView cancel(String ownerId, String taskRunId) {
        TaskRun run = loadOwnedRun(ownerId, taskRunId);
        if (TERMINAL.contains(run.getStatus())) {
            return buildView(run);
        }
        LocalDateTime now = utcNow();
        run.setStatus("CANCELLED");
        run.setSubStatus(null);
        run.setInterruptRequested("CANCEL");
        run.setLeaseExpiresAt(null);
        run.setFinishedAt(now);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        AgentRun agentRun = findAgentRun(taskRunId);
        if (agentRun != null) {
            int planVersion = agentRun.getCurrentPlanVersion() == null ? 1 : agentRun.getCurrentPlanVersion();
            for (AgentStep step : agentStepMapper.selectByPlan(agentRun.getAgentRunId(), planVersion)) {
                if (!Set.of("SUCCEEDED", "FAILED", "SKIPPED", "CANCELLED").contains(step.getStatus())) {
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
        eventService.append(ownerId, taskRunId, "task.cancelled", Map.of("reason", "USER_CANCEL"));
        audit(ownerId, taskRunId, null, "task.cancel", "ALLOW", null);
        return buildView(run);
    }

    // ==================================================================
    // 人工核对（未知写入绝不自动重试）
    // ==================================================================

    public TaskRunView reconcile(String ownerId, String taskRunId, ReconcileRequest request) {
        TaskRun run = loadOwnedRun(ownerId, taskRunId);
        if (TERMINAL.contains(run.getStatus())) {
            throw new BizException(ErrorCode.CONFLICT, "任务已结束，无法再提交核对结论");
        }
        if (request == null || request.stepId() == null || request.stepId().isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "stepId 不能为空");
        }
        if (request.evidence() == null || request.evidence().isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "evidence 不能为空");
        }
        String outcome = request.outcome() == null ? "" : request.outcome().trim().toUpperCase();
        if (!RECONCILE_OUTCOMES.contains(outcome)) {
            throw new BizException(ErrorCode.VALIDATION_ERROR,
                    "outcome 只允许 CONFIRMED_APPLIED / CONFIRMED_NOT_APPLIED / ABANDON");
        }
        AgentRun agentRun = findAgentRun(taskRunId);
        if (agentRun == null) {
            throw new BizException(ErrorCode.CONFLICT, "任务没有关联的 Agent 执行实例");
        }
        AgentStep step = agentStepMapper.selectById(request.stepId());
        if (step == null || !agentRun.getAgentRunId().equals(step.getAgentRunId())) {
            throw BizException.notFoundOrUnauthorized();
        }
        if (!"PENDING_RECONCILE".equals(step.getStatus()) && !"DISPATCHED".equals(step.getStatus())) {
            throw new BizException(ErrorCode.CONFLICT, "该步骤当前状态为 " + step.getStatus() + "，无需人工核对");
        }

        LocalDateTime now = utcNow();
        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("reconcileOutcome", outcome);
        artifact.put("evidence", request.evidence());

        switch (outcome) {
            case "CONFIRMED_APPLIED" -> {
                step.setStatus("SUCCEEDED");
                step.setArtifactRef(artifact);
                closeAttempt(step.getStepId(), "SUCCEEDED",
                        Map.of("outcome", outcome, "evidence", request.evidence()));
            }
            case "CONFIRMED_NOT_APPLIED" -> {
                artifact.put("errorCode", "CONFIRMED_NOT_APPLIED");
                step.setStatus("FAILED");
                step.setArtifactRef(artifact);
                closeAttempt(step.getStepId(), "FAILED",
                        Map.of("outcome", outcome, "evidence", request.evidence()));
            }
            default -> {
                artifact.put("errorCode", "ABANDONED");
                step.setStatus("SKIPPED");
                step.setArtifactRef(artifact);
                closeAttempt(step.getStepId(), "UNKNOWN_EFFECT",
                        Map.of("outcome", outcome, "evidence", request.evidence()));
            }
        }
        step.setFinishedAt(now);
        step.setUpdatedAt(now);
        agentStepMapper.updateById(step);

        // 交回调度器完成最终结案（不会重放任何已完成步骤，也不会自动重试未知写入）
        run.setStatus("QUEUED");
        run.setSubStatus(null);
        run.setErrorCode(null);
        run.setLeaseExpiresAt(null);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        eventService.append(ownerId, taskRunId, "step.reconciled",
                Map.of("stepId", step.getStepId(), "outcome", outcome, "evidence", request.evidence()));
        audit(ownerId, taskRunId, step.getStepId(), "task.reconcile",
                "CONFIRMED_NOT_APPLIED".equals(outcome) ? "DENY" : "ALLOW",
                Map.of("outcome", outcome));
        return buildView(run);
    }

    // ==================================================================
    // 澄清补充
    // ==================================================================

    public TaskRunView clarify(String ownerId, String taskRunId, ClarificationRequest request) {
        TaskRun run = loadOwnedRun(ownerId, taskRunId);
        if (request == null || request.goal() == null || request.goal().isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "goal 不能为空");
        }
        if (request.grantIds() == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "grantIds 不能为空（可为空数组）");
        }
        if (TERMINAL.contains(run.getStatus())) {
            throw new BizException(ErrorCode.CONFLICT, "任务已结束，无法补充澄清");
        }
        AgentRun agentRun = findAgentRun(taskRunId);
        if (agentRun == null) {
            throw new BizException(ErrorCode.CONFLICT, "任务没有关联的 Agent 执行实例");
        }

        LocalDateTime now = utcNow();
        boolean goalChanged = !request.goal().trim().equals(agentRun.getGoalText());
        agentRun.setGoalText(request.goal().trim());

        Map<String, Object> scope = agentRun.getAllowedScope() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(agentRun.getAllowedScope());
        // 缺陷修复（P0 定点开发 AC-AGENT-001）：
        // 原逻辑只有 goal 变化才重新规划。但验收原文要求「补选资料后计划可定位文件」，
        // 用户往往 goal 不变、只是补了 fileIds。若此时不重规划，file.* 步骤永远进不了计划。
        // 因此把「新增/变更 fileIds 或 kbIds」也视为需要重新规划。
        boolean scopeChanged = false;
        if (request.kbIds() != null) {
            scopeChanged |= !request.kbIds().equals(scope.get("kbIds"));
            scope.put("kbIds", request.kbIds());
        }
        if (request.fileIds() != null) {
            scopeChanged |= !request.fileIds().equals(scope.get("fileIds"));
            scope.put("fileIds", request.fileIds());
        }
        agentRun.setAllowedScope(scope);
        agentRun.setUpdatedAt(now);
        boolean replan = goalChanged || scopeChanged;
        if (replan) {
            // 目标/范围变更 → 新计划版本（旧版本步骤保留可追溯，不重放已产生副作用）
            int nextVersion = (agentRun.getCurrentPlanVersion() == null ? 1 : agentRun.getCurrentPlanVersion()) + 1;
            agentRun.setCurrentPlanVersion(nextVersion);
            agentRun.setStatus("PENDING");
            agentRun.setTerminalReason("CLARIFICATION_REPLAN");
        } else {
            agentRun.setStatus("RUNNING");
            agentRun.setTerminalReason(null);
        }
        agentRunMapper.updateById(agentRun);

        run.setGrantIds(request.grantIds());
        run.setStatus("QUEUED");
        run.setSubStatus(null);
        run.setLeaseExpiresAt(null);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        eventService.append(ownerId, taskRunId, "task.clarification_received",
                Map.of("goal", request.goal(), "goalChanged", goalChanged, "scopeChanged", scopeChanged,
                        "grantIds", request.grantIds(),
                        "planVersion", agentRun.getCurrentPlanVersion()));
        audit(ownerId, taskRunId, null, "task.clarification", "ALLOW",
                Map.of("grantCount", request.grantIds().size()));
        return buildView(run);
    }

    // ==================================================================
    // 切换模型（恢复边界，不重放副作用）
    // ==================================================================

    public TaskRunView switchProvider(String ownerId, String taskRunId, SwitchProviderRequest request) {
        TaskRun run = loadOwnedRun(ownerId, taskRunId);
        if (request == null || request.providerId() == null || request.providerId().isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "providerId 不能为空");
        }
        if (request.model() == null || request.model().isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "model 不能为空");
        }
        // 失败任务允许换模型续跑（个人工作台的常见诉求：这个模型不通就换一个），
        // 已成功/部分成功/已取消的任务仍然禁止切换，避免重放已发生的副作用。
        boolean retryAfterFailure = "FAILED".equals(run.getStatus());
        if (TERMINAL.contains(run.getStatus()) && !retryAfterFailure) {
            throw new BizException(ErrorCode.CONFLICT, "任务已结束，无法切换模型");
        }
        AgentRun agentRun = findAgentRun(taskRunId);
        if (agentRun == null) {
            throw new BizException(ErrorCode.CONFLICT, "任务没有关联的 Agent 执行实例");
        }

        LocalDateTime now = utcNow();
        Map<String, Object> scope = agentRun.getAllowedScope() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(agentRun.getAllowedScope());
        scope.put("providerId", request.providerId());
        scope.put("model", request.model());
        agentRun.setAllowedScope(scope);
        agentRun.setUpdatedAt(now);
        if ("WAITING_CLARIFICATION".equals(agentRun.getStatus())
                || "PAUSED".equals(agentRun.getStatus())
                || "FAILED".equals(agentRun.getStatus())) {
            agentRun.setStatus("RUNNING");
        }
        agentRunMapper.updateById(agentRun);

        if (request.grantIds() != null) {
            run.setGrantIds(request.grantIds());
        }
        run.setStatus("QUEUED");
        run.setSubStatus(null);
        if (retryAfterFailure) {
            // 清掉上一次失败的错误码，避免重新排队后界面仍显示旧错误。
            run.setErrorCode(null);
        }
        run.setLeaseExpiresAt(null);
        run.setUpdatedAt(now);
        taskRunMapper.updateById(run);

        eventService.append(ownerId, taskRunId, "provider.switched",
                Map.of("providerId", request.providerId(), "model", request.model(),
                        "note", "仅在恢复边界切换，已完成的步骤不会被重放"));
        audit(ownerId, taskRunId, null, "task.switch_provider", "ALLOW",
                Map.of("providerId", request.providerId(), "model", request.model()));
        return buildView(run);
    }

    // ==================================================================
    // 创建（Chat Agent 模式入口，additive 扩展）
    // ==================================================================

    public TaskRunView createAgentTask(String ownerId, CreateAgentTaskRequest request) {
        if (request == null || request.goal() == null || request.goal().isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "goal 不能为空");
        }
        LocalDateTime now = utcNow();
        String sourceType = request.sourceType() == null || request.sourceType().isBlank()
                ? "CHAT_AGENT" : request.sourceType().trim().toUpperCase();
        // 缺陷修复（P0 集成验证）：sourceType 必须做枚举校验。
        // 此前传任意字符串（如 BOGUS）也会 201 落库，写进 task_run.source_type
        // 这类不在枚举内的脏值，后续列表/统计按状态归类时会漏。
        if (!ALLOWED_SOURCE_TYPES.contains(sourceType)) {
            throw new BizException(ErrorCode.VALIDATION_ERROR,
                    "sourceType 只允许 CHAT_AGENT / MANUAL / IMPORT");
        }

        // 安全修复（SECURITY-REVIEW M-5）：planSteps 是测试/演示注入通道，可绕过模型直接指定工具调用。
        // 必须在任何落库之前拒绝，避免留下半成品任务；生产 profile 或未显式开启时返回 403。
        if (request.planSteps() != null && !planStepsInjectionAllowed) {
            throw new BizException(ErrorCode.FORBIDDEN,
                    "planSteps 注入通道仅限非生产环境并需显式开启"
                            + "（xiaozhai.task.plan-steps-injection-enabled=true）");
        }

        TaskRun run = new TaskRun();
        run.setTaskRunId(IdGenerator.nextId("tsk_"));
        run.setOwnerId(ownerId);
        run.setSourceType(sourceType);
        run.setStatus("QUEUED");
        run.setLeaseVersion(0L);
        run.setGrantIds(request.grantIds() == null ? List.of() : request.grantIds());
        run.setArtifacts(List.of());
        run.setTraceId(TraceIdFilter.currentTraceId());
        run.setCreatedAt(now);
        run.setUpdatedAt(now);
        taskRunMapper.insert(run);

        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("kbIds", request.kbIds() == null ? List.of() : request.kbIds());
        scope.put("fileIds", request.fileIds() == null ? List.of() : request.fileIds());
        if (request.providerId() != null) {
            scope.put("providerId", request.providerId());
        }
        if (request.model() != null) {
            scope.put("model", request.model());
        }
        // P0 定点开发：可控多步骤规划通道（仅测试/演示用，准入已在上方由
        // PlanStepsInjectionPolicy 把关）。透传给 AgentPlanner，用 planSteps 显式指定步骤序列，
        // 以构造「步数预算」「写入后暂停」等必须多步的场景。
        if (request.planSteps() != null) {
            scope.put("planSteps", request.planSteps());
        }
        // AC-AGENT-004 执行预算透传（agent-ai 改动，改动范围仅此段）
        // 结构化预算写 agent_run 三个列；表结构里没有的 cost / 兜底上限 / 循环阈值
        // 写 allowed_scope_json.budget（该列本就是可扩展 JSON）。
        // 未传时保持 schema 默认值，行为与改动前完全一致。
        // ============================================================
        int budgetMaxSteps = clampBudget(request.maxSteps(), 10, 100);
        int budgetMaxModelCalls = clampBudget(request.maxModelCalls(), 20, 200);
        int budgetTimeoutSec = clampBudget(request.timeoutSec(), 300, 3600);
        Map<String, Object> budgetScope = new LinkedHashMap<>();
        budgetScope.put("maxSteps", budgetMaxSteps);
        budgetScope.put("maxModelCalls", budgetMaxModelCalls);
        budgetScope.put("timeoutSec", budgetTimeoutSec);
        if (request.maxCost() != null && request.maxCost().signum() >= 0) {
            budgetScope.put("maxCost", request.maxCost());
        }
        if (request.costCurrency() != null && !request.costCurrency().isBlank()) {
            budgetScope.put("costCurrency", request.costCurrency().trim().toUpperCase());
        }
        if (request.maxToolCalls() != null && request.maxToolCalls() > 0) {
            budgetScope.put("maxToolCalls", request.maxToolCalls());
        }
        if (request.loopRepeatLimit() != null && request.loopRepeatLimit() > 0) {
            budgetScope.put("loopRepeatLimit", request.loopRepeatLimit());
        }
        scope.put("budget", budgetScope);

        AgentRun agentRun = new AgentRun();
        agentRun.setAgentRunId(IdGenerator.nextId("agr_"));
        agentRun.setOwnerId(ownerId);
        agentRun.setTaskRunId(run.getTaskRunId());
        agentRun.setGoalText(request.goal().trim());
        agentRun.setAllowedScope(scope);
        agentRun.setStatus("PENDING");
        agentRun.setCurrentPlanVersion(1);
        agentRun.setBudgetMaxSteps(budgetMaxSteps);
        agentRun.setBudgetMaxModelCalls(budgetMaxModelCalls);
        agentRun.setBudgetTimeoutSec(budgetTimeoutSec);
        agentRun.setUsedSteps(0);
        agentRun.setUsedModelCalls(0);
        agentRun.setCreatedAt(now);
        agentRun.setUpdatedAt(now);
        agentRunMapper.insert(agentRun);

        eventService.append(ownerId, run.getTaskRunId(), "task.queued",
                Map.of("agentRunId", agentRun.getAgentRunId(), "goal", agentRun.getGoalText(),
                        "sourceType", sourceType));
        audit(ownerId, run.getTaskRunId(), null, "task.create", "ALLOW",
                Map.of("sourceType", sourceType));
        return buildView(run);
    }

    // ==================================================================
    // 视图构建与辅助
    // ==================================================================

    public TaskRunView buildView(TaskRun run) {
        AgentRun agentRun = findAgentRun(run.getTaskRunId());
        Integer planVersion = null;
        List<TaskRunView.TaskStepView> steps = new ArrayList<>();
        if (agentRun != null) {
            planVersion = agentRun.getCurrentPlanVersion();
            int version = planVersion == null ? 1 : planVersion;
            for (AgentStep step : agentStepMapper.selectByPlan(agentRun.getAgentRunId(), version)) {
                steps.add(new TaskRunView.TaskStepView(
                        step.getStepId(), step.getStepNo(), step.getStatus(), step.getToolKey(),
                        summarizeStep(step)));
            }
        }
        long latestSeq = eventService.latestSeq(run.getTaskRunId());
        boolean notificationPending = TERMINAL.contains(run.getStatus())
                && run.getNotificationDeliveredAt() == null;
        List<Map<String, Object>> artifacts = run.getArtifacts() == null ? List.of() : run.getArtifacts();
        OffsetDateTime createdAt = run.getCreatedAt() == null ? null : run.getCreatedAt().atOffset(ZoneOffset.UTC);

        return new TaskRunView(run.getTaskRunId(), run.getStatus(), run.getSubStatus(), artifacts,
                createdAt, planVersion, steps, latestSeq, notificationPending, run.getErrorCode());
    }

    public TaskRun loadOwnedRun(String ownerId, String taskRunId) {
        TaskRun run = taskRunMapper.selectById(taskRunId);
        if (run == null || !ownerId.equals(run.getOwnerId())) {
            throw BizException.notFoundOrUnauthorized();
        }
        return run;
    }

    private AgentRun findAgentRun(String taskRunId) {
        return agentRunMapper.selectOne(new LambdaQueryWrapper<AgentRun>()
                .eq(AgentRun::getTaskRunId, taskRunId)
                .last("LIMIT 1"));
    }

    private void closeAttempt(String stepId, String receiptStatus, Map<String, Object> body) {
        ToolInvocationAttempt attempt = attemptMapper.selectLatest(stepId);
        if (attempt == null) {
            return;
        }
        attempt.setReceiptStatus(receiptStatus);
        attempt.setReceiptBody(body);
        attempt.setFinishedAt(utcNow());
        attempt.setUpdatedAt(utcNow());
        attemptMapper.updateById(attempt);
    }

    private static String summarizeStep(AgentStep step) {
        Map<String, Object> args = step.getArgs();
        if (args != null) {
            Object title = args.get("title");
            if (title != null) {
                return "写入：" + title;
            }
            Object query = args.get("query");
            if (query != null) {
                return "检索：" + query;
            }
            Object fileId = args.get("fileId");
            if (fileId != null) {
                return "文件：" + fileId;
            }
        }
        return step.getToolKey();
    }

    private void audit(String ownerId, String taskRunId, String stepId, String action,
                       String decision, Map<String, Object> meta) {
        AuditPort port = auditPortProvider.getIfAvailable();
        if (port == null) {
            return;
        }
        try {
            port.recordEvent(new AuditPort.AuditCommand(ownerId, "USER", ownerId, "task", action,
                    "task_run", taskRunId, decision, null,
                    meta == null ? new LinkedHashMap<>() : new LinkedHashMap<>(meta), taskRunId, stepId));
        } catch (RuntimeException ignored) {
            // 审计不可用不阻断业务
        }
    }

    private static int parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(cursor.trim()));
        } catch (NumberFormatException ex) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "cursor 非法");
        }
    }

    /**
     * 预算参数校验：非正数/缺失用 schema 默认值，超过上限按上限截断。
     *
     * <p>AC-AGENT-004：预算只允许「收紧」不允许「放开到无限」，
     * 因此这里做 1..upperBound 的夹取，避免调用方传 Integer.MAX_VALUE 绕过 Harness。</p>
     */
    private static int clampBudget(Integer value, int defaultValue, int upperBound) {
        if (value == null || value <= 0) {
            return defaultValue;
        }
        return Math.min(value, upperBound);
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
