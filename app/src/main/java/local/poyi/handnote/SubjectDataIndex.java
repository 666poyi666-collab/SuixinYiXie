package local.poyi.handnote;

import com.google.gson.*;
import java.util.*;
import java.util.regex.*;
import static local.poyi.handnote.SubjectCatalog.*;
import static local.poyi.handnote.StudyJson.*;

/** Adapters for the shared Chinese/biology library and the chemistry course. */
final class SubjectDataIndex {
    final SubjectCatalog c;
    final StudyBiology biology;
    final StudyEnglish english;
    final Map<String,Item> poems=new LinkedHashMap<>();
    final Map<String,List<String>> plans=new HashMap<>();
    private String volume="";
    private int maxNew=3;
    private final Set<String> started=new HashSet<>(), assigned=new HashSet<>();
    private static final Pattern HAN=Pattern.compile("[\\u3400-\\u9fff\\uf900-\\ufaff〇]");
    private static final Pattern SENTENCE=Pattern.compile("[^。！？]+[。！？]?[”’]?");
    private static final Pattern BLANK=Pattern.compile("【([^【】]+)】");
    SubjectDataIndex(SubjectCatalog catalog) {
        c=catalog; biology=new StudyBiology(c); english=new StudyEnglish(c);
    }
    void read(String path,JsonObject o) {
        switch(path) {
            case CN:
                chinese(o); biology.library(o); break;
            case STATE:
                chineseState(o); biology.state(o); break;
            case ATLAS: biology.atlas(o); break;
            case COACH: biology.coach(o); break;
            case COURSE: chemistry(o); break;
            case WORDS: english.words(o); break;
            case PROGRESS: case INITIAL: english.progress(o); break;
            case EN: english.reading(o); break;
            case READING: english.readingState(o); break;
            default: throw new IllegalArgumentException();
        }
    }
    void finish() {
        if(!c.versions.containsKey(SCHEDULE)) planToday(null);
        biology.finish();
        english.finish();
    }
    private void chinese(JsonObject root) {
        for(JsonElement e:list(obj(root,"chinese"),"items")) {
            JsonObject o=obj(e);
            String id=str(o,"id"), title=str(o,"title"), text=str(o,"text");
            String detail=join(" · ",str(o,"author"),str(o,"volume"));
            if(id.isEmpty()||text.isEmpty()||title.isEmpty()) { c.errors.add(CN); continue; }
            SubjectData d=new SubjectData("zh",id,CN).ledger(STATE)
                    .content(join("\n",detail,"请先独立背诵，再展开原文核对。"),text);
            d.meta=fields("volume",str(o,"volume"),"chars",num(o,"chars"),"state",0);
            Item i=new Item("语文","篇目",id,title,detail,"",0,-1,-1,text,d);
            c.add(i); poems.put(id,i);
            if(han(text)<250) continue;
            String[] blocks=text.trim().split("\\r?\\n\\s*\\r?\\n");
            if(blocks.length==1) {
                List<String> pieces=new ArrayList<>();
                Matcher m=SENTENCE.matcher(blocks[0]);
                while(m.find()) {
                    String s=m.group(); int n=pieces.size();
                    if(n==0||han(pieces.get(n-1))+han(s)>130) pieces.add(s);
                    else pieces.set(n-1,pieces.get(n-1)+s);
                }
                if(!String.join("",pieces).equals(blocks[0])) continue;
                blocks=pieces.toArray(new String[0]);
            }
            if(blocks.length<2) continue;
            int[] ends=new int[blocks.length];
            for(int k=0;k<blocks.length;k++) ends[k]=k+1;
            if(title.equals("琵琶行（并序）")&&blocks.length==45) ends=new int[]{1,8,16,21,24,31,39,45};
            int from=1;
            for(int to:ends) {
                String label=from==to?"第 "+from+" 段":"第 "+from+"–"+to+" 组";
                String part=from+"-"+to;
                SubjectData seg=new SubjectData("segment",id+"/"+part,CN).ledger(STATE);
                seg.meta=fields("itemId",id,"part",part,"label",label);
                seg.content("分段背诵，核对本段后再自评。",String.join("\n\n",Arrays.copyOfRange(blocks,from-1,to)));
                seg.hint="分段加练不改变整篇排期";
                c.entry("语文","分段",id,title+" · "+label,detail,seg);
                from=to+1;
            }
        }
    }
    static int han(String text) {
        int n=0; Matcher m=HAN.matcher(text);
        while(m.find()) n++;
        return n;
    }
    private void chineseState(JsonObject state) {
        JsonObject settings=obj(state,"settings"), zh=obj(state,"chinese"), schedules=obj(zh,"schedules");
        volume=str(settings,"activeChineseVolume");
        maxNew=integer(str(settings,"chineseMaxPerDay"),3);
        String today=day(c.clock.millis());
        for(Item i:poems.values()) {
            SubjectData d=i.data;
            JsonObject s=obj(schedules,i.key);
            int st=num(s,"state");
            String due=str(s,"due");
            if(!s.has("state") || st<0 || st>3 || (st!=0 && when(due)==Long.MAX_VALUE)) {
                d.issue="背诵排期缺失或无效"; continue;
            }
            d.meta.addProperty("state",st);
            boolean dueNow=st!=0 && when(due)<=c.clock.millis();
            d.initial(st==0?"待初背":st==1||st==3?"继续背诵":dueNow?"到期":day(when(due))+" 复习",
                    inScope(d)&&st!=0?when(due):Long.MAX_VALUE,st!=0);
            JsonObject notes=obj(obj(zh,"notes"),i.key);
            for(String line:notes.keySet()) d.answer=join("\n\n",d.answer,"笔记 · "+str(notes,line));
            for(JsonElement mark:list(obj(zh,"marks"),i.key)) {
                String note=str(obj(mark),"note");
                if(!note.isEmpty()) d.answer=join("\n",d.answer,join(" · ",str(obj(mark),"char"),note));
            }
        }
        for(JsonElement entry:list(zh,"events")) {
            JsonObject e=obj(entry);
            Item i=poems.get(str(e,"itemId"));
            long at=when(str(e,"at"));
            if(i==null||at==Long.MAX_VALUE||!day(at).equals(today)) continue;
            JsonObject meta=i.data.meta;
            if(yes(e,"firstStudy")) { meta.addProperty("first",today); if(inScope(i.data)) started.add(i.key); }
            if(num(e,"rating")>=3) meta.addProperty("right",num(meta,"right")+1);
            meta.addProperty("day",today);
        }
        for(JsonElement entry:list(zh,"segments")) {
            JsonObject e=obj(entry);
            SubjectData d=c.records.get("segment/"+str(e,"itemId")+"/"+str(e,"part"));
            if(d!=null) d.initial(yes(e,"ok")?"本段已背":"本段再练",yes(e,"ok")?Long.MAX_VALUE:when(str(e,"at")),true);
        }
        JsonObject plan=obj(zh,"plan");
        for(String date:plan.keySet()) {
            List<String> ids=new ArrayList<>();
            for(JsonElement id:list(plan,date)) ids.add(str(id));
            plans.put(date,ids);
        }
    }
    private boolean inScope(SubjectData d) {
        return volume.isEmpty()||volume.equals("全册")||volume.equals(str(d.meta,"volume"));
    }
    void schedule(JsonArray days) {
        JsonObject current=null;
        for(JsonElement e:days) {
            JsonObject row=obj(e);
            String date=str(row,"day"), book=str(row,"volume");
            if(when(date)==Long.MAX_VALUE) { c.errors.add(SCHEDULE); continue; }
            if(date.equals(day(c.clock.millis()))&&(book.isEmpty()||volume.isEmpty()||volume.equals(book))) current=row;
            for(JsonElement key:list(row,"newIds")) {
                String id=str(key);
                Item i=poems.get(id);
                if(i==null) { c.errors.add(SCHEDULE); continue; }
                if(assigned.add(date+"/"+id)) c.add(new Item("语文","排期",id,i.title,date+" · 新篇安排","",0,-1,-1,i.text,i.data));
            }
        }
        planToday(current);
    }
    private void planToday(JsonObject rule) {
        String today=day(c.clock.millis());
        List<String> ids=plans.getOrDefault(today,Collections.emptyList());
        int limit=maxNew;
        if(rule!=null) {
            limit=integer(str(rule,"newLimit"),maxNew);
            if(rule.has("newIds")) {
                ids=new ArrayList<>();
                for(JsonElement id:list(rule,"newIds")) ids.add(str(id));
            }
            List<String> first=new ArrayList<>();
            for(JsonElement id:list(rule,"reviewFirst")) first.add(str(id));
            List<Item> due=new ArrayList<>();
            for(Item i:poems.values()) if(i.data.status.due<=c.clock.millis()) due.add(i);
            due.sort(Comparator.comparingInt((Item i)->first.contains(i.key)?first.indexOf(i.key):Integer.MAX_VALUE)
                    .thenComparingLong(i->i.data.status.due));
            int batch=integer(str(rule,"reviewBatch"),due.size());
            for(int n=0;n<due.size();n++) {
                SubjectData d=due.get(n).data;
                d.initial(d.status.label,n<batch?d.status.due:Long.MAX_VALUE,true,first.contains(d.id)?10000-n:0);
            }
        }
        limit-=started.size();
        for(String id:new LinkedHashSet<>(ids)) {
            Item i=poems.get(id);
            if(i!=null && limit>0 && inScope(i.data) && num(i.data.meta,"state")==0 && !started.contains(id)) {
                i.data.initial("今日新篇",when(today),false,rule!=null&&"new-first".equals(str(rule,"order"))?11000:0);
                limit--;
            }
        }
    }

