package local.poyi.handnote;

import com.google.gson.*;
import org.json.JSONArray;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static local.poyi.handnote.StudyJson.*;
import static local.poyi.handnote.SubjectCatalog.*;
import static org.junit.Assert.*;

public class StudyStoreTest {
    @Rule public TemporaryFolder privateDir=new TemporaryFolder();
    static final long NOW=Instant.parse("2026-10-10T04:00:00Z").toEpochMilli();
    static final String PATH="数学/错题/cards/单测/练习.md";
    static final String NOTE="---\nitemKey: x\nlabel: 测试题\nstatus: active\ndue: 2026-10-09\nstage: 2\nreps: 2\ndifficulty: 3\n---\n## 题面\n问\n## 标准答案\n答案甲";
    static final String INK="[{\"id\":\"sample-1\",\"t\":\"pen\",\"c\":\"#101010\",\"w\":2,\"engine\":2,\"input\":2,\"pressure\":true,\"p\":[[0.2,0.3,0.7,0],[0.3,0.31,0.5,10]]}]";
    static class Memory implements StudyIO {
        final Map<String,String> data=new LinkedHashMap<>();
        boolean interrupt;
        int writes,reads;
        public String stamp(String p) { return hash(data.get(p)); }
        public String read(String p,int limit) throws IOException {
            reads++;
            String raw=data.get(p);
            if(raw!=null&&raw.getBytes(StandardCharsets.UTF_8).length>limit) throw new IOException();
            return raw;
        }
        public void publish(String id,String raw) throws IOException {
            String key=StudyJournal.OUT+"/"+id+".json";
            assertEquals(id,hash(raw));
            if(data.containsKey(key)) assertEquals(raw,data.get(key));
            else { data.put(key,raw); writes++; }
            if(interrupt){ interrupt=false; throw new IOException("模拟回读中断"); }
        }
        public List<String> list(String folder) {
            List<String> files=new ArrayList<>();
            for(String path:data.keySet()) if(path.startsWith(folder+"/")) files.add(path.substring(folder.length()+1));
            Collections.reverse(files); return files;
        }
        public byte[] picture(StudyBiology.Picture p){ return new byte[]{(byte)p.masks.size()}; }
        String digest(){ return list(StudyJournal.OUT).get(0).substring(0,64); }
        void receipt(String status,String digest,String event) {
            data.put(StudyJournal.ACK+"/"+digest+"."+status+".json",fields("schema",1,"status",status,"event",event,
                    "at","2026-10-10T05:00:00Z").toString());
        }
    }
    final Memory io=new Memory();
    SubjectCatalog c;
    StudyStore store;

    static StudyAction action(StudyCard card,String id){
        return card.actions.stream().filter(a->a.id.equals(id)).findFirst().orElseThrow(()->new AssertionError(card.item.kind+" · "+id));
    }
    void load(){
        c=new SubjectCatalog(Clock.fixed(Instant.ofEpochMilli(NOW),ZONE));
        for(String path:io.data.keySet()) if(SubjectCatalog.note(path)) {
            String raw=io.data.get(path);
            c.noteEntry(path,path.startsWith("数学/错题/")?new StudyNote(raw.substring(0,Math.min(raw.length(),2048)),path,true):null);
        }
        store=new StudyStore(c,io,privateDir.getRoot(),"demo");
        store.load();
    }
    StudyCard card(String subject,String kind,String search)throws IOException {
        List<Item> found=c.filter(subject,kind,search,"",0);
        assertFalse(subject+" "+kind+" "+search,found.isEmpty());
        return store.open(found.get(0));
    }
    StudyCard math()throws IOException { return card("数学","错题",""); }
    @Before public void setup(){ io.data.put(PATH,NOTE); load(); }

