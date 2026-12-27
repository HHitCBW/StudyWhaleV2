package com.whale.studyhelper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** MiniJson 纯 JVM 单元测试（不依赖 Android org.json 运行时实现）。 */
public class MiniJsonTest {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    private static void checkThrows(String name, Runnable action) {
        try {
            action.run();
            failed++;
            System.out.println("FAIL " + name + " (expected IllegalArgumentException)");
        } catch (IllegalArgumentException expected) {
            passed++;
        } catch (Throwable t) {
            failed++;
            System.out.println("FAIL " + name + " (unexpected " + t.getClass().getSimpleName() + ": " + t.getMessage() + ")");
        }
    }

    private static String repeat(String s, int count) {
        StringBuilder sb = new StringBuilder(s.length() * count);
        for (int i = 0; i < count; i++) sb.append(s);
        return sb.toString();
    }

    public static void main(String[] args) {
        // 1. 基本字面量：null / boolean / 数字 / 字符串
        check("parse null", MiniJson.parse("null") == null);
        check("parse true", Boolean.TRUE.equals(MiniJson.parse(" true ")));
        check("parse false", Boolean.FALSE.equals(MiniJson.parse("false")));
        check("parse empty string", "".equals(MiniJson.parse("\"\"")));
        check("parse integer as Long", Long.valueOf(42L).equals(MiniJson.parse("42")));
        check("parse negative zero as Long", Long.valueOf(0L).equals(MiniJson.parse("-0")));
        check("parse large long", Long.valueOf(-9223372036854775807L).equals(MiniJson.parse("-9223372036854775807")));
        Object dbl1 = MiniJson.parse("3.14");
        check("parse float as Double", dbl1 instanceof Double && Math.abs((Double) dbl1 - 3.14) < 1e-9);
        Object dbl2 = MiniJson.parse("-1.5E+2");
        check("parse exponent as Double", dbl2 instanceof Double && Math.abs((Double) dbl2 + 150.0) < 1e-9);
        Object dbl3 = MiniJson.parse("2e-3");
        check("parse lowercase exponent as Double", dbl3 instanceof Double && Math.abs((Double) dbl3 - 0.002) < 1e-9);

        // 2. Unicode 转义与控制字符转义
        check("parse unicode escape", "中文A".equals(MiniJson.parse("\"\\u4e2d\\u6587\\u0041\"")));
        check("parse surrogate pair", "\uD83D\uDE00".equals(MiniJson.parse("\"\\uD83D\\uDE00\"")));
        check("parse control escapes", "\n\r\t\b\f\"\\/".equals(MiniJson.parse("\"\\n\\r\\t\\b\\f\\\"\\\\\\/\"")));

        String rawCtrl = "line1\nline2\r\t\"quote\"\\slash\u0001";
        String dumpedCtrl = MiniJson.stringify(rawCtrl);
        check("stringify escapes control chars",
                dumpedCtrl.contains("\\n") && dumpedCtrl.contains("\\r") && dumpedCtrl.contains("\\t")
                        && dumpedCtrl.contains("\\\"") && dumpedCtrl.contains("\\\\") && dumpedCtrl.contains("\\u0001"));
        check("control chars round-trip", rawCtrl.equals(MiniJson.parse(dumpedCtrl)));

        // 3. 嵌套对象与数组 round-trip（含键顺序保留）
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("name", "学习鲸鱼");
        root.put("count", 10L);
        root.put("score", 98.5);
        root.put("active", true);
        root.put("empty", null);
        Map<String, Object> nested = new LinkedHashMap<String, Object>();
        nested.put("k1", "v1\nline");
        nested.put("k2", Arrays.<Object>asList(1L, 2.5, false, null, "中"));
        root.put("nested", nested);
        root.put("items", Arrays.<Object>asList("a", "b"));

        String json = MiniJson.stringify(root);
        Map<String, Object> reparsed = MiniJson.parseObject(json);
        check("round-trip preserves key order", new ArrayList<String>(reparsed.keySet()).equals(
                Arrays.asList("name", "count", "score", "active", "empty", "nested", "items")));
        check("round-trip preserves values", root.equals(reparsed));
        check("stringify null", "null".equals(MiniJson.stringify(null)));
        check("stringify empty object", "{}".equals(MiniJson.stringify(new LinkedHashMap<String, Object>())));
        check("stringify empty list", "[]".equals(MiniJson.stringify(new ArrayList<Object>())));

        // 4. 辅助方法 asString / asBool / asDouble / asLong / asList
        check("asString hit", "学习鲸鱼".equals(MiniJson.asString(reparsed, "name", "def")));
        check("asString null value uses def", "def".equals(MiniJson.asString(reparsed, "empty", "def")));
        check("asString missing uses def", "def".equals(MiniJson.asString(reparsed, "missing", "def")));
        check("asString null map uses def", "def".equals(MiniJson.asString(null, "name", "def")));
        check("asBool hit", MiniJson.asBool(reparsed, "active", false));
        check("asBool missing uses def", MiniJson.asBool(reparsed, "missing", true));
        check("asLong hit", MiniJson.asLong(reparsed, "count", -1L) == 10L);
        check("asLong missing uses def", MiniJson.asLong(reparsed, "missing", -1L) == -1L);
        check("asDouble hit", Math.abs(MiniJson.asDouble(reparsed, "score", 0.0) - 98.5) < 1e-9);
        check("asDouble from Long", Math.abs(MiniJson.asDouble(reparsed, "count", 0.0) - 10.0) < 1e-9);
        check("asDouble missing uses def", Math.abs(MiniJson.asDouble(reparsed, "missing", 1.25) - 1.25) < 1e-9);
        check("asList hit", MiniJson.asList(reparsed, "items").size() == 2);
        check("asList non-list returns empty", MiniJson.asList(reparsed, "name").isEmpty());
        check("asList missing returns empty", MiniJson.asList(reparsed, "missing").isEmpty());
        check("asList null map returns empty", MiniJson.asList(null, "items").isEmpty());

        // 5. parseObject 非对象拒绝
        checkThrows("parseObject rejects array", new Runnable() {
            public void run() { MiniJson.parseObject("[1, 2]"); }
        });
        checkThrows("parseObject rejects number", new Runnable() {
            public void run() { MiniJson.parseObject("123"); }
        });
        checkThrows("parseObject rejects null", new Runnable() {
            public void run() { MiniJson.parseObject("null"); }
        });
        checkThrows("parseObject rejects string", new Runnable() {
            public void run() { MiniJson.parseObject("\"hello\""); }
        });

        // 6. 尾随垃圾与空输入拒绝
        checkThrows("reject null input", new Runnable() {
            public void run() { MiniJson.parse(null); }
        });
        checkThrows("reject empty input", new Runnable() {
            public void run() { MiniJson.parse("   "); }
        });
        checkThrows("reject trailing garbage after object", new Runnable() {
            public void run() { MiniJson.parse("{} extra"); }
        });
        checkThrows("reject trailing garbage after array", new Runnable() {
            public void run() { MiniJson.parse("[1] 2"); }
        });
        checkThrows("reject trailing garbage after number", new Runnable() {
            public void run() { MiniJson.parse("123abc"); }
        });
        checkThrows("reject trailing garbage after literal", new Runnable() {
            public void run() { MiniJson.parse("true false"); }
        });

        // 7. 格式错误的字符串、数字与结构拒绝
        checkThrows("reject unterminated string", new Runnable() {
            public void run() { MiniJson.parse("\"abc"); }
        });
        checkThrows("reject invalid escape", new Runnable() {
            public void run() { MiniJson.parse("\"\\x\""); }
        });
        checkThrows("reject short unicode escape", new Runnable() {
            public void run() { MiniJson.parse("\"\\u12\""); }
        });
        checkThrows("reject bad hex unicode escape", new Runnable() {
            public void run() { MiniJson.parse("\"\\u123g\""); }
        });
        checkThrows("reject unescaped newline in string", new Runnable() {
            public void run() { MiniJson.parse("\"a\nb\""); }
        });
        checkThrows("reject leading zero number", new Runnable() {
            public void run() { MiniJson.parse("01"); }
        });
        checkThrows("reject negative leading zero", new Runnable() {
            public void run() { MiniJson.parse("-01"); }
        });
        checkThrows("reject plus sign number", new Runnable() {
            public void run() { MiniJson.parse("+1"); }
        });
        checkThrows("reject bare minus", new Runnable() {
            public void run() { MiniJson.parse("-"); }
        });
        checkThrows("reject trailing dot number", new Runnable() {
            public void run() { MiniJson.parse("1."); }
        });
        checkThrows("reject leading dot number", new Runnable() {
            public void run() { MiniJson.parse(".5"); }
        });
        checkThrows("reject incomplete exponent", new Runnable() {
            public void run() { MiniJson.parse("1e+"); }
        });
        checkThrows("reject trailing comma in array", new Runnable() {
            public void run() { MiniJson.parse("[1,]"); }
        });
        checkThrows("reject trailing comma in object", new Runnable() {
            public void run() { MiniJson.parse("{\"a\":1,}"); }
        });
        checkThrows("reject missing colon", new Runnable() {
            public void run() { MiniJson.parse("{\"a\" 1}"); }
        });
        checkThrows("reject non-string key", new Runnable() {
            public void run() { MiniJson.parse("{1:2}"); }
        });

        // 8. 嵌套深度限制：32 允许，33 拒绝
        String depth32Arr = repeat("[", 32) + "1" + repeat("]", 32);
        Object parsedDepth32Arr = MiniJson.parse(depth32Arr);
        check("depth 32 array allowed", parsedDepth32Arr instanceof List);
        check("depth 32 array stringify round-trip", depth32Arr.equals(MiniJson.stringify(parsedDepth32Arr)));
        final String depth33Arr = repeat("[", 33) + "1" + repeat("]", 33);
        checkThrows("depth 33 array rejected", new Runnable() {
            public void run() { MiniJson.parse(depth33Arr); }
        });

        String depth32Obj = repeat("{\"a\":", 32) + "1" + repeat("}", 32);
        Object parsedDepth32Obj = MiniJson.parse(depth32Obj);
        check("depth 32 object allowed", parsedDepth32Obj instanceof Map);
        check("depth 32 object stringify round-trip", depth32Obj.equals(MiniJson.stringify(parsedDepth32Obj)));
        final String depth33Obj = repeat("{\"a\":", 33) + "1" + repeat("}", 33);
        checkThrows("depth 33 object rejected", new Runnable() {
            public void run() { MiniJson.parse(depth33Obj); }
        });

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
