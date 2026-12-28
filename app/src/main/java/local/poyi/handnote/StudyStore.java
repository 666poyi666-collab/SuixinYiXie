package local.poyi.handnote;

import android.content.ContentResolver;
import android.net.Uri;
import com.google.gson.*;
import org.json.JSONArray;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static local.poyi.handnote.StudyJson.*;
import static local.poyi.handnote.SubjectCatalog.*;

/** One store per scanned tree. Only stats() is intended to run on the main thread. */
final class StudyStore {
    private final SubjectCatalog catalog;
    private final StudyIO io;
    private final StudyJournal journal;
    private final StudyReview review;
    private final StudyDraft drafts;
    private final VaultIndex vault;
    private boolean loaded;

    StudyStore(ContentResolver resolver,Uri tree,VaultIndex index) { this(resolver,tree,index,null); }
    StudyStore(ContentResolver resolver,Uri tree,VaultIndex index,File privateDir) {
        this(index.subjects,new StudyFiles(resolver,tree),privateDir,tree.toString(),index);
    }
    StudyStore(SubjectCatalog catalog,StudyIO io,File privateDir,String scope) {
        this(catalog,io,privateDir,scope,null);
    }
    private StudyStore(SubjectCatalog catalog,StudyIO io,File privateDir,String scope,VaultIndex vault) {
        this.catalog=catalog; this.io=io; this.vault=vault;
        journal=new StudyJournal(io); review=new StudyReview(catalog,journal);
        drafts=new StudyDraft(privateDir,scope);
    }
    synchronized void load() {
        if(loaded) return;
        loaded=true;
        // VaultIndex has a smaller indexing limit. Retry oversized files before finalizing the queue.
        for(String path:INPUTS) {
            if(catalog.versions.containsKey(path) || (vault!=null&&!catalog.errors.contains(path))) continue;
            try {
                String raw=io.read(path,MAX_INDEX);
                if(raw!=null) {
                    catalog.read(path,raw);
                    catalog.errors.remove(path);
                }
            } catch(IOException | RuntimeException error) { problem(path); }
        }
        if(!catalog.versions.containsKey(PROGRESS)&&!catalog.errors.contains(PROGRESS)&&catalog.versions.containsKey(WORDS)) {
            try {
                String initial=io.read(INITIAL,MAX_INDEX);
                if(initial!=null) catalog.read(INITIAL,initial);
            } catch(IOException | RuntimeException error) { problem(PROGRESS); }
        }
        if(catalog.versions.containsKey(PROGRESS)&&catalog.versions.containsKey(WORDS)){
            try{catalog.index.english.weekly(io.read(WEEKLY,2*1024*1024));}
            catch(IOException|RuntimeException invalid){problem(WEEKLY);}
        }
        StudyBiology bio=catalog.index.biology;
        if(catalog.versions.containsKey(ATLAS)) {
            for(String path:bio.sources()) try {
                String input=io.read(path,MAX_NOTE);
                if(input!=null) {
                    bio.source(path,input);
                    catalog.versions.put(path,hash(input));
                }
            } catch(IOException | RuntimeException bad) { problem(path); }
        }
        try { catalog.index.finish(); }
        catch(RuntimeException bad) { problem("学科排期"); }
        loadNotes();
        try { refreshStats(); }
        catch(IOException | RuntimeException error) { problem(StudyJournal.ROOT); }
    }
    private void problem(String key) { if(!catalog.errors.contains(key)) catalog.errors.add(key); }

    private void loadNotes() {
        Map<String,String> studied=new HashMap<>();
        boolean hasNotes=false;
        for(Item item:catalog.groups.get("数学")) if(item.path.startsWith("数学/笔记/")) { hasNotes=true; break; }
        if(!hasNotes) return;
        try {
            String log=io.read(NOTE_LOG,MAX_INDEX);
            if(log!=null) {
                for(String line:log.split("\\r?\\n")) {
                    if(line.trim().isEmpty()) continue;
                    JsonObject row=parse(line).getAsJsonObject();
                    String key=str(row,"note")+"/"+str(row,"card"), date=str(row,"date");
                    if(when(date)!=Long.MAX_VALUE&&date.compareTo(studied.getOrDefault(key,""))>0) studied.put(key,date);
                }
                catalog.versions.put(NOTE_LOG,hash(log));
            }
        } catch(IOException | RuntimeException e) { problem(NOTE_LOG); }
        for(Item item:new ArrayList<>(catalog.groups.get("数学"))) {
            if(!item.path.startsWith("数学/笔记/")||!item.data.type.equals("note")) continue;
            try {
                String raw=vault==null?io.read(item.path,MAX_NOTE):vault.text(item.path,MAX_NOTE);
                if(raw==null) throw new IOException();
                StudyNote note=new StudyNote(raw,item.title,false);
                catalog.versions.put(item.path,hash(raw));
                item.data.mathNote(note);
                for(int n=0;n<note.memory.size();n++) {
                    String[] pair=note.memory.get(n);
                    String key=item.path+"/"+n;
                    SubjectData d=new SubjectData("memory",key,item.path).ledger(NOTE_LOG).content(pair[0],pair[1]);
                    d.meta=fields("index",n,"section",note.section,"title",note.title);
                    String date=studied.get(key);
                    boolean done=day(catalog.clock.millis()).equals(date);
                    d.initial(done?"今日已背":"待复习",done?when(date)+86400000L:0,date!=null);
                    catalog.entry("数学","记忆卡",key,note.title+" · "+(n+1),pair[0],d);
                }
            } catch(IOException | RuntimeException error) { problem(item.path); }
        }
    }

