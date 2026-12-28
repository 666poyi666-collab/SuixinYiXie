package local.poyi.handnote;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One immutable subject and one scanned PDF list per WebView. Never accept a path from HTML. */
final class SubjectWebPolicy {
    static final String ORIGIN = "https://subject.invalid/";
    static final String START = ORIGIN + "index.html";
    private static final Pattern PDF = Pattern.compile(
            "sxxy-subject://pdf/(0|[1-9][0-9]{0,5})/([1-9][0-9]{0,5})(?:/(0|[1-9][0-9]{0,6})/(0|[1-9][0-9]{0,6}))?");

    static String code(String subject) {
        if ("语文".equals(subject)) return "zh";
        if ("数学".equals(subject)) return "math";
        if ("英语".equals(subject)) return "en";
        if ("化学".equals(subject)) return "chem";
        if ("生物".equals(subject)) return "bio";
        if ("物理".equals(subject)) return "physics";
        return null;
    }

    static String resource(String subject, String url, String method, boolean main) {
        if (!"GET".equals(method)) return null;
        if (main) return START.equals(url) ? "index.html" : null;
        if ((ORIGIN + "app.js").equals(url)) return "app.js";
        if ((ORIGIN + "app.css").equals(url)) return "app.css";
        // Shared with the native formula viewer. No other subject can request these assets.
        if ("数学".equals(subject) && url != null && url.startsWith(ORIGIN + "formula/dist/")) {
            String path = url.substring(ORIGIN.length());
            if (path.equals("formula/dist/katex.min.js") || path.equals("formula/dist/katex.min.css")
                    || path.equals("formula/dist/contrib/auto-render.min.js")
                    || path.matches("formula/dist/fonts/KaTeX_[A-Za-z0-9_-]{1,48}\\.woff2")) return path;
        }
        return null;
    }

    static boolean visiblePath(String path) {
        if (path == null || path.isEmpty() || path.length() > 1024 ||
                path.matches("(?s).*[\\\\:#?%\\p{Cntrl}\\u202a-\\u202e\\u2066-\\u2069].*")) return false;
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.startsWith(".") || part.endsWith(".") ||
                    !part.equals(part.trim()) || part.contains(".sync-conflict-")) return false;
        }
        return true;
    }

    static boolean card(String path) {
        String base = "数学/错题/cards/";
        // ybt stores cards under cards/<section>/ as well as directly under cards/.
        // The caller only supplies paths from the already scanned native mistake list.
        return visiblePath(path) && path.startsWith(base) && path.endsWith(".md")
                && !path.endsWith("README.md");
    }

    static String mathGroup(String kind,String path) {
        if ("错题".equals(kind)&&card(path))return "cards";
        if (!visiblePath(path)||!path.endsWith(".md")||path.endsWith("README.md"))return null;
        if ("笔记".equals(kind)&&path.startsWith("数学/笔记/")&&!path.startsWith("数学/笔记/素材/"))return "notes";
        if ("标记".equals(kind)&&path.startsWith("数学/错题/marks/"))return "marks";
        if ("收件箱".equals(kind)&&path.startsWith("数学/错题/inbox/"))return "inbox";
        return null;
    }

    static boolean book(String subject, String path) {
        if (code(subject) == null || "语文".equals(subject) || !visiblePath(path) ||
                !path.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf")) return false;
        if ("英语".equals(subject)) return path.startsWith("英语/背单词/阅读练习/");
        if ("生物".equals(subject) && path.startsWith("生物语文/")) {
            return path.startsWith("生物语文/生物题库/") || path.startsWith("生物语文/人教版教材/") ||
                    path.matches("生物语文/[A-Z][0-9]?( 原书|-)[^/]+\\.pdf");
        }
        return path.startsWith(subject + "/");
    }

    final List<String> books;
    SubjectWebPolicy(String subject, Iterable<String> resolved) {
        List<String> paths = new ArrayList<>();
        for (String path : resolved) if (book(subject, path)) paths.add(path);
        Collections.sort(paths);
        books = Collections.unmodifiableList(paths);
    }

    // Pass an index in the same filtered list as outbound links, never a file name.
    String context(String entry, String path, int page, int count) {
        int index=books.indexOf(path);
        String name=entry!=null&&entry.matches("[一-龥]{1,12}")?entry:"";
        String reader=index>=0&&page>0&&page<=count&&count<=999999?
                ",\"reader\":{\"index\":"+index+",\"p\":"+page+",\"total\":"+count+"}":"";
        return "{\"entry\":\""+name+"\""+reader+"}";
    }

    static final class Target {
        final String path;
        final int page, x, y;
        Target(String path, int page, int x, int y) {
            this.path = path;
            this.page = page;
            this.x = x;
            this.y = y;
        }
    }

    static boolean refresh(String url,String from,boolean main,boolean gesture,String method){
        return main&&gesture&&"GET".equals(method)&&START.equals(from)&&"sxxy-subject://refresh/".equals(url);
    }

    Target request(String url, String from, boolean main, boolean gesture, String method) {
        if (!main || !gesture || !"GET".equals(method) || !START.equals(from) ||
                url == null || url.length() > 96) return null;
        Matcher match = PDF.matcher(url);
        if (!match.matches()) return null;
        int index = Integer.parseInt(match.group(1));
        int page = Integer.parseInt(match.group(2));
        int x = match.group(3) == null ? -1 : Integer.parseInt(match.group(3));
        int y = match.group(4) == null ? -1 : Integer.parseInt(match.group(4));
        if (index >= books.size() || x > 1000000 || y > 1000000) return null;
        return new Target(books.get(index), page, x, y);
    }
}
