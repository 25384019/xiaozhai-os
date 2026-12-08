package com.xiaozhaios.agent.tool;

import com.xiaozhaios.extension.dto.ToolDefinitionView;
import com.xiaozhaios.extension.service.ToolCatalogService;
import com.xiaozhaios.kernel.audit.AuditSanitizer;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.port.in.FilePort;
import com.xiaozhaios.kernel.port.in.KbPort;
import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.task.entity.TaskManualTodo;
import com.xiaozhaios.task.mapper.TaskManualTodoMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内置工具执行器：Agent 步骤真正的副作用落地点。
 *
 * <p>跨模块纪律：只依赖 kernel.port.in.{KbPort, FilePort}，绝不 import kb/file 模块内部类。
 * 端口实现由 Worker-Core 提供，因此这里用 ObjectProvider 延迟解析：
 * 端口尚未注册时给出明确错误，而不是让整个应用启动失败。</p>
 *
 * <p>写操作后一定会「重读产物核验」，核验不通过抛 {@link ToolVerificationException}。</p>
 */
@Service
public class BuiltinToolExecutor {

    private static final int MAX_RECEIPT_TEXT = 160;

    private final ObjectProvider<KbPort> kbPortProvider;
    private final ObjectProvider<FilePort> filePortProvider;
    private final ToolCatalogService toolCatalogService;
    private final TaskManualTodoMapper todoMapper;
    /** 外部（MCP）工具执行端口；未装配时为 null → 外部工具键一律按未注册处理。 */
    private final ObjectProvider<ExternalToolPort> externalToolProvider;

    public BuiltinToolExecutor(ObjectProvider<KbPort> kbPortProvider,
                               ObjectProvider<FilePort> filePortProvider,
                               ToolCatalogService toolCatalogService,
                               TaskManualTodoMapper todoMapper) {
        this(kbPortProvider, filePortProvider, toolCatalogService, todoMapper, null);
    }

    /**
     * Spring 装配入口：两个构造器时必须显式指定，否则上下文启动失败
     * （实测 {@code NoSuchMethodException: <init>()}）。保留四参构造器给既有单测直接 new。
     */
    @org.springframework.beans.factory.annotation.Autowired
    public BuiltinToolExecutor(ObjectProvider<KbPort> kbPortProvider,
                               ObjectProvider<FilePort> filePortProvider,
                               ToolCatalogService toolCatalogService,
                               TaskManualTodoMapper todoMapper,
                               ObjectProvider<ExternalToolPort> externalToolProvider) {
        this.kbPortProvider = kbPortProvider;
        this.filePortProvider = filePortProvider;
        this.toolCatalogService = toolCatalogService;
        this.todoMapper = todoMapper;
        this.externalToolProvider = externalToolProvider;
    }

    /**
     * 兼容入口：内部调用方（含旧单测）拿不到任务授权时按空授权处理，
     * 外部工具因此必然被权限网关拒绝（fail-closed），与历史行为一致。
     */
    public ToolResult execute(String ownerId, String taskRunId, String toolKey, Map<String, Object> args) {
        return execute(ownerId, taskRunId, List.of(), toolKey, args);
    }

    /**
     * 带任务授权的执行入口：Agent 运行时必须用这个重载，把 {@code task_run.grant_ids}
     * 原样传给外部工具实现，否则「MCP 工具接入 Agent」在授权网关处永远是被拒的死路。
     *
     * @param grantIds 任务持有的授权 ID（内置工具不使用；外部工具必须据此过网关）
     */
    public ToolResult execute(String ownerId, String taskRunId, List<String> grantIds,
                              String toolKey, Map<String, Object> args) {
        Map<String, Object> safeArgs = args == null ? Map.of() : args;
        return switch (toolKey) {
            case "kb.create_note" -> createNote(ownerId, taskRunId, safeArgs);
            case "kb.search" -> searchChunks(ownerId, safeArgs);
            case "kb.read_doc" -> readDocument(ownerId, safeArgs);
            case "file.read_meta" -> readFileMeta(ownerId, safeArgs);
            case "task.create_todo" -> createTodo(ownerId, safeArgs);
            default -> executeExternal(ownerId, taskRunId, grantIds, toolKey, safeArgs);
        };
    }

