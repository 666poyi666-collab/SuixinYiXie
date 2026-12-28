package local.poyi.handnote;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BooleanSupplier;
import static local.poyi.handnote.SubjectCatalog.*;

/** Produces inert JSON islands on WebView's interception thread. No JavaScript file API. */
final class SubjectWebData {
    interface Read { String get(String path, int limit) throws IOException; }

    private static final int MB = 1024 * 1024;
    private static final String ATLAS_DIR = "生物语文/插件源码/atlas/";
    private static final String MARKER = "<!--SUBJECT_DATA-->";
    private static final Gson JSON = new Gson();
    private final List<InputStream> parts = new ArrayList<>();
    private final Read read, scannedCard;
    private final BooleanSupplier closed;
    private int size;
    private Map<String,String> projected=Collections.emptyMap();
    SubjectWebData projected(Map<String,String> parts){projected=parts;return this;}

    SubjectWebData(Read read, Read scannedCard, BooleanSupplier closed) {
        this.read = read;
        this.scannedCard = scannedCard;
        this.closed = closed;
    }

    private void append(String text) throws IOException {
        if (closed.getAsBoolean()) throw new InterruptedIOException();
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        size += bytes.length;
        if (size > 32 * MB) throw new IOException("学科资料过大");
        parts.add(new ByteArrayInputStream(bytes));
    }

    private void put(String key, String raw) throws IOException {
        if (raw == null) return;
        // Even broken JSON, a Markdown code block, or a literal </script> must stay inert.
        append("<script type=\"application/json\" id=\"sw-" + key + "\">");
        append(raw.replace("<", "\\u003c"));
        append("</script>\n");
    }

    private String read(String name, int mb) throws IOException {
        if (closed.getAsBoolean()) throw new InterruptedIOException();
        String text = read.get(name, mb * MB);
        return text != null && text.startsWith("\ufeff") ? text.substring(1) : text;
    }

    private void optional(String key, String path, int mb, boolean plain) throws IOException {
        String text;
        try { text = read(path, mb); }
        catch (IOException | RuntimeException e) {
            put(key + "-error", "true");
            return;
        }
        if (text != null) put(key, plain ? JSON.toJson(text) : text);
    }

    private void subset(String key, String raw, String... fields) throws IOException {
        if (raw == null) return;
        JsonObject source = StudyJson.parse(raw).getAsJsonObject();
        JsonObject result = new JsonObject();
        for (String field : fields)
            if (source.has(field)) result.add(field, source.get(field));
        put(key, result.toString());
    }

    private void cards(Iterable<Item> items) throws IOException {
        List<String[]> rows = new ArrayList<>();
        int remaining = 6 * MB;
        boolean incomplete = false;
        Set<String> seen = new HashSet<>();
        for (Item item : items) {
            String path = item.path;
            if (!"数学".equals(item.subject) || !"错题".equals(item.kind) ||
                    !SubjectWebPolicy.card(path) || !seen.add(path)) continue;
            if (closed.getAsBoolean()) throw new InterruptedIOException();
            if (rows.size() == 1500 || remaining <= 0) { incomplete = true; break; }
            try {
                String text = scannedCard.get(path, Math.min(StudyJson.MAX_NOTE, remaining));
                remaining -= text.getBytes(StandardCharsets.UTF_8).length;
                rows.add(new String[]{path, text});
            } catch (IOException | RuntimeException e) { incomplete = true; }
        }
        put("cards", JSON.toJson(rows));
        if (incomplete) put("cards-error", "true");
    }

    InputStream page(String html, String subject, SubjectWebPolicy policy, Iterable<Item> items, boolean dark)
            throws IOException {
        int split = html.indexOf(MARKER);
        if (split < 0 || split != html.lastIndexOf(MARKER)) throw new IOException("入口不完整");
        append(html.substring(0, split));
        put("books", JSON.toJson(policy.books));
        put("dark", Boolean.toString(dark));
        switch (subject) {
            case "物理":break;
            case "语文":
                // Shared files contain biology too. Never send it to the Chinese page.
                if(projected.containsKey(CN))put("library",projected.get(CN));
                else subset("library", read(CN, 8), "chinese");
                if(projected.containsKey(STATE))put("state",projected.get(STATE));
                else subset("state", read(STATE, 8), "chinese", "settings", "revision", "schemaVersion", "updatedAt");
                optional("schedule", SCHEDULE, 1, false);
                break;
            case "英语":
                put("library", read(WORDS, 12));
                String ready=projected.getOrDefault(PROGRESS,projected.get(INITIAL));
                if(ready!=null)put("progress",ready);
                else {
                    String progress=read(PROGRESS,8);
                    subset("progress", progress==null?read(INITIAL,8):progress,
                            "progress","logs","settings","referenceSelections","lessonNumber","lessonMarks","recallModel");
                }
                optional("plan", WORD_DIR + "study-plan.json", 3, false);
                optional("reading", EN, 4, false);
                optional("readingState", READING, 2, false);
                break;
            case "数学":
                optional("math", MATH, 5, false);
                cards(items);
                break;
            case "化学":
                optional("chem", CHEM, 6, false);
                optional("course", COURSE, 6, false);
                optional("log", CHEM_LOG, 4, true);
                break;
            case "生物":
                optional("bio", BIO, 6, false);
                optional("shelf", ATLAS_DIR + "shelf.json", 12, false);
                optional("days", ATLAS_DIR + "plan.json", 1, false);
                break;
            default: throw new IOException("无此学科");
        }
        append(html.substring(split + MARKER.length()));
        return new SequenceInputStream(Collections.enumeration(parts));
    }
}
