package local.poyi.handnote;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;

/** Shared wire primitives. File versions are digests of exact UTF-8 bytes, never parsed JSON. */
final class StudyJson {
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    static final String NONE = "-";
    static final int MAX_INDEX = 48 * 1024 * 1024;
    static final int MAX_EVENT = 12 * 1024 * 1024;
    static final int MAX_NOTE = 1024 * 1024;
    static final int MAX_IMAGE = 12 * 1024 * 1024;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    static String hash(String text) {
        if (text == null) return NONE;
        try {
            byte[] sha = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(64);
            for (byte b : sha) out.append(HEX[(b & 255) >> 4]).append(HEX[b & 15]);
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static boolean path(String s) {
        if (s == null || s.isEmpty() || s.length() > 1024 || s.matches("(?s).*[\\\\:#?\\p{Cntrl}].*")) return false;
        for (String p : s.split("/", -1))
            if (p.isEmpty() || p.equals(".") || p.equals("..") || p.endsWith(".") || !p.equals(p.trim())) return false;
        return true;
    }

    static JsonElement parse(String text) {
        try (JsonReader r = new JsonReader(new StringReader(text))) {
            r.setStrictness(Strictness.STRICT);
            JsonElement result = value(r, 0);
            if (r.peek() != JsonToken.END_DOCUMENT) throw new IOException();
            return result;
        } catch (IOException | RuntimeException bad) {
            throw new IllegalArgumentException("学习资料格式错误或含重复字段");
        }
    }

    private static JsonElement value(JsonReader r, int depth) throws IOException {
        if (depth > 64) throw new IOException();
        switch (r.peek()) {
            case BEGIN_OBJECT:
                JsonObject o = new JsonObject();
                r.beginObject();
                while (r.hasNext()) {
                    String key = r.nextName();
                    if (o.has(key)) throw new IOException();
                    o.add(key, value(r, depth + 1));
                }
                r.endObject();
                return o;
            case BEGIN_ARRAY:
                JsonArray a = new JsonArray();
                r.beginArray();
                while (r.hasNext()) a.add(value(r, depth + 1));
                r.endArray();
                return a;
            case STRING: return new JsonPrimitive(r.nextString());
            case NUMBER:
                String number = r.nextString();
                if (number.length() > 128 || !Double.isFinite(Double.parseDouble(number))) throw new IOException();
                return new JsonPrimitive(new BigDecimal(number));
            case BOOLEAN: return new JsonPrimitive(r.nextBoolean());
            case NULL: r.nextNull(); return JsonNull.INSTANCE;
            default: throw new IOException();
        }
    }

    static JsonObject obj(JsonElement e) { return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject(); }
    static JsonObject obj(JsonObject o, String k) { return obj(o.get(k)); }
    static JsonArray list(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
    }
    static String str(JsonElement e) { return e != null && e.isJsonPrimitive() ? e.getAsString() : ""; }
    static String str(JsonObject o, String k) { return str(o.get(k)); }
    static String str(JsonArray a, int i) { return i >= 0 && i < a.size() ? str(a.get(i)) : ""; }
    static String or(String s, String fallback) { return s.isEmpty() ? fallback : s; }
    static boolean yes(JsonObject o, String k) { return "true".equals(str(o, k)); }
    static double number(String s, double fallback) {
        try {
            double n = Double.parseDouble(s);
            if (Double.isFinite(n)) return n;
        } catch (NumberFormatException ignored) {}
        return fallback;
    }
    static int integer(String value, int fallback) {
        try { return Integer.parseInt(value); } catch (NumberFormatException bad) { return fallback; }
    }
    static int num(JsonObject o, String k) { return integer(str(o, k), 0); }
    static long when(String value) {
        if (value.isEmpty()) return Long.MAX_VALUE;
        try {
            if (value.length() == 10) return LocalDate.parse(value).atStartOfDay(ZONE).toInstant().toEpochMilli();
            return Instant.parse(value).toEpochMilli();
        } catch (DateTimeException | ArithmeticException bad) { return Long.MAX_VALUE; }
    }
    static String day(long now) { return Instant.ofEpochMilli(now).atZone(ZONE).toLocalDate().toString(); }
    static String join(String sep, String... parts) {
        StringJoiner join = new StringJoiner(sep);
        for (String p : parts) if (p != null && !p.trim().isEmpty()) join.add(p.trim());
        return join.toString();
    }
    static JsonObject fields(Object... pairs) {
        JsonObject o = new JsonObject();
        for (int i = 0; i < pairs.length; i += 2) {
            String k = (String) pairs[i];
            Object v = pairs[i+1];
            if (v instanceof Number) o.addProperty(k, (Number)v);
            else if (v instanceof Boolean) o.addProperty(k, (Boolean)v);
            else if (v instanceof JsonElement) o.add(k, (JsonElement)v);
            else o.addProperty(k, (String)v);
        }
        return o;
    }
}
