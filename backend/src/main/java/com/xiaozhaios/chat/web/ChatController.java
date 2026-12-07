package com.xiaozhaios.chat.web;

import com.xiaozhaios.chat.dto.ChatMessageView;
import com.xiaozhaios.chat.dto.ChatSendRequest;
import com.xiaozhaios.chat.dto.ChatSendResponse;
import com.xiaozhaios.chat.dto.ChatSessionCreateRequest;
import com.xiaozhaios.chat.dto.ChatSessionPatchRequest;
import com.xiaozhaios.chat.dto.ChatSessionView;
import com.xiaozhaios.chat.dto.PageResult;
import com.xiaozhaios.chat.service.ChatService;
import com.xiaozhaios.chat.service.ChatSessionService;
import com.xiaozhaios.chat.service.ChatStreamService;
import com.xiaozhaios.kernel.security.CurrentUserContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 对话接口，严格对齐 OpenAPI：
 * <ul>
 *   <li>{@code GET/POST /api/v1/chat/sessions}、{@code PATCH /api/v1/chat/sessions/{sessionId}}</li>
 *   <li>{@code GET/POST /api/v1/chat/sessions/{sessionId}/messages}</li>
 *   <li>{@code GET /api/v1/chat/messages/{messageId}}</li>
 *   <li>{@code GET /api/v1/chat/streams/{messageId}}（text/event-stream）</li>
 *   <li>{@code POST /api/v1/chat/messages/{messageId}/cancel}</li>
 * </ul>
 * 响应体直接返回 OpenAPI 对象本身（不包 ApiResponse）。
 */
@RestController
@RequestMapping("/api/v1/chat")
public class ChatController {

    private final ChatSessionService sessionService;
    private final ChatService chatService;
    private final ChatStreamService streamService;

    public ChatController(ChatSessionService sessionService,
                          ChatService chatService,
                          ChatStreamService streamService) {
        this.sessionService = sessionService;
        this.chatService = chatService;
        this.streamService = streamService;
    }

    @GetMapping("/sessions")
    public PageResult<ChatSessionView> listSessions(@RequestParam(defaultValue = "50") int limit,
                                                    @RequestParam(required = false) String cursor) {
        String ownerId = CurrentUserContext.requireUserId();
        return sessionService.list(ownerId, limit, cursor);
    }

    @PostMapping("/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    public ChatSessionView createSession(@RequestBody ChatSessionCreateRequest request) {
        String ownerId = CurrentUserContext.requireUserId();
        return sessionService.create(ownerId, request);
    }

    @PatchMapping("/sessions/{sessionId}")
    public ChatSessionView patchSession(@PathVariable String sessionId,
                                        @RequestBody ChatSessionPatchRequest request) {
        String ownerId = CurrentUserContext.requireUserId();
        return sessionService.patch(ownerId, sessionId, request);
    }

    /**
     * 删除会话前的影响预览（AC-MEM-001「删除会话前提示独立记忆关系」）。
     * 返回消息数、关联的长期记忆 ID 列表，以及「记忆不会被删除」的说明。
     */
    @GetMapping("/sessions/{sessionId}/deletion-impact")
    public java.util.Map<String, Object> sessionDeletionImpact(@PathVariable String sessionId) {
        String ownerId = CurrentUserContext.requireUserId();
        return sessionService.deletionImpact(ownerId, sessionId);
    }

    /** 删除会话（连同其消息）。越权统一 404 隐身；长期记忆不删。 */
    @DeleteMapping("/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSession(@PathVariable String sessionId) {
        String ownerId = CurrentUserContext.requireUserId();
        sessionService.delete(ownerId, sessionId);
    }

    @GetMapping("/sessions/{sessionId}/messages")
    public PageResult<ChatMessageView> listMessages(@PathVariable String sessionId,
                                                    @RequestParam(defaultValue = "100") int limit,
                                                    @RequestParam(required = false) String cursor) {
        String ownerId = CurrentUserContext.requireUserId();
        return chatService.listMessages(ownerId, sessionId, limit, cursor);
    }

    /** 提交用户消息：QA 模式先检索知识库引用，随后异步流式生成，返回 202 + streamUrl。 */
    @PostMapping("/sessions/{sessionId}/messages")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ChatSendResponse sendMessage(@PathVariable String sessionId,
                                        @RequestBody ChatSendRequest request) {
        String ownerId = CurrentUserContext.requireUserId();
        return chatService.sendMessage(ownerId, sessionId, request);
    }

    @GetMapping("/messages/{messageId}")
    public ChatMessageView getMessage(@PathVariable String messageId) {
        String ownerId = CurrentUserContext.requireUserId();
        return chatService.getMessage(ownerId, messageId);
    }

    /**
     * 对话 SSE 流：支持 {@code Last-Event-ID} 头与 {@code ?afterSeq=} 增量重放，
     * 先重放既有事件再继续推送新落盘事件。
     */
    @GetMapping(value = "/streams/{messageId}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable String messageId,
                             @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId,
                             @RequestParam(value = "afterSeq", required = false) Long afterSeq) {
        String ownerId = CurrentUserContext.requireUserId();
        Long effectiveSeq = parseSeq(lastEventId);
        if (effectiveSeq == null) {
            effectiveSeq = afterSeq;
        }
        return streamService.open(ownerId, messageId, effectiveSeq);
    }

    /** 取消生成：保留已生成部分文本，消息状态置 CANCELLED。 */
    @PostMapping("/messages/{messageId}/cancel")
    public ChatMessageView cancel(@PathVariable String messageId) {
        String ownerId = CurrentUserContext.requireUserId();
        return chatService.cancel(ownerId, messageId);
    }

    private static Long parseSeq(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
