package local.poyi.handnote;

import java.time.LocalDate;
import java.util.*;
import java.util.regex.*;
import static local.poyi.handnote.StudyJson.*;

/** Read the scalar frontmatter used by ybt-mistakes. No YAML tags, embeds or active Markdown. */
final class StudyNote {
    final String title, summary, prompt, answer, due, status, itemKey, section, mode, correction;
    final int stage, reps, lapses, minutes;
    final double difficulty;
    final boolean valid;
    final List<String[]> memory = new ArrayList<>();
    private static final Pattern FIELD = Pattern.compile("(?m)^([a-zA-Z][a-zA-Z0-9_-]*):[ \\t]*([^\\n]*)$");
    private static final Pattern END = Pattern.compile("(?m)^---[ \\t]*$");
    private static final Pattern SECTION = Pattern.compile("(?m)^##[ \\t]+(.+?)[ \\t]*$");
    private static final Pattern ANSWER = Pattern.compile("(?m)^\\s*(?:#{1,6}\\s*|\\*\\*)?(?:标准答案|参考答案|答案|解析|解答|错因|我的原答|我的做题记录)(?:[ \\t：:＊*]|$)");
    private static final Pattern MEMORY = Pattern.compile("(?ms)^```ybt-cards[ \\t]*\\n(.*?)^```[ \\t]*$");
    private static final Pattern QUESTION_LINE = Pattern.compile("^\\s*-\\s*(?:问|问题|Q)[：:]\\s*(.*)$");
    private static final Pattern ANSWER_LINE = Pattern.compile("^\\s*(?:答|答案|A)[：:]\\s*(.*)$");

    StudyNote(String raw, String fallback, boolean mistake) {
        String source = raw.replaceFirst("^\\uFEFF", "").replace("\r", "").trim();
        Map<String,String> meta = new HashMap<>();
        boolean ok = true;
        if (source.startsWith("---\n")) {
            Matcher end = END.matcher(source);
            if (end.find(4)) {
                Matcher m = FIELD.matcher(source.substring(4, end.start()));
                while (m.find()) {
                    String v = m.group(2).trim();
                    if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
                        try { v = parse(v).getAsString(); }
                        catch (RuntimeException ignored) { v = v.substring(1,v.length()-1); }
                    } else if (v.length() >= 2 && v.startsWith("'") && v.endsWith("'"))
                        v = v.substring(1,v.length()-1).replace("''","'");
                    if (meta.put(m.group(1), v) != null) ok = false;
                }
                source = source.substring(end.end()).trim();
            } else ok = false;
        }
        itemKey = meta.getOrDefault("itemKey", "");
        title = or(meta.getOrDefault(mistake ? "label" : "title", ""), or(meta.getOrDefault("title", ""),fallback));
        section = meta.getOrDefault("section", "");
        status = meta.getOrDefault("status",mistake ? "active" : "");
        correction = meta.getOrDefault("wrongStatus","");
        summary = join(" · ",section,meta.get("topic"),meta.get("summary"));
        mode = "recall".equals(meta.get("reviewMode")) ? "recall" : "redo";
        int stageValue = integer(meta.getOrDefault("stage","0"), -1);
        stage = Math.max(0,Math.min(11,stageValue));
        reps = integer(meta.getOrDefault("reps","0"), -1);
        lapses = integer(meta.getOrDefault("lapses","0"), -1);
        minutes = Math.max(1, Math.min(240,integer(meta.getOrDefault("estMinutes","8"),8)));
        difficulty = Math.max(1, Math.min(5,number(meta.getOrDefault("difficulty","3"),3)));
        String date = meta.getOrDefault("due","");
        Matcher day = Pattern.compile("^(\\d{4})-(\\d{1,2})-(\\d{1,2})").matcher(date);
        if (day.find()) {
            try { date = LocalDate.of(Integer.parseInt(day.group(1)),Integer.parseInt(day.group(2)),Integer.parseInt(day.group(3))).toString(); }
            catch (RuntimeException ignored) { ok = false; }
        }
        due = when(date) == Long.MAX_VALUE ? "" : date;
        valid = ok && stageValue >= 0 && reps >= 0 && lapses >= 0 && (date.isEmpty() || !due.isEmpty());
        if (mistake) {
            Matcher h = SECTION.matcher(source);
            int start = 0, stop = source.length();
            while (h.find()) if (h.group(1).trim().equals("题面")) {
                start = h.end();
                if (h.find()) stop = h.start();
                break;
            }
            Matcher answerHeading = ANSWER.matcher(source).region(start,stop);
            if (answerHeading.find()) stop = answerHeading.start();
            prompt = source.substring(start,stop).trim();
            answer = source.substring(stop).replaceAll("(?m)^##[ \\t]+","").trim();
        } else {
            Matcher block = MEMORY.matcher(source);
            while (block.find()) {
                String[] current = null;
                for (String line : block.group(1).split("\n")) {
                    Matcher q = QUESTION_LINE.matcher(line), a = ANSWER_LINE.matcher(line);
                    if (q.matches()) {
                        current = new String[]{q.group(1).trim(),""};
                        if (!current[0].isEmpty()) memory.add(current);
                    } else if (current != null && a.matches()) current[1] = a.group(1).trim();
                    else if (current != null && !line.trim().startsWith("- ")) current[1] = join("\n",current[1],line);
                }
            }
            prompt = MEMORY.matcher(source).replaceAll("（记忆卡可单独复习）").trim();
            answer = "";
        }
    }
}
