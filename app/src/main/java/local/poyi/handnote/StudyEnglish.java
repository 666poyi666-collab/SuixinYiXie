package local.poyi.handnote;

import com.google.gson.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static local.poyi.handnote.SubjectCatalog.*;
import static local.poyi.handnote.StudyJson.*;

/** Family membership is by wordId. Progress is shared by exact spelling; reading is edition/day/index. */
final class StudyEnglish {
    private final SubjectCatalog c;
    private final Map<String,SubjectData> words=new LinkedHashMap<>();
    private final List<SubjectData> reading=new ArrayList<>();
    private final Map<String,String> glosses=new HashMap<>();
    private String edition="";
    private int start;
    StudyEnglish(SubjectCatalog c) { this.c=c; }

    // Consume only the static JSON data. No executable text from a vault is loaded.
    String weekly;
    void weekly(String source){
        if(source==null)return;
        String prefix="const YGWeekly = ";
        int i=source.indexOf(prefix);
        if(i<0||source.lastIndexOf(prefix)!=i)return;
        int end=source.indexOf('\n',i);
        if(end<0)return;
        String raw=source.substring(i+prefix.length(),end).trim();
        if(!raw.startsWith("{")||!raw.endsWith("};"))return;
        raw=raw.substring(0,raw.length()-1);
        JsonObject data=parse(raw).getAsJsonObject();
        if(list(data,"lessons").size()>500)throw new IllegalArgumentException();
        for(JsonElement item:list(data,"lessons")){
            JsonObject lesson=obj(item);int day=num(lesson,"no"),index=0;
            if(day<1||list(lesson,"items").size()>5000)throw new IllegalArgumentException();
            for(JsonElement element:list(lesson,"items")){
                JsonObject entry=obj(element);
                String word=str(entry,"word");
                if(word.isEmpty()||word.length()>300)throw new IllegalArgumentException();
                SubjectData d=new SubjectData("weekly",day+"/"+index,WEEKLY).ledger(PROGRESS);
                d.meta=fields("day",day,"index",index++);
                d.content(join("\n",word,str(entry,"ex")),join("\n",str(entry,"sense"),str(entry,"zh")));
                c.entry("英语",num(entry,"type")==0?"预习词":"预习短语",word,word,"第 "+day+" 天",d);
            }
        }
        c.versions.put(WEEKLY,hash(source));weekly=raw;
    }
    void words(JsonObject library) {
        JsonObject raw=library.getAsJsonObject("words");
        for(JsonElement row:library.getAsJsonArray("cards")) {
            JsonObject card=obj(row);
            String head=str(card,"headword"), id=str(card,"id");
            if(head.isEmpty()) continue;
            String detail=join(" · ",str(card,"chapter"),str(card,"phonetic"));
            StringBuilder keys=new StringBuilder(head), body=new StringBuilder();
            Set<String> seen=new HashSet<>();
            List<JsonObject> parts=new ArrayList<>();
            parts.add(card);
            for(JsonElement m:list(card,"members")) parts.add(obj(m));
            for(JsonObject m:parts) {
                boolean first=m==card;
                String wid=str(m,first?"headwordId":"wordId");
                JsonObject word=obj(raw,wid);
                String spelling=or(str(word,"word"),first?head:str(word,"display"));
                if(spelling.isEmpty() || !seen.add(spelling)) continue;
                if(!first && word.has("inBook") && num(word,"inBook")!=1) continue;
                String answer=join("  ",or(str(m,"posFull"),str(m,"pos")),str(m,"meaning"));
                if(!first) keys.append(" ").append(spelling);
                body.append(join("  ",spelling,str(word,"phonetic"),answer)).append("\n\n");
                if(answer.isEmpty()) continue;
                glosses.putIfAbsent(spelling,answer);
                if(num(word,"inBook")!=1 || id.isEmpty() || words.containsKey(spelling)) continue;
                SubjectData d=new SubjectData("word",spelling,WORDS).ledger(PROGRESS);
                d.meta=fields("cardId",id,"wordId",wid,"word",spelling,"phonetic",str(word,"phonetic"));
                d.content(join("\n",spelling,str(word,"phonetic")),answer);
                words.put(spelling,d);
                c.entry("英语","单词",spelling,spelling,join(" · ",head,str(card,"chapter")),d);
            }
            SubjectData d=new SubjectData("family",or(id,head),WORDS);
            d.content(join("\n",head,str(card,"phonetic"),"回想主词和各成员的释义。"),join("\n",body.toString(),str(card,"memory")));
            d.hint="逐词评价请进入单词，成员共享本词进度";
            c.entry("英语","词族",keys.toString(),head,detail,d);
        }
    }
    void progress(JsonObject data) {
        if(!data.has("progress") || !data.get("progress").isJsonObject()) throw new IllegalArgumentException();
        JsonObject progress=obj(data,"progress");
        for(SubjectData d:words.values()) {
            JsonObject p=obj(progress,d.id);
            if(progress.has(d.id) && !p.has("state")) { d.issue="单词进度字段缺失"; continue; }
            int s=integer(str(p,"state"),1);
            if((s!=1&&s!=3&&s!=9)||num(p,"r1")<0||num(p,"r1")>3||num(p,"r2")<0||num(p,"r2")>3||
                    num(p,"reSuccess")<0||num(p,"reSuccess")>2||num(p,"reFail")<0||num(p,"cFail")<0||
                    (s==3&&date(str(p,"reviewDate"))==Long.MAX_VALUE)) { d.issue="单词进度无效"; continue; }
            d.meta.add("progress",p);
        }
    }
    void finish() {
        for(SubjectData d:words.values()) {
            JsonObject p=obj(d.meta,"progress");
            if(!c.versions.containsKey(PROGRESS)&&c.versions.containsKey(INITIAL)) d.ledger=INITIAL;
            SubjectData.Status s=status(p,c.clock.millis());
            d.initial(s.label,s.due,s.recorded);
        }
        glosses.clear();
    }
    void reading(JsonObject pack) {
        edition=str(pack,"edition"); start=num(pack,"start");
        JsonArray all=pack.getAsJsonArray("all"), days=list(pack,"days"), levels=list(pack,"lv");
        Set<Integer> assigned=new HashSet<>();
        for(int i=0;i<days.size();i++) {
            int day=i+1;
            String key=""+day;
            JsonObject study=obj(obj(obj(pack,"phraseStudy"),"days"),key);
            Set<String> shelf=new HashSet<>();
            for(JsonElement j:list(study,"shelf")) shelf.add(str(j));
            Set<Integer> ids=new LinkedHashSet<>();
            for(JsonElement j:list(study,"order")) ids.add(integer(str(j),-1));
            for(JsonElement j:days.get(i).getAsJsonArray()) ids.add(integer(str(j),-1));
            for(int j:ids) {
                if(j<0||j>=all.size()) { c.errors.add(EN); continue; }
                assigned.add(j);
                addReading(pack,all.get(j).getAsJsonArray(),day,j,integer(str(levels,j),0),shelf.contains(""+j));
            }
            JsonObject paper=obj(obj(pack,"papers"),key);
            String file=str(paper,"pdf");
            if(!path(file)||file.contains("/")||!file.toLowerCase(Locale.ROOT).endsWith(".pdf")) continue;
            for(JsonElement el:list(paper,"parts")) {
                JsonArray part=el.getAsJsonArray();
                String code=str(part,0);
                int p=integer(str(part,2),0), len=integer(str(part,4),0);
                if(p<1||len<1||len>200||code.isEmpty()) continue;
                SubjectData d=new SubjectData("paper",edition+"/"+day+"/"+code,EN).ledger(READING);
                d.meta=fields("day",day,"code",code,"len",len,"edition",edition);
                d.content("从第 "+str(part,3)+" 题开始，按顺序填写 "+len+" 个选项，不确定可填 ?。"," ");
                d.answer="";
                reading.add(d);
                c.add(new Item("英语","阅读答题",code,join(" · ",code,str(part,1)),"第 "+day+" 天 · PDF "+p,
                        "英语/背单词/阅读练习/"+file,p,-1,-1,"",d));
            }
        }
        for(int i=0;i<all.size();i++) if(!assigned.contains(i)) addReading(pack,all.get(i).getAsJsonArray(),0,i,0,true);
    }
    private void addReading(JsonObject pack,JsonArray row,int day,int index,int level,boolean shelf) {
        String word=str(row,0), code=str(row,4);
        if(word.isEmpty()) return;
        SubjectData d=new SubjectData("reading",edition+"/"+day+"/"+index,EN).ledger(READING);
        String lemma=str(obj(pack,"lemmas"),""+index);
        String base="0".equals(str(row,3))?glosses.getOrDefault(word,glosses.getOrDefault(lemma,"")):"";
        d.meta=fields("day",day,"index",index,"level",level,"edition",edition,"shelf",shelf);
        d.content(join("\n\n",word,str(row,2)),join("\n\n",base.isEmpty()?"":"词书 · "+base,str(row,1),str(row,5)));
        d.hint="阅读预习与词族排期独立";
        reading.add(d);
        c.entry("英语","阅读词汇",code,word,join(" · ",code,day==0?"阅读预习":"第 "+day+" 天",shelf?"随文看":""),d);
    }
    void readingState(JsonObject state) {
        if(edition.isEmpty()||!edition.equals(str(state,"edition"))||!state.has("days")||num(state,"day")<1)
            throw new IllegalArgumentException("阅读进度版本不匹配");
        for(SubjectData d:reading) {
            JsonObject m=d.meta;
            String day=str(m,"day"), id=str(m,"index");
            JsonObject log=obj(obj(state,"days"),day);
            if(d.type.equals("paper")) {
                String answers=str(obj(log,"answers"),str(m,"code"));
                d.meta.addProperty("answers",answers);
                if(!answers.isEmpty()) d.initial("有作答记录",Long.MAX_VALUE,true);
            } else {
                int score=num(obj(log,"scores"),id);
                int level=integer(str(obj(log,"levels"),id),num(m,"level"));
                m.addProperty("level",level);
                if(score>=1&&score<=3) d.initial(new String[]{"","忘了","模糊","记得"}[score],
                        !yes(m,"shelf")&&level!=0&&score<3?0:Long.MAX_VALUE,true);
            }
        }
    }

