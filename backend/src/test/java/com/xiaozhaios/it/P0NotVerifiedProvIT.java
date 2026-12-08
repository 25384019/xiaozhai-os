package com.xiaozhaios.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.agent.service.AgentRuntimeService;
import com.xiaozhaios.kernel.util.IdGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** P0 验收补证，仅连接独立 schema xiaozhaios_p0nv_prov，不接触共享 schema。 */
@EnabledIfSystemProperty(named = "xiaozhai.it.p0verify", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:3307/xiaozhaios_p0nv_prov?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&useSSL=false&allowPublicKeyRetrieval=true",
        // 独立临时 mysqld 3307 的 root 账户经现场验证为空口令；只影响本测试上下文。
        "spring.datasource.username=root",
        "spring.datasource.password=",
        "xiaozhai.task.scan-interval-ms=3600000", "xiaozhai.task.scan-initial-delay-ms=3600000",
        "xiaozhai.task.plan-steps-injection-enabled=true", "xiaozhai.storage.root-dir=./target/it-p0nv-storage",
        "xiaozhai.kb.vector.enabled=false", "xiaozhai.security.outbound.allowlist=private:127.0.0.1"
})
@AutoConfigureMockMvc
class P0NotVerifiedProvIT {
    private static final String OWNER="usr_p0nv_it", TOKEN="xz_p0nv_it_token_0000000001", AUTH="Bearer "+TOKEN, SESSION="ses_p0nv_it";
    @Autowired MockMvc mockMvc; @Autowired ObjectMapper mapper; @Autowired JdbcTemplate jdbc; @Autowired AgentRuntimeService runtime;

    @BeforeEach void prepareOwner() {
        for(String table: List.of("task_event_log","tool_invocation_attempt","agent_step","agent_plan","agent_run","task_run","auth_grant","auth_session")) jdbc.update("DELETE FROM "+table+" WHERE owner_id=?",OWNER);
        jdbc.update("DELETE FROM task_manual_todo WHERE owner_id=? AND title IN ('P0NV exactly once','P0NV prov write')",OWNER);
        jdbc.update("DELETE FROM kb_document WHERE owner_id=? AND title='P0NV approval note'",OWNER);
        jdbc.update("DELETE FROM auth_approval WHERE owner_id=?",OWNER);
        jdbc.update("DELETE FROM sys_user WHERE user_id=?",OWNER);
        LocalDateTime now=LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("INSERT INTO sys_user (user_id,username,password_hash,role,status,timezone,quota_bytes) VALUES (?,?,'$2a$10$not-used-in-this-test','USER','ACTIVE','Asia/Shanghai',1073741824)",OWNER,"p0nv_it");
        jdbc.update("INSERT INTO auth_session (session_id,owner_id,device_label,token_hash,status,expires_at,last_seen_at) VALUES (?,?,?,?,'ACTIVE',?,?)",SESSION,OWNER,"p0nv-it",IdGenerator.sha256Hex(TOKEN),now.plusHours(2),now);
    }

