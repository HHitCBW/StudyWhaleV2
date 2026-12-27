package com.whale.studyhelper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 轻量纯 Java JSON 解析与序列化工具（不依赖 Android org.json 桩实现，支持桌面 JVM 单测）。
 */
final class MiniJson {
    static final int MAX_DEPTH = 32;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private MiniJson() {}

    /** 解析任意 JSON 值（Map / List / String / Long / Double / Boolean / null）。 */
    static Object parse(String json) {
        if (json == null) throw new IllegalArgumentException("JSON input is null");
        Parser p = new Parser(json);
        p.skipWs();
        if (p.pos >= p.len) throw new IllegalArgumentException("Empty JSON input");
        Object val = p.readValue(0);
        p.skipWs();
        if (p.pos < p.len) {
            throw new IllegalArgumentException("Trailing content at index " + p.pos);
        }
        return val;
    }

    /** 解析根节点必须为 JSON 对象的字符串。 */
    static Map<String, Object> parseObject(String json) {
        Object val = parse(json);
        if (!(val instanceof Map)) {
            throw new IllegalArgumentException("Expected JSON object");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) val;
        return map;
    }

    /** 将 Map / List / String / Number / Boolean / null 序列化为紧凑 JSON 字符串。 */
    static String stringify(Object val) {
        StringBuilder sb = new StringBuilder();
        writeValue(sb, val, 0);
        return sb.toString();
    }

    static String asString(Map<String, Object> m, String key, String def) {
        if (m == null || key == null) return def;
        Object v = m.get(key);
        if (v instanceof String) return (String) v;
        if (v instanceof Number || v instanceof Boolean) return String.valueOf(v);
        return def;
    }

    static boolean asBool(Map<String, Object> m, String key, boolean def) {
        if (m == null || key == null) return def;
        Object v = m.get(key);
        if (v instanceof Boolean) return ((Boolean) v).booleanValue();
        if (v instanceof String) {
            String s = (String) v;
            if ("true".equalsIgnoreCase(s)) return true;
            if ("false".equalsIgnoreCase(s)) return false;
        }
        return def;
    }

    static double asDouble(Map<String, Object> m, String key, double def) {
        if (m == null || key == null) return def;
        Object v = m.get(key);
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof String) {
            try {
                double d = Double.parseDouble(((String) v).trim());
                if (!Double.isNaN(d) && !Double.isInfinite(d)) return d;
            } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    static long asLong(Map<String, Object> m, String key, long def) {
        if (m == null || key == null) return def;
        Object v = m.get(key);
        if (v instanceof Number) return ((Number) v).longValue();
        if (v instanceof String) {
            try {
                return Long.parseLong(((String) v).trim());
            } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    static List<Object> asList(Map<String, Object> m, String key) {
        if (m == null || key == null) return Collections.emptyList();
        Object v = m.get(key);
        if (v instanceof List) {
            @SuppressWarnings("unchecked")
            List<Object> list = (List<Object>) v;
            return list;
        }
        return Collections.emptyList();
    }

    private static void writeValue(StringBuilder sb, Object val, int depth) {
        if (val == null) {
            sb.append("null");
        } else if (val instanceof Boolean) {
            sb.append(((Boolean) val).booleanValue() ? "true" : "false");
        } else if (val instanceof Number) {
            if (val instanceof Double || val instanceof Float) {
                double d = ((Number) val).doubleValue();
                sb.append(Double.isNaN(d) || Double.isInfinite(d) ? "null" : val.toString());
            } else {
                sb.append(val.toString());
            }
        } else if (val instanceof CharSequence) {
            writeString(sb, val.toString());
        } else if (val instanceof Map) {
            if (depth >= MAX_DEPTH) {
                throw new IllegalArgumentException("Nesting depth exceeds " + MAX_DEPTH);
            }
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) val).entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeString(sb, String.valueOf(e.getKey()));
                sb.append(':');
                writeValue(sb, e.getValue(), depth + 1);
            }
            sb.append('}');
        } else if (val instanceof Collection) {
            if (depth >= MAX_DEPTH) {
                throw new IllegalArgumentException("Nesting depth exceeds " + MAX_DEPTH);
            }
            sb.append('[');
            boolean first = true;
            for (Object item : (Collection<?>) val) {
                if (!first) sb.append(',');
                first = false;
                writeValue(sb, item, depth + 1);
            }
            sb.append(']');
        } else {
            throw new IllegalArgumentException("Unsupported JSON value: " + val.getClass().getName());
        }
    }

