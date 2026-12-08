package com.xiaozhaios.agent.tool;

import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 工具调用参数的 JSON-Schema 校验器（AC-EXT-002：类型不符必须报字段错误）。
 *
 * <p>覆盖范围（验收要求的最小集合 + 若干实用约束）：</p>
 * <ul>
 *   <li>类型：{@code string / number / integer / boolean / array / object / null}，
 *       含 {@code type: [a, b]} 联合类型；</li>
 *   <li>对象：{@code required}、{@code properties}、{@code additionalProperties=false}、{@code minProperties/maxProperties}；</li>
 *   <li>数组：{@code items}、{@code minItems/maxItems}；</li>
 *   <li>枚举：{@code enum}（含 {@code const}）；</li>
 *   <li>字符串与数值边界：{@code minLength/maxLength/pattern}、{@code minimum/maximum}。</li>
 * </ul>
 *
 * <p><b>为什么要专门做这件事</b>：原实现（{@code BuiltinToolExecutor}）只校验"必填 + 非空"，
 * 于是模型把 {@code limit} 写成字符串 {@code "5"}、把 {@code kbIds} 写成字符串而非数组时，
 * 工具会"尽力解析"然后静默用默认值——用户看到的结果与模型以为的完全不同，
 * 且没有任何错误可查。本校验器在<b>派发之前</b>拦下，错误码统一
 * {@link ErrorCode#VALIDATION_ERROR}，消息里指明字段路径与期望类型。</p>
 *
 * <p><b>设计取舍</b>：schema 的 {@code $ref / allOf / anyOf / oneOf} 等高级组合关键字
 * 一律<b>不猜</b>——遇到即跳过（宽松通过）。理由：猜错组合语义会让合法调用被误拒，
 * 而拒掉合法调用比放过一个不严谨的 schema 更伤可用性。未识别关键字同样跳过。</p>
 */
public final class ToolArgumentValidator {

    /** 嵌套深度上限，防御畸形 schema 造成的栈溢出。 */
    private static final int MAX_DEPTH = 20;

    private ToolArgumentValidator() {
    }

    /**
     * 校验参数是否满足工具定义里的 inputSchema。
     *
     * @param inputSchema 工具入参 schema（可为 null/空 → 不做校验）
     * @param args        模型/调用方给出的参数
     * @param toolKey     工具键（仅用于错误消息定位）
     * @throws BizException 校验失败（{@link ErrorCode#VALIDATION_ERROR}），消息含字段路径
     */
    public static void validate(String toolKey, Map<String, Object> inputSchema, Map<String, Object> args) {
        if (inputSchema == null || inputSchema.isEmpty()) {
            return;
        }
        Map<String, Object> safeArgs = args == null ? Map.of() : args;
        List<String> errors = new ArrayList<>();
        validateNode(inputSchema, safeArgs, "$", errors, 0);
        if (!errors.isEmpty()) {
            throw new BizException(ErrorCode.VALIDATION_ERROR,
                    "工具 " + toolKey + " 的参数校验失败: " + String.join("；", errors));
        }
    }

    /**
     * 返回全部校验错误（不抛异常），供"预检"类接口展示而非直接失败。
     */
    public static List<String> collectErrors(String toolKey, Map<String, Object> inputSchema,
                                             Map<String, Object> args) {
        List<String> errors = new ArrayList<>();
        if (inputSchema == null || inputSchema.isEmpty()) {
            return errors;
        }
        validateNode(inputSchema, args == null ? Map.of() : args, "$", errors, 0);
        return errors;
    }

    private static void validateNode(Map<String, Object> schema, Object value, String path,
                                     List<String> errors, int depth) {
        if (schema == null || depth > MAX_DEPTH) {
            return;
        }
        // enum / const 优先判定（语义最强，且与 type 正交）
        List<Object> enumValues = asList(schema.get("enum"));
        if (enumValues != null && !enumValues.isEmpty() && !enumContains(enumValues, value)) {
            errors.add(path + " 取值不在枚举范围 " + enumValues + " 内（实际: " + display(value) + "）");
            return;
        }
        Object constValue = schema.get("const");
        if (constValue != null && !equalsLoose(constValue, value)) {
            errors.add(path + " 必须等于 " + display(constValue) + "（实际: " + display(value) + "）");
            return;
        }

        List<String> types = extractTypes(schema.get("type"));
        if (!types.isEmpty() && !matchesAnyType(types, value)) {
            errors.add(path + " 类型应为 " + String.join("|", types)
                    + "（实际: " + typeName(value) + "，值: " + display(value) + "）");
            // 类型已错，不再做该类型的细分校验，避免刷屏
            return;
        }

        if (value == null) {
            return;
        }

        if (value instanceof Map<?, ?> map) {
            validateObject(schema, map, path, errors, depth);
        } else if (value instanceof List<?> list) {
            validateArray(schema, list, path, errors, depth);
        } else if (value instanceof String text) {
            validateString(schema, text, path, errors);
        } else if (value instanceof Number number) {
            validateNumber(schema, number, path, errors);
        }
    }

    private static void validateObject(Map<String, Object> schema, Map<?, ?> map, String path,
                                       List<String> errors, int depth) {
        List<Object> required = asList(schema.get("required"));
        if (required != null) {
            for (Object field : required) {
                String name = String.valueOf(field);
                if (!map.containsKey(name) || map.get(name) == null) {
                    errors.add(path + "." + name + " 为必填字段，缺失或为 null");
                }
            }
        }
        Map<String, Object> properties = asMap(schema.get("properties"));
        Object additional = schema.get("additionalProperties");
        if (properties != null) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String name = String.valueOf(entry.getKey());
                Map<String, Object> child = asMap(properties.get(name));
                if (child != null) {
                    validateNode(child, entry.getValue(), path + "." + name, errors, depth + 1);
                } else if (Boolean.FALSE.equals(additional)) {
                    errors.add(path + "." + name + " 不在允许的属性集合内（additionalProperties=false）");
                }
            }
        }
        checkSize(schema, "minProperties", "maxProperties", map.size(), path + " 的属性数量", errors);
    }

    private static void validateArray(Map<String, Object> schema, List<?> list, String path,
                                      List<String> errors, int depth) {
        checkSize(schema, "minItems", "maxItems", list.size(), path + " 的元素数量", errors);
        Map<String, Object> itemSchema = asMap(schema.get("items"));
        if (itemSchema == null) {
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            validateNode(itemSchema, list.get(i), path + "[" + i + "]", errors, depth + 1);
        }
    }

    private static void validateString(Map<String, Object> schema, String text, String path,
                                       List<String> errors) {
        checkBound(schema, "minLength", "maxLength", text.length(), path + " 的长度", errors);
        Object pattern = schema.get("pattern");
        if (pattern instanceof String regex && !regex.isBlank()) {
            try {
                if (!Pattern.compile(regex).matcher(text).find()) {
                    errors.add(path + " 不匹配模式 " + regex);
                }
            } catch (PatternSyntaxException ex) {
                // schema 自身非法：不因为工具定义写错就拒掉调用，宽松放过
            }
        }
    }

    private static void validateNumber(Map<String, Object> schema, Number number, String path,
                                       List<String> errors) {
        // 用 BigDecimal 比较，避免 double 精度带来的误判
        BigDecimal actual = toBigDecimal(number);
        if (actual == null) {
            return;
        }
        BigDecimal min = toBigDecimal(schema.get("minimum"));
        if (min != null && actual.compareTo(min) < 0) {
            errors.add(path + " 不能小于 " + min.toPlainString() + "（实际: " + actual.toPlainString() + "）");
        }
        BigDecimal max = toBigDecimal(schema.get("maximum"));
        if (max != null && actual.compareTo(max) > 0) {
            errors.add(path + " 不能大于 " + max.toPlainString() + "（实际: " + actual.toPlainString() + "）");
        }
    }

    private static void checkBound(Map<String, Object> schema, String minKey, String maxKey,
                                   int actual, String label, List<String> errors) {
        Integer min = toInt(schema.get(minKey));
        if (min != null && actual < min) {
            errors.add(label + " 不能小于 " + min + "（实际: " + actual + "）");
        }
        Integer max = toInt(schema.get(maxKey));
        if (max != null && actual > max) {
            errors.add(label + " 不能大于 " + max + "（实际: " + actual + "）");
        }
    }

    private static void checkSize(Map<String, Object> schema, String minKey, String maxKey,
                                  int actual, String label, List<String> errors) {
        checkBound(schema, minKey, maxKey, actual, label, errors);
    }

    /** 提取 {@code type}（支持字符串与字符串数组）。 */
    private static List<String> extractTypes(Object raw) {
        List<String> types = new ArrayList<>();
        if (raw instanceof String text && !text.isBlank()) {
            types.add(text.trim().toLowerCase(java.util.Locale.ROOT));
        } else if (raw instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item != null && !String.valueOf(item).isBlank()) {
                    types.add(String.valueOf(item).trim().toLowerCase(java.util.Locale.ROOT));
                }
            }
        }
        return types;
    }

    private static boolean matchesAnyType(List<String> types, Object value) {
        for (String type : types) {
            if (matchesType(type, value)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 单类型判定。
     *
     * <p>注意 {@code integer} 与 {@code number} 的区别：{@code integer} 要求"数学意义上的整数"，
     * 因此 {@code 3.0} 视为合法整数（Jackson 反序列化常给出 Double），
     * 但 {@code 3.5} 不合法。这一点很关键——把 {@code 3.0} 判成非法会让大量正常调用失败。</p>
     */
    static boolean matchesType(String type, Object value) {
        return switch (type) {
            case "string" -> value instanceof String;
            case "boolean" -> value instanceof Boolean;
            case "integer" -> isIntegerValue(value);
            case "number" -> value instanceof Number;
            case "array" -> value instanceof List<?> || (value instanceof Collection<?> && !(value instanceof Map<?, ?>));
            case "object" -> value instanceof Map<?, ?>;
            case "null" -> value == null;
            default -> true; // 未知类型关键字：不猜，放过
        };
    }

    private static boolean isIntegerValue(Object value) {
        if (value instanceof Integer || value instanceof Long || value instanceof Short
                || value instanceof Byte || value instanceof java.math.BigInteger) {
            return true;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.stripTrailingZeros().scale() <= 0;
        }
        if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            return !Double.isInfinite(d) && !Double.isNaN(d) && d == Math.rint(d);
        }
        return false;
    }

    private static boolean enumContains(List<Object> enumValues, Object value) {
        for (Object candidate : enumValues) {
            if (equalsLoose(candidate, value)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 宽松相等：数值按数学值比较（{@code 1} 与 {@code 1.0} 相等），
     * 其余按 {@code String} 形式比较。这样 JSON 里 {@code 3} 与 {@code 3.0}
     * 不会因为反序列化类型差异被误判。
     */
    private static boolean equalsLoose(Object left, Object right) {
        if (left == null || right == null) {
            return left == right;
        }
        if (left instanceof Number l && right instanceof Number r) {
            BigDecimal bl = toBigDecimal(l);
            BigDecimal br = toBigDecimal(r);
            return bl != null && br != null && bl.compareTo(br) == 0;
        }
        return String.valueOf(left).equals(String.valueOf(right));
    }

    private static BigDecimal toBigDecimal(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Number number) {
            try {
                return new BigDecimal(number.toString());
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return null;
    }

    private static List<Object> asList(Object value) {
        if (value instanceof List<?> list) {
            return new ArrayList<>(list);
        }
        return null;
    }

    private static Integer toInt(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        return null;
    }

    private static String typeName(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof String) {
            return "string";
        }
        if (value instanceof Boolean) {
            return "boolean";
        }
        if (value instanceof Map<?, ?>) {
            return "object";
        }
        if (value instanceof Collection<?>) {
            return "array";
        }
        if (value instanceof Number) {
            return isIntegerValue(value) ? "integer" : "number";
        }
        return value.getClass().getSimpleName();
    }

    private static String display(Object value) {
        if (value == null) {
            return "null";
        }
        String text = String.valueOf(value);
        // 错误消息会进 API 响应与审计，长文本必须截断
        return text.length() <= 80 ? text : text.substring(0, 80) + "...";
    }
}