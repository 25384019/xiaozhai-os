package com.xiaozhaios.agent;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.budget.AgentUsageRecorder;
import com.xiaozhaios.agent.entity.AgentRun;
import com.xiaozhaios.agent.entity.AgentStep;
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
import com.xiaozhaios.core.entity.WsAppRegistry;
import com.xiaozhaios.core.mapper.WsAppRegistryMapper;
import com.xiaozhaios.extension.dto.ToolDefinitionView;
import com.xiaozhaios.extension.service.ToolCatalogService;
import com.xiaozhaios.kernel.port.in.AuditPort;
import com.xiaozhaios.kernel.port.in.AuthzPort;
import com.xiaozhaios.task.entity.TaskRun;
import com.xiaozhaios.task.mapper.TaskRunMapper;
import com.xiaozhaios.task.service.TaskEventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AC-EXT-001 integration-at-service-boundary regression: exercise the real app gate
 * against the registry result and verify its decision reaches AgentRuntimeService.
 */
class AgentDisabledAppTest {

    private TaskRunMapper taskRunMapper;
    private TaskEventService eventService;
    private AgentRunMapper agentRunMapper;
    private AgentStepMapper agentStepMapper;
    private ToolInvocationAttemptMapper attemptMapper;
    private AuthApprovalMapper approvalMapper;
    private BuiltinToolExecutor toolExecutor;
    private ToolCatalogService toolCatalog;
    private AuthzPort authz;
    private AuditPort audit;
    private WsAppRegistryMapper registryMapper;
    private AgentRuntimeService runtime;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        taskRunMapper = mock(TaskRunMapper.class);
        eventService = mock(TaskEventService.class);
        agentRunMapper = mock(AgentRunMapper.class);
        AgentPlanMapper planMapper = mock(AgentPlanMapper.class);
        agentStepMapper = mock(AgentStepMapper.class);
        attemptMapper = mock(ToolInvocationAttemptMapper.class);
        approvalMapper = mock(AuthApprovalMapper.class);
        AgentPlanner planner = mock(AgentPlanner.class);
        toolExecutor = mock(BuiltinToolExecutor.class);
        toolCatalog = mock(ToolCatalogService.class);
        authz = mock(AuthzPort.class);
        audit = mock(AuditPort.class);
        AgentUsageRecorder usageRecorder = mock(AgentUsageRecorder.class);
        registryMapper = mock(WsAppRegistryMapper.class);
        ObjectProvider<AuthzPort> authzProvider = mock(ObjectProvider.class);
        ObjectProvider<AuditPort> auditProvider = mock(ObjectProvider.class);
        when(authzProvider.getIfAvailable()).thenReturn(authz);
        when(auditProvider.getIfAvailable()).thenReturn(audit);
        runtime = new AgentRuntimeService(taskRunMapper, eventService, agentRunMapper,
                planMapper, agentStepMapper, attemptMapper, approvalMapper, planner,
                toolExecutor, toolCatalog, authzProvider, auditProvider, new ObjectMapper(),
                usageRecorder, new AgentAppGate(registryMapper));