    synchronized StudyCard open(Item item) throws IOException {
        if(!loaded || item==null||!catalog.groups.getOrDefault(item.subject,Collections.emptyList()).contains(item))
            throw new IOException("学科资料已切换，请重新打开");
        SubjectData d=item.data;
        if(note(item.path)) {
            String raw=io.read(item.path,MAX_NOTE);
            if(raw==null) throw new IOException("笔记尚未同步");
            String version=hash(raw), old=catalog.versions.putIfAbsent(item.path,version);
            if(old!=null&&!old.equals(version)) throw new IOException("笔记版本已改变，请重新扫描");
            d.mathNote(new StudyNote(raw,item.title,d.type.equals("math")||d.type.equals("inbox")));
        }
        return review.open(item);
    }
    byte[] image(String name) throws IOException {
        StudyBiology.Picture image=catalog.index.biology.pictures.get(name);
        if(image==null) throw new IOException("图片不在已载入的复习卡中");
        return io.picture(image);
    }
    StudyStats stats() { return journal.stats(); }
    String fingerprint(){return journal.fingerprint();}
    String revision(String subject){return journal.revision(subject);}
    synchronized String pendingActions(String subject){
        ArrayList<StudyJournal.Entry> rows=new ArrayList<>();
        for(String key:journal.keys()){
            SubjectData d=catalog.records.get(key);
            if(d==null||journal.blocked(key))continue;
            for(StudyJournal.Entry e:journal.history(d.key())){
                if(!e.state.equals("applied")&&subject.equals(str(e.event,"subject"))&&
                        str(e.event,"version").equals(review.version(d))&&str(e.event,"base").equals(review.base(d)))
                    rows.add(e);
            }
        }
        rows.sort(Comparator.comparingLong(e->when(str(e.event,"at"))));
        JsonArray projected=new JsonArray();
        for(StudyJournal.Entry e:rows){
            JsonObject event=e.event;
            String action=str(event,"action");
            if(action.equals("note")||action.equals("explain")||action.equals("mistake"))continue;
            JsonObject row=fields("key",e.key,"action",action,"at",str(event,"at"),"label",str(event,"label"),
                    "value",action.equals("paper")?str(event,"text"):"","day",day(when(str(event,"at"))));
            if(e.key.startsWith("word/"))row.add("progress",review.projectedWord(catalog.records.get(e.key)));
            projected.add(row);
        }
        return projected.toString();
    }
    synchronized boolean changedSince(StudyCard card){
        return card!=null&&(journal.blocked(card.item.data.key())||
                !journal.head(card.item.data.key()).equals(card.previous));
    }
    synchronized StudyStats refreshStats() throws IOException {
        try {
            String previous=journal.fingerprint();
            StudyStats result=journal.refresh();
            if(!previous.equals(journal.fingerprint()))review.refresh();
            return result;
        } catch(RuntimeException invalid) { throw new IOException("无法核对学习收件状态"); }
    }

    private void current(StudyCard card) throws IOException {
        if(!review.owns(card)) throw new IOException("学科资料已切换，请重新打开");
        String key=card.item.data.key();
        if(journal.blocked(key)||!journal.head(key).equals(card.previous)) throw new IOException("此卡已有新记录，请重新打开");
    }
    synchronized JSONArray readDraft(StudyCard card) throws IOException {
        current(card); return drafts.read(card,review.attempt(card.item.data));
    }
    synchronized void saveDraft(StudyCard card,JSONArray strokes) throws IOException {
        current(card); drafts.save(card,review.attempt(card.item.data),strokes);
    }
    synchronized JSONArray lastInk(StudyCard card) throws IOException {
        if(!review.owns(card)||!card.item.data.type.equals("math")) throw new IOException("请选择数学错题");
        return StudyDraft.decode(journal.evidence(card.item.data.key()));
    }

