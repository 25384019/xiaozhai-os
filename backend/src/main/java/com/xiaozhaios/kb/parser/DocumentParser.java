package com.xiaozhaios.kb.parser;

/**
 * 文档解析统一适配接口。
 *
 * <p>契约要点：
 * <ul>
 *   <li>{@link #supports(DocumentFormat)} 声明本适配器能处理的格式；</li>
 *   <li>{@link #parse(byte[], DocumentFormat)} 必须诚实：不支持的格式返回 {@link ParseStatus#UNSUPPORTED}，
 *       解析出错返回 {@link ParseStatus#FAILED} 并带清晰原因，<b>绝不返回伪解析正文</b>。</li>
 * </ul>
 */
public interface DocumentParser {

    /** 解析结果状态。 */
    enum ParseStatus {
        OK,
        UNSUPPORTED,
        FAILED
    }

    /**
     * 解析结果。{@code markdown} 在 {@link ParseStatus#OK} 时为规范化后的正文，其余为 null。
     */
    record ParseResult(ParseStatus status, DocumentFormat format, String markdown, String message) {

        public static ParseResult ok(DocumentFormat format, String markdown) {
            return new ParseResult(ParseStatus.OK, format, markdown, null);
        }

        public static ParseResult unsupported(DocumentFormat format, String message) {
            return new ParseResult(ParseStatus.UNSUPPORTED, format, null, message);
        }

        public static ParseResult failed(DocumentFormat format, String message) {
            return new ParseResult(ParseStatus.FAILED, format, null, message);
        }

        public boolean isOk() {
            return status == ParseStatus.OK;
        }
    }

    boolean supports(DocumentFormat format);

    ParseResult parse(byte[] content, DocumentFormat format);
}