    private static void writeString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\u2028': sb.append("\\u2028"); break;
                case '\u2029': sb.append("\\u2029"); break;
                default:
                    if (c < 0x20) {
                        sb.append("\\u00")
                          .append(HEX[(c >>> 4) & 0xf])
                          .append(HEX[c & 0xf]);
                    } else {
                        sb.append(c);
                    }
                    break;
            }
        }
        sb.append('"');
    }

    private static final class Parser {
        private final String s;
        private final int len;
        private int pos;

        Parser(String s) {
            this.s = s;
            this.len = s.length();
        }

        void skipWs() {
            while (pos < len) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        Object readValue(int depth) {
            skipWs();
            if (pos >= len) throw fail("Unexpected end of input");
            char c = s.charAt(pos);
            switch (c) {
                case '{': return readObject(depth + 1);
                case '[': return readArray(depth + 1);
                case '"': return readString();
                case 't': return readLiteral("true", Boolean.TRUE);
                case 'f': return readLiteral("false", Boolean.FALSE);
                case 'n': return readLiteral("null", null);
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return readNumber();
                    throw fail("Unexpected char '" + c + "'");
            }
        }

        private Map<String, Object> readObject(int depth) {
            if (depth > MAX_DEPTH) throw fail("Nesting depth exceeds " + MAX_DEPTH);
            pos++; // skip '{'
            skipWs();
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            if (pos < len && s.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWs();
                if (pos >= len || s.charAt(pos) != '"') throw fail("Expected string key");
                String key = readString();
                skipWs();
                if (pos >= len || s.charAt(pos) != ':') throw fail("Expected ':'");
                pos++;
                map.put(key, readValue(depth));
                skipWs();
                if (pos >= len) throw fail("Unterminated object");
                char next = s.charAt(pos++);
                if (next == '}') return map;
                if (next != ',') throw fail("Expected ',' or '}'");
            }
        }

        private List<Object> readArray(int depth) {
            if (depth > MAX_DEPTH) throw fail("Nesting depth exceeds " + MAX_DEPTH);
            pos++; // skip '['
            skipWs();
            List<Object> list = new ArrayList<Object>();
            if (pos < len && s.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (true) {
                list.add(readValue(depth));
                skipWs();
                if (pos >= len) throw fail("Unterminated array");
                char next = s.charAt(pos++);
                if (next == ']') return list;
                if (next != ',') throw fail("Expected ',' or ']'");
            }
        }

        private String readString() {
            pos++; // skip opening '"'
            StringBuilder sb = new StringBuilder();
            while (pos < len) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c < 0x20) throw fail("Unescaped control character");
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                if (pos >= len) throw fail("Unterminated escape");
                char esc = s.charAt(pos++);
                switch (esc) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (pos + 4 > len) throw fail("Incomplete unicode escape");
                        int code = 0;
                        for (int i = 0; i < 4; i++) {
                            int d = hexVal(s.charAt(pos++));
                            if (d < 0) throw fail("Invalid hex digit in unicode escape");
                            code = (code << 4) | d;
                        }
                        sb.append((char) code);
                        break;
                    default:
                        throw fail("Invalid escape '\\" + esc + "'");
                }
            }
            throw fail("Unterminated string");
        }

        private Object readLiteral(String lit, Object val) {
            if (pos + lit.length() > len || !s.startsWith(lit, pos)) {
                throw fail("Invalid literal");
            }
            pos += lit.length();
            return val;
        }

        private Number readNumber() {
            int start = pos;
            if (s.charAt(pos) == '-') pos++;
            if (pos >= len) throw fail("Invalid number");
            char first = s.charAt(pos);
            if (first == '0') {
                pos++;
                if (pos < len && isDigit(s.charAt(pos))) {
                    throw fail("Leading zero in number");
                }
            } else if (first >= '1' && first <= '9') {
                while (pos < len && isDigit(s.charAt(pos))) pos++;
            } else {
                throw fail("Invalid number");
            }

            boolean isFloat = false;
            if (pos < len && s.charAt(pos) == '.') {
                isFloat = true;
                pos++;
                if (pos >= len || !isDigit(s.charAt(pos))) throw fail("Invalid fraction");
                while (pos < len && isDigit(s.charAt(pos))) pos++;
            }
            if (pos < len && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                isFloat = true;
                pos++;
                if (pos < len && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                if (pos >= len || !isDigit(s.charAt(pos))) throw fail("Invalid exponent");
                while (pos < len && isDigit(s.charAt(pos))) pos++;
            }

            String raw = s.substring(start, pos);
            try {
                if (isFloat) {
                    return Double.valueOf(Double.parseDouble(raw));
                }
                try {
                    return Long.valueOf(Long.parseLong(raw));
                } catch (NumberFormatException overflow) {
                    return Double.valueOf(Double.parseDouble(raw));
                }
            } catch (NumberFormatException e) {
                throw fail("Invalid number '" + raw + "'");
            }
        }

        private IllegalArgumentException fail(String msg) {
            return new IllegalArgumentException(msg + " at index " + pos);
        }

        private static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }

        private static int hexVal(char c) {
            if (c >= '0' && c <= '9') return c - '0';
            if (c >= 'a' && c <= 'f') return 10 + (c - 'a');
            if (c >= 'A' && c <= 'F') return 10 + (c - 'A');
            return -1;
        }
    }
}
