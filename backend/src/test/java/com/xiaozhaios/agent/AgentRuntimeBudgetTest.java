package com.xiaozhaios.agent;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.budget.AgentBudgetPolicy;
import com.xiaozhaios.agent.budget.AgentUsageRecorder;
import com.xiaozhaios.agent.entity.AgentRun;
import com.xiaozhaios.agent.entity.AgentStep;
import com.xiaozhaios.agent.entity.AuthApproval;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.agent.mapper.AgentPlanMapper;
import com.xiaozhaios.agent.mapper.AgentRunMapper;
import com.xiaozhaios.agent.mapper.AgentStepMapper;
import com.xiaozhaios.agent.mapper.AuthApprovalMapper;
import com.xiaozhaios.agent.mapper.ToolInvocationAttemptMapper;
import com.xiaozhaios.agent.service.AgentPlanner;
import com.xiaozhaios.agent.service.AgentRuntimeService;
import com.xiaozhaios.agent.support.AgentAppGate;
import com.xiaozhaios.agent.tool.BuiltinToolExecutor;
import com.xiaozhaios.agent.tool.ToolResult;
import com.xiaozhaios.extension.dto.ToolDefinitionView;
import com.xiaozhaios.extension.service.ToolCatalogService;
import com.xiaozhaios.kernel.port.in.AuditPort;
import com.xiaozhaios.kernel.port.in.AuthzPort;
import com.xiaozhaios.task.entity.TaskRun;
import com.xiaozhaios.task.mapper.TaskRunMapper;
import com.xiaozhaios.task.service.TaskEventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AC-AGENT-004 / AC-EXT-001 / DEF-014 的运行时行为测试（Mockito 替身，不连数据库）。
 *
 * <p>重点回答验收里最关键的那个问题：<b>预算耗尽时，是否真的不再派发工具/模型请求？</b>
 * 断言方式是直接验证 {@code toolExecutor.execute(...)} 与 {@code planner.plan(...)}
 * <b>零调用</b>，而不是只看事件文案。</p>
 */
class AgentRuntimeBudgetTest {

    private TaskRunMapper taskRunMapper;
    private TaskEventService eventService;
    private AgentRunMapper agentRunMapper;
    private AgentPlanMapper agentPlanMapper;
    private AgentStepMapper agentStepMapper;
    private ToolInvocationAttemptMapper attemptMapper;
    private AuthApprovalMapper approvalMapper;
    private AgentPlanner planner;
    private BuiltinToolExecutor toolExecutor;
    private ToolCatalogService toolCatalogService;
    private AuthzPort authzPort;
    private AuditPort auditPort;
    private AgentUsageRecorder usageRecorder;
    private AgentAppGate appGate;
    private AgentRuntimeService service;

    private ObjectMapper objectMapper;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        taskRunMapper = mock(TaskRunMapper.class);
        eventService = mock(TaskEventService.class);
        agentRunMapper = mock(AgentRunMapper.class);
        agentPlanMapper = mock(AgentPlanMapper.class);
        agentStepMapper = mock(AgentStepMapper.class);
        attemptMapper = mock(ToolInvocationAttemptMapper.class);
        approvalMapper = mock(AuthApprovalMapper.class);
        planner = mock(AgentPlanner.class);
        toolExecutor = mock(BuiltinToolExecutor.class);
        toolCatalogService = mock(ToolCatalogService.class);
        authzPort = mock(AuthzPort.class);
        auditPort = mock(AuditPort.class);
        usageRecorder = mock(AgentUsageRecorder.class);
        appGate = mock(AgentAppGate.class);
        objectMapper = new ObjectMapper();

        ObjectProvider<AuthzPort> authzProvider = mock(ObjectProvider.class);
        ObjectProvider<AuditPort> auditProvider = mock(ObjectProvider.class);
        lenient().when(authzProvider.getIfAvailable()).thenReturn(authzPort);
        lenient().when(auditProvider.getIfAvailable()).thenReturn(auditPort);

        service = new AgentRuntimeService(taskRunMapper, eventService, agentRunMapper,
                agentPlanMapper, agentStepMapper, attemptMapper, approvalMapper, planner,
                toolExecutor, toolCatalogService, authzProvider, auditProvider, objectMapper,
                usageRecorder, appGate);

