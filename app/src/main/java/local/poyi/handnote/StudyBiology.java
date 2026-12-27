package local.poyi.handnote;

import com.google.gson.*;
import java.util.*;
import java.util.regex.*;
import static local.poyi.handnote.SubjectCatalog.*;
import static local.poyi.handnote.StudyJson.*;

/** Active atlas, its public index, and older image occlusion cards have separate identifiers. */
final class StudyBiology {
    static final class Picture {
        final String path;
        final List<double[]> masks;
        Picture(String path,List<double[]> masks) { this.path=path; this.masks=masks; }
    }
    private static final Pattern BLANK=Pattern.compile("\\[([^\\[\\]\\n]+)\\]");
    final Map<String,Picture> pictures=new HashMap<>();
    private final SubjectCatalog c;
    private JsonObject library, atlas, coaching;
    private final Map<String,JsonObject> branches=new LinkedHashMap<>(), questions=new LinkedHashMap<>();
    private final Map<String,String> labels=new HashMap<>();
    private final Set<String> staticRows=new HashSet<>(), staticQuestions=new HashSet<>(), coachQuestions=new HashSet<>();
    private final Set<String> ownQuestions=new HashSet<>(), unbound=new HashSet<>();
    private final Set<String> archived=new HashSet<>(), trash=new HashSet<>();
    private boolean built;

    StudyBiology(SubjectCatalog catalog){ c=catalog; }
    void library(JsonObject o) { library=o; }

