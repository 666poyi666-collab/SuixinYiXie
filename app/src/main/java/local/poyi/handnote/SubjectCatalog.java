package local.poyi.handnote;

import com.google.gson.*;
import java.time.Clock;
import java.util.*;
import static local.poyi.handnote.StudyJson.*;

/** Pure, read-only catalog. UI filters consult immutable status snapshots. */
final class SubjectCatalog {
    static final String[] SUBJECTS={"语文","数学","英语","物理","化学","生物"};
    static final String BASE="生物语文/插件源码/src/chem/", DATA="生物语文/学习数据/", WORD_DIR="英语/背单词/data/";
    static final String MATH=BASE+"math.local.json", CHEM=BASE+"jumps.local.json", BIO=BASE+"biology.local.json",
            COURSE=BASE+"course.local.json", CHEM_LOG=DATA+"化学学习/练习记录.jsonl",
            CN=DATA+"library.json", SCHEDULE=DATA+"语文安排.json", STATE=DATA+"state.json",
            ATLAS=DATA+"生物学习/导图与复习.json", COACH=DATA+"生物学习/共学索引.json",
            WORDS=WORD_DIR+"library.json", EN=WORD_DIR+"reading-pack.json", PROGRESS=WORD_DIR+"progress.json",
            INITIAL=WORD_DIR+"initial-state.json", READING=WORD_DIR+"reading-progress.json",
            NOTE_LOG="数学/笔记/.data/note-reviews.jsonl";
    static final String WEEKLY=".obsidian/plugins/yigou-words/main.js";
    static final List<String> INPUTS=Collections.unmodifiableList(Arrays.asList(MATH,CHEM,BIO,COURSE,CHEM_LOG,
            CN,STATE,SCHEDULE,ATLAS,COACH,WORDS,PROGRESS,EN,READING));
    static final class Item {
        final String subject,kind,key,title,detail,path,text,query;
        final int page;
        final double x,y;
        final SubjectData data;
        Item(String subject,String kind,String key,String title,String detail,String path,int page,double x,double y,String text) {
            this(subject,kind,key,title,detail,path,page,x,y,text,new SubjectData("document",path,""));
        }
        Item(String subject,String kind,String key,String title,String detail,String path,int page,double x,double y,
             String text,SubjectData data) {
            this.subject=subject; this.kind=kind; this.key=key; this.title=title; this.detail=detail;
            this.path=path; this.page=page; this.x=x; this.y=y; this.text=text; this.data=data;
            query=(key+" "+title+" "+detail+" "+path+" "+text).toLowerCase(Locale.ROOT);
        }
    }
    final Map<String,List<Item>> groups=new LinkedHashMap<>();
    final Map<String,PdfEntry> books=new HashMap<>();
    final Set<String> ambiguous=new HashSet<>();
    final List<String> errors=new ArrayList<>();
    // Prepare only the public fields of the shared files while the index already has a parse tree.
    final Map<String,String> webParts=new HashMap<>();
    private void webPart(String path,JsonObject source,String... fields){
        JsonObject copy=new JsonObject();
        for(String field:fields)if(source.has(field))copy.add(field,source.get(field));
        String part=copy.toString();
        if(part.length()<=8*1024*1024)webParts.put(path,part);
    }
    final Map<String,String> versions=new HashMap<>();
    final Map<String,SubjectData> records=new HashMap<>();
    final SubjectDataIndex index=new SubjectDataIndex(this);
    final Clock clock;
    SubjectCatalog(){ this(Clock.systemUTC()); }
    SubjectCatalog(Clock clock) { this.clock=clock; for(String s:SUBJECTS) groups.put(s,new ArrayList<>()); }