        when(taskRunMapper.renewLease(anyString(), anyString(), any(), any())).thenReturn(1);
        when(taskRunMapper.updateById(any(TaskRun.class))).thenReturn(1);
        when(agentRunMapper.updateById(any(AgentRun.class))).thenReturn(1);
        when(agentStepMapper.updateById(any(AgentStep.class))).thenReturn(1);
        when(attemptMapper.countByAgentRunId(anyString())).thenReturn(0L);
        when(attemptMapper.selectMaxAttemptNo(anyString())).thenReturn(0);
        when(eventService.append(anyString(), anyString(), anyString(), any())).thenReturn(1L);
        when(toolCatalog.findActive(eq("kb.create_note"), any())).thenReturn(
                new ToolDefinitionView("kb.create_note", "1.0.0", "kb", "LOW",
                        "KEYED_IDEMPOTENT", Map.of(), Map.of()));
        when(toolCatalog.isEnabledForUser(anyString(), eq("kb.create_note"), anyString())).thenReturn(true);
    }

    @Test
    void disabledOwningAppSkipsWriteWithDenyAudit() {
        configureRunAndRegistry(false);

        runtime.execute("task-disabled-app");

        verify(toolExecutor, never()).execute(anyString(), anyString(), anyList(), eq("kb.create_note"), any());
        ArgumentCaptor<AgentStep> stepCaptor = ArgumentCaptor.forClass(AgentStep.class);
        verify(agentStepMapper, atLeastOnce()).updateById(stepCaptor.capture());
        assertEquals("SKIPPED", stepCaptor.getValue().getStatus());
        assertEquals("APP_DISABLED", stepCaptor.getValue().getArtifactRef().get("errorCode"));

        ArgumentCaptor<AuditPort.AuditCommand> auditCaptor = ArgumentCaptor.forClass(AuditPort.AuditCommand.class);
        verify(audit, atLeastOnce()).recordEvent(auditCaptor.capture());
        assertTrue(auditCaptor.getAllValues().stream().anyMatch(command ->
                "DENY".equals(command.decision()) && "APP_DISABLED".equals(command.reasonCode())));
        verify(eventService, atLeastOnce()).append(eq("owner-app-test"), eq("task-disabled-app"),
                eq("step.skipped"), any());
    }

    @Test
    void enabledOwningAppAllowsWrite() {
        configureRunAndRegistry(true);
        when(toolExecutor.execute(anyString(), anyString(), anyList(), eq("kb.create_note"), any()))
                .thenReturn(ToolResult.written(Map.of("docId", "doc-app-enabled"),
                        Map.of("kind", "kb_document", "docId", "doc-app-enabled")));

        runtime.execute("task-disabled-app");

        verify(toolExecutor, times(1)).execute(anyString(), anyString(), anyList(),
                eq("kb.create_note"), any());
        ArgumentCaptor<TaskRun> runCaptor = ArgumentCaptor.forClass(TaskRun.class);
        verify(taskRunMapper, atLeastOnce()).updateById(runCaptor.capture());
        assertTrue(runCaptor.getAllValues().stream().anyMatch(run -> "SUCCEEDED".equals(run.getStatus())));
    }

    private void configureRunAndRegistry(boolean enabled) {
        TaskRun run = new TaskRun();
        run.setTaskRunId("task-disabled-app");
        run.setOwnerId("owner-app-test");
        run.setStatus("QUEUED");
        run.setLeaseVersion(0L);
        run.setGrantIds(List.of("grant-kb-write"));
        run.setArtifacts(new ArrayList<>());

        AgentRun agentRun = new AgentRun();
        agentRun.setAgentRunId("agent-disabled-app");
        agentRun.setTaskRunId(run.getTaskRunId());
        agentRun.setOwnerId(run.getOwnerId());
        agentRun.setStatus("RUNNING");
        agentRun.setCurrentPlanVersion(1);
        agentRun.setBudgetMaxSteps(10);
        agentRun.setBudgetMaxModelCalls(10);
        agentRun.setBudgetTimeoutSec(300);
        agentRun.setUsedSteps(0);
        agentRun.setUsedModelCalls(0);
        Map<String, Object> allowedScope = new LinkedHashMap<>();
        allowedScope.put("kbIds", List.of("kb-target"));
        allowedScope.put("fileIds", List.of());
        agentRun.setAllowedScope(allowedScope);

        AgentStep step = new AgentStep();
        step.setStepId("step-disabled-app");
        step.setAgentRunId(agentRun.getAgentRunId());
        step.setOwnerId(run.getOwnerId());
        step.setPlanVersion(1);
        step.setStepNo(1);
        step.setStatus("PENDING");
        step.setToolKey("kb.create_note");
        step.setToolVersion("1.0.0");
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("kbId", "kb-target");
        args.put("title", "app gate regression");
        args.put("contentMarkdown", "must only write when owning app is enabled");
        step.setArgs(args);

        when(taskRunMapper.selectById(run.getTaskRunId())).thenReturn(run);
        when(agentRunMapper.selectOne(any(Wrapper.class))).thenReturn(agentRun);
        when(agentRunMapper.selectById(agentRun.getAgentRunId())).thenReturn(agentRun);
        when(agentStepMapper.selectByPlan(anyString(), anyInt())).thenReturn(List.of(step));
        when(agentStepMapper.selectList(any(Wrapper.class))).thenReturn(List.of(step));
        when(registryMapper.selectOne(any(Wrapper.class))).thenReturn(registryRow(enabled));
    }

    private static WsAppRegistry registryRow(boolean enabled) {
        WsAppRegistry row = new WsAppRegistry();
        row.setOwnerId("owner-app-test");
        row.setAppKey("kb");
        row.setUserEnabled(enabled);
        return row;
    }
}
