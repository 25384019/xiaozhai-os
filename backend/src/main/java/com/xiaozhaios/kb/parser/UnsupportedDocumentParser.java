package com.xiaozhaios.kb.parser;

import org.springframework.stereotype.Component;

/**
 * DOCX / PDF 的预留扩展点。
 *
 * <p>当前工程不引入任何解析库，因此这两种格式一律返回 {@link DocumentParser.ParseStatus#UNSUPPORTED}
 * 并给出明确原因，绝不把二进制字节当作正文（避免「伪解析成功」导致检索污染）。
 * 将来接入真实解析库时，只需替换本类实现，注册中心无需改动。
 */
@Component
public class UnsupportedDocumentParser implements DocumentParser {

    @Override
    public boolean supports(DocumentFormat format) {
        return format == DocumentFormat.DOCX || format == DocumentFormat.PDF;
    }

    @Override
    public ParseResult parse(byte[] content, DocumentFormat format) {
        return ParseResult.unsupported(format,
                "暂不支持解析 " + format + " 文档（未引入解析库）。可先转换为 TXT / MD / HTML 后再导入。");
    }
}
