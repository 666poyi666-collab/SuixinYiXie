package local.poyi.handnote;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static local.poyi.handnote.SubjectCatalog.*;
import static local.poyi.handnote.SubjectWebPolicy.*;

/** Standalone JVM test. No Android runtime, real documents or device. */
public final class SubjectWebTest {
    private static final String M = "数学/示例.pdf";
    private static final String CARD = "数学/错题/cards/样本/代数重做.md";
    private static final String MARKER = "<!--SUBJECT_DATA-->";
    private static final String SCHEME = "sxxy-subject://pdf/";
    private static int checks;

    private static void check(boolean ok) {
        checks++;
        if (!ok) throw new AssertionError("Failed check " + checks);
    }

    private static void policy() {
        for (String s : SUBJECTS) check(code(s) != null);
        check(code(null) == null && code("未知") == null);
        check(book("数学", M));
        check(book("英语", "英语/背单词/阅读练习/A.pdf"));
        check(book("生物", "生物语文/人教版教材/教材.pdf"));
        check(book("生物", "生物语文/A-示例.pdf"));
        check(!book("生物", "生物语文/学习数据/A.pdf"));
        check(!book("语文", "语文/讲义.pdf"));
        check(!book("英语", "英语/其他/A.pdf"));
        for (String tail : Arrays.asList("../私有.pdf","x//a.pdf",".data/q.pdf","x.md","x.pdf.ink",
                "x%2fy.pdf","x\\a.pdf","x.pdf#q","q?.pdf","a.sync-conflict-1.pdf","x\u202e.pdf",
                "dir/\n.pdf"," file.pdf","file:/A.pdf")) check(!book("数学", "数学/" + tail));
        check("marks".equals(mathGroup("标记","数学/错题/marks/知识点.md")));
        check("inbox".equals(mathGroup("收件箱","数学/错题/inbox/候选.md")));
        check(mathGroup("标记","数学/错题/inbox/候选.md")==null);
        check(mathGroup("错题","数学/错题/cards/.data/x.md")==null);
        check("notes".equals(mathGroup("笔记","数学/笔记/笔记.md")));
        check(mathGroup("笔记","数学/笔记/素材/笔记.md")==null);
        check(mathGroup("记忆卡","数学/笔记/笔记.md")==null);
        check(mathGroup("收件箱","数学/错题/inbox/x.sync-conflict-test.md")==null);
        check(refresh("sxxy-subject://refresh/",START,true,true,"GET"));
        check(!refresh("sxxy-subject://refresh/",ORIGIN,true,true,"GET"));
        check(!refresh("sxxy-subject://refresh/",START,true,false,"GET"));
        check(!refresh("sxxy-subject://refresh/",START,false,true,"GET"));
        check(!refresh("sxxy-subject://refresh/",START,true,true,"POST"));
        SubjectWebPolicy mathPolicy=new SubjectWebPolicy("数学",Arrays.asList(M,"化学/非当前科.pdf"));
        check(mathPolicy.context("数学题卡",M,2,3).equals("{\"entry\":\"数学题卡\",\"reader\":{\"index\":0,\"p\":2,\"total\":3}}"));
        check(!mathPolicy.context("数学题卡","化学/非当前科.pdf",2,3).contains("reader"));
        check(!mathPolicy.context("数学题卡",M,4,3).contains("reader"));
        check(!mathPolicy.context("数学题卡",M,0,3).contains("reader"));
        check(!mathPolicy.context("</script>",M,1,3).contains("<"));
        check(card(CARD));
        check(card("数学/错题/cards/示例.md"));
        for (String path : Arrays.asList("数学/笔记/cards/x.md","数学/错题/cards/../x.md","数学/错题/cards/README.md",
                "数学/错题/cards/sub/README.md","数学/错题/cards/.data/x.md","数学/错题/cards/sub/.hidden.md",
                "数学/错题/cards/sub/x.md.ink","数学/错题/cards/sub/x.sync-conflict-test.md",
                "数学/错题/inbox/x.md","数学/错题/marks/x.md")) check(!card(path));

        check("index.html".equals(resource("数学", START, "GET", true)));
        check("app.js".equals(resource("英语", ORIGIN+"app.js", "GET", false)));
        check("app.css".equals(resource("生物", ORIGIN+"app.css", "GET", false)));
        check(resource("数学", START, "GET", false) == null);
        check(resource("数学", START, "POST", true) == null);
        String font = ORIGIN+"formula/dist/fonts/KaTeX_Main-Regular.woff2";
        check(resource("数学", font, "GET", false) != null);
        check(resource("化学", font, "GET", false) == null);
        check(resource("数学", font, "GET", true) == null);
        for (String url : Arrays.asList(ORIGIN+"../app.js", ORIGIN+"app.js?v=1", ORIGIN+"app.js#fragment",
                ORIGIN+"formula/dist/fonts/../a.woff2", ORIGIN+"formula/dist/contrib/unknown.js",
                "https://other.invalid/app.js","file:///a","content://a/b","data:text/html,x")) {
            check(resource("数学", url, "GET", true) == null);
            check(resource("数学", url, "GET", false) == null);
        }
        SubjectWebPolicy p = new SubjectWebPolicy("数学", Arrays.asList(M, "生物/示例.pdf", CARD));
        check(p.books.equals(Collections.singletonList(M)));
        String link = SCHEME+"0/2/250000/1000000";
        Target t = p.request(link, START, true, true, "GET");
        check(t != null && M.equals(t.path) && t.page == 2 && t.x == 250000 && t.y == 1000000);
        check(p.request(SCHEME+"0/1", START, true, true, "GET").x == -1);
        check(p.request(link, START, false, true, "GET") == null);
        check(p.request(link, START, true, false, "GET") == null);
        check(p.request(link, START, true, true, "POST") == null);
        check(p.request(link, ORIGIN, true, true, "GET") == null);
        check(p.request(link, null, true, true, "GET") == null);
        for (String tail : Arrays.asList("1/1","00/1","0/0","0/-3","0/1000000","0/1/1","0/1/0/1000001",
                "0/1?file=a","0/1#b","0/1/../2","0/%32","0/1/","0/1\n","-1/2"))
            check(p.request(SCHEME+tail, START, true, true, "GET") == null);
    }

