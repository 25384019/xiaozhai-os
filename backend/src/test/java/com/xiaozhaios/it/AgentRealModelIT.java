package com.xiaozhaios.it;

import com.xiaozhaios.agent.dto.PlanResult;
import com.xiaozhaios.agent.service.AgentPlanner;
import com.xiaozhaios.agent.service.AgentRuntimeService;
import com.xiaozhaios.task.dto.CreateAgentTaskRequest;
import com.xiaozhaios.task.dto.SwitchProviderRequest;
import com.xiaozhaios.task.dto.TaskRunView;
import com.xiaozhaios.task.service.TaskRunService;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.provider.dto.ProviderConfigView;
import com.xiaozhaios.provider.dto.ProviderCreateRequest;
import com.xiaozhaios.provider.service.ProviderService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「真实模型调用」链路验证：Agent 规划器必须使用任务所选供应商的真实端点，
 * 且真实供应商失败时明确报错，不得静默回退 Mock。
 *
 * <p>默认整类跳过（{@code xiaozhai.it.p0verify=true} 才运行），依赖独立 schema
 * {@code xiaozhaios_p0v2} 与本地 OpenAI 兼容假服务，不访问外网、不写共享库。</p>
 */
@EnabledIfSystemProperty(named = "xiaozhai.it.p0verify", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        // 复用本地独立验证库（与共享库 xiaozhaios 完全隔离）；本类只操作自己的 OWNER 数据。
        "spring.datasource.url=jdbc:mysql://127.0.0.1:3307/xiaozhaios_p0nv_prov"
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC"
                + "&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
                + "&useSSL=false&allowPublicKeyRetrieval=true",
        // 独立验证实例的本地凭据（仅测试环境，不涉及生产配置）
        "spring.datasource.username=root",
        "spring.datasource.password=",
        "xiaozhai.task.scan-interval-ms=3600000",
        "xiaozhai.task.scan-initial-delay-ms=3600000",
        "xiaozhai.security.outbound.allowlist=private:127.0.0.1",
        "xiaozhai.security.outbound.connect-timeout-ms=1000",
        "xiaozhai.security.outbound.read-timeout-ms=8000",
        "xiaozhai.storage.root-dir=./target/it-real-model-storage",
        "xiaozhai.kb.vector.enabled=false"
})
class AgentRealModelIT {

    private static final String OWNER = "usr_real_model_it";

    private static FakeOpenAiServer fakeServer;

    @Autowired
    private AgentPlanner planner;
    @Autowired
    private ProviderService providerService;
    @Autowired
    private TaskRunService taskRunService;
    @Autowired
    private AgentRuntimeService agentRuntimeService;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeAll
    static void startServer() {
        fakeServer = new FakeOpenAiServer();
    }

    @AfterAll
    static void stopServer() {
        if (fakeServer != null) {
            fakeServer.close();
        }
    }

    @BeforeEach
    void resetOwnerData() {
        for (String table : new String[]{
                "ai_provider_config", "sys_secret_vault", "sys_audit_event",
                "agent_step", "agent_plan", "agent_run", "task_run"}) {
            try {
                jdbc.update("DELETE FROM " + table + " WHERE owner_id = ?", OWNER);
            } catch (RuntimeException ignored) {
                // 表可能没有 owner_id，忽略
            }
        }
        jdbc.update("DELETE FROM sys_user WHERE user_id = ?", OWNER);
        jdbc.update("INSERT INTO sys_user (user_id, username, password_hash, role, status, timezone, quota_bytes)"
                        + " VALUES (?, ?, ?, 'USER', 'ACTIVE', 'Asia/Shanghai', 1073741824)",
                OWNER, "real_model_it", "$2a$10$not-used-in-this-test");
        fakeServer.clearCaptured();
    }

