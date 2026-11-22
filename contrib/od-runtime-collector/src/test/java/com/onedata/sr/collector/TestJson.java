// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A strict JSON reader for the tests (objects keep their key order) and the loaders of the captured samples:
 * the platform runtime events (platform-runtime-events/) and the K0 audit captures (k0-audit/).
 */
final class TestJson {
    private final String s;
    private int i;

    private TestJson(String s) {
        this.s = s;
    }

    static Object parse(String text) {
        TestJson p = new TestJson(text);
        p.ws();
        Object v = p.value();
        p.ws();
        Assertions.assertEquals(text.length(), p.i, "trailing characters in " + text);
        return v;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(String text) {
        Object v = parse(text);
        Assertions.assertTrue(v instanceof Map, "not an object: " + text);
        return (Map<String, Object>) v;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> obj(Object v) {
        Assertions.assertTrue(v instanceof Map, "not an object: " + v);
        return (Map<String, Object>) v;
    }

    private void ws() {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
    }

    private Object value() {
        char c = s.charAt(i);
        if (c == '{') {
            Map<String, Object> m = new LinkedHashMap<>();
            i++;
            ws();
            if (s.charAt(i) == '}') {
                i++;
                return m;
            }
            while (true) {
                ws();
                String k = string();
                ws();
                Assertions.assertEquals(':', s.charAt(i++));
                ws();
                Assertions.assertFalse(m.containsKey(k), "duplicate key " + k);
                m.put(k, value());
                ws();
                char d = s.charAt(i++);
                if (d == '}') {
                    return m;
                }
                Assertions.assertEquals(',', d);
            }
        }
        if (c == '[') {
            List<Object> l = new ArrayList<>();
            i++;
            ws();
            if (s.charAt(i) == ']') {
                i++;
                return l;
            }
            while (true) {
                ws();
                l.add(value());
                ws();
                char d = s.charAt(i++);
                if (d == ']') {
                    return l;
                }
                Assertions.assertEquals(',', d);
            }
        }
        if (c == '"') {
            return string();
        }
        if (s.startsWith("true", i)) {
            i += 4;
            return Boolean.TRUE;
        }
        if (s.startsWith("false", i)) {
            i += 5;
            return Boolean.FALSE;
        }
        if (s.startsWith("null", i)) {
            i += 4;
            return null;
        }
        int start = i;
        while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) {
            i++;
        }
        String n = s.substring(start, i);
        Assertions.assertFalse(n.isEmpty(), "bad value at " + start + " in " + s);
        if (n.contains(".") || n.contains("e") || n.contains("E")) {
            return Double.parseDouble(n);
        }
        return Long.parseLong(n);
    }

    private String string() {
        Assertions.assertEquals('"', s.charAt(i++));
        StringBuilder b = new StringBuilder();
        while (true) {
            char c = s.charAt(i++);
            if (c == '"') {
                return b.toString();
            }
            if (c == '\\') {
                char e = s.charAt(i++);
                switch (e) {
                    case 'n':
                        b.append('\n');
                        break;
                    case 't':
                        b.append('\t');
                        break;
                    case 'r':
                        b.append('\r');
                        break;
                    case 'u':
                        b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default:
                        b.append(e);
                }
            } else {
                Assertions.assertTrue(c >= 0x20, "control character in a string");
                b.append(c);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------- samples

    static List<String> lines(String resource) throws IOException {
        InputStream in = TestJson.class.getClassLoader().getResourceAsStream(resource);
        Assertions.assertNotNull(in, "test resource " + resource);
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                out.add(line);
            }
        }
        return out;
    }

    static String sha256(String resource) throws IOException, NoSuchAlgorithmException {
        InputStream in = TestJson.class.getClassLoader().getResourceAsStream(resource);
        Assertions.assertNotNull(in, "test resource " + resource);
        try (InputStream s = in) {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.readAllBytes()));
        }
    }

    /** Line {@code n} (1-based) of a platform sample file, as an object. */
    static Map<String, Object> platformEvent(String file, int n) throws IOException {
        return object(lines("platform-runtime-events/" + file).get(n - 1));
    }

    /** The K0a/K0b AFTER_QUERY capture whose queryId (the StarRocks one) is {@code srQueryId}. */
    static AuditFacts audit(String file, String srQueryId) throws IOException {
        for (String line : lines("k0-audit/" + file)) {
            Map<String, Object> m = object(line);
            if (srQueryId.equals(m.get("queryId"))) {
                AuditFacts a = new AuditFacts();
                a.queryId = (String) m.get("queryId");
                a.customQueryId = (String) m.get("customQueryId");
                a.user = (String) m.get("user");
                a.authorizedUser = (String) m.get("authorizedUser");
                a.state = (String) m.get("state");
                a.queryTimeMs = (Long) m.get("queryTime");
                a.querySource = "EXTERNAL";
                return a;
            }
        }
        Assertions.fail("no audit capture " + srQueryId + " in " + file);
        return null;
    }
}
