package com.xiaozhaios.agent;

import com.xiaozhaios.agent.tool.BuiltinToolExecutor;
import com.xiaozhaios.agent.tool.ExternalToolPort;
import com.xiaozhaios.extension.service.ToolCatalogService;
import com.xiaozhaios.kernel.port.in.FilePort;
import com.xiaozhaios.kernel.port.in.KbPort;
import com.xiaozhaios.task.mapper.TaskManualTodoMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 外部（MCP）工具在 Agent 执行链里的授权透传。
 *
 * <p>为什么必须测：{@link ExternalToolPort} 的实现（MCP 适配器）以 {@code grantIds}
 * 过权限网关，空列表必然被拒。若执行器把任务持有的授权丢掉、固定传空列表，
 * Agent 即使拿到授权与审批也永远调不动外部工具——「MCP 接入 Agent」就是断的。</p>
 */
class BuiltinToolExecutorExternalToolTest {

    @SuppressWarnings("unchecked")
    @Test
    void forwardsTaskGrantIdsToExternalToolPort() {
        ObjectProvider<KbPort> kb = mock(ObjectProvider.class);
        ObjectProvider<FilePort> files = mock(ObjectProvider.class);
        ObjectProvider<ExternalToolPort> external = mock(ObjectProvider.class);
        ToolCatalogService catalog = mock(ToolCatalogService.class);
        TaskManualTodoMapper todos = mock(TaskManualTodoMapper.class);
        ExternalToolPort port = mock(ExternalToolPort.class);
        when(external.getIfAvailable()).thenReturn(port);
        when(port.supports("mcp.fake.search_docs")).thenReturn(true);
        BuiltinToolExecutor executor = new BuiltinToolExecutor(kb, files, catalog, todos, external);
        List<String> grants = List.of("grt_mcp_read");
        Map<String, Object> args = Map.of("query", "docs");

        executor.execute("usr_alice", "run_1", grants, "mcp.fake.search_docs", args);

        verify(port).execute("usr_alice", "run_1", grants, "mcp.fake.search_docs", args);
    }

    @SuppressWarnings("unchecked")
    @Test
    void legacyEntryKeepsFailClosedWithEmptyGrants() {
        ObjectProvider<KbPort> kb = mock(ObjectProvider.class);
        ObjectProvider<FilePort> files = mock(ObjectProvider.class);
        ObjectProvider<ExternalToolPort> external = mock(ObjectProvider.class);
        ToolCatalogService catalog = mock(ToolCatalogService.class);
        TaskManualTodoMapper todos = mock(TaskManualTodoMapper.class);
        ExternalToolPort port = mock(ExternalToolPort.class);
        when(external.getIfAvailable()).thenReturn(port);
        when(port.supports("mcp.fake.search_docs")).thenReturn(true);
        BuiltinToolExecutor executor = new BuiltinToolExecutor(kb, files, catalog, todos, external);
        Map<String, Object> args = Map.of("query", "docs");

        executor.execute("usr_alice", "run_1", "mcp.fake.search_docs", args);

        verify(port).execute("usr_alice", "run_1", List.of(), "mcp.fake.search_docs", args);
    }
}
