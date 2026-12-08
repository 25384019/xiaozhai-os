package com.xiaozhaios.kernel.exception;

import com.xiaozhaios.kernel.web.ErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * M-9 回归测试：异常原文不回传，泄露服务端路径必须收敛。
 *
 * <p><b>测试方法纠正（第 6 项）</b>：旧测试用 {@link IOException} 去调
 * {@code handleBadRequest(ex)}，但 Spring 是<b>按异常类型分派</b>的——
 * {@code handleBadRequest} 只声明处理 {@code HttpMessageNotReadableException} 与
 * {@code IllegalArgumentException}；一个真实的 {@code IOException} 在运行时会被
 * {@code handleUnexpected} 接走（500 INTERNAL_ERROR）。旧断言因此测的是一条「永远不会
 * 被 Spring 走到的直接调用路径」，属于误导。这里改为分别测两条<b>真实</b>路径。</p>
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    /** 真实路径 1：IllegalArgumentException → handleBadRequest → 400 VALIDATION_ERROR。 */
    @Test
    void illegalArgumentMapsToBadRequestWithoutLeakingPath() {
        String absolutePath = "C:\\Users\\k-l-k\\storage\\secret\\payload.bin";
        IllegalArgumentException ex = new IllegalArgumentException("请求参数非法: " + absolutePath);

        ResponseEntity<ErrorResponse> response = handler.handleBadRequest(ex);

        assertNotNull(response.getBody());
        assertEquals(400, response.getStatusCode().value(), "IllegalArgumentException 应映射 400");
        String body = response.getBody().message();
        assertFalse(body.contains(absolutePath), "响应体不得包含绝对路径，实际=" + body);
        assertFalse(body.contains("storage"), "响应体不得包含敏感路径片段");
        assertTrue(response.getBody().code().contains("VALIDATION"), "必须返回稳定错误码");
        assertNotNull(response.getBody().traceId(), "必须带 traceId 便于关联排查");
    }

    /**
     * 真实路径 2：IOException → handleUnexpected → 500 INTERNAL_ERROR（通用文案，不含路径）。
     *
     * <p>这正是旧测试<b>本应</b>覆盖的真实分派结果：IOException 不是 400 类，属兜底 500。</p>
     */
    @Test
    void ioExceptionGoesToUnexpectedAndDoesNotLeakPath() {
        String absolutePath = "/home/app/secret/key";
        IOException ex = new IOException("文件落盘失败: " + absolutePath);

        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(ex);

        assertNotNull(response.getBody());
        assertEquals(500, response.getStatusCode().value(), "IOException 真实分派为兜底 500");
        String body = response.getBody().message();
        assertFalse(body.contains(absolutePath), "响应体不得包含绝对路径，实际=" + body);
        assertFalse(body.contains("/home/app"), "响应体不得包含敏感路径片段");
        assertEquals("INTERNAL_ERROR", response.getBody().code(), "兜底应为稳定错误码 INTERNAL_ERROR");
        assertNotNull(response.getBody().traceId(), "必须带 traceId 便于关联排查");
    }
}