        lenient().when(attemptMapper.countByAgentRunId(anyString())).thenReturn(0L);
        lenient().when(attemptMapper.selectMaxAttemptNo(anyString())).thenReturn(0);
        lenient().when(taskRunMapper.renewLease(anyString(), anyString(), any(), any())).thenReturn(1);
        lenient().when(taskRunMapper.updateById(any(TaskRun.class))).thenReturn(1);
        lenient().when(agentRunMapper.updateById(any(AgentRun.class))).thenReturn(1);
        lenient().when(agentStepMapper.updateById(any(AgentStep.class))).thenReturn(1);
        lenient().when(attemptMapper.insert(any(com.xiaozhaios.agent.entity.ToolInvocationAttempt.class)))
                .thenReturn(1);
        lenient().when(eventService.append(anyString(), anyString(), anyString(), any()))
                .thenReturn(1L);
        lenient().when(appGate.isAppEnabledForTool(anyString(), any())).thenReturn(true);
    }

    @Test
    @DisplayName("关键验收点：used_steps 已达 budget_max_steps → 零派发，任务终止为 FAILED/BUDGET_STEPS_EXCEEDED")
    void exhaustedStepsBudgetBlocksDispatch() {
        TaskRun run = queuedRun();
        AgentRun agentRun = runningAgentRun(2, 20, 300);
        agentRun.setUsedSteps(2); // 已用满 2 步
        AgentStep step = pendingStep("kb.create_note");
        stubRun(run, agentRun, List.of(step));

        service.execute(run.getTaskRunId());

        // 核心断言：预算耗尽后绝不派发
        verify(toolExecutor, never()).execute(anyString(), anyString(), anyList(), anyString(), any());
        verify(planner, never()).plan(anyString(), any(), anyInt());

        AgentRun saved = capturedAgentRun();
        // 一步都没成功 → FAILED（有成功步骤时才降级为 PARTIAL）
        assertEquals("FAILED", saved.getStatus());
        assertEquals("BUDGET_STEPS_EXCEEDED", saved.getTerminalReason());
        assertEquals("SKIPPED", step.getStatus(), "未执行的步骤必须标记 SKIPPED，不能保留 PENDING");
        assertEquals("BUDGET_STEPS_EXCEEDED", step.getArtifactRef().get("errorCode"));

        TaskRun savedRun = capturedTaskRun();
        assertEquals("FAILED", savedRun.getStatus());
        assertEquals("BUDGET_STEPS_EXCEEDED", savedRun.getErrorCode());
        assertTrue(savedRun.getArtifacts() == null || savedRun.getArtifacts().isEmpty());
    }

    @Test
    @DisplayName("关键验收点：模型调用次数耗尽 → planner 零调用")
    void exhaustedModelCallBudgetBlocksPlanning() {
        TaskRun run = queuedRun();
        AgentRun agentRun = runningAgentRun(10, 2, 300);
        agentRun.setUsedModelCalls(2);
        AgentStep step = pendingStep("kb.create_note");
        stubRun(run, agentRun, List.of(step));

        service.execute(run.getTaskRunId());

        verify(planner, never()).plan(anyString(), any(), anyInt());
        verify(toolExecutor, never()).execute(anyString(), anyString(), anyList(), anyString(), any());
        assertEquals("BUDGET_MODEL_CALLS_EXCEEDED", capturedAgentRun().getTerminalReason());
    }

    @Test
    @DisplayName("关键验收点：执行超时 → 零派发，reason=BUDGET_TIMEOUT")
    void timeoutBudgetBlocksDispatch() {
        TaskRun run = queuedRun();
        AgentRun agentRun = runningAgentRun(10, 20, 5);
        agentRun.setStartedAt(java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusMinutes(10));
        AgentStep step = pendingStep("kb.create_note");
        stubRun(run, agentRun, List.of(step));

        service.execute(run.getTaskRunId());

        verify(toolExecutor, never()).execute(anyString(), anyString(), anyList(), anyString(), any());
        assertEquals("BUDGET_TIMEOUT", capturedAgentRun().getTerminalReason());
    }

    @Test
    @DisplayName("AC-EXT-001：应用停用 → 零写入、步骤 SKIPPED/APP_DISABLED、审计 DENY")
    void disabledAppBlocksWrite() {
        TaskRun run = queuedRun();
        AgentRun agentRun = runningAgentRun(10, 20, 300);
        AgentStep step = pendingStep("kb.create_note");
        stubRun(run, agentRun, List.of(step));
        when(toolCatalogService.isEnabledForUser(anyString(), eq("kb.create_note"), anyString()))
                .thenReturn(true);
        when(appGate.isAppEnabledForTool(anyString(), any())).thenReturn(false);

        service.execute(run.getTaskRunId());

        // 零写入
        verify(toolExecutor, never()).execute(anyString(), anyString(), anyList(), anyString(), any());
        assertEquals("SKIPPED", step.getStatus());
        assertEquals("APP_DISABLED", step.getArtifactRef().get("errorCode"));

        // 审计必须记 DENY（此前只发事件不写审计）
        ArgumentCaptor<AuditPort.AuditCommand> audit = ArgumentCaptor.forClass(AuditPort.AuditCommand.class);
        verify(auditPort, atLeastOnce()).recordEvent(audit.capture());
        assertTrue(audit.getAllValues().stream().anyMatch(cmd ->
                        "DENY".equals(cmd.decision()) && "APP_DISABLED".equals(cmd.reasonCode())),
                "应用停用拦下的步骤必须有 DENY/APP_DISABLED 审计");
    }

    @Test
    @DisplayName("DEF-014：全部步骤被跳过、零产物 → PARTIAL/STEP_SKIPPED_ALL，绝不谎报 SUCCEEDED")
    void allSkippedIsNeverReportedAsSuccess() {
        TaskRun run = queuedRun();
        AgentRun agentRun = runningAgentRun(10, 20, 300);
        AgentStep step = pendingStep("kb.create_note");
        stubRun(run, agentRun, List.of(step));
        when(toolCatalogService.isEnabledForUser(anyString(), eq("kb.create_note"), anyString()))
                .thenReturn(false);

        service.execute(run.getTaskRunId());

        verify(toolExecutor, never()).execute(anyString(), anyString(), anyList(), anyString(), any());
        TaskRun savedRun = capturedTaskRun();
        assertEquals("PARTIAL", savedRun.getStatus(), "零产物绝不能是 SUCCEEDED");
        assertEquals("STEP_SKIPPED_ALL", savedRun.getErrorCode());
        assertEquals("STEP_SKIPPED_ALL", capturedAgentRun().getTerminalReason());
        assertTrue(savedRun.getArtifacts() == null || savedRun.getArtifacts().isEmpty());
    }

    @Test
    @DisplayName("正常路径：授权 + 应用启用 + 工具启用 → 真实派发，SUCCEEDED 且 artifacts 非空")
    void successfulRunKeepsSucceededWithArtifacts() {
        TaskRun run = queuedRun();
        AgentRun agentRun = runningAgentRun(10, 20, 300);
        AgentStep step = pendingStep("kb.create_note");
        stubRun(run, agentRun, List.of(step));
        when(toolCatalogService.isEnabledForUser(anyString(), eq("kb.create_note"), anyString()))
                .thenReturn(true);
        // 低风险写工具：不经审批直接执行，用于验证「正常成功」终态
        when(toolCatalogService.findActive(eq("kb.create_note"), any())).thenReturn(
                new ToolDefinitionView("kb.create_note", "1.0.0", "kb", "LOW",
                        "KEYED_IDEMPOTENT", Map.of(), Map.of()));

        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("kind", "kb_document");
        artifact.put("docId", "doc_budget_test");
        when(toolExecutor.execute(anyString(), anyString(), anyList(), eq("kb.create_note"), any()))
                .thenReturn(ToolResult.written(Map.of("docId", "doc_budget_test"), artifact));

        service.execute(run.getTaskRunId());

        verify(toolExecutor, times(1)).execute(anyString(), anyString(), anyList(), eq("kb.create_note"), any());
        TaskRun savedRun = capturedTaskRun();
        assertEquals("SUCCEEDED", savedRun.getStatus());
        assertNotNull(savedRun.getArtifacts());
        assertEquals(1, savedRun.getArtifacts().size());
        assertEquals("COMPLETED", capturedAgentRun().getTerminalReason());
        // 派发后 used_steps 应累加（预算记账）
        assertEquals(1, capturedAgentRun().getUsedSteps());
    }

    @Test
    @DisplayName("DEF-018：超长 targetId 必须被截断到 128，但审计仍要写入且 meta 保留可追溯信息")
    void longTargetIdIsTruncatedButAuditStillWritten() {
        TaskRun run = queuedRun();
        AgentRun agentRun = runningAgentRun(10, 20, 300);
        AgentStep step = pendingStep("kb.search");
        // kb.search 走 resolveTargetId 的 default 分支：args 里没有 kbId/docId/fileId → 落到 query
        Map<String, Object> args = new LinkedHashMap<>();
        StringBuilder longQuery = new StringBuilder("这是一个非常长的检索目标引用：");
        for (int i = 0; i < 40; i++) {
            longQuery.append("segment-").append(i).append(';');
        }
        String rawTarget = longQuery.toString();
        assertTrue(rawTarget.length() > 128, "构造前提：原始 targetId 必须超过 128 字符");
        args.put("query", rawTarget);
        step.setArgs(args);
        stubRun(run, agentRun, List.of(step));
        // 让 dispatch 走到 skipStep（应用停用），skipStep 会写 DENY 审计
        when(toolCatalogService.isEnabledForUser(anyString(), eq("kb.search"), anyString())).thenReturn(true);
        when(appGate.isAppEnabledForTool(anyString(), any())).thenReturn(false);

        service.execute(run.getTaskRunId());

        ArgumentCaptor<AuditPort.AuditCommand> captor =
                ArgumentCaptor.forClass(AuditPort.AuditCommand.class);
        verify(auditPort, atLeastOnce()).recordEvent(captor.capture());
        AuditPort.AuditCommand cmd = captor.getAllValues().stream()
                .filter(c -> "DENY".equals(c.decision()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("超长 targetId 场景下审计仍然必须写入（DEF-018）"));

        // 1) 落库字段按列宽截断，保证 INSERT 不会因 Data truncation 失败
        assertEquals(128, cmd.targetId().length(), "target_id 必须截断到 VARCHAR(128)");
        assertTrue(rawTarget.startsWith(cmd.targetId()), "截断应保留可辨识前缀");

        // 2) 完整信息不丢：hash + 前 120 字符 + 末 40 字符 + 原长度
        Map<String, Object> meta = cmd.sanitizedMeta();
        assertEquals(Boolean.TRUE, meta.get("targetIdTruncated"));
        assertEquals(rawTarget.length(), meta.get("targetIdLength"));
        assertEquals(rawTarget.substring(0, 120), meta.get("targetIdPreview"));
        assertEquals(rawTarget.substring(rawTarget.length() - 40), meta.get("targetIdTail"));
        String sha = String.valueOf(meta.get("targetIdSha256"));
        assertEquals(64, sha.length(), "SHA-256 十六进制应为 64 位");

        // 3) 其它审计列也不得超列宽
        assertTrue(cmd.action().length() <= 64);
        assertTrue(cmd.reasonCode() == null || cmd.reasonCode().length() <= 64);
        assertTrue(cmd.actorId() == null || cmd.actorId().length() <= 36);
    }

    @Test
    @DisplayName("DEF-018：正常长度 targetId 行为不变（不截断、不写截断标记）")
    void normalTargetIdIsUnchanged() {
        TaskRun run = queuedRun();
        AgentRun agentRun = runningAgentRun(10, 20, 300);
        AgentStep step = pendingStep("kb.search");
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("query", "最近的会议纪要");
        step.setArgs(args);
        stubRun(run, agentRun, List.of(step));
        when(toolCatalogService.isEnabledForUser(anyString(), eq("kb.search"), anyString())).thenReturn(true);
        when(appGate.isAppEnabledForTool(anyString(), any())).thenReturn(false);

        service.execute(run.getTaskRunId());

        ArgumentCaptor<AuditPort.AuditCommand> captor =
                ArgumentCaptor.forClass(AuditPort.AuditCommand.class);
        verify(auditPort, atLeastOnce()).recordEvent(captor.capture());
        AuditPort.AuditCommand cmd = captor.getAllValues().stream()
                .filter(c -> "DENY".equals(c.decision()))
                .findFirst()
                .orElseThrow();

        assertEquals("最近的会议纪要", cmd.targetId(), "正常长度必须原样写入，不做任何改写");
        assertFalse(cmd.sanitizedMeta().containsKey("targetIdTruncated"),
                "未截断时不应写截断标记，避免噪音");
        assertFalse(cmd.sanitizedMeta().containsKey("targetIdSha256"));
    }

    @Test
    @DisplayName("安全：审批挂起后授权被撤销 → resume 在消费审批/执行写入前再次校验，零写入、审批不被吃掉")
    void revokedGrantAfterApprovalParkBlocksResumeWrite() {
        TaskRun run = queuedRun();
        AgentRun agentRun = runningAgentRun(10, 20, 300);
        AgentStep step = waitingApprovalStep();
        stubRun(run, agentRun, List.of(step));
        // 高风险写工具：本应走审批恢复路径
        when(toolCatalogService.findActive(eq("kb.create_note"), any())).thenReturn(
                new ToolDefinitionView("kb.create_note", "1.0.0", "kb", "HIGH",
                        "KEYED_IDEMPOTENT", Map.of(), Map.of()));
        when(approvalMapper.selectById("apr_resume_test")).thenReturn(approvedApproval());
        // 关键场景：审批挂起期间，步骤要求的 grant 被撤销/删除 → 实时校验必须拒绝
        doThrow(new BizException(ErrorCode.GRANT_REQUIRED_OR_REVOKED))
                .when(authzPort).assertGrantActive(anyString(), anyList(), anyString(),
                        anyString(), anyString(), any());

        service.execute(run.getTaskRunId());

        // 1) 绝不产生业务副作用：工具零调用、回执零写入
        verify(toolExecutor, never()).execute(anyString(), anyString(), anyList(), anyString(), any());
        verify(attemptMapper, never()).insert(any(com.xiaozhaios.agent.entity.ToolInvocationAttempt.class));
        // 2) 一次性审批绝不能被无效操作消费掉（否则补授权后用户还得重新审批）
        verify(authzPort, never()).verifyAndConsumeApproval(anyString(), anyString(),
                anyString(), anyString(), any(), anyString());
        // 3) 步骤保持挂起等待补充授权，不被标记成功/失败
        assertEquals("WAITING_APPROVAL", step.getStatus());
        // 4) 必须留下 DENY/GRANT_REVOKED_BEFORE_APPROVAL 审计，便于事后追责
        ArgumentCaptor<AuditPort.AuditCommand> audit = ArgumentCaptor.forClass(AuditPort.AuditCommand.class);
        verify(auditPort, atLeastOnce()).recordEvent(audit.capture());
        assertTrue(audit.getAllValues().stream().anyMatch(cmd ->
                        "DENY".equals(cmd.decision())
                                && "GRANT_REVOKED_BEFORE_APPROVAL".equals(cmd.reasonCode())),
                "审批恢复时授权已被撤销必须记 DENY/GRANT_REVOKED_BEFORE_APPROVAL 审计");
        // 5) 任务保持可恢复的安全状态，而非终态
        TaskRun savedRun = capturedTaskRun();
        assertEquals("RUNNING", savedRun.getStatus());
        assertEquals("WAITING_CLARIFICATION", savedRun.getSubStatus());
        assertEquals("WAITING_CLARIFICATION", capturedAgentRun().getStatus());
    }

    @Test
    @DisplayName("正常授权：审批已批准且 grant 仍有效 → 消费审批并真实执行一次")
    void activeGrantAfterApprovalParkProceeds() {
        TaskRun run = queuedRun();
        AgentRun agentRun = runningAgentRun(10, 20, 300);
        AgentStep step = waitingApprovalStep();
        stubRun(run, agentRun, List.of(step));
        when(toolCatalogService.findActive(eq("kb.create_note"), any())).thenReturn(
                new ToolDefinitionView("kb.create_note", "1.0.0", "kb", "HIGH",
                        "KEYED_IDEMPOTENT", Map.of(), Map.of()));
        when(approvalMapper.selectById("apr_resume_test")).thenReturn(approvedApproval());
        when(toolExecutor.execute(anyString(), anyString(), anyList(), eq("kb.create_note"), any()))
                .thenReturn(ToolResult.written(Map.of("docId", "doc_resume_ok"),
                        Map.of("kind", "kb_document", "docId", "doc_resume_ok")));

        service.execute(run.getTaskRunId());

        // 授权有效时审批被消费且仅执行一次写入
        verify(authzPort, times(1)).verifyAndConsumeApproval(eq("usr_alice"), eq("apr_resume_test"),
                eq("kb.create_note"), anyString(), any(), anyString());
        verify(toolExecutor, times(1)).execute(anyString(), anyString(), anyList(), eq("kb.create_note"), any());
        assertEquals("SUCCEEDED", step.getStatus());
        assertEquals("SUCCEEDED", capturedTaskRun().getStatus());
    }

    // ------------------------------------------------------------------
    // 测试替身装配
    // ------------------------------------------------------------------

    /** 已进入审批挂起、审批单已批准的步骤（用于撤权/正常授权两条恢复路径）。 */
    private static AgentStep waitingApprovalStep() {
        AgentStep step = pendingStep("kb.create_note");
        step.setStatus("WAITING_APPROVAL");
        step.setApprovalId("apr_resume_test");
        return step;
    }

    private static AuthApproval approvedApproval() {
        AuthApproval approval = new AuthApproval();
        approval.setApprovalId("apr_resume_test");
        approval.setOwnerId("usr_alice");
        approval.setTaskRunId("tsk_budget_test");
        approval.setStepId("stp_budget_test");
        approval.setActionType("kb.create_note");
        approval.setTargetId("kbb_alice_default");
        approval.setStatus("APPROVED");
        approval.setCanonicalParamsHash(null); // 不校验指纹，聚焦授权闸门
        approval.setExpiresAt(java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).plusMinutes(5));
        return approval;
    }

    private void stubRun(TaskRun run, AgentRun agentRun, List<AgentStep> steps) {
        when(taskRunMapper.selectById(run.getTaskRunId())).thenReturn(run);
        when(agentRunMapper.selectOne(any(Wrapper.class))).thenReturn(agentRun);
        lenient().when(agentRunMapper.selectById(anyString())).thenReturn(agentRun);
        lenient().when(agentStepMapper.selectByPlan(anyString(), anyInt())).thenReturn(steps);
        lenient().when(agentStepMapper.selectList(any(Wrapper.class))).thenReturn(steps);
        // 默认按 ACTIVE 工具返回一个 MEDIUM 写工具定义
        lenient().when(toolCatalogService.findActive(anyString(), any())).thenReturn(
                new ToolDefinitionView("kb.create_note", "1.0.0", "kb", "MEDIUM",
                        "KEYED_IDEMPOTENT", Map.of(), Map.of()));
        lenient().when(toolCatalogService.isEnabledForUser(anyString(), anyString(), any()))
                .thenReturn(true);
    }

    private TaskRun capturedTaskRun() {
        ArgumentCaptor<TaskRun> captor = ArgumentCaptor.forClass(TaskRun.class);
        verify(taskRunMapper, atLeastOnce()).updateById(captor.capture());
        return captor.getAllValues().get(captor.getAllValues().size() - 1);
    }

    private AgentRun capturedAgentRun() {
        ArgumentCaptor<AgentRun> captor = ArgumentCaptor.forClass(AgentRun.class);
        verify(agentRunMapper, atLeastOnce()).updateById(captor.capture());
        return captor.getAllValues().get(captor.getAllValues().size() - 1);
    }

    private static TaskRun queuedRun() {
        TaskRun run = new TaskRun();
        run.setTaskRunId("tsk_budget_test");
        run.setOwnerId("usr_alice");
        run.setStatus("QUEUED");
        run.setSubStatus(null);
        run.setLeaseVersion(0L);
        run.setGrantIds(List.of("grt_kb_write"));
        run.setArtifacts(new ArrayList<>());
        return run;
    }

    private static AgentRun runningAgentRun(int maxSteps, int maxModelCalls, int timeoutSec) {
        AgentRun agentRun = new AgentRun();
        agentRun.setAgentRunId("agr_budget_test");
        agentRun.setOwnerId("usr_alice");
        agentRun.setTaskRunId("tsk_budget_test");
        agentRun.setGoalText("把会议纪要整理成笔记");
        agentRun.setStatus("RUNNING");
        agentRun.setCurrentPlanVersion(1);
        agentRun.setBudgetMaxSteps(maxSteps);
        agentRun.setBudgetMaxModelCalls(maxModelCalls);
        agentRun.setBudgetTimeoutSec(timeoutSec);
        agentRun.setUsedSteps(0);
        agentRun.setUsedModelCalls(0);
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("kbIds", List.of("kbb_alice_default"));
        scope.put("fileIds", List.of());
        agentRun.setAllowedScope(scope);
        return agentRun;
    }

    private static AgentStep pendingStep(String toolKey) {
        AgentStep step = new AgentStep();
        step.setStepId("stp_budget_test");
        step.setOwnerId("usr_alice");
        step.setAgentRunId("agr_budget_test");
        step.setPlanVersion(1);
        step.setStepNo(1);
        step.setStatus("PENDING");
        step.setToolKey(toolKey);
        step.setToolVersion("1.0.0");
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("kbId", "kbb_alice_default");
        args.put("title", "预算测试笔记");
        args.put("contentMarkdown", "# 预算测试\n\n正文");
        step.setArgs(args);
        return step;
    }

    @SuppressWarnings("unused")
    private static AgentBudgetPolicy defaultPolicy() {
        return new AgentBudgetPolicy(10, 20, 300, null, "USD", 50, 3,
                java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO);
    }

    @SuppressWarnings("unused")
    private static void unusedLong() {
        anyLong();
    }
}