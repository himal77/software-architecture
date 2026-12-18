package com.tradewind.ch14;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Parser for FLAT JSON objects whose values are strings or integers (all a JWT header/payload needs here).
 * Deliberately tiny: the JDK has no JSON parser, and pulling in a library just for the chapter would hide
 * the point. In production use a vetted library; never hand-roll this for real traffic.
 */
final class MiniJson {
    private final String s;
    private int i;

    private MiniJson(String s) { this.s = s; }

    static Map<String, Object> parse(String json) {
        var p = new MiniJson(json);
        var m = p.object();
        p.ws();
        if (p.i != p.s.length()) throw new IllegalArgumentException("trailing characters");
        return m;
    }

    static String write(Map<String, ?> map) {
        var sb = new StringBuilder("{");
        boolean first = true;
        for (var e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(quote(e.getKey())).append(':');
            if (e.getValue() instanceof Number n) sb.append(n.longValue());
            else sb.append(quote(String.valueOf(e.getValue())));
        }
        return sb.append('}').toString();
    }

    private static String quote(String v) {
        var sb = new StringBuilder("\"");
        for (char c : v.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }

    private Map<String, Object> object() {
        ws();
        expect('{');
        var m = new LinkedHashMap<String, Object>();
        ws();
        if (peek() == '}') { i++; return m; }
        while (true) {
            ws();
            String k = string();
            ws();
            expect(':');
            ws();
            // Duplicate keys are a classic parser-differential attack; reject instead of "last wins".
            if (m.put(k, value()) != null) throw new IllegalArgumentException("duplicate key " + k);
            ws();
            if (peek() == ',') { i++; continue; }
            expect('}');
            return m;
        }
    }

    private Object value() {
        char c = peek();
        if (c == '"') return string();
        if (c == '-' || Character.isDigit(c)) {
            int st = i++;
            while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            return Long.parseLong(s.substring(st, i));
        }
        throw new IllegalArgumentException("unsupported value at " + i);
    }

    private String string() {
        expect('"');
        var sb = new StringBuilder();
        while (true) {
            if (i >= s.length()) throw new IllegalArgumentException("unterminated string");
            char c = s.charAt(i++);
            if (c == '"') return sb.toString();
            if (c == '\\') {
                char n = s.charAt(i++);
                switch (n) {
                    case '"', '\\', '/' -> sb.append(n);
                    case 'n' -> sb.append('\n');
                    case 'u' -> { sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; }
                    default -> throw new IllegalArgumentException("bad escape");
                }
            } else sb.append(c);
        }
    }

    private void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
    private char peek() { if (i >= s.length()) throw new IllegalArgumentException("unexpected end"); return s.charAt(i); }
    private void expect(char c) { if (peek() != c) throw new IllegalArgumentException("expected " + c + " at " + i); i++; }
}