    // The local desktop engine resets completed rounds and advances the date only on finish.
    static int mode(JsonObject p) { return num(p,"r2")==3?3:num(p,"reSuccess"); }
    static boolean continuing(JsonObject p) {
        return num(p,"r1")+num(p,"r2")+num(p,"reFail")+num(p,"cFail")+num(p,"reSuccess")>0;
    }
    private static long date(String s) {
        if(!s.matches("[0-9]{8}")||s.equals("20990101")) return Long.MAX_VALUE;
        long midnight=when(s.substring(0,4)+"-"+s.substring(4,6)+"-"+s.substring(6));
        return midnight==Long.MAX_VALUE?midnight:midnight+14400000L;
    }
    static SubjectData.Status status(JsonObject p,long now) {
        int state=num(p,"state");
        boolean retry=continuing(p);
        long due=retry?0:state==3?date(str(p,"reviewDate")):Long.MAX_VALUE;
        String label=retry?"继续 · "+new String[]{"回忆","选择","拼写","完成"}[mode(p)]:state==9?"已掌握":
                state!=3?"待新学":due<=now?"到期":due==Long.MAX_VALUE?"待核对":day(due)+" 复习";
        return new SubjectData.Status(label,due,retry||state==3||state==9,0);
    }
    static JsonObject answer(JsonObject initial,int level,long now) {
        JsonObject p=initial.deepCopy();
        int r1=num(p,"r1"), r2=level, fail=num(p,"reFail"), streak=num(p,"cFail"), pass=num(p,"reSuccess");
        int before=mode(p);
        if(r1==0) { r1=level; streak=0; }
        else if(streak>0&&level==3) r2=2;
        if(level==1) { fail++; if(++streak>=3&&before!=2) pass++; }
        if(r2==2) pass++;
        int next=r2==3?3:pass;
        boolean done=next==3;
        p.addProperty("r1",done?0:r1); p.addProperty("r2",done?0:r2);
        p.addProperty("reFail",done?0:fail); p.addProperty("reSuccess",done?0:pass);
        p.addProperty("cFail",before==next?streak:0);
        int rating=0;
        if(done) {
            rating=r1==3?1:r1==2&&r2==3&&fail==0?2:r1==2&&r2==3&&fail==1?3:
                    r1==1&&r2==3&&fail==1?4:(r1==1&&r2!=3)||fail>=3?5:6;
            schedule(p,rating,now);
        }
        if(!p.has("state")) p.addProperty("state",1);
        return fields("progress",p,"rating",rating,"testMode",next,"finished",done);
    }
    static int consecutive(String history) {
        int good=0,bad=0;
        for(char ch:history.toUpperCase(Locale.ROOT).toCharArray()) {
            if(ch=='X') { bad++; good=0; }
            else if(ch=='C') { if(good>=bad&&good>0) bad++; else good=bad=0; }
            else if("0123456789ABDEF".indexOf(ch)>=0) { good++; bad=0; }
            else good=bad=0;
        }
        return good>=bad?good:-bad;
    }
    private static void schedule(JsonObject p,int rating,long now) {
        LocalDate today=LocalDate.parse(day(now-14400000L));
        long due=date(str(p,"reviewDate"));
        int over=due==Long.MAX_VALUE?0:(int)ChronoUnit.DAYS.between(LocalDate.parse(day(due)),today);
        String history=str(p,"resultHistory"), tail=history.substring(history.lastIndexOf('#')+1);
        int reps=consecutive(tail), prior=consecutive(tail.substring(0,Math.max(0,tail.length()-1)));
        int process=num(p,"process")+1, old=num(p,"durationDays"), interval=old;
        double f=number(str(p,"efactor"),0);
        if(num(p,"state")==1||f<=0) f=2.5;
        f+=new double[]{0,.15,0,-.25,-.5,-.75,-.75}[rating];
        if(f>.01&&f<1.3) f=1.3;
        if(rating<=2) {
            interval+=Math.max(0,over)/(rating==1?2:4);
            if(reps==2&&process==1) interval=Math.max((int)Math.round(f*interval),rating==1?12:6);
            else if(reps<2&&interval<3) interval=rating==1?6:5;
            else interval=(int)Math.round(interval*(rating==1?f:1.2));
        } else if(rating==3) interval=3*Math.max(1,prior);
        else { process=1; interval=rating==4&&f>=1.7?2:1; }
        interval=Math.max(1,interval);
        boolean graduated=rating==1&&old+over>=55;
        if(graduated) interval=Math.max(91,interval);
        else if(interval>90) interval=rating<=2?(old+90)/2:old;
        p.addProperty("state",graduated?9:3); p.addProperty("process",process);
        p.addProperty("efactor",Math.round(f*100)/100.0); p.addProperty("durationDays",interval);
        p.addProperty("reviewDate",today.plusDays(interval).toString().replace("-",""));
        p.addProperty("resultHistory",history+"ABCDEF".charAt(rating-1));
        p.addProperty("durationHistory",join(",",str(p,"durationHistory"),old+(over>0?"+"+over:"")));
    }
}