    StudyResult save(StudyCard card,StudyAction action,String text,long durationMs) throws IOException {
        return save(card,action,text,durationMs,null);
    }
    private void verify(String path,String expected) throws IOException {
        if(path.isEmpty()) return;
        if(!expected.equals(hash(io.read(path,note(path)?MAX_NOTE:MAX_INDEX))))
            throw new IOException("原资料或进度已改变，请保留输入并重新扫描");
    }
    private static JsonObject parameters(StudyCard card) {
        JsonObject m=card.context, args=new JsonObject();
        for(String name:new String[]{"cardId","wordId","index","code","edition","day","len","itemId","part","label",
                "section","itemKey","cardKey","child","count","round","phase","key","blanks","title","refs"})
            if(m.has(name)) args.add(name,m.get(name));
        return args;
    }
    synchronized StudyResult save(StudyCard card,StudyAction action,String text,long durationMs,JSONArray strokes) throws IOException {
        if(!review.owns(card)||action==null||!card.actions.contains(action)) throw new IOException("操作与当前卡片不符");
        Item item=card.item; SubjectData d=item.data;
        if(catalog.ambiguous.contains(item.path)) throw new IOException("同名资料无法唯一定位");
        String value=text==null?"":text.trim();
        if(action.needsText&&value.isEmpty()) throw new IOException("请先填写内容");
        if(value.length()>8000||value.indexOf('\0')>=0||!StandardCharsets.UTF_8.newEncoder().canEncode(value))
            throw new IOException("内容过长或含无效字符");
        if(action.id.equals("paper")) {
            value=value.toUpperCase(Locale.ROOT).replace("？","?").replaceAll("\\s+","");
            if(value.length()!=num(card.context,"len")||!value.matches("[ABCD?]+")) throw new IOException("请按题数填写 A、B、C、D 或 ?");
        }
        if(durationMs<0||durationMs>86400000L) throw new IOException("计时不在有效范围");
        if(strokes!=null && (!card.canWrite||!action.rating)) throw new IOException("仅数学重做评分可提交笔迹");
        String ink=strokes==null?"":StudyDraft.encode(strokes);
        String intent=hash(fields("action",action.id,"text",value,"ink",hash(ink)).toString());
        refreshStats();
        if(journal.blocked(d.key())) throw new IOException("此卡有冲突，请先核对电脑记录");
        if(!journal.head(d.key()).equals(card.previous)) {
            for(StudyJournal.Entry e:journal.history(d.key())) if(card.previous.equals(e.parent)&&intent.equals(e.intent))
                return new StudyResult(review.open(item),true);
            throw new IOException("此卡已有新记录，请重新打开");
        }
        if(strokes!=null) drafts.verify(card,review.attempt(d));
        if(card.retryBody!=null&&!intent.equals(card.retryIntent)) throw new IOException("上次提交尚未确认，请先重试原操作");
        verify(d.source,card.version);
        if(!d.ledger.equals(d.source)) verify(d.ledger,card.base);
        JsonObject refs=obj(d.meta,"refs");
        for(String path:refs.keySet()) verify(path,str(refs,path));
        if(d.ledger.equals(INITIAL)) verify(PROGRESS,NONE);
        if(card.retryBody==null) {
            JsonObject event=fields("schema",1,"type",d.type,"target",d.id,"previous",card.previous,"intent",intent,
                    "subject",item.subject,"title",item.title,"path",item.path,"page",item.page,
                    "source",d.source,"version",card.version,"ledger",d.ledger,"base",card.base,
                    "action",action.id,"label",action.label,"text",value,"durationMs",durationMs,
                    "at",Instant.ofEpochMilli(catalog.clock.millis()).toString(),"params",parameters(card));
            String raw=event.toString();
            if(strokes!=null&&strokes.length()>0)
                raw=raw.substring(0,raw.length()-1)+",\"ink\":{\"version\":3,\"strokes\":"+ink+"}}";
            if(raw.getBytes(StandardCharsets.UTF_8).length>MAX_EVENT) throw new IOException("提交内容过大");
            card.retryBody=raw; card.retryIntent=intent;
        }
        String digest=hash(card.retryBody);
        io.publish(digest,card.retryBody);
        journal.refresh();
        if(journal.blocked(d.key())||!digest.equals(journal.head(d.key()))) throw new IOException("尚未确认本次提交，请保留输入并核对同步");
        card.retryBody=null;
        return new StudyResult(review.open(item),false);
    }
}
