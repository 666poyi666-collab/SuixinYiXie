package local.poyi.handnote;

import com.google.gson.*;
import java.time.*;
import java.util.*;
import static local.poyi.handnote.StudyJson.*;
import static local.poyi.handnote.SubjectCatalog.*;

/** The projection never changes a plugin file. Exact FSRS dates come back from the desktop scheduler. */
final class StudyReview {
    private static final int[] DAYS={1,2,4,7,12,18,26,36,50,70,95,125};
    static final String[] RESULTS={"独立完成","提示后完成","待订正","已订正","暂缓"};
    private static final String[] FSRS={"忘记","困难","记得","熟练"};
    private static final String[] MATH_SCORES={"完全没思路","提示后正确","一遍通过","秒杀"};
    private final SubjectCatalog c;
    private final StudyJournal journal;
    private final Object owner=new Object();
    StudyReview(SubjectCatalog c,StudyJournal journal) { this.c=c; this.journal=journal; }

    boolean owns(StudyCard card) { return card!=null && card.owner==owner; }
    String version(SubjectData d) { return c.versions.getOrDefault(d.source,NONE); }
    String base(SubjectData d) { return c.versions.getOrDefault(d.ledger,NONE); }
    String attempt(SubjectData d) {
        List<StudyJournal.Entry> entries=journal.history(d.key());
        for(int n=entries.size()-1;n>=0;n--) if(str(entries.get(n).event,"action").startsWith("rate:")) return entries.get(n).digest;
        return "";
    }
    private static String delay(boolean review,long due) {
        return review?"继续复习":due==Long.MAX_VALUE?"待电脑排期":day(due)+" 复习";
    }
    static JsonObject math(JsonObject ctx,int score,long at) {
        int stage=Math.max(0,Math.min(11,num(ctx,"stage")+new int[]{0,-2,-1,1,2}[score]));
        double difficulty=Math.min(5,Math.max(1,number(str(ctx,"difficulty"),3)+new double[]{0,.3,.15,-.05,-.15}[score]));
        double factor=(1+(3-difficulty)*.13)*(str(ctx,"mode").equals("recall")?.85:1);
        long interval=Math.max(1,Math.round(DAYS[stage]*factor));
        String due=LocalDate.parse(day(at)).plusDays(interval).toString();
        ctx.addProperty("stage",stage); ctx.addProperty("lapses",num(ctx,"lapses")+(score<3?1:0));
        ctx.addProperty("difficulty",Math.round(difficulty*10)/10.0);
        ctx.addProperty("reps",num(ctx,"reps")+1); ctx.addProperty("due",due);
        if(score<3) ctx.addProperty("correction","open");
        return ctx;
    }

