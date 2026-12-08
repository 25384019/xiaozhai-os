package com.xiaozhaios.agent;

import com.xiaozhaios.agent.tool.ToolArgumentValidator;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具参数 JSON-Schema 校验单测（AC-EXT-002：类型不符必须报字段错误）。
 *
 * <p>覆盖六种基础类型 + required + enum，并额外覆盖"整数 vs 数值"、
 * 嵌套对象/数组、边界值这些最容易在真实模型输出里出错的场景。</p>
 */
class ToolArgumentValidatorTest {

    private static final String TOOL = "kb.create_note";

    // ------------------------------------------------------------------
    // 基础类型
    // ------------------------------------------------------------------

    @Test
    @DisplayName("string 类型：数字/布尔被拒，字符串通过")
    void stringType() {
        Map<String, Object> schema = objectSchema(Map.of("title", Map.of("type", "string")),
                List.of(), null);
        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, schema, Map.of("title", "标题")));

        BizException ex = assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("title", 123)));
        assertEquals(ErrorCode.VALIDATION_ERROR, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("$.title"), "错误必须指出字段路径");
        assertTrue(ex.getMessage().contains("string"));
        assertTrue(ex.getMessage().contains("integer") || ex.getMessage().contains("number"),
                "错误必须指出实际类型");
    }

    @Test
    @DisplayName("integer 类型：3.5 被拒，3 与 3.0 通过（数学整数口径）")
    void integerType() {
        Map<String, Object> schema = objectSchema(Map.of("limit", Map.of("type", "integer")),
                List.of(), null);
        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, schema, Map.of("limit", 3)));
        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, schema, Map.of("limit", 3.0)),
                "JSON 反序列化常把整数给成 Double，3.0 必须视为合法整数");
        assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("limit", 3.5)));
        assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("limit", "3")),
                "字符串形式的数字必须被拒——这正是验收要求的『文本形式的数字替代严格数值』");
    }

    @Test
    @DisplayName("number 类型：接受 3 与 3.5，拒绝字符串")
    void numberType() {
        Map<String, Object> schema = objectSchema(Map.of("score", Map.of("type", "number")),
                List.of(), null);
        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, schema, Map.of("score", 3)));
        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, schema, Map.of("score", 3.5)));
        assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("score", "3.5")));
    }

    @Test
    @DisplayName("boolean 类型：字符串 \"true\" 被拒")
    void booleanType() {
        Map<String, Object> schema = objectSchema(Map.of("enabled", Map.of("type", "boolean")),
                List.of(), null);
        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, schema, Map.of("enabled", true)));
        assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("enabled", "true")));
    }

    @Test
    @DisplayName("array 类型：字符串被拒，元素类型也校验")
    void arrayType() {
        Map<String, Object> items = Map.of("type", "string");
        Map<String, Object> schema = objectSchema(
                Map.of("kbIds", Map.of("type", "array", "items", items)), List.of(), null);
        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, schema,
                Map.of("kbIds", List.of("kbb_a", "kbb_b"))));
        assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("kbIds", "kbb_a")),
                "单个字符串不能冒充数组");
        BizException ex = assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("kbIds", List.of(1, 2))));
        assertTrue(ex.getMessage().contains("kbIds[0]"), "元素错误必须定位到下标");
    }

    @Test
    @DisplayName("object 类型：嵌套属性递归校验，路径可读")
    void objectType() {
        Map<String, Object> nested = Map.of(
                "type", "object",
                "required", List.of("docId"),
                "properties", Map.of("docId", Map.of("type", "string")));
        Map<String, Object> schema = objectSchema(Map.of("target", nested), List.of(), null);

        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, schema,
                Map.of("target", Map.of("docId", "doc_1"))));
        BizException ex = assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("target", Map.of())));
        assertTrue(ex.getMessage().contains("$.target.docId"));
    }

    // ------------------------------------------------------------------
    // required / enum / 边界
    // ------------------------------------------------------------------

    @Test
    @DisplayName("required：缺失与非 null 都算缺失；present 即通过类型校验后放行")
    void requiredFields() {
        Map<String, Object> schema = objectSchema(
                Map.of("query", Map.of("type", "string"),
                        "limit", Map.of("type", "integer")),
                List.of("query"), null);

        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, schema, Map.of("query", "q")));

        BizException missing = assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("limit", 5)));
        assertTrue(missing.getMessage().contains("$.query 为必填"));

        Map<String, Object> nullValue = new LinkedHashMap<>();
        nullValue.put("query", null);
        BizException nullEx = assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, nullValue));
        assertTrue(nullEx.getMessage().contains("$.query"));
    }

    @Test
    @DisplayName("enum：取值不在枚举内被拒，消息含允许值")
    void enumValues() {
        Map<String, Object> schema = objectSchema(
                Map.of("mode", Map.of("type", "string", "enum", List.of("FAST", "DEEP"))),
                List.of(), null);
        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, schema, Map.of("mode", "FAST")));

        BizException ex = assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("mode", "TURBO")));
        assertTrue(ex.getMessage().contains("枚举"));
        assertTrue(ex.getMessage().contains("TURBO"));
    }

    @Test
    @DisplayName("数值/长度边界：min/max、minLength/maxLength 生效")
    void numericAndLengthBounds() {
        Map<String, Object> schema = objectSchema(Map.of(
                        "limit", Map.of("type", "integer", "minimum", 1, "maximum", 50),
                        "title", Map.of("type", "string", "minLength", 2, "maxLength", 5)),
                List.of(), null);

        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, schema,
                Map.of("limit", 10, "title", "标题")));
        assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("limit", 0)));
        assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("limit", 51)));
        assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("title", "太")),
                "1 个字符低于 minLength=2");
        assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema, Map.of("title", "太长了不行啊")),
                "6 个字符超过 maxLength=5");
    }

    @Test
    @DisplayName("additionalProperties=false：多余字段被拒")
    void additionalPropertiesFalse() {
        Map<String, Object> schema = objectSchema(
                Map.of("query", Map.of("type", "string")), List.of(), Boolean.FALSE);
        assertThrows(BizException.class,
                () -> ToolArgumentValidator.validate(TOOL, schema,
                        Map.of("query", "q", "extra", "x")));
    }

    // ------------------------------------------------------------------
    // 宽松边界
    // ------------------------------------------------------------------

    @Test
    @DisplayName("空 schema / null schema：不做任何校验（不误杀合法调用）")
    void emptySchemaAllowsEverything() {
        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, null, Map.of("a", 1)));
        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, Map.of(), Map.of("a", 1)));
    }

    @Test
    @DisplayName("未知类型关键字 / $ref / anyOf：不猜语义，放宽放过（避免误杀）")
    void unknownKeywordsAreLenient() {
        Map<String, Object> schema = objectSchema(Map.of(
                        "a", Map.of("type", "SomeCustomType"),
                        "b", Map.of("$ref", "#/definitions/X"),
                        "c", Map.of("anyOf", List.of(Map.of("type", "string")))),
                List.of(), null);
        assertDoesNotThrow(() -> ToolArgumentValidator.validate(TOOL, schema,
                Map.of("a", 123, "b", List.of(1), "c", true)));
    }

    @Test
    @DisplayName("collectErrors：一次返回全部错误，便于预检展示")
    void collectAllErrors() {
        Map<String, Object> schema = objectSchema(Map.of(
                        "limit", Map.of("type", "integer"),
                        "enabled", Map.of("type", "boolean")),
                List.of("limit", "enabled"), null);
        List<String> errors = ToolArgumentValidator.collectErrors(TOOL, schema,
                Map.of("limit", "x", "enabled", "y"));
        assertEquals(2, errors.size());
        assertFalse(errors.isEmpty());
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private static Map<String, Object> objectSchema(Map<String, Object> properties,
                                                    List<String> required,
                                                    Boolean additionalProperties) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (required != null && !required.isEmpty()) {
            schema.put("required", required);
        }
        if (additionalProperties != null) {
            schema.put("additionalProperties", additionalProperties);
        }
        return schema;
    }
}