    @Test public void mathCardCacheIsBoundedAndChangesAreRejected()throws Exception{
        byte[] data=NOTE.getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(data,VaultIndex.cardSnapshot(new ByteArrayInputStream(data),data.length));
        assertNull(VaultIndex.cardSnapshot(new ByteArrayInputStream(data),data.length-1));
        c.versions.put(PATH,hash(NOTE));
        io.data.put(PATH,NOTE+" changed");
        assertThrows(IOException.class,this::math);
        assertEquals(0,io.writes);
    }
    @Test public void webActionsAreScopedAndCannotReplay()throws Exception{
        StudyPortal math=new StudyPortal("数学",c,store);
        StudyPortal en=new StudyPortal("英语",c,store);
        org.json.JSONObject open=new org.json.JSONObject().put("op","open").put("key","math/"+PATH);
        assertThrows(IOException.class,()->en.handle(open));
        int handle=math.handle(open).getInt("handle");
        org.json.JSONObject send=new org.json.JSONObject().put("op","submit").put("handle",handle);
        assertThrows(IOException.class,()->math.handle(send.put("action","segment:ok")));
        assertTrue(math.handle(send.put("action","rate:3")).getBoolean("saved"));
        assertThrows(IOException.class,()->math.handle(send));
        assertEquals(1,io.writes);
        assertEquals("[]",store.pendingActions("英语"));
        assertTrue(store.pendingActions("数学").contains("rate:3"));
        assertEquals(NOTE,io.data.get(PATH));
    }
    @Test public void weeklyLessonParsesJsonOnlyAndRetainsSourceVersion()throws Exception{
        io.data.put(WORDS,"{\"cards\":[],\"words\":{}}");
        io.data.put(PROGRESS,"{\"progress\":{},\"logs\":[]}");
        io.data.put(WEEKLY,"dummy();\nconst YGWeekly = {\"lessons\":[{\"no\":1,\"items\":[{\"word\":\"sample\",\"type\":0}]}]};\n");
        load();
        StudyPortal portal=new StudyPortal("英语",c,store);
        int h=portal.handle(new org.json.JSONObject().put("op","open").put("key","weekly/1/0")).getInt("handle");
        portal.handle(new org.json.JSONObject().put("op","submit").put("handle",h).put("action","rate:2"));
        JsonObject e=parse(io.data.get(StudyJournal.OUT+"/"+io.digest()+".json")).getAsJsonObject();
        assertEquals(hash(io.data.get(WEEKLY)),str(e,"version"));
        assertEquals("sample",str(e,"title"));
        assertEquals(1,num(obj(e,"params"),"day"));
        assertTrue(store.pendingActions("英语").contains("weekly/1/0"));
    }
    @Test public void watchSourcesAndReceiptsButNotCachesOrDeviceReports(){
        assertTrue(StudyJournal.watches(StudyJournal.OUT+"/sample.json"));
        assertTrue(StudyJournal.watches(StudyJournal.ACK+"/sample.received.json"));
        assertTrue(StudyJournal.watches(NOTE_LOG));
        assertTrue(StudyJournal.watches(INITIAL));
        assertTrue(StudyJournal.watches(WEEKLY));
        assertFalse(StudyJournal.watches(".obsidian/plugins/other/main.js"));
        assertTrue(StudyJournal.watches(StudyAtlasSource.COURSE));
        assertFalse(StudyJournal.watches("随心一写/设备/heartbeat.json"));
        assertFalse(StudyJournal.watches("随心一写/学习收件/已收/report.md"));
        assertFalse(StudyJournal.watchDirectory(".obsidian"));
        assertTrue(StudyJournal.watchDirectory("数学/笔记/.data"));
    }
    @Test public void secondTabletSeesSubmissionWithoutReopeningVaultAndCannotDoubleRate() throws Exception {
        StudyStore first=store;
        StudyCard original=math();
        load();
        StudyCard opened=math();
        String before=store.fingerprint();
        first.save(original,action(original,"rate:3"),"",1200);
        assertEquals(0,store.stats().total);
        store.refreshStats();
        assertNotEquals(before,store.fingerprint());
        assertTrue(store.changedSince(opened));
        assertEquals(1,store.stats().pending);
        assertThrows(IOException.class,()->store.save(opened,action(opened,"rate:1"),"",800));
        assertEquals(1,io.writes);
        String one=store.fingerprint();
        io.receipt("received",io.digest(),io.digest());
        store.refreshStats();
        assertNotEquals(one,store.fingerprint());
        assertEquals(1,store.stats().received);
        assertEquals(0,store.stats().applied);
        assertEquals(1,io.writes);
        assertFalse(store.changedSince(math()));
    }