    private JsonObject project(SubjectData d) {
        JsonObject ctx=d.meta.deepCopy();
        SubjectData.Status status=d.initial==null?new SubjectData.Status("",Long.MAX_VALUE,false,0):d.initial;
        if(d.type.equals("math")&&d.note!=null) {
            StudyNote n=d.note;
            ctx=fields("stage",n.stage,"lapses",n.lapses,"difficulty",n.difficulty,"reps",n.reps,"mode",n.mode,
                       "due",n.due,"correction",n.correction,"itemKey",n.itemKey,"section",n.section);
        }
        StringBuilder notes=new StringBuilder();
        String issue="";
        for(StudyJournal.Entry entry:journal.history(d.key())) {
            JsonObject e=entry.event;
            String action=str(e,"action"), text=str(e,"text");
            boolean applied=entry.state.equals("applied");
            if(!text.isEmpty() && !action.equals("paper")) notes.append("\n").append(str(e,"label")).append(" · ").append(text);
            if(!str(e,"version").equals(version(d))||!str(e,"base").equals(base(d))) {
                if(!applied) issue="待收件时资料已变化，请先核对电脑记录";
                continue;
            }
            long at=when(str(e,"at"));
            String label=str(e,"label");
            long due=status.due;
            if(action.startsWith("rate:")) {
                int score=integer(action.substring(5),0);
                if(score<1||score>4) { issue="评分记录无效"; continue; }
                switch(d.type) {
                    case "math":
                        math(ctx,score,at);
                        due=when(str(ctx,"due"));
                        label=join(" · ",label,score<3?"未订正":"",delay(false,due)); break;
                    case "word":
                        if(score>3) { issue="单词分值无效"; continue; }
                        JsonObject outcome=StudyEnglish.answer(obj(ctx,"progress"),score,at);
                        JsonObject p=obj(outcome,"progress");
                        ctx.add("progress",p);
                        SubjectData.Status s=StudyEnglish.status(p,c.clock.millis());
                        due=s.due; label=join(" · ",label,s.label); break;
                    case "weekly": case "reading": due=score<3?at:Long.MAX_VALUE; break;
                    case "memory": due=when(LocalDate.parse(day(at)).plusDays(1).toString()); break;
                    case "zh":
                        String day=day(at);
                        if(!day.equals(str(ctx,"day"))) ctx.addProperty("right",0);
                        if(num(ctx,"state")==0) ctx.addProperty("first",day);
                        ctx.addProperty("day",day);
                        if(score>=3) ctx.addProperty("right",num(ctx,"right")+1);
                        boolean learning=num(ctx,"state")<=1||day.equals(str(ctx,"first"));
                        boolean again=score==1||(score==2&&num(ctx,"state")!=2)||(learning&&num(ctx,"right")<2);
                        ctx.addProperty("state",score==1?1:2);
                        due=again?at:Long.MAX_VALUE;
                        label=join(" · ",label,again?"今天再练":"待电脑排期");
                        break;
                    case "chem":
                        due=score==1?at+600000L:Long.MAX_VALUE;
                        ctx.addProperty("waiting",true);
                        label=join(" · ",label,"待电脑排期"); break;
                    case "branch": case "atlas": case "image":
                        boolean repeat=score==1||(score==2&&num(ctx,"state")!=2);
                        due=repeat?at:Long.MAX_VALUE;
                        ctx.addProperty("state",repeat?1:2);
                        label=join(" · ",label,delay(repeat,due)); break;
                    default: break;
                }
            } else if(action.equals("note")||action.equals("mistake")||action.equals("explain")) {
                if(!status.label.isEmpty()) label=status.label;
            } else if(action.equals("correct")) {
                ctx.addProperty("correction","corrected");
                label=join(" · ","已订正",str(ctx,"due").isEmpty()?"":str(ctx,"due")+" 复习");
            } else if(action.startsWith("result:")) {
                due=(label.equals("独立完成")||label.equals("独立做对")||label.equals("暂缓")||
                     d.type.equals("redo")&&label.equals("已订正"))?Long.MAX_VALUE:at;
            } else if(action.equals("segment:ok")||action.equals("segment:again")) {
                due=action.endsWith("ok")?Long.MAX_VALUE:at;
            } else if(action.equals("paper")) ctx.addProperty("answers",text);
            else if(action.startsWith("listen:")||action.startsWith("retell:")||action.startsWith("mark:")) {
                ctx.addProperty(action.startsWith("listen")?"heard":action.startsWith("retell")?"done":"star",action.endsWith(":1"));
                label=or(SubjectDataIndex.chemStatus(ctx),label);
            } else if(action.startsWith("level:")) {
                ctx.addProperty("level",integer(action.substring(6),0));
                if(num(ctx,"level")==0) due=Long.MAX_VALUE;
            }
            status=new SubjectData.Status(label,due,true,0);
        }
        if(notes.length()>0) ctx.addProperty("notes",notes.toString().trim());
        if(journal.blocked(d.key())) issue="学习记录存在冲突，已暂停提交";
        if(!issue.isEmpty()) { ctx.addProperty("issue",issue); status=new SubjectData.Status(issue,Long.MAX_VALUE,true,0); }
        d.status=status;
        return ctx;
    }
    JsonObject projectedWord(SubjectData d){return obj(project(d),"progress");}
    void refresh() {
        for(String key:journal.keys()){
            SubjectData d=c.records.get(key);
            if(d!=null)project(d);
        }
    }
    private static void button(List<StudyAction> a,String id,String label) { a.add(new StudyAction(id,label,"",false,false)); }
    private static void text(List<StudyAction> a,String id,String label,String hint) { a.add(new StudyAction(id,label,hint,true,false)); }
    private static void ratings(List<StudyAction> list,String... labels) {
        int score=0;
        for(String label:labels) list.add(new StudyAction("rate:"+(++score),label,"核对后按本人实际表现评价",false,true));
    }
    private static void results(List<StudyAction> list,String... labels) {
        for(int n=0;n<labels.length;n++) list.add(new StudyAction("result:"+n,labels[n],"仅记录本人确认的结果",false,true));
    }
    private static void toggle(List<StudyAction> list,String id,String label,boolean on) {
        button(list,id+(on?":0":":1"),(on?"取消":"")+label);
    }

