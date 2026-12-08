package com.xiaozhaios.kb.parser;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * 解析器注册中心：按格式路由到第一个 {@code supports} 的适配器。
 *
 * <p>新增格式只需注册新的 {@link DocumentParser} Bean，本类逻辑不变（开闭原则）。
 */
@Component
public class DocumentParserRegistry {

    private final List<DocumentParser> parsers;

    public DocumentParserRegistry(List<DocumentParser> parsers) {
        this.parsers = parsers;
    }

    /** 按文件名 + MIME 解析：后缀优先，后缀未知时用 MIME 兜底。 */
    public DocumentParser.ParseResult parse(String fileName, String mimeType, byte[] content) {
        DocumentFormat format = DocumentFormat.fromFileName(fileName);
        if (format == DocumentFormat.UNKNOWN) {
            format = DocumentFormat.fromMimeType(mimeType);
        }
        if (format == DocumentFormat.UNKNOWN) {
            return DocumentParser.ParseResult.unsupported(DocumentFormat.UNKNOWN,
                    "无法识别的文档格式，仅支持 TXT / MD / HTML（DOCX / PDF 暂不支持）");
        }
        return parse(content, format);
    }

    public DocumentParser.ParseResult parse(byte[] content, DocumentFormat format) {
        Optional<DocumentParser> parser = parsers.stream()
                .filter(p -> p.supports(format))
                .findFirst();
        if (parser.isEmpty()) {
            return DocumentParser.ParseResult.unsupported(format, "没有可处理该格式的解析器: " + format);
        }
        return parser.get().parse(content, format);
    }

    /** 对外暴露的可解析格式（用于能力声明 / 前端提示）。 */
    public List<DocumentFormat> nativelySupported() {
        return List.of(DocumentFormat.TXT, DocumentFormat.MD, DocumentFormat.HTML);
    }
}