    static String classify(String path) {
        for(String s:SUBJECTS) if(path.startsWith(s+"/")) return s;
        if(path.startsWith("生物语文/") && (path.contains("生物题库/") || path.contains("人教版教材/") ||
                path.matches("生物语文/[A-Z][0-9]?( 原书|-).*"))) return "生物";
        return "";
    }
    void documents(List<PdfEntry> entries) {
        for(PdfEntry e:entries) {
            if(!path(e.path)) continue;
            if(books.put(e.path,e)!=null) { ambiguous.add(e.path); continue; }
            String s=classify(e.path);
            if(!s.isEmpty()) add(new Item(s,"讲义","",e.title,e.path,e.path,0,-1,-1,""));
        }
    }
    PdfEntry resolve(String path) { return ambiguous.contains(path)?null:books.get(path); }
    String subject(String path) {
        String choice="";
        for(Map.Entry<String,List<Item>> group:groups.entrySet()) {
            for(Item i:group.getValue()) if(i.page>0 && (i.path.equals(path)||resolve(path)!=null&&resolve(i.path)==resolve(path))) {
                if(!choice.isEmpty() && !choice.equals(group.getKey())) return "";
                choice=group.getKey(); break;
            }
        }
        return choice.isEmpty()?classify(path):choice;
    }
    void add(Item i) {
        SubjectData old=records.putIfAbsent(i.data.key(),i.data);
        if(old!=null && old!=i.data) {
            old.issue=i.data.issue="有重复来源，暂不能提交";
            if(!errors.contains(i.data.source)) errors.add(i.data.source);
        }
        groups.get(i.subject).add(i);
    }
    void entry(String s,String kind,String key,String title,String detail,SubjectData d) {
        add(new Item(s,kind,key,title,detail,"",0,-1,-1,or(d.answer,d.prompt),d));
    }
    static boolean note(String p) {
        return path(p) && p.endsWith(".md") && (p.startsWith("数学/笔记/") || p.startsWith("数学/错题/")
                || p.startsWith("物理/物理笔记/")) && !p.endsWith("README.md") &&
                !p.contains(".sync-conflict-") && !p.contains("/.data/");
    }
    void noteEntry(String path) { noteEntry(path,null); }
    void noteEntry(String path,StudyNote note) {
        if(!note(path)) return;
        boolean inbox=path.startsWith("数学/错题/inbox/"), mark=path.startsWith("数学/错题/marks/");
        boolean math=path.startsWith("数学/错题/")&&!inbox&&!mark;
        if(math && note!=null && "archived".equals(note.status)) return;
        String kind=inbox?"收件箱":mark?"标记":math?"错题":"笔记";
        String title=note==null?path.substring(path.lastIndexOf('/')+1,path.length()-3):note.title;
        String detail=note!=null&&!note.summary.isEmpty()?note.summary:path;
        SubjectData d=new SubjectData(math?"math":inbox?"inbox":mark?"mark":"note",path,path);
        d.mathNote(note);
        add(new Item(classify(path),kind,note==null?"":note.itemKey,title,detail,path,0,-1,-1,"",d));
    }
    void read(String path,String raw) {
        String version=hash(raw);
        if(version.equals(versions.get(path))) return;
        if(versions.containsKey(path)) throw new IllegalStateException("请重新扫描，不能混用资料版本");
        // A large parent file can have failed the first 8 MiB pass in VaultIndex.
        // Let StudyStore retry its dependants in the same order after that parent.
        if(((path.equals(STATE)||path.equals(SCHEDULE))&&errors.contains(CN)) ||
           (path.equals(SCHEDULE)&&errors.contains(STATE)) || (path.equals(CHEM_LOG)&&errors.contains(COURSE)) ||
           ((path.equals(PROGRESS)||path.equals(EN))&&errors.contains(WORDS)) ||
           (path.equals(READING)&&errors.contains(EN))) throw new IllegalStateException("等待基础索引");
        if(path.equals(CHEM_LOG)) index.chemLog(raw);
        else if(path.equals(SCHEDULE)) index.schedule(parse(raw).getAsJsonArray());
        else {
            JsonObject o=parse(raw).getAsJsonObject();
            if(path.equals(MATH)) math(o);
            else if(path.equals(CHEM)||path.equals(BIO)) jumps(path,o);
            else index.read(path,o);
            if(path.equals(CN))webPart(path,o,"chinese");
            if(path.equals(STATE))webPart(path,o,"chinese","settings","revision","schemaVersion","updatedAt");
            if(path.equals(PROGRESS)||path.equals(INITIAL))
                webPart(path,o,"progress","logs","settings","referenceSelections","lessonNumber","lessonMarks","recallModel");
        }
        versions.put(path,version);
    }
    private void math(JsonObject book) {
        JsonObject items=book.getAsJsonObject("items");
        Map<String,String> blocks=new HashMap<>();
        for(JsonElement block:list(book,"rows")) {
            JsonObject b=obj(block);
            for(JsonElement group:list(b,"groups")) for(JsonElement k:list(obj(group),"keys")) {
                String label=join(" · ",str(b,"chapter"),str(b,"title"),str(obj(group),"name"));
                blocks.put(str(k),label);
                for(JsonElement alt:list(obj(items,str(k)),"also")) blocks.putIfAbsent(str(alt),label);
            }
        }
        for(String key:items.keySet()) {
            JsonObject t=obj(items,key);
            target("数学","题卡",key,join(" · ",str(t,"topic"),str(t,"scope"),blocks.get(key)),t,
                    new SubjectData("math-pdf",key,MATH));
        }
    }
    private void jumps(String path,JsonObject book) {
        boolean chem=path.equals(CHEM);
        for(JsonElement el:book.getAsJsonArray("rows")) {
            JsonObject row=obj(el);
            String rid=str(row,"id"), no=str(row,"no");
            String topic=join(" · ",str(row,"course"),no.isEmpty()?"":"第"+no+"轮",str(row,"lesson"),str(row,"topic"),str(row,"blocks"));
            for(String phase:new String[]{"do","learn"}) {
                int i=0;
                for(JsonElement ref:list(row,phase)) {
                    JsonObject t=obj(ref);
                    String key=str(t,"key");
                    SubjectData d=new SubjectData(chem?"chem-pdf":"bio-pdf",rid+"/"+phase+"/"+i++,path);
                    d.meta=fields("round",rid,"phase",phase,"key",key);
                    target(chem?"化学":"生物",phase.equals("do")?"题卡":"学习",join(" ",rid,key),topic,t,d);
                }
            }
        }
    }
    private void target(String s,String kind,String key,String topic,JsonObject t,SubjectData d) {
        String p=str(t,"path"), text=str(t,"text");
        int n=num(t,"p");
        String title=or(join("  ",str(t,"g"),str(t,"t")),key);
        d.hint=join(" · ",str(t,"tag"),str(t,"tip"),str(t,"basis"),str(t,"replay"));
        if(p.isEmpty() && !text.isEmpty()) {
            entry(s,kind,key,title,topic,d.content(text,"")); return;
        }
        if(!path(p) || !p.toLowerCase(Locale.ROOT).endsWith(".pdf") || n<1) return;
        JsonArray a=list(t,"anchor");
        double x=number(str(a,0),-1),y=number(str(a,1),-1);
        if(x<0 || x>1 || y<0 || y>1) x=y=-1;
        d.span=yes(t,"span");
        String printed=str(t,"printed");
        String desc=join(" · ",topic,"PDF "+n+(d.span?"–"+(n+1):""),printed.isEmpty() || printed.equals(""+n)?"":"书本 "+printed);
        d.content(join("\n",desc,text),str(t,"reference"));
        add(new Item(s,kind,key,title,desc,p,n,x,y,"",d));
    }
    List<String> kinds(String subject) {
        Set<String> result=new LinkedHashSet<>();
        result.add("全部"); result.add("待复习"); result.add("已记录");
        for(Item i:groups.getOrDefault(subject,Collections.emptyList())) result.add(i.kind);
        return new ArrayList<>(result);
    }
    String status(Item item) {
        SubjectData d=item.data;
        if(!d.issue.isEmpty()) return d.issue;
        return d.status.label;
    }
    List<Item> filter(String subject,String kind,String query,String path,int page) {
        String q=query.trim().toLowerCase(Locale.ROOT);
        String[] terms=q.split("\\s+");
        boolean review=kind.equals("待复习"), logged=kind.equals("已记录");
        long now=clock.millis();
        List<Item> hits=new ArrayList<>();
        Set<String> found=review||logged?new HashSet<>():null;
        outer: for(Item item:groups.getOrDefault(subject,Collections.emptyList())) {
            if(kind.equals("本页")) {
                if(!item.path.equals(path)||page<1||(item.page!=page&&!(item.data.span && item.page+1==page))) continue;
            } else if(review) {
                if(item.data.status.due>now || !item.data.issue.isEmpty()) continue;
            } else if(logged) {
                if(!item.data.status.recorded) continue;
            } else if(!kind.equals("全部")&&!kind.equals(item.kind)) continue;
            for(String term:terms) if(!item.query.contains(term)) continue outer;
            if(found==null||found.add(item.data.key())) hits.add(item);
        }
        String number="第"+q+"题";
        if(q.matches("[0-9]+")&&subject.equals("数学")&&hits.stream().anyMatch(i->i.key.equals(q)||i.title.contains(number)))
            hits.removeIf(i->!i.key.equals(q)&&!i.title.contains(number));
        if(review) {
            // Capture comparator keys once. Submissions can finish on the scanner thread during a UI search.
            Map<Item,Double> rank=new IdentityHashMap<>();
            for(Item i:hits) {
                SubjectData.Status st=i.data.status;
                rank.put(i,st.due-st.priority*86400000d/2.2);
            }
            hits.sort(Comparator.comparingDouble(rank::get));
        } else hits.sort(Comparator.comparingInt((Item i)->{
            boolean missing=i.page>0 && resolve(i.path)==null;
            int match=!q.isEmpty()&&(i.key.equalsIgnoreCase(q)||i.title.equalsIgnoreCase(q))?0:
                    !q.isEmpty()&&i.title.contains(number)?1:2;
            return match*2+(missing?1:0);
        }));
        return hits;
    }
}