    @Test
    @DisplayName("真实供应商端点：规划请求发往所选供应商，并解析流式工具调用")
    void plannerUsesRealProviderAndParsesToolCall() {
        fakeServer.setChatMode(FakeOpenAiServer.ChatMode.TOOL_CALL);
        String providerId = createRealProvider();

        PlanResult result = planner.plan("整理成一条笔记", OWNER,
                Map.of("providerId", providerId, "model", "local-model",
                        "kbIds", List.of("kbb_real_model_it")), 5);

        System.out.println("OBSERVE REAL-MODEL steps=" + result.steps().stream()
                .map(s -> s.toolKey()).toList());
        assertEquals(1, result.steps().size(), "应只解析出一个工具调用步骤");
        assertEquals("kb.create_note", result.steps().get(0).toolKey(),
                "真实模型的工具调用必须被解析成写步骤，而不是退化为只读检索");
        assertEquals("真实模型笔记", result.steps().get(0).args().get("title"),
                "分两帧返回的参数片段必须被完整拼接");

        String sent = fakeServer.lastChatRequestBodiesJoined();
        assertTrue(sent.contains("\"model\":\"local-model\""), "请求必须使用任务指定的模型");
        assertTrue(sent.contains("\"tools\""), "真实模型请求必须携带工具定义");
        assertTrue(sent.contains("kb.create_note"), "工具定义必须包含可用工具");
        assertEquals(1, fakeServer.chatRequestBodies().size(), "只应发出一次规划请求");
    }

    @Test
    @DisplayName("真实供应商失败：明确抛错，不静默回退 Mock")
    void plannerDoesNotFallbackToMockWhenRealProviderFails() {
        fakeServer.setChatMode(FakeOpenAiServer.ChatMode.FAIL_500);
        String providerId = createRealProvider();

        BizException ex = assertThrows(BizException.class, () -> planner.plan("整理成一条笔记", OWNER,
                Map.of("providerId", providerId, "model", "local-model"), 5));

        System.out.println("OBSERVE REAL-MODEL failure => errorCode=" + ex.getErrorCode()
                + " message=" + ex.getMessage());
        assertNotNull(ex.getErrorCode(), "失败必须带明确错误码，而不是退回 Mock 继续执行");
        assertFalse(ex.getErrorCode().name().isBlank());
        assertEquals(1, fakeServer.chatRequestBodies().size(), "不应向其他端点重试或回退");
    }

    @Test
    @DisplayName("模型调用失败后任务可切换供应商继续执行（不丢任务）")
    void failedTaskCanSwitchProviderAndResume() {
        fakeServer.setChatMode(FakeOpenAiServer.ChatMode.FAIL_500);
        String failingProvider = createRealProvider();
        TaskRunView created = taskRunService.createAgentTask(OWNER, new CreateAgentTaskRequest(
                "整理成一条笔记", null, List.of(), List.of(), List.of(),
                failingProvider, "local-model", null, null, null, null, null, null, null, null));
        String taskRunId = created.taskRunId();

        try {
            agentRuntimeService.execute(taskRunId);
        } catch (RuntimeException expected) {
            // 失败必须显式暴露；下面断言任务被保留
        }
        String failedStatus = jdbc.queryForObject(
                "SELECT status FROM task_run WHERE task_run_id = ?", String.class, taskRunId);
        System.out.println("OBSERVE REAL-MODEL task after failure => " + failedStatus);
        assertEquals("FAILED", failedStatus, "模型失败后任务应落到可诊断的失败态并被保留");

        fakeServer.setChatMode(FakeOpenAiServer.ChatMode.TOOL_CALL);
        String workingProvider = createRealProvider();
        TaskRunView switched = taskRunService.switchProvider(OWNER, taskRunId,
                new SwitchProviderRequest(workingProvider, "local-model", null));

        assertEquals("QUEUED", switched.status(), "切换模型后任务应重新排队，而不是被终态锁死");
    }

    private String createRealProvider() {
        ProviderConfigView view = providerService.create(OWNER, new ProviderCreateRequest(
                "Local OpenAI Compatible", fakeServer.baseUrl(), "sk-local-test", "local-model", false));
        return view.providerId();
    }
}
