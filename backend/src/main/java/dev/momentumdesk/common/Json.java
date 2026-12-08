package dev.momentumdesk.common;

import io.micronaut.json.tree.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

/** Null-tolerant helpers for reading third-party JSON trees. */
public final class Json {
    private Json() {}

    public static JsonNode at(JsonNode n, String field) {
        if (n == null || !n.isObject()) return null;
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v;
    }

    public static String text(JsonNode n, String field) {
        JsonNode v = at(n, field);
        return v == null ? null : v.coerceStringValue();
    }

    public static double dbl(JsonNode n, String field) {
        JsonNode v = at(n, field);
        if (v == null) return Double.NaN;
        if (v.isNumber()) return v.getDoubleValue();
        try { return Double.parseDouble(v.coerceStringValue().replace(",", "")); } catch (Exception e) { return Double.NaN; }
    }

    public static long lng(JsonNode n, String field) {
        double d = dbl(n, field);
        return Double.isNaN(d) ? 0L : (long) d;
    }

    public static boolean bool(JsonNode n, String field) {
        JsonNode v = at(n, field);
        return v != null && (v.isBoolean() ? v.getBooleanValue() : "true".equalsIgnoreCase(v.coerceStringValue()));
    }

    public static BigDecimal dec(JsonNode n, String field) {
        double d = dbl(n, field);
        return Double.isNaN(d) ? null : BigDecimal.valueOf(d);
    }

    public static Instant time(JsonNode n, String field) {
        String s = text(n, field);
        if (s == null || s.isBlank()) return null;
        try { return Instant.parse(s); } catch (Exception e) { return null; }
    }

    /** Array elements (empty for null / non-array). */
    public static List<JsonNode> items(JsonNode n) {
        if (n == null || !n.isArray()) return List.of();
        return StreamSupport.stream(n.values().spliterator(), false).toList();
    }

    public static List<JsonNode> items(JsonNode n, String field) {
        return items(at(n, field));
    }

    public static Iterable<Map.Entry<String, JsonNode>> fields(JsonNode n) {
        return n == null || !n.isObject() ? List.of() : n.entries();
    }
}