    @Test public void draftIsPrivateAndGradeCreatesEvidenceExactlyOnce() throws Exception {
        StudyCard a=math(), stale=math();
        assertTrue(a.canWrite); assertEquals("问",a.prompt); assertTrue(a.answer.contains("答案甲"));
        assertEquals(0,store.readDraft(a).length()); store.readDraft(stale);
        JSONArray ink=new JSONArray(INK);
        store.saveDraft(a,ink);
        assertThrows(IOException.class,()->store.saveDraft(stale,new JSONArray()));
        assertEquals(1,io.data.size());
        load(); a=math(); assertEquals(1,store.readDraft(a).length());
        StudyAction grade=action(a,"rate:1");
        StudyResult r=store.save(a,grade,"",1000,ink);
        assertFalse(r.duplicate);
        assertTrue(store.save(a,grade,"",1001,ink).duplicate);
        assertEquals(1,store.stats().pending); assertEquals(1,io.writes);
        assertEquals(0,store.readDraft(r.card).length());
        assertEquals("sample-1",store.lastInk(r.card).getJSONObject(0).getString("id"));
        assertEquals("2026-10-11",str(r.card.context,"due"));
        assertEquals(3,num(r.card.context,"reps"));
        assertEquals(NOTE,io.data.get(PATH));
        StudyCard done=store.save(r.card,action(r.card,"correct"),"",0).card;
        assertEquals("corrected",str(done.context,"correction"));
        assertEquals(3,num(done.context,"reps"));
        load(); assertEquals(1,store.lastInk(math()).length());
        assertEquals(2,store.stats().pending);
    }
    @Test public void lostReadbackAndConflictingActions() throws Exception {
        StudyCard first=math(), second=math(); io.interrupt=true;
        assertThrows(IOException.class,()->store.save(first,action(first,"rate:3"),"",0));
        assertTrue(store.save(first,action(first,"rate:3"),"",1500).duplicate);
        assertThrows(IOException.class,()->store.save(second,action(second,"rate:2"),"",0));
        assertEquals(1,io.writes);
        String id=io.digest();
        io.receipt("received",id,"other"); assertEquals(1,store.refreshStats().invalid);
        io.receipt("received",id,id); assertEquals(1,store.refreshStats().received);
        io.receipt("applied",id,id); assertEquals(1,store.refreshStats().applied);
        assertEquals(0,store.stats().pending);
        io.data.put(StudyJournal.OUT+"/conflict.json","{}"); assertEquals(1,store.refreshStats().invalid);
    }
    @Test public void neverWriteOnStaleSourceOrInvalidDraft() throws Exception {
        StudyCard a=math();
        assertThrows(IOException.class,()->store.saveDraft(a,new JSONArray()));
        store.readDraft(a);
        JSONArray two=new JSONArray(INK); two.put(two.getJSONObject(0));
        assertThrows(IOException.class,()->store.saveDraft(a,two));
        assertThrows(IOException.class,()->store.save(a,action(a,"note")," ",0));
        assertThrows(IOException.class,()->store.save(a,action(math(),"rate:3"),"",0));
        io.data.put(PATH,NOTE+" changed");
        assertThrows(IOException.class,()->store.save(a,action(a,"rate:3"),"",0));
        assertEquals(0,io.writes);
    }
    @Test public void refreshRechecksChangedSubmissionsAndReceiptsOnly() throws Exception {
        StudyCard card=math();
        store.save(card,action(card,"rate:3"),"",0);
        String id=io.digest();
        io.receipt("received",id,id);
        assertEquals(1,store.refreshStats().received);
        io.reads=0;
        assertEquals(1,store.refreshStats().received); assertEquals(0,io.reads);
        io.receipt("received",id,"different");
        assertEquals(1,store.refreshStats().invalid); assertEquals(1,io.reads);
        assertEquals(0,store.stats().received);
        io.data.put(StudyJournal.OUT+"/"+id+".json","{}");
        assertThrows(IOException.class,store::refreshStats);
    }
    @Test public void forkDoesNotPickLastWriter() throws Exception {
        StudyCard a=math();
        store.save(a,action(a,"rate:3"),"",0);
        String raw=io.data.get(StudyJournal.OUT+"/"+io.digest()+".json").replace("rate:3","rate:4");
        io.data.put(StudyJournal.OUT+"/"+hash(raw)+".json",raw);
        assertEquals(2,store.refreshStats().conflicts);
        assertTrue(math().actions.isEmpty());
        assertEquals(0,store.stats().pending);
    }
    @Test public void protectsDuplicateFieldsAndDates() throws Exception {
        assertThrows(IllegalArgumentException.class,()->parse("{\"key\":1,\"key\":2}"));
        assertFalse(path("a/../b.pdf")); assertFalse(path("a\\b.pdf"));
        assertEquals("题干",new StudyNote("题干\n## 解析\n秘密","标题",true).prompt);
        assertEquals("题干",new StudyNote("## 题面\n题干\n答案：秘密","标题",true).prompt);
        assertFalse(new StudyNote("---\ndue: 2026-02-31\n---\n## 题面\n正文","标题",true).valid);
    }