    private static Item item(String subject, String path) {
        return new Item(subject, "错题", "", "", "", path, 0, -1, -1, "");
    }

    private static String page(String subject, Map<String,String> files, Set<String> expected,
                               List<Item> notes) throws IOException {
        Set<String> reads = new HashSet<>();
        SubjectWebData data = new SubjectWebData((path,limit) -> {
            check(reads.add(path) && expected.contains(path) && limit > 0);
            if (files.containsKey(path) && files.get(path) == null) throw new IOException("synthetic");
            return files.get(path);
        }, (path,limit) -> {
            check(CARD.equals(path) && reads.add(path) && limit <= StudyJson.MAX_NOTE);
            return "## 题面\n</script><script>window.injected=true</script>";
        }, () -> false);
        SubjectWebPolicy p = new SubjectWebPolicy(subject, Arrays.asList(M, "化学/示例.pdf"));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream in = data.page("a"+MARKER+"z",subject,p,notes,true)) {
            byte[] b = new byte[128];
            for (int n; (n = in.read(b)) != -1;) bytes.write(b,0,n);
        }
        String html = bytes.toString(StandardCharsets.UTF_8.name());
        check(reads.equals(expected));
        check(html.startsWith("a<script") && html.endsWith("z") && !html.contains(MARKER));
        check(html.contains("id=\"sw-dark\">true") && !html.contains("<script>"));
        check(!html.contains("discard-me"));
        return html;
    }

    private static Set<String> paths(String... values) {
        return new HashSet<>(Arrays.asList(values));
    }

    private static void data() throws IOException {
        Map<String,String> files = new HashMap<>();
        List<Item> none = Collections.emptyList();
        files.put(CN, "\ufeff{\"chinese\":{\"items\":[]},\"biology\":\"discard-me\"}");
        files.put(STATE, "{\"chinese\":{},\"settings\":{},\"account\":\"discard-me\"}");
        files.put(SCHEDULE,null);
        check(page("语文",files,paths(CN,STATE,SCHEDULE),none).contains("sw-schedule-error"));
        files.put(INITIAL,"{\"progress\":{},\"sessions\":{\"x\":\"discard-me\"}}");
        files.put(WORDS,"{\"data\":\"</script><script>\"}");
        Set<String> en = paths(WORDS,PROGRESS,INITIAL,WORD_DIR+"study-plan.json",EN,READING);
        check(page("英语",files,en,none).contains("sw-progress"));
        files.put(PROGRESS,files.get(INITIAL));
        en.remove(INITIAL);
        check(!page("英语",files,en,none).contains(M));
        files.put(CHEM_LOG,"{\"line\":\"</script><script>\"}\n");
        check(page("化学",files,paths(CHEM,COURSE,CHEM_LOG),none).contains("sw-log"));
        String atlas = "生物语文/插件源码/atlas/";
        check(!page("生物",files,paths(BIO,atlas+"plan.json",atlas+"shelf.json"),none).contains(M));
        String math = page("数学",files,paths(MATH,CARD,"数学/错题/.data/reviews.jsonl"),Arrays.asList(item("数学",CARD),
                new Item("数学","笔记","","","","数学/错题/cards/样本/非错题.md",0,-1,-1,""),
                item("数学",CARD),item("数学","数学/笔记/示例.md"),item("生物","数学/错题/cards/其他.md")));
        check(math.contains(CARD) && math.contains("题面") && math.contains(M));
        for(String subject:Arrays.asList("数学","生物","化学")){
            Set<String> remaining=subject.equals("数学")?paths(MATH):subject.equals("生物")?paths(BIO):paths(CHEM,COURSE);
            SubjectWebData picker=new SubjectWebData((path,limit)->{
                check(remaining.remove(path));return "{}";
            },(path,limit)->{throw new AssertionError("no note reads allowed");},()->false);
            InputStream input=picker.jump(MARKER,subject,new SubjectWebPolicy(subject,paths(M)),false);
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            for(int b;(b=input.read())>=0;)out.write(b);
            input.close();
            String html=out.toString(StandardCharsets.UTF_8.name());
            check(remaining.isEmpty()&&html.contains("sw-floating")&&!html.contains("sx-host"));
            check(!html.contains("sw-cards")&&!html.contains("sw-pending")&&!html.contains("sw-reviews"));
        }
        for (String html : Arrays.asList("",MARKER+MARKER,MARKER)) {
            SubjectWebData source = new SubjectWebData((path,limit)->{throw new AssertionError();},
                    (path,limit)->{throw new AssertionError();},()->html.equals(MARKER));
            try {
                source.page(html,"数学",new SubjectWebPolicy("数学",paths()),none,false);
                throw new AssertionError("Missing rejection of a broken or cancelled page");
            } catch (IOException expected) { check(true); }
        }
    }

    public static void main(String[] args) throws IOException {
        policy();
        data();
        System.out.println("SubjectWeb policy and data OK: "+checks+" checks");
    }
}