    @Test @DisplayName("AC-AGENT-007 simulated restart: in-flight write goes reconcile, no blind retry")
    void dispatchedWriteUnknownReceiptIsNotReplayed() throws Exception {
        List<String> grants=seedWriteGrants(); String taskId=createTask(grants);
        String agentId=jdbc.queryForObject("SELECT agent_run_id FROM agent_run WHERE task_run_id=?",String.class,taskId);
        String stepId=IdGenerator.nextId("stp_"),attemptId=IdGenerator.nextId("att_"); LocalDateTime now=LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("INSERT INTO agent_plan (plan_id,owner_id,agent_run_id,plan_version,steps_json,created_at) VALUES (?,?,?,1,CAST(? AS JSON),?)",IdGenerator.nextId("pln_"),OWNER,agentId,"[{\"stepNo\":1,\"toolKey\":\"task.create_todo\",\"toolVersion\":\"1.0.0\",\"args\":{\"title\":\"P0NV exactly once\"}}]",now);
        jdbc.update("INSERT INTO agent_step (step_id,owner_id,agent_run_id,plan_version,step_no,status,tool_key,tool_version,args_json,dispatched_at,created_at,updated_at) VALUES (?,?,?,1,1,'DISPATCHED','task.create_todo','1.0.0',CAST(? AS JSON),?,?,?)",stepId,OWNER,agentId,"{\"title\":\"P0NV exactly once\"}",now,now,now);
        jdbc.update("INSERT INTO tool_invocation_attempt (attempt_id,owner_id,step_id,attempt_no,tool_key,tool_version,receipt_status,started_at,created_at,updated_at) VALUES (?,?,?,1,'task.create_todo','1.0.0',NULL,?,?,?)",attemptId,OWNER,stepId,now,now,now);
        jdbc.update("UPDATE agent_run SET status='RUNNING',current_plan_version=1,used_steps=1 WHERE agent_run_id=?",agentId);
        jdbc.update("UPDATE task_run SET status='RUNNING',lease_expires_at=?,updated_at=? WHERE task_run_id=?",now,now,taskId);
        // 模拟重启：数据库状态 + 新上下文调用恢复路径；不是实际杀进程/重启。
        runtime.execute(taskId);
        String step=jdbc.queryForObject("SELECT status FROM agent_step WHERE step_id=?",String.class,stepId);
        String receipt=jdbc.queryForObject("SELECT receipt_status FROM tool_invocation_attempt WHERE attempt_id=?",String.class,attemptId);
        String run=jdbc.queryForObject("SELECT status FROM task_run WHERE task_run_id=?",String.class,taskId);
        int business=jdbc.queryForObject("SELECT COUNT(*) FROM task_manual_todo WHERE owner_id=? AND title='P0NV exactly once'",Integer.class,OWNER);
        int attempts=jdbc.queryForObject("SELECT COUNT(*) FROM tool_invocation_attempt WHERE step_id=?",Integer.class,stepId);
        boolean replayed=attempts>1||business>1;
        System.out.println("OBSERVE AGENT-007 simulated-restart => step="+step+" receipt="+receipt+" task="+run+" businessRows="+business+" attempts="+attempts+" replayed="+replayed);
        assertEquals("PENDING_RECONCILE",step); assertNull(receipt); assertEquals("PENDING_RECONCILE",run); assertEquals(0,business); assertEquals(1,attempts);
    }