    @Test public void wordRoundsAndStudyDay() {
        long day=Instant.parse("2026-10-09T19:59:00Z").toEpochMilli();
        JsonObject first=StudyEnglish.answer(new JsonObject(),2,day);
        assertFalse(yes(first,"finished")); assertEquals(1,num(first,"testMode"));
        JsonObject end=StudyEnglish.answer(obj(first,"progress"),3,day);
        assertEquals(2,num(end,"rating")); assertEquals("20261014",str(obj(end,"progress"),"reviewDate"));
        assertEquals("20261016",str(obj(StudyEnglish.answer(new JsonObject(),3,day+60000),"progress"),"reviewDate"));
        assertEquals(0,num(obj(end,"progress"),"r1"));
    }
    @Test public void invalidReadingEditionAndBrokenLogAreNotNewProgress() throws Exception {
        io.data.put(EN,"{\"edition\":\"a\",\"start\":1,\"days\":[[0]],\"lv\":[1],\"all\":[[\"word\",\"词\"]]}");
        io.data.put(READING,"{\"edition\":\"b\",\"day\":1,\"days\":{}}");
        io.data.put(CHEM_LOG,"{\"kind\":\"problem\"}\n");
        load();
        assertTrue(card("英语","阅读词汇","").actions.isEmpty());
        assertTrue(c.errors.contains(CHEM_LOG)); assertTrue(c.errors.contains(READING));
    }

    @Test public void atlasOnlyParsesKnownLiteralsAndKeepsLocalEdits() throws Exception {
        assertThrows(IllegalArgumentException.class,()->StudyAtlasSource.literal("export const rows = doWork();","rows"));
        assertThrows(IllegalArgumentException.class,()->StudyAtlasSource.literal("export const rows = [\u0060x\u0060];","rows"));
        assertThrows(IllegalArgumentException.class,()->StudyAtlasSource.literal("export const rows = {a:1,a:2};","rows"));
        io.data.put(ATLAS,"{\"version\":1,\"edits\":{\"b\":\"保留[编辑]\"},\"studyCards\":["+
                "{\"name\":\"单测\",\"key\":\"card\",\"map\":\"jj36\",\"ids\":[\"b\"],\"heads\":[\"h\"]}]}");
        io.data.put(StudyAtlasSource.COURSE,"export const rows = [['b',0,'行','旧[正文]']];\nexport const text = {};");
        load();
        assertTrue(card("生物","整卡","").actions.isEmpty());
        io.data.put(StudyAtlasSource.MANUSCRIPT,"export const labels = [['h','',0,0,0,'标\\n题',0],];");
        load();
        StudyCard a=card("生物","整卡","");
        assertTrue(a.answer.contains("标题 · 标题"));
        assertTrue(a.answer.contains("保留编辑"));
        assertFalse(a.prompt.contains("编辑"));
        assertEquals(2,num(a.context,"count"));
        io.data.put(StudyAtlasSource.MANUSCRIPT,io.data.get(StudyAtlasSource.MANUSCRIPT)+"\n");
        assertThrows(IOException.class,()->store.save(a,action(a,"rate:3"),"",0));
        assertEquals(0,io.writes);
    }

    @Test public void dependentStateRetriesAfterLargeLibrary() throws Exception {
        SubjectCatalog catalog=new SubjectCatalog();
        catalog.errors.add(CN);
        io.data.put(CN,"{\"chinese\":{\"items\":[{\"id\":\"x\",\"title\":\"篇目\",\"text\":\"正文\"}]}}");
        io.data.put(STATE,"{\"chinese\":{\"schedules\":{\"x\":{\"state\":2,\"due\":\"2026-10-09\"}}}}");
        assertThrows(IllegalStateException.class,()->catalog.read(STATE,io.data.get(STATE)));
        catalog.errors.add(STATE);
        StudyStore second=new StudyStore(catalog,io,null,"other");
        second.load();
        assertTrue(catalog.errors.isEmpty());
        assertEquals(1,catalog.filter("语文","已记录","","",0).size());
    }

