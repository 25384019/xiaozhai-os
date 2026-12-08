package com.xiaozhaios.kernel.exception;

import com.xiaozhaios.kernel.web.ErrorResponse;
import com.xiaozhaios.kernel.web.TraceIdFilter;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BizException.class)
    public ResponseEntity<ErrorResponse> handleBizException(BizException ex) {
        ErrorCode code = ex.getErrorCode();
        String traceId = TraceIdFilter.currentTraceId();
        ErrorResponse body = new ErrorResponse(
                code.name(),
                ex.getMessage(),
                traceId,
                code.isRetryable(),
                ex.getRetryAfterSeconds(),
                ex.getUserAction(),
                ex.getDetails()
        );
        return ResponseEntity.status(code.getHttpStatus())
                .header(TraceIdFilter.HEADER_TRACE_ID, traceId)
                .body(body);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        String traceId = TraceIdFilter.currentTraceId();
        Map<String, Object> fieldErrors = new LinkedHashMap<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.put(fe.getField(), fe.getDefaultMessage());
        }
        ErrorResponse body = new ErrorResponse(
                ErrorCode.VALIDATION_ERROR.name(),
                ErrorCode.VALIDATION_ERROR.getDefaultMessage(),
                traceId,
                false,
                null,
                "请检查并修正请求参数",
                fieldErrors
        );
        return ResponseEntity.badRequest()
                .header(TraceIdFilter.HEADER_TRACE_ID, traceId)
                .body(body);
    }

    /**
     * 缺少必填请求参数（query/path）时必须是 400 VALIDATION_ERROR，而不是兜底 500。
     *
     * <p>缺陷修复（P0 集成验证）：此前 {@code MissingServletRequestParameterException}
     * 没有被任何处理器覆盖，会落到 {@link #handleUnexpected(Exception)} 变成
     * {@code 500 INTERNAL_ERROR}，把「客户端漏传参数」误报成「服务端故障」，
     * 也会误导前端重试逻辑。这里补上映射。</p>
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParameter(MissingServletRequestParameterException ex) {
        String traceId = TraceIdFilter.currentTraceId();
        String detail = "缺少必填参数：" + ex.getParameterName();
        ErrorResponse body = ErrorResponse.of(
                ErrorCode.VALIDATION_ERROR.name(),
                detail,
                traceId,
                false
        );
        return ResponseEntity.badRequest()
                .header(TraceIdFilter.HEADER_TRACE_ID, traceId)
                .body(body);
    }

    /**
     * 客户端可归因的 400 类异常。
     *
     * <p><b>M-9 修复</b>：此前把 {@code ex.getMessage()} 原样返回客户端。经
     * {@code IllegalArgument@Exception} 兜底的那些异常，消息里可能带服务端绝对路径、
     * SQL 片段、类名或其它内部实现细节（例如 "Path [D:\...\storage\x] not found"）。</p>
     *
     * <p>现在的处理：</p>
     * <ul>
     *   <li>{@link ConstraintViolationException} 与 {@link MethodArgumentNotValidException}
     *       一样属于**用户输入校验**，其消息由 Bean Validation 注解产生，天然面向用户，
     *       可安全回传（但我们仍做长度收敛）。</li>
     *   <li>{@code HttpMessageNotReadableException}（JSON 解析失败）只回固定文案 +
     *       traceId，原始解析异常进日志。</li>
     *   <li>{@link IllegalArgumentException} 一律回「请求参数非法」固定文案，
     *       原始消息只进日志（这是最常泄露内部路径的一类）。</li>
     * </ul>
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> handleConstraintViolation(ConstraintViolationException ex) {
        String traceId = TraceIdFilter.currentTraceId();
        log.warn("Constraint violation [traceId={}]: {}", traceId, ex.getMessage());
        ErrorResponse body = ErrorResponse.of(
                ErrorCode.VALIDATION_ERROR.name(),
                ErrorCode.VALIDATION_ERROR.getDefaultMessage(),
                traceId,
                false
        );
        return ResponseEntity.badRequest()
                .header(TraceIdFilter.HEADER_TRACE_ID, traceId)
                .body(body);
    }

    /**
     * 请求体无法解析 / 参数非法：只回稳定错误码与通用文案。
     *
     * <p>原始异常（含可能的服务端路径、类名、栈片段）只写日志，并按 traceId 关联。</p>
     */
    @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class})
    public ResponseEntity<ErrorResponse> handleBadRequest(Exception ex) {
        String traceId = TraceIdFilter.currentTraceId();
        log.warn("Bad request rejected [traceId={}] type={}", traceId, ex.getClass().getSimpleName(), ex);
        ErrorResponse body = ErrorResponse.of(
                ErrorCode.VALIDATION_ERROR.name(),
                ErrorCode.VALIDATION_ERROR.getDefaultMessage(),
                traceId,
                false
        );
        return ResponseEntity.badRequest()
                .header(TraceIdFilter.HEADER_TRACE_ID, traceId)
                .body(body);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
        String traceId = TraceIdFilter.currentTraceId();
        ErrorResponse body = ErrorResponse.of(
                ErrorCode.QUOTA_EXCEEDED.name(),
                ErrorCode.QUOTA_EXCEEDED.getDefaultMessage(),
                traceId,
                false
        );
        return ResponseEntity.status(ErrorCode.QUOTA_EXCEEDED.getHttpStatus())
                .header(TraceIdFilter.HEADER_TRACE_ID, traceId)
                .body(body);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex) {
        String traceId = TraceIdFilter.currentTraceId();
        ErrorResponse body = ErrorResponse.of(
                ErrorCode.FORBIDDEN.name(),
                ErrorCode.FORBIDDEN.getDefaultMessage(),
                traceId,
                false
        );
        return ResponseEntity.status(ErrorCode.FORBIDDEN.getHttpStatus())
                .header(TraceIdFilter.HEADER_TRACE_ID, traceId)
                .body(body);
    }

    /**
     * 未匹配到任何路由时必须返回 404，而不是被兜底成 500。
     *
     * <p>缺陷修复（P0 集成验证，安全审查发现）：Spring 6 对「无 handler 匹配」
     * 抛 {@code NoResourceFoundException}，此前没有被任何处理器覆盖，落到
     * {@link #handleUnexpected(Exception)} 变成 {@code 500 INTERNAL_ERROR}。
     * 危害：① 污染 5xx 可用性指标；② 让前端把「地址写错」当成「服务端故障」去重试；
     * ③ 探测类请求（如 ../ 路径归一化后落空路由）也会被误记为服务端异常。
     * 注意：无数据泄露，但仍应语义正确。</p>
     */
    /**
     * 路径存在但 HTTP 方法不支持（例如对只定义了 POST 的 {@code /api/v1/tools/timers}
     * 发 GET）必须返回 405，而不是被兜底成 500。
     *
     * <p>缺陷修复（P0 集成验证，前端+安全审查双份发现）：Spring 6 对此抛
     * {@code HttpRequestMethodNotSupportedException}，此前未被覆盖，落到
     * {@link #handleUnexpected(Exception)} 变成 {@code 500 INTERNAL_ERROR}。
     * 危害：① 污染 5xx 指标；② 前端把「用错方法」当成服务端故障；③ 让契约外探测
     * 看起来像服务崩溃。已在响应头回 {@code Allow}，方便调用方自查。</p>
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        String traceId = TraceIdFilter.currentTraceId();
        ErrorResponse body = ErrorResponse.of(
                ErrorCode.VALIDATION_ERROR.name(),
                "HTTP 方法不支持：" + ex.getMethod() + "，允许 " + String.join("/", ex.getSupportedMethods() == null
                        ? new String[]{""} : ex.getSupportedMethods()),
                traceId,
                false
        );
        HttpHeaders headers = new HttpHeaders();
        headers.set(TraceIdFilter.HEADER_TRACE_ID, traceId);
        if (ex.getSupportedMethods() != null && ex.getSupportedMethods().length > 0) {
            headers.setAllow(java.util.Set.of(ex.getSupportedMethods()).stream()
                    .map(org.springframework.http.HttpMethod::valueOf)
                    .collect(java.util.stream.Collectors.toSet()));
        }
        return ResponseEntity.status(org.springframework.http.HttpStatus.METHOD_NOT_ALLOWED)
                .headers(headers)
                .body(body);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResource(NoResourceFoundException ex) {
        String traceId = TraceIdFilter.currentTraceId();
        ErrorResponse body = ErrorResponse.of(
                ErrorCode.NOT_FOUND.name(),
                ErrorCode.NOT_FOUND.getDefaultMessage(),
                traceId,
                false
        );
        return ResponseEntity.status(ErrorCode.NOT_FOUND.getHttpStatus())
                .header(TraceIdFilter.HEADER_TRACE_ID, traceId)
                .body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
        String traceId = TraceIdFilter.currentTraceId();
        log.error("Unhandled exception [traceId={}]", traceId, ex);
        ErrorResponse body = ErrorResponse.of(
                ErrorCode.INTERNAL_ERROR.name(),
                ErrorCode.INTERNAL_ERROR.getDefaultMessage(),
                traceId,
                true
        );
        HttpHeaders headers = new HttpHeaders();
        headers.set(TraceIdFilter.HEADER_TRACE_ID, traceId);
        return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.getHttpStatus())
                .headers(headers)
                .body(body);
    }
}