    void state(JsonObject root) {
        if(library==null) return;
        JsonObject bio=obj(root,"biology"), media=obj(library,"media"), custom=obj(bio,"customMedia");
        JsonObject cards=obj(bio,"cards"), confirmed=obj(bio,"confirmed");
        for(JsonElement lecture:list(obj(library,"biology"),"lectures")) {
            JsonObject l=obj(lecture);
            String lid=str(l,"id");
            for(JsonElement page:list(l,"pages")) {
                JsonObject p=obj(page);
                String pid=str(p,"pageId");
                boolean edited=confirmed.has(lid+":"+pid);
                JsonObject doc=edited?obj(confirmed,lid+":"+pid):p;
                if(!edited&&yes(p,"authoringOnly")) continue;
                String image=str(doc,"imageMediaId");
                String front=or(image,str(p,"promptMediaId")), back=or(image,str(p,"answerMediaId"));
                front=or(str(media,front),str(custom,front)); back=or(str(media,back),str(custom,back));
                for(JsonElement branch:list(doc,"branches")) {
                    JsonObject b=obj(branch);
                    String bid=str(b,"id"), key="bio:"+lid+":"+pid+":"+bid;
                    JsonObject card=obj(cards,key);
                    if(!yes(card,"active") || !lid.equals(str(card,"lectureId")) ||
                            !pid.equals(str(card,"pageId")) || !bid.equals(str(card,"branchId"))) continue;
                    List<double[]> rects=new ArrayList<>();
                    Set<String> ids=strings(list(b,"memberIds"));
                    boolean valid=true;
                    for(JsonElement spot:list(doc,edited?"blanks":"hotspots")) {
                        JsonObject h=obj(spot);
                        if(edited?!bid.equals(str(h,"branchId")):!ids.remove(str(h,"id"))) continue;
                        JsonArray regions=list(h,"regions");
                        if(regions.size()==0 && h.has("rect")) { regions=new JsonArray(); regions.add(h.get("rect")); }
                        if(regions.size()==0) valid=false;
                        for(JsonElement region:regions) {
                            JsonObject r=obj(region);
                            double x=number(str(r,"x"),-1), y=number(str(r,"y"),-1);
                            double w=number(str(r,"width"),-1), hgt=number(str(r,"height"),-1);
                            if(x<-.000001||y<-.000001||w<=.002||hgt<=.002||x+w>1.000001||y+hgt>1.000001) valid=false;
                            else rects.add(new double[]{x,y,w,hgt});
                        }
                    }
                    SubjectData d=new SubjectData("image",key,CN).ledger(STATE);
                    String name=or(str(b,"title"),str(card,"title"));
                    d.content("回想图中遮挡的内容，再展开原图核对。","核对分支 · "+name);
                    if(!valid || !ids.isEmpty() || rects.isEmpty() || !picture(front) || !picture(back)) {
                        d.issue="图像或遮挡范围不完整";
                    } else {
                        d.image="prompt/"+key; d.answerImage="answer/"+key;
                        pictures.put(d.image,new Picture(DATA+front,rects));
                        pictures.put(d.answerImage,new Picture(DATA+back,Collections.emptyList()));
                    }
                    schedule(d,obj(card,"sched"),false);
                    c.entry("生物","遮挡",key,name,str(l,"title"),d);
                }
            }
        }
        library=null;
    }
    private static boolean picture(String p) {
        return path(p) && p.startsWith("media/") && p.toLowerCase(Locale.ROOT).matches(".+\\.(png|jpe?g|webp)");
    }
    private static Set<String> strings(JsonArray data) {
        Set<String> values=new LinkedHashSet<>();
        for(JsonElement i:data) values.add(str(i));
        return values;
    }
    void atlas(JsonObject data) {
        if(num(data,"version")!=1) throw new IllegalArgumentException();
        atlas=data;
        trash.addAll(strings(list(data,"trash")));
        archived.addAll(strings(list(data,"archived")));
        for(JsonElement row:list(data,"branches")) branches.put(str(obj(row),"id"),obj(row));
        for(JsonElement q:list(data,"userQ")) {
            String key=str(obj(q),"key");
            ownQuestions.add(key); questions.put(key,obj(q));
        }
        JsonObject revised=obj(data,"revised");
        for(String key:revised.keySet()) {
            ownQuestions.add(key); questions.put(key,obj(revised,key));
        }
        for(JsonElement element:list(data,"maps")) {
            JsonObject m=obj(element);
            labels.put(str(m,"id"),str(m,"name"));
        }
    }
    void coach(JsonObject info) {
        if(num(info,"schema")!=1) throw new IllegalArgumentException();
        for(JsonElement item:list(info,"items")) {
            JsonObject q=obj(item);
            if(yes(q,"archived")) archived.add(str(q,"key"));
            coachQuestions.add(str(q,"key"));
            questions.putIfAbsent(str(q,"key"),q);
        }
        for(JsonElement entry:list(info,"branches")) {
            JsonObject b=obj(entry);
            branches.putIfAbsent(str(b,"id"),b);
        }
        coaching=info;
    }
    List<String> sources() {
        List<String> paths=new ArrayList<>();
        if(atlas==null) return paths;
        boolean needRows=coaching==null,needLabels=false;
        for(JsonObject branch:branches.values()) if(str(branch,"body").isEmpty()) needRows=true;
        for(JsonElement e:list(atlas,"studyCards")) {
            JsonObject card=obj(e);
            if(yes(card,"deleted")) continue;
            if("jj36".equals(str(card,"map"))&&list(card,"heads").size()>0) needLabels=true;
            for(String id:strings(list(card,"ids"))) if(!branches.containsKey(id)) needRows=true;
        }
        if(needRows) paths.add(StudyAtlasSource.COURSE);
        if(needLabels) paths.add(StudyAtlasSource.MANUSCRIPT);
        if(coaching==null||!ownQuestions.containsAll(coachQuestions)) paths.add(StudyAtlasSource.QUESTIONS);
        return paths;
    }
    void source(String path,String input) {
        if(path.equals(StudyAtlasSource.COURSE)) {
            for(Map.Entry<String,JsonObject> entry:StudyAtlasSource.rows(input).entrySet()) {
                String id=entry.getKey();
                JsonObject b=branches.get(id);
                if(b!=null&&!str(b,"body").isEmpty()) continue;
                branches.put(id,entry.getValue()); staticRows.add(id);
            }
        } else if(path.equals(StudyAtlasSource.MANUSCRIPT)) {
            labels.putAll(StudyAtlasSource.labels(input));
        } else if(path.equals(StudyAtlasSource.QUESTIONS)) {
            for(Map.Entry<String,JsonObject> entry:StudyAtlasSource.questions(input).entrySet()) {
                String key=entry.getKey();
                if(ownQuestions.contains(key)) continue;
                JsonObject item=questions.get(key), base=entry.getValue();
                if(item==null) {
                    questions.put(key,base); unbound.add(key);
                } else if(!str(item,"prompt").equals(str(base,"prompt"))) {
                    unbound.add(key);
                } else if(!item.has("solution")) {
                    item.addProperty("solution",str(base,"solution")); staticQuestions.add(key);
                }
            }
        }
    }
    private void reference(SubjectData d,String path) {
        String version=c.versions.get(path);
        if(version==null) { d.issue="复习资料缺少版本信息"; return; }
        JsonObject refs=obj(d.meta,"refs");
        refs.addProperty(path,version);
        d.meta.add("refs",refs);
    }
    void finish() {
        if(!built && (atlas!=null||coaching!=null)) build(coaching==null?new JsonObject():coaching);
        coaching=null; labels.clear(); staticRows.clear(); staticQuestions.clear();
        ownQuestions.clear(); coachQuestions.clear(); unbound.clear();
        library=null;
    }
    private void schedule(SubjectData d,JsonObject sched,boolean pending) {
        long due=when(str(sched,"due"));
        int st=num(sched,"state");
        if(st==0 && !str(sched,"due").isEmpty() && !sched.has("state")) st=2;
        if(st<0||st>3||(st!=0&&due==Long.MAX_VALUE)) d.issue="排期不可用";
        d.meta.addProperty("state",st);
        d.meta.addProperty("pending",pending);
        d.initial(pending?"待加练":st==0?"待初背":st!=2?"继续复习":due<=c.clock.millis()?"到期":day(due)+" 复习",
                pending||st==1||st==3?0:st==0?Long.MAX_VALUE:due,st!=0);
    }
    private void build(JsonObject info) {
        built=true;
        JsonObject data=atlas==null?new JsonObject():atlas;
        JsonObject reviews=obj(data,"cardReviews"), edits=obj(data,"edits"), names=obj(data,"names");
        for(String key:names.keySet()) {
            if(branches.containsKey(key)) branches.get(key).addProperty("title",str(names,key));
            if(labels.containsKey(key)) labels.put(key,str(names,key).replace("\n",""));
        }
        Map<String,JsonObject> cards=new LinkedHashMap<>();
        for(JsonElement e:list(data,"studyCards")) {
            JsonObject card=obj(e);
            if(!yes(card,"deleted")) cards.put(str(card,"key"),card);
        }
        Set<String> active=new HashSet<>();
        for(JsonElement e:list(info,"branches")) if(yes(obj(e),"active")) active.add(str(obj(e),"id"));
        for(Map.Entry<String,JsonObject> pair:branches.entrySet()) {
            String id=pair.getKey();
            if(id.isEmpty()||trash.contains(id)) continue;
            JsonObject b=pair.getValue(), s=obj(obj(data,"sched"),id);
            String body=or(str(edits,id),str(b,"body"));
            if(!BLANK.matcher(body).find() && !active.contains(id)) continue;
            SubjectData d=new SubjectData("branch",id,ATLAS).ledger(ATLAS);
            d.content(BLANK.matcher(body).replaceAll("〔　〕"),unmask(body));
            d.meta.addProperty("count",count(body));
            if(staticRows.contains(id)) {
                reference(d,StudyAtlasSource.COURSE);
                if(!s.has("state")&&!edits.has(id)&&!active.contains(id)) d.issue="分支未绑定独立复习，仅供自测";
            }
            if(body.isEmpty() || count(body)==0) d.issue="只有索引，缺少分支挖空正文";
            schedule(d,s,false);
            if(!active.contains(id) && info.has("branches") && num(s,"state")>0)
                d.initial("独立提醒暂停",Long.MAX_VALUE,true);
            c.entry("生物","分支",id,or(str(b,"title"),id),str(b,"map"),d);
        }
        for(Map.Entry<String,JsonObject> pair:cards.entrySet()) {
            String id=pair.getKey();
            addTask(id,pair.getValue(),obj(reviews,id),edits);
            for(String k:reviews.keySet()) {
                JsonObject sub=obj(reviews,k);
                if(id.equals(str(sub,"cardKey"))&&!str(sub,"branch").isEmpty()) addTask(k,pair.getValue(),sub,edits);
            }
        }
        Map<String,JsonObject> latest=new HashMap<>();
        for(JsonElement e:list(data.has("redos")?data:info,"redos")) latest.put(str(obj(e),"q"),obj(e));
        for(Map.Entry<String,JsonObject> pair:questions.entrySet()) {
            String key=pair.getKey(); JsonObject q=pair.getValue();
            if(key.isEmpty() || archived.contains(key) || str(q,"prompt").isEmpty()) continue;
            JsonObject last=latest.getOrDefault(key,new JsonObject());
            String status=or(str(last,"result"),str(q,"origin"));
            SubjectData d=new SubjectData("redo",key,c.versions.containsKey(ATLAS)?ATLAS:COACH).ledger(ATLAS);
            if(!ownQuestions.contains(key)&&coachQuestions.contains(key)) reference(d,COACH);
            if(staticQuestions.contains(key)) reference(d,StudyAtlasSource.QUESTIONS);
            if(unbound.contains(key)) d.issue="错题与共学索引尚未对应";
            d.content(str(q,"prompt"),join("\n\n",str(q,"solution"),str(q,"thinking"),str(last,"answer")));
            boolean retry=!yes(q,"good") && Arrays.asList("待补","仍然答错","需要提示","已作答").contains(status);
            d.initial(status,retry?0:Long.MAX_VALUE,!last.entrySet().isEmpty());
            String title=join(" · ",str(q,"source"),str(q,"number"));
            String detail=join(" · ",str(q,"kind"),yes(q,"confirmed")?"已核对":"待核对");
            c.entry("生物",yes(q,"good")?"好题":"错题",key,title,detail,d);
        }
        branches.clear(); questions.clear(); atlas=null;
    }
    private static String unmask(String body) { return BLANK.matcher(body).replaceAll("$1"); }
    private static int count(String body) { Matcher m=BLANK.matcher(body); int n=0; while(m.find()) n++; return n; }
    // Desktop studyScope fills suggested masks only on rows without authored masks or edits.
    private static String suggested(String id,String name,String body) {
        String raw=unmask(body), result=body;
        if((id.equals("in")||id.equals("made"))&&raw.contains("①")&&raw.contains("②")) {
            result=raw.replaceAll("([①②])([\\s　]*)([^①②\\n]*?\\S)([\\s　]*)(?=①|②|$)","$1$2[$3]$4");
        } else if(id.equals("flow")&&raw.split("\\n",-1).length==7) {
            String[] lines=raw.split("\\n",-1);
            for(int i=1;i<lines.length;i++) if(!lines[i].trim().isEmpty()) lines[i]="["+lines[i]+"]";
            result=String.join("\n",lines);
        } else if(!name.isEmpty()&&raw.startsWith(name)) {
            String tail=raw.substring(name.length());
            if(Arrays.asList("water","protein","salt","food","waste","signals").contains(id))
                result="["+name+"]"+tail.replaceFirst("^（([^）]+)）","（[$1]）").replaceFirst("：(.+)$","：[$1]");
            else if(body.startsWith(name)&&(Arrays.asList("inner","outer","plasma","tissue","lymph").contains(id)||
                    id.startsWith("n-")&&tail.matches("(?s)^[：:（(].*")))
                result="["+name+"]"+body.substring(name.length());
        }
        return unmask(result).equals(raw)?result:body;
    }
    private void addTask(String key,JsonObject card,JsonObject review,JsonObject edits) {
        boolean child=!str(review,"branch").isEmpty();
        Set<String> include=strings(list(card,"ids")),heads=strings(list(card,"heads"));
        if(child) {
            include.retainAll(strings(list(review,"ids")));
            heads.retainAll(strings(list(review,"heads")));
        }
        include.removeAll(trash);
        if(include.isEmpty() || key.isEmpty()) return;
        Set<String> omit=strings(list(card,"omit")), names=strings(list(card,"maskNames"));
        StringBuilder prompt=new StringBuilder(), answer=new StringBuilder();
        boolean missing=false,usesCourse=false; int blanks=0;
        boolean builtin=str(card,"map").equals("jj36");
        for(String id:heads) {
            String title=labels.getOrDefault(id,"");
            if(title.isEmpty()||(!builtin&&!id.equals(str(card,"map")))) { missing=true; continue; }
            prompt.append("标题 · 〔　〕\n");
            answer.append("标题 · ").append(title).append('\n');
            blanks++;
        }
        JsonObject bodies=obj(card,"bodies");
        boolean defaults=bodies.entrySet().isEmpty()&&names.isEmpty()&&omit.isEmpty();
        for(String id:include) {
            JsonObject branch=branches.getOrDefault(id,new JsonObject());
            usesCourse|=staticRows.contains(id);
            String raw=or(str(edits,id),str(branch,"body"));
            String selected=str(bodies,id);
            if(raw.isEmpty()||(!str(branch,"map").isEmpty()&&!str(branch,"map").equals(str(card,"map")))) {
                missing=true; continue;
            }
            String name=str(branch,"title");
            boolean hasOmit=omit.stream().anyMatch(k->k.startsWith(id+"-"));
            if(!selected.isEmpty() && unmask(raw).equals(unmask(selected))) raw=selected;
            else if(!edits.has(id)&&(defaults||((id.equals("made")||id.equals("waste"))&&!names.contains(id)&&!hasOmit)))
                raw=suggested(id,name,raw);
            if(unmask(raw).matches("(?s).*[\\[\\]].*")) { missing=true; continue; }
            int first=prompt.length();
            int pos=0, index=0;
            Matcher matcher=BLANK.matcher(raw);
            while(matcher.find()) {
                if(pos<matcher.start()) { prompt.append(raw,pos,matcher.start()); index++; }
                boolean hide=!omit.contains(id+"-"+index++);
                prompt.append(hide?"〔　〕":matcher.group(1));
                if(hide) blanks++;
                pos=matcher.end();
            }
            prompt.append(raw.substring(pos)).append('\n');
            if(!name.isEmpty()&&names.contains(id)&&raw.startsWith(name)&&!omit.contains("name:"+id)) {
                if(prompt.indexOf(name,first)==first) { prompt.replace(first,first+name.length(),"〔　〕"); blanks++; }
            }
            answer.append(unmask(raw)).append('\n');
        }
        SubjectData d=new SubjectData("atlas",key,ATLAS).ledger(ATLAS);
        String title=str(child?review:card,"name");
        d.meta=fields("count",blanks,"child",child,"cardKey",str(card,"key"));
        if(usesCourse) reference(d,StudyAtlasSource.COURSE);
        if(builtin&&!heads.isEmpty()) reference(d,StudyAtlasSource.MANUSCRIPT);
        if(missing || blanks==0 || child&&!key.equals(str(card,"key")+":"+str(review,"branch"))) {
            d.issue="本地缺少完整导图或标题遮挡，请在电脑核对";
        }
        d.content(or(prompt.toString().trim(),"仅有索引，尚无完整的复习正文。"),answer.toString().trim());
        schedule(d,obj(review,"sched"),yes(review,"pending"));
        c.entry("生物",child?"加练":"整卡",key,title,child?str(card,"name"):include.size()+" 个分支",d);
    }
}