    @Test public void staticCourseLiteralCompatibility() throws IOException {
        String dir=System.getProperty("study.atlas","");
        if(dir.isEmpty()) dir=System.getProperty("study.sample","").isEmpty()?"":
                Paths.get(System.getProperty("study.sample"),StudyAtlasSource.BASE).toString();
        Assume.assumeFalse(dir.isEmpty());
        Path root=Paths.get(dir);
        assertFalse(StudyAtlasSource.rows(readModule(root,"course.local.mjs")).isEmpty());
        assertFalse(StudyAtlasSource.labels(readModule(root,"manuscript.mjs")).isEmpty());
        assertFalse(StudyAtlasSource.questions(readModule(root,"questions.local.mjs")).isEmpty());
    }
    private static String readModule(Path root,String file) throws IOException {
        return new String(Files.readAllBytes(root.resolve(file)),StandardCharsets.UTF_8);
    }

    /** Optional cross-runtime integration. Reads only a generated fixture and writes new submissions to a fresh directory. */
    @Test public void sixSubjectFixtureAndExport() throws Exception {
        String sample=System.getProperty("study.sample","");
        Assume.assumeFalse(sample.isEmpty());
        io.data.clear(); Path root=Paths.get(sample);
        try(java.util.stream.Stream<Path> paths=Files.walk(root)) {
            for(Path p:(Iterable<Path>)paths.filter(Files::isRegularFile)::iterator) {
                String rel=root.relativize(p).toString().replace('\\','/');
                if(!rel.endsWith(".pdf")&&!rel.endsWith(".png")) io.data.put(rel,new String(Files.readAllBytes(p),StandardCharsets.UTF_8));
            }
        }
        Map<String,String> before=new HashMap<>(io.data);
        load(); assertEquals(Collections.emptyList(),c.errors);
        assertEquals(2,c.filter("数学","错题","","",0).size());
        assertEquals(1,c.filter("数学","本页","","数学/样本讲义.pdf",3).size());
        assertEquals(2,c.filter("英语","单词","","",0).size());
        assertEquals(2,c.filter("语文","待复习","","",0).size());
        StudyCard a=card("数学","错题","代数重做");
        store.readDraft(a);
        store.save(a,action(a,"rate:1"),"",60000,new JSONArray(INK));
        submit("数学","错题","代数重做","correct","");
        submit("数学","记忆卡","分母","rate:3","");
        submit("数学","题卡","101","mistake","测试错因");
        submit("数学","标记","","mark-done","");
        submit("物理","笔记","","note","记录样本笔记");
        submit("语文","篇目","合成短篇","rate:3","");
        assertTrue(card("语文","篇目","合成短篇").status.contains("再练"));
        submit("语文","篇目","合成短篇","rate:3","");
        submit("语文","分段","第 1 段","segment:ok","");
        assertEquals("否。",card("生物","错题","").answer);
        assertEquals(2,num(card("生物","整卡","").context,"count"));
        assertEquals(1,num(card("生物","加练","").context,"count"));
        submit("生物","错题","","answer","否");
        submit("生物","错题","","result:0","");
        submit("生物","整卡","","rate:3","");
        submit("生物","加练","","rate:2","");
        StudyCard bio=card("生物","遮挡","");
        assertEquals(1,store.image(bio.image)[0]); assertEquals(0,store.image(bio.answerImage)[0]);
        submit("生物","遮挡","","rate:4","");
        assertTrue(card("化学","轮次","").status.contains("已听"));
        submit("化学","轮次","","retell:1","");
        submit("化学","轮次","","rate:3","");
        submit("化学","练习","2 mol","result:2","");
        submit("英语","单词","growth","rate:2","");
        submit("英语","单词","growth","rate:3","");
        submit("英语","阅读词汇","grow","rate:3","");
        submit("英语","阅读答题","","paper","A b ？");
        for(String p:before.keySet()) assertEquals(before.get(p),io.data.get(p));
        assertEquals(21,store.stats().pending);
        String out=System.getProperty("study.export","");
        if(!out.isEmpty()) {
            Path folder=Paths.get(out);
            Files.createDirectory(folder);
            for(String name:io.list(StudyJournal.OUT))
                Files.write(folder.resolve(name),io.data.get(StudyJournal.OUT+"/"+name).getBytes(StandardCharsets.UTF_8),StandardOpenOption.CREATE_NEW);
        }
    }
    private void submit(String subject,String kind,String query,String operation,String input) throws Exception {
        StudyCard card=card(subject,kind,query);
        store.save(card,action(card,operation),input,0);
    }
}