    /**
     * 外部工具路由（MCP）。
     *
     * <p>两点刻意的设计：</p>
     * <ol>
     *   <li><b>没有免检通道</b>：这里不传"跳过权限"之类的开关，实现方必须自己过
     *       {@code AuthzPort} 与审计。本端口只做路由。</li>
     *   <li><b>取不到实现即未注册</b>：MCP 模块未装配时，外部工具键返回
     *       {@code VALIDATION_ERROR「工具未实现」}，而不是静默成功或抛 NPE。</li>
     * </ol>
     *
     * <p>关于 {@code grantIds}：由调用方显式传入任务授权（{@code task_run.grant_ids}）。
     * 传空列表时外部实现必然被授权网关拒绝，这正是 fail-closed 行为：
     * 没有授权就绝不产生外部副作用。本方法只做路由，不做任何免检判断。</p>
     */
    private ToolResult executeExternal(String ownerId, String taskRunId, List<String> grantIds,
                                       String toolKey, Map<String, Object> args) {
        if (!com.xiaozhaios.extension.spi.ToolVisibilityPort.isExternalToolKey(toolKey)) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "工具未实现：" + toolKey);
        }
        ExternalToolPort port = externalToolProvider == null ? null : externalToolProvider.getIfAvailable();
        if (port == null || !port.supports(toolKey)) {
            throw new BizException(ErrorCode.VALIDATION_ERROR,
                    "外部工具执行器未装配，无法执行：" + toolKey);
        }
        return port.execute(ownerId, taskRunId, grantIds == null ? List.of() : grantIds, toolKey, args);
    }

    /** 判断工具是否写操作（数据驱动：idempotent_mode != IDEMPOTENT）。 */
    public boolean isWriteOperation(String toolKey, String toolVersion) {
        ToolDefinitionView def = toolCatalogService.findActive(toolKey, toolVersion);
        return def != null && def.writeOperation();
    }

    // ------------------------------------------------------------------
    // 内置工具实现
    // ------------------------------------------------------------------

    private ToolResult createNote(String ownerId, String taskRunId, Map<String, Object> args) {
        String kbId = str(args, "kbId");
        String title = str(args, "title");
        String content = str(args, "contentMarkdown");
        String folderId = str(args, "folderId");
        // kbId 允许为空：规划器会主动移除模型硬编码的 kbId，交由 KbPort.createNote(null)
        // 落到「当前用户自己的默认知识库」，避免 demo_bob / 新用户写到别人的库而被 404。
        if (title == null || content == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "kb.create_note 需要 title/contentMarkdown");
        }

        KbDocumentSnapshotRef snapshot = new KbDocumentSnapshotRef(kbPort().createNote(
                ownerId, kbId, folderId, title, content, "AGENT", taskRunId));
        if (snapshot.docId() == null || snapshot.docId().isBlank()) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "知识库写入未返回 docId");
        }

        // 结案前的强制核验：重读产物，确认标题/正文/状态一致才允许置 SUCCEEDED
        KbPort.KbDocumentSnapshot readback = kbPort().readDocument(ownerId, snapshot.docId()).orElse(null);
        if (readback == null) {
            throw new ToolVerificationException("重读核验失败：产物 " + snapshot.docId() + " 不可读");
        }
        if (readback.title() == null || !readback.title().equals(title)) {
            throw new ToolVerificationException("重读核验失败：标题不一致（期望 " + title + "，实际 " + readback.title() + "）");
        }
        if (readback.contentMarkdown() != null && !readback.contentMarkdown().equals(content)) {
            throw new ToolVerificationException("重读核验失败：正文内容与写入内容不一致");
        }
        if (readback.status() != null && !"ACTIVE".equals(readback.status())) {
            throw new ToolVerificationException("重读核验失败：产物状态为 " + readback.status());
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("docId", readback.docId());
        body.put("kbId", readback.kbId());
        body.put("title", readback.title());
        body.put("currentRevisionId", readback.currentRevisionId());
        body.put("version", readback.version());
        body.put("verified", Boolean.TRUE);

        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("kind", "kb_document");
        artifact.put("docId", readback.docId());
        artifact.put("kbId", readback.kbId());
        artifact.put("title", readback.title());
        artifact.put("revisionId", readback.currentRevisionId());
        artifact.put("version", readback.version());
        artifact.put("verified", Boolean.TRUE);
        return ToolResult.written(body, artifact);
    }

    private ToolResult searchChunks(String ownerId, Map<String, Object> args) {
        String query = str(args, "query");
        if (query == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "kb.search 需要 query");
        }
        List<String> kbIds = stringList(args.get("kbIds"));
        int limit = intArg(args, "limit", 5);
        KbPort.KbSearchOutcome outcome = kbPort().searchChunks(ownerId, kbIds, query, limit);
        List<Map<String, Object>> items = new ArrayList<>();
        if (outcome != null && outcome.items() != null) {
            for (KbPort.KbCitationSnippet snippet : outcome.items()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("docId", snippet.docId());
                item.put("revisionId", snippet.revisionId());
                item.put("headingPath", snippet.headingPath());
                item.put("charStart", snippet.charStart());
                item.put("charEnd", snippet.charEnd());
                item.put("excerpt", snippet.excerpt());
                items.add(item);
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("indexStatus", outcome == null ? "UNKNOWN" : outcome.indexStatus());
        body.put("items", items);
        body.put("hitCount", items.size());
        return ToolResult.readOnly(body);
    }

    private ToolResult readDocument(String ownerId, Map<String, Object> args) {
        String docId = str(args, "docId");
        if (docId == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "kb.read_doc 需要 docId");
        }
        KbPort.KbDocumentSnapshot snapshot = kbPort().readDocument(ownerId, docId)
                .orElseThrow(BizException::notFoundOrUnauthorized);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("docId", snapshot.docId());
        body.put("kbId", snapshot.kbId());
        body.put("title", snapshot.title());
        body.put("currentRevisionId", snapshot.currentRevisionId());
        body.put("version", snapshot.version());
        body.put("status", snapshot.status());
        return ToolResult.readOnly(body);
    }

    private ToolResult readFileMeta(String ownerId, Map<String, Object> args) {
        String fileId = str(args, "fileId");
        if (fileId == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "file.read_meta 需要 fileId");
        }
        FilePort.FileMetaSnapshot meta = filePort().getActiveFileMeta(ownerId, fileId)
                .orElseThrow(BizException::notFoundOrUnauthorized);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fileId", meta.fileId());
        body.put("displayName", meta.displayName());
        body.put("mimeType", meta.mimeType());
        body.put("detectedMimeType", meta.detectedMimeType());
        body.put("sizeBytes", meta.sizeBytes());
        body.put("sha256", meta.sha256());
        body.put("status", meta.status());
        return ToolResult.readOnly(body);
    }

    private ToolResult createTodo(String ownerId, Map<String, Object> args) {
        String title = str(args, "title");
        if (title == null) {
            throw new BizException(ErrorCode.VALIDATION_ERROR, "task.create_todo 需要 title");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        TaskManualTodo todo = new TaskManualTodo();
        todo.setTodoId(IdGenerator.nextId("tdo_"));
        todo.setOwnerId(ownerId);
        todo.setTitle(title);
        todo.setStatus("OPEN");
        todo.setDueAt(parseDateTime(str(args, "dueAt")));
        todo.setCreatedAt(now);
        todo.setUpdatedAt(now);
        todoMapper.insert(todo);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("todoId", todo.getTodoId());
        body.put("title", todo.getTitle());
        body.put("status", todo.getStatus());

        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("kind", "task_todo");
        artifact.put("todoId", todo.getTodoId());
        artifact.put("title", todo.getTitle());
        return ToolResult.written(body, artifact);
    }

    // ------------------------------------------------------------------
    // 参数与回执脱敏
    // ------------------------------------------------------------------

    /**
     * 回执参数脱敏（第 4 项修复）。
     *
     * <p><b>缺陷</b>：旧实现只把长字符串裸截断到 160 字符，既不识别敏感键名
     * （会把 {@code apiKey/token/password} 原样写进 {@code sanitized_args_json}），
     * 也不处理嵌套结构。它与审计链路的 {@code AuditSanitizer} 是两套口径，导致同一份
     * 参数在「审计事件」里脱敏、在「工具调用回执」里却泄露。</p>
     *
     * <p><b>修法</b>：统一走 {@link AuditSanitizer#sanitize(Map)}，获得敏感键名黑名单 +
     * 值形态识别 + 嵌套 Map/List 递归 + 长度截断；再对回执场景的正文类字段做一次额外
     * 长度收敛（工具回执不需要整篇正文）。</p>
     */
    public static Map<String, Object> sanitizeArgs(Map<String, Object> args) {
        if (args == null) {
            return new LinkedHashMap<>();
        }
        // 先交给统一的脱敏器：敏感键整体掩码、嵌套递归、非敏感长文本 200 字符截断
        Map<String, Object> sanitized = AuditSanitizer.sanitize(args);
        // 回执表不需要整篇正文：把顶层仍超长的字符串再收敛到 MAX_RECEIPT_TEXT
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : sanitized.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof String text && text.length() > MAX_RECEIPT_TEXT
                    && !AuditSanitizer.MASK.equals(text)) {
                result.put(entry.getKey(), text.substring(0, MAX_RECEIPT_TEXT) + "...<truncated>");
            } else {
                result.put(entry.getKey(), value);
            }
        }
        return result;
    }

    private KbPort kbPort() {
        KbPort port = kbPortProvider.getIfAvailable();
        if (port == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "知识库模块尚未就绪（KbPort 未注册）");
        }
        return port;
    }

    private FilePort filePort() {
        FilePort port = filePortProvider.getIfAvailable();
        if (port == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "文件模块尚未就绪（FilePort 未注册）");
        }
        return port;
    }

    private static String str(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value);
        return text.isBlank() ? null : text;
    }

    private static int intArg(Map<String, Object> args, String key, int defaultValue) {
        Object value = args.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(String.valueOf(value).trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    private static List<String> stringList(Object value) {
        List<String> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
        } else if (value instanceof String text && !text.isBlank()) {
            result.add(text);
        }
        return result;
    }

    private static LocalDateTime parseDateTime(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw).atZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            try {
                return LocalDateTime.parse(raw);
            } catch (DateTimeParseException ignoredToo) {
                return null;
            }
        }
    }

    /** KbPort.createNote 返回值的空安全包装。 */
    private record KbDocumentSnapshotRef(String docId) {
        KbDocumentSnapshotRef(KbPort.KbDocumentSnapshot snapshot) {
            this(snapshot == null ? null : snapshot.docId());
        }
    }
}