    /**
     * 仅验证切换供应商后的恢复边界：模型超时未构造，超时→切换→续接因果未证明；不代表 AC-PROV-006 通过。
     * 真实断言只覆盖已完成写步骤不会重放、业务记录 exactly-once、provider.switched 留痕。
     */
    @Test @DisplayName("AC-PROV-006 partial evidence: completed write survives pause/switch/resume without replay")
    void completedWriteSurvivesProviderSwitchWithoutReplay() throws Exception {
        List<String> grants=seedWriteGrants(); String kbId=ensureKb();
        String taskId=createAgentTask(grants,kbId);
        String agentId=jdbc.queryForObject("SELECT agent_run_id FROM agent_run WHERE task_run_id=?",String.class,taskId);
        runtime.execute(taskId);
        String firstStepId=jdbc.queryForObject("SELECT step_id FROM agent_step WHERE agent_run_id=? AND step_no=1",String.class,agentId);
        String firstStatus=jdbc.queryForObject("SELECT status FROM agent_step WHERE step_id=?",String.class,firstStepId);
        int attemptsBefore=countAttempts(firstStepId);
        int todosBefore=countTodos("P0NV prov write");
        assertEquals("SUCCEEDED",firstStatus,"第1个业务写步骤应成功");
        assertEquals(1,attemptsBefore,"第1步应只调用一次");
        assertEquals(1,todosBefore,"应存在且仅存在一条写入记录");
        String pendingStatus=jdbc.queryForObject("SELECT status FROM agent_step WHERE agent_run_id=? AND step_no=2",String.class,agentId);
        assertEquals("WAITING_APPROVAL",pendingStatus,"第2步应停在审批等待状态");

        mockMvc.perform(post("/api/v1/tasks/runs/{id}/pause",taskId).header("Authorization",AUTH)).andExpect(status().isOk());
        String providerId=createProvider();
        mockMvc.perform(post("/api/v1/tasks/runs/{id}/provider",taskId).header("Authorization",AUTH)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("providerId",providerId,"model","fake-model"))))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/tasks/runs/{id}/resume",taskId).header("Authorization",AUTH)).andExpect(status().isOk());
        // resume 只入队；显式驱动运行时完成剩余步骤。
        runtime.execute(taskId);

        int attemptsAfter=countAttempts(firstStepId),todosAfter=countTodos("P0NV prov write");
        String finalFirstStatus=jdbc.queryForObject("SELECT status FROM agent_step WHERE step_id=?",String.class,firstStepId);
        int switched=jdbc.queryForObject("SELECT COUNT(*) FROM task_event_log WHERE owner_id=? AND task_run_id=? AND event_type='provider.switched'",Integer.class,OWNER,taskId);
        String finalRun=jdbc.queryForObject("SELECT status FROM task_run WHERE task_run_id=?",String.class,taskId);
        System.out.println("OBSERVE PROV-006 partial-switch-resume => firstStepStatus="+finalFirstStatus+" firstStepAttempts="+attemptsAfter+" businessRows="+todosAfter+" providerSwitchedEvents="+switched+" finalRun="+finalRun+" timeoutConstructed=false causalProof=false");
        assertEquals("SUCCEEDED",finalFirstStatus);
        assertEquals(1,attemptsAfter,"切换/恢复后已完成步骤 attempt 数必须仍为1");
        assertEquals(1,todosAfter,"业务写入必须恰好一条");
        assertTrue(switched>0,"必须有 provider.switched 事件");
        assertEquals("RUNNING",finalRun,"未批准的第二步应继续保持非终态等待；本窄证据不模拟审批通过");
    }

    private List<String> seedWriteGrants(){ LocalDateTime now=LocalDateTime.now(ZoneOffset.UTC); var ids=new ArrayList<String>();
        for(String domain:List.of("TASK","KB","FILE")) for(String action:List.of("READ","WRITE")){String id=IdGenerator.nextId("grt_");jdbc.update("INSERT INTO auth_grant (grant_id,owner_id,grantee_type,resource_domain,resource_scope_ref,action_scope,grant_version,status,created_at,updated_at) VALUES (?,?,'AGENT',?,'*',?,1,'ACTIVE',?,?)",id,OWNER,domain,action,now,now);ids.add(id);}return ids; }
    private String createTask(List<String> grants)throws Exception{MvcResult r=mockMvc.perform(post("/api/v1/tasks/runs").header("Authorization",AUTH).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("goal","Create one todo","sourceType","MANUAL","grantIds",grants,"maxSteps",10,"maxModelCalls",20,"timeoutSec",300,"planSteps",List.of(Map.of("toolKey","task.create_todo","args",Map.of("title","P0NV exactly once"))))))).andExpect(status().isCreated()).andReturn();JsonNode j=mapper.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));return j.path("taskRunId").asText();}
    private String createAgentTask(List<String> grants,String kbId)throws Exception{List<Map<String,Object>> steps=List.of(Map.of("toolKey","task.create_todo","args",Map.of("title","P0NV prov write")),Map.of("toolKey","kb.create_note","args",Map.of("kbId",kbId,"title","P0NV approval note","contentMarkdown","# approval note")));MvcResult r=mockMvc.perform(post("/api/v1/tasks/runs").header("Authorization",AUTH).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("goal","Write todo, then gated note","sourceType","MANUAL","grantIds",grants,"kbIds",List.of(kbId),"maxSteps",10,"maxModelCalls",20,"timeoutSec",300,"planSteps",steps)))).andExpect(status().isCreated()).andReturn();return mapper.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("taskRunId").asText();}
    private String createProvider()throws Exception{MvcResult r=mockMvc.perform(post("/api/v1/providers").header("Authorization",AUTH).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("name","P0NV fake provider","baseUrl","http://127.0.0.1:1/v1","apiKey","sk-fake-p0nv","defaultModel","fake-model","isMock",false)))).andExpect(status().isCreated()).andReturn();return mapper.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("providerId").asText();}
    private String ensureKb(){String id="kbb_p0nv_it";LocalDateTime n=LocalDateTime.now(ZoneOffset.UTC);jdbc.update("INSERT INTO kb_base (kb_id,owner_id,name,description,status,created_at,updated_at) VALUES (?,?,'P0NV KB','p0nv','ACTIVE',?,?) ON DUPLICATE KEY UPDATE updated_at=VALUES(updated_at)",id,OWNER,n,n);return id;}
    private int countAttempts(String stepId){return jdbc.queryForObject("SELECT COUNT(*) FROM tool_invocation_attempt WHERE step_id=?",Integer.class,stepId);}
    private int countTodos(String title){return jdbc.queryForObject("SELECT COUNT(*) FROM task_manual_todo WHERE owner_id=? AND title=?",Integer.class,OWNER,title);}
    private JsonNode getTask(String taskId)throws Exception{MvcResult r=mockMvc.perform(get("/api/v1/tasks/runs/{id}",taskId).header("Authorization",AUTH)).andExpect(status().isOk()).andReturn();return mapper.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));}
}