    private void chemistry(JsonObject root) {
        if(num(root,"format")!=1) throw new IllegalArgumentException();
        for(JsonElement el:root.getAsJsonArray("lessons")) {
            JsonObject lesson=obj(el);
            int nth=0;
            for(JsonElement r:list(lesson,"rounds")) {
                JsonObject row=obj(r);
                String id=str(row,"id");
                if(id.isEmpty()) continue;
                String title=join(" · ",str(lesson,"code"),"第"+(++nth)+"轮",str(row,"title"));
                String detail=join(" · ",str(lesson,"name"),str(lesson,"stage"),str(row,"label"));
                SubjectData round=new SubjectData("chem",id,COURSE).ledger(CHEM_LOG);
                StringBuilder front=new StringBuilder(str(row,"task")), back=new StringBuilder();
                int blanks=0;
                for(JsonElement branch:list(row,"branches")) {
                    JsonObject b=obj(branch);
                    String text=str(b,"text"), label=str(b,"title");
                    Matcher m=BLANK.matcher(text);
                    while(m.find()) blanks++;
                    front.append("\n\n").append(join("\n",label,m.replaceAll("〔　〕")));
                    back.append("\n\n").append(join("\n",label,BLANK.matcher(text).replaceAll("$1")));
                }
                round.meta=fields("blanks",blanks);
                round.content(front.toString().trim(),join("\n\n",back.toString(),str(row,"summary")));
                round.hint=join(" · ",str(row,"plan"),str(row,"advice"));
                c.entry("化学","轮次",id,title,detail,round);
                JsonObject p=obj(row,"problem");
                if(!str(p,"prompt").isEmpty()) exercise(id,title,detail,str(p,"prompt"),str(p,"solution"));
                int k=0;
                for(JsonElement example:list(row,"examples")) {
                    JsonObject q=obj(example);
                    String qid=id+"/q"+k++;
                    if(yes(q,"withheld") || str(q,"detail").isEmpty()) continue;
                    exercise(qid,join(" · ",title,str(q,"label")),detail,str(q,"detail"),str(q,"review"));
                }
            }
        }
    }
    private void exercise(String id,String title,String detail,String front,String back) {
        SubjectData d=new SubjectData("problem",id,COURSE).ledger(CHEM_LOG).content(front,back);
        d.hint="按实际作答记录，订正不算独立完成";
        c.entry("化学","练习",id,title,detail,d);
    }
    void chemLog(String raw) {
        Map<String,JsonObject> byTrack=new LinkedHashMap<>();
        Map<String,String> keys=new HashMap<>();
        for(String line:raw.split("\\r?\\n")) {
            if(line.trim().isEmpty()) continue;
            JsonObject e=parse(line).getAsJsonObject();
            String kind=str(e,"kind"), key=str(e,"key"), id=str(e,"id");
            if(key.isEmpty()||id.isEmpty()||when(str(e,"at"))==Long.MAX_VALUE ||
                    !Arrays.asList("problem","listen","retell","mark","paper","recall").contains(kind) ||
                    (kind.equals("recall") && (when(str(obj(e,"sched"),"due"))==Long.MAX_VALUE ||
                            num(e,"rating")<1||num(e,"rating")>4))) throw new IllegalArgumentException();
            String old=keys.put(key,line);
            if(old!=null) { if(!old.equals(line)) throw new IllegalArgumentException(); continue; }
            byTrack.put(kind+"/"+id,e);
        }
        for(JsonObject e:byTrack.values()) {
            String kind=str(e,"kind"), id=str(e,"id");
            boolean problem=kind.equals("problem");
            SubjectData d=c.records.get((problem?"problem/":"chem/")+id);
            if(d==null) continue;
            d.meta.addProperty(kind+"Key",str(e,"key"));
            if(problem) {
                String result=str(e,"result");
                d.initial(result,result.equals("独立完成")||result.equals("暂缓")?Long.MAX_VALUE:when(str(e,"at")),true);
            } else {
                if(kind.equals("recall")) d.meta.addProperty("due",str(obj(e,"sched"),"due"));
                if(kind.equals("listen")) d.meta.addProperty("heard",yes(e,"heard"));
                if(kind.equals("retell")) d.meta.addProperty("done",yes(e,"done"));
                if(kind.equals("mark")) d.meta.addProperty("star",yes(e,"star"));
                d.initial(chemStatus(d.meta),when(str(d.meta,"due")),true);
            }
        }
    }
    static String chemStatus(JsonObject meta) {
        long due=when(str(meta,"due"));
        return join(" · ",yes(meta,"heard")?"已听":"",yes(meta,"done")?"已复述":"",yes(meta,"star")?"已收藏":"",
                due==Long.MAX_VALUE?"":day(due)+" 复习");
    }
}