    StudyCard open(Item item) {
        SubjectData d=item.data;
        JsonObject ctx=project(d);
        String prompt=or(d.prompt,item.detail),answer=d.answer, hint=d.hint;
        String issue=or(d.issue,str(ctx,"issue"));
        long now=c.clock.millis();
        if(c.errors.contains(d.source)||c.errors.contains(d.ledger)) issue="学习记录或来源不可读，已暂停提交";
        if(d.note!=null&&!d.note.valid) issue="笔记头信息有误，已暂停提交";
        if(!d.ledger.isEmpty() && (d.ledger.equals(STATE)||d.ledger.equals(ATLAS)) && NONE.equals(base(d)))
            issue="尚未同步原学习记录";
        List<StudyAction> a=new ArrayList<>();
        switch(d.type) {
            case "math":
                if(d.note!=null && d.note.status.equals("active") && !d.note.prompt.isEmpty() && d.source.startsWith("数学/错题/cards/")) {
                    ratings(a,MATH_SCORES);
                    if(!"corrected".equals(str(ctx,"correction"))) button(a,"correct","已订正");
                    text(a,"explain","补充错因","记录这次错误的原因或解题思路");
                }
                break;
            case "mark": button(a,"mark-done","完成标记"); break;
            case "memory": ratings(a,"忘了","模糊","会了"); break;
            case "zh":
                ratings(a,FSRS);
                hint=join(" · ",hint,"初学当天需两次成功回忆，分段另算");
                break;
            case "segment":
                a.add(new StudyAction("segment:again","还需练习","",false,true));
                a.add(new StudyAction("segment:ok","本段已背","",false,true)); break;
            case "image": case "atlas": case "branch":
                if((num(ctx,"state")!=2 && !yes(ctx,"waiting"))||d.status.due<=now||yes(ctx,"pending")&&journal.history(d.key()).isEmpty()) ratings(a,FSRS);
                else hint=join(" · ",hint,"未到期，仅自测");
                break;
            case "redo":
                text(a,"answer","记录作答","保存本次重做的答案，不代判正误");
                results(a,"独立做对","需要提示","仍然答错","已订正"); break;
            case "chem":
                if(num(ctx,"blanks")>0 && !yes(ctx,"waiting") && (str(ctx,"due").isEmpty()||when(str(ctx,"due"))<=now)) ratings(a,FSRS);
                else if(num(ctx,"blanks")>0) hint=join(" · ",hint,"本轮暂时只自测");
                toggle(a,"listen","已听",yes(ctx,"heard"));
                toggle(a,"retell","已复述",yes(ctx,"done"));
                toggle(a,"mark","收藏",yes(ctx,"star")); break;
            case "problem": results(a,RESULTS); break;
            case "weekly":ratings(a,"忘了","模糊","记得");break;
            case "word":
                JsonObject p=obj(ctx,"progress");
                int mode=StudyEnglish.mode(p);
                if(mode==1) {
                    List<String> options=new ArrayList<>();
                    options.add(answer);
                    for(Item word:c.groups.get("英语")) if(word.data.type.equals("word") && !options.contains(word.data.answer)) {
                        options.add(word.data.answer); if(options.size()==4) break;
                    }
                    if(options.size()>1) {
                        Collections.rotate(options,Math.floorMod(d.id.hashCode(),options.size()));
                        prompt+="\n\n"+String.join("\n",options);
                    }
                }
                if(mode==2) { prompt=answer+"\n\n根据释义独立拼写，再核对。"; answer=d.prompt; }
                hint=mode==2?"拼写":mode==1?"选择或回忆释义":"先独立回忆释义";
                if(num(p,"state")!=9||StudyEnglish.continuing(p)) ratings(a,"没能想起","有点模糊","独立答对");
                break;
            case "reading":
                if(num(ctx,"day")>0 && !str(ctx,"edition").isEmpty()&&!yes(ctx,"shelf")) {
                    if(num(ctx,"level")!=0) ratings(a,"忘了","模糊","记得");
                    button(a,"level:"+(num(ctx,"level")==2?1:2),num(ctx,"level")==2?"改为中档":"改为困难");
                    if(num(ctx,"level")!=0) button(a,"level:0","跳过此词");
                }
                break;
            case "paper":
                if(!str(ctx,"answers").isEmpty()) answer="已记录作答 · "+str(ctx,"answers");
                text(a,"paper","提交作答","填写 "+num(ctx,"len")+" 个 A、B、C、D 或 ?"); break;
            case "note": button(a,"studied","已复习笔记"); break;
            case "math-pdf": case "chem-pdf": case "bio-pdf": case "document":
                button(a,"studied","已学习本资料");
                if(!d.type.equals("document")) results(a,"独立完成","提示后完成","待订正","已订正");
                text(a,"mistake","记错题","填写题号、原答或错因，保留对应资料位置");
                break;
            default: break;
        }
        if(!str(ctx,"notes").isEmpty()) {
            if(!answer.isEmpty()||!d.answerImage.isEmpty()) answer=join("\n\n",answer,"平板记录\n"+str(ctx,"notes"));
            else prompt=join("\n\n",prompt,"平板记录\n"+str(ctx,"notes"));
        }
        if(!issue.isEmpty()) { a.clear(); hint=issue; }
        else text(a,"note","追加笔记","输入本次笔记，保留原文和已有记录");
        return new StudyCard(item,prompt,answer,hint,a,version(d),base(d),journal.head(d.key()),ctx,owner);
    }
}
