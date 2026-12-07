package com.xiaozhaios.task.controller;

import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import com.xiaozhaios.task.dto.ClarificationRequest;
import com.xiaozhaios.task.dto.CreateAgentTaskRequest;
import com.xiaozhaios.task.dto.ReconcileRequest;
import com.xiaozhaios.task.dto.SwitchProviderRequest;
import com.xiaozhaios.task.dto.TaskRunView;
import com.xiaozhaios.task.service.TaskRunService;
import com.xiaozhaios.task.stream.TaskEventStreamService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/**
 * 后台任务接口（OpenAPI TasksAndAgent）。
 *
 * <ul>
 *   <li>GET /runs、GET /runs/{id}、POST /runs（additive，供 Chat Agent 模式创建任务）</li>
 *   <li>POST /runs/{id}/pause|resume|cancel|reconcile|clarification|provider</li>
 *   <li>GET /runs/{id}/events —— SSE（text/event-stream），支持 Last-Event-ID / ?afterSeq= 重放</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/tasks/runs")
public class TaskRunController {

    private final TaskRunService taskRunService;
    private final TaskEventStreamService streamService;

    public TaskRunController(TaskRunService taskRunService, TaskEventStreamService streamService) {
        this.taskRunService = taskRunService;
        this.streamService = streamService;
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(value = "status", required = false) String status,
                                    @RequestParam(value = "cursor", required = false) String cursor,
                                    @RequestParam(value = "limit", required = false) Integer limit) {
        String ownerId = CurrentUserContext.requireUserId();
        return taskRunService.listRuns(ownerId, status, cursor, limit);
    }

    /** additive 扩展：Chat Agent 模式提交目标后创建后台任务。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TaskRunView create(@RequestBody(required = false) CreateAgentTaskRequest request) {
        String ownerId = CurrentUserContext.requireUserId();
        return taskRunService.createAgentTask(ownerId, request);
    }

    @GetMapping("/{taskRunId}")
    public TaskRunView get(@PathVariable("taskRunId") String taskRunId) {
        String ownerId = CurrentUserContext.requireUserId();
        return taskRunService.getRun(ownerId, taskRunId);
    }

    @PostMapping("/{taskRunId}/pause")
    public TaskRunView pause(@PathVariable("taskRunId") String taskRunId) {
        return taskRunService.pause(CurrentUserContext.requireUserId(), taskRunId);
    }

    @PostMapping("/{taskRunId}/resume")
    public TaskRunView resume(@PathVariable("taskRunId") String taskRunId) {
        return taskRunService.resume(CurrentUserContext.requireUserId(), taskRunId);
    }

    @PostMapping("/{taskRunId}/cancel")
    public TaskRunView cancel(@PathVariable("taskRunId") String taskRunId) {
        return taskRunService.cancel(CurrentUserContext.requireUserId(), taskRunId);
    }

    @PostMapping("/{taskRunId}/reconcile")
    public TaskRunView reconcile(@PathVariable("taskRunId") String taskRunId,
                                 @RequestBody(required = false) ReconcileRequest request) {
        return taskRunService.reconcile(CurrentUserContext.requireUserId(), taskRunId, request);
    }

    @PostMapping("/{taskRunId}/clarification")
    public TaskRunView clarification(@PathVariable("taskRunId") String taskRunId,
                                     @RequestBody(required = false) ClarificationRequest request) {
        return taskRunService.clarify(CurrentUserContext.requireUserId(), taskRunId, request);
    }

    @PostMapping("/{taskRunId}/provider")
    public TaskRunView switchProvider(@PathVariable("taskRunId") String taskRunId,
                                      @RequestBody(required = false) SwitchProviderRequest request) {
        return taskRunService.switchProvider(CurrentUserContext.requireUserId(), taskRunId, request);
    }

    /**
     * 任务事件 SSE。
     *
     * <p>断线重连：浏览器/前端把最后收到的 seq 放进 `Last-Event-ID` 头（或 `?afterSeq=`），
     * 服务端从该 seq 之后重放 task_event_log，再继续推增量。</p>
     */
    @GetMapping(value = "/{taskRunId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable("taskRunId") String taskRunId,
                             @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId,
                             @RequestParam(value = "afterSeq", required = false) Long afterSeq) {
        String ownerId = CurrentUserContext.requireUserId();
        // 越权/不存在统一 404 隐身
        taskRunService.getRun(ownerId, taskRunId);

        long startSeq = 0L;
        if (afterSeq != null && afterSeq >= 0) {
            startSeq = afterSeq;
        } else if (lastEventId != null && !lastEventId.isBlank()) {
            try {
                startSeq = Long.parseLong(lastEventId.trim());
            } catch (NumberFormatException ex) {
                throw new BizException(ErrorCode.VALIDATION_ERROR, "Last-Event-ID 必须是数字 seq");
            }
        }
        return streamService.subscribe(ownerId, taskRunId, startSeq);
    }
}
