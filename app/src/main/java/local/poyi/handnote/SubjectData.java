package local.poyi.handnote;

import com.google.gson.JsonObject;
import static local.poyi.handnote.StudyJson.*;

/** Index metadata is shared by aliases (a recitation and its timetable, for example). */
final class SubjectData {
    final String type, id, source;
    String ledger="", prompt="", answer="", hint="", image="", answerImage="", issue="";
    JsonObject meta = new JsonObject();
    StudyNote note;
    boolean span;
    volatile Status status = new Status("",Long.MAX_VALUE,false,0);
    Status initial;
    static final class Status {
        final String label;
        final long due;
        final boolean recorded;
        final double priority;
        Status(String label,long due,boolean recorded,double priority) {
            this.label=label; this.due=due; this.recorded=recorded; this.priority=priority;
        }
    }

    SubjectData(String type,String id,String source) {
        this.type=type; this.id=id; this.source=source;
    }
    SubjectData content(String front,String back) { prompt=front; answer=back; return this; }
    SubjectData ledger(String path) { ledger=path; return this; }
    String key() { return type+"/"+id; }
    void initial(String label,long due,boolean recorded) { initial(label,due,recorded,0); }
    void initial(String label,long due,boolean recorded,double priority) {
        initial=status=new Status(label,due,recorded,priority);
    }
    void mathNote(StudyNote n) {
        note=n;
        if (n==null) return;
        content(n.prompt,n.answer);
        if (type.equals("math")) {
            String correction=n.correction.equals("open")?"未订正":n.correction.equals("corrected")?"已订正":"";
            hint=(n.mode.equals("recall")?"回想关键步骤":"独立重做后核对答案")+" · 预计 "+n.minutes+" 分钟";
            initial(join(" · ",n.reps>0?"已练 "+n.reps+" 次":"",correction,n.due.isEmpty()?"":n.due+" 到期"),
                    n.status.equals("active") && n.valid ? when(n.due) : Long.MAX_VALUE,
                    n.reps>0 || !correction.isEmpty(),n.difficulty*1.1+Math.min(n.lapses,5)*.8);
        } else initial(n.status,Long.MAX_VALUE,!n.status.isEmpty());
    }
}
