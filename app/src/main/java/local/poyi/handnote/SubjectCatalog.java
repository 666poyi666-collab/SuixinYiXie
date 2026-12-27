package local.poyi.handnote;

import org.json.*;
import java.util.*;

/** Read-only adapters for the subject projects' own indexes. Never infer completion. */
final class SubjectCatalog {
    static final String[] SUBJECTS={"语文","数学","英语","物理","化学","生物"};
    static final String BASE="生物语文/插件源码/src/chem/";
    static final String MATH=BASE+"math.local.json", CHEM=BASE+"jumps.local.json",
            BIO=BASE+"biology.local.json", CN="生物语文/学习数据/library.json",
            SCHEDULE="生物语文/学习数据/语文安排.json", WORDS="英语/背单词/data/library.json", EN="英语/背单词/data/reading-pack.json";
    static final List<String> INPUTS=Arrays.asList(MATH,CHEM,BIO,CN,SCHEDULE,WORDS,EN);
    static final class Item {
        final String subject,kind,key,title,detail,path,text,query;
        final int page;
        final double x,y;
        Item(String subject,String kind,String key,String title,String detail,String path,int page,double x,double y,String text){
            this.subject=subject; this.kind=kind; this.key=key; this.title=title; this.detail=detail;
            this.path=path; this.page=page; this.x=x; this.y=y; this.text=text;
            query=(key+" "+title+" "+detail+" "+path).toLowerCase(Locale.ROOT);
        }
    }
    final Map<String,List<Item>> groups=new LinkedHashMap<>();
    final Map<String,PdfEntry> books=new HashMap<>();
    final Set<String> ambiguous=new HashSet<>();
    final List<String> errors=new ArrayList<>();

    SubjectCatalog() { for(String s:SUBJECTS) groups.put(s,new ArrayList<>()); }
    static String classify(String path) {
        for(String s:SUBJECTS) if(path.startsWith(s+"/")) return s;
        if(path.startsWith("生物语文/") && (path.contains("生物题库/") || path.matches("生物语文/[A-Z][0-9]? 原书.*"))) return "生物";
        return "";
    }
    void documents(List<PdfEntry> entries) {
        for(PdfEntry e:entries) {
            if(books.put(e.path,e)!=null) ambiguous.add(e.path);
            String s=classify(e.path);
            if(!s.isEmpty()) add(new Item(s,"讲义","",e.title,e.path,e.path,0,-1,-1,""));
        }
    }
    PdfEntry resolve(String path) { return ambiguous.contains(path)?null:books.get(path); }
    String subject(String path) {
        String choice="";
        for(Map.Entry<String,List<Item>> group:groups.entrySet()) {
            for(Item i:group.getValue()) if(i.page>0 && i.path.equals(path)) {
                if(!choice.isEmpty() && !choice.equals(group.getKey())) return "";
                choice=group.getKey(); break;
            }
        }
        return choice.isEmpty()?classify(path):choice;
    }
    void add(Item i) { groups.get(i.subject).add(i); }
    static boolean note(String path) {
        return path.endsWith(".md") && (path.startsWith("数学/笔记/") || path.startsWith("数学/错题/")
                || path.startsWith("物理/物理笔记/")) && !path.endsWith("README.md");
    }
    void noteEntry(String path) {noteEntry(path,null);}
    void noteEntry(String path,StudyNote note) {
        String kind=path.startsWith("数学/错题/")?"错题":"笔记";
        String title=note==null?path.substring(path.lastIndexOf('/')+1,path.length()-3):note.title;
        String detail=note!=null&&!note.summary.isEmpty()?note.summary:path;
        add(new Item(classify(path),kind,"",title,detail,path,0,-1,-1,""));
    }
    void read(String path,String raw) throws JSONException {
        if(path.equals(SCHEDULE)) {
            JSONArray days=new JSONArray(raw);
            for(int i=0;i<days.length();i++) {
                JSONObject row=days.getJSONObject(i);
                JSONArray ids=row.optJSONArray("newIds");
                if(ids==null) continue;
                for(int k=0;k<ids.length();k++) {
                    String id=ids.getString(k); Item found=null;
                    for(Item item:groups.get("语文")) if(item.kind.equals("篇目") && item.key.equals(id)) {found=item; break;}
                    if(found!=null) add(new Item("语文","排期",id,found.title,row.optString("day")+" · 新篇安排","",0,-1,-1,found.text));
                }
            }
            return;
        }
        JSONObject data=new JSONObject(raw);
        if(path.equals(MATH)) {
            JSONObject items=data.getJSONObject("items");
            for(Iterator<String> it=items.keys();it.hasNext();) {
                String key=it.next(); JSONObject t=items.getJSONObject(key);
                target("数学","题卡",key,t.optString("topic"),t);
            }
        } else if(path.equals(CHEM)||path.equals(BIO)) {
            JSONArray rows=data.getJSONArray("rows");
            for(int j=0;j<rows.length();j++) {
                JSONObject row=rows.getJSONObject(j);
                for(String phase:new String[]{"do","learn"}) {
                    JSONArray entries=row.optJSONArray(phase);
                    if(entries==null) continue;
                    for(int k=0;k<entries.length();k++) {
                        JSONObject t=entries.getJSONObject(k);
                        target(path.equals(CHEM)?"化学":"生物",phase.equals("do")?"题卡":"学习",
                                row.optString("id")+" "+t.optString("key"),
                                row.optString("course")+" · "+row.optString("topic"),t);
                    }
                }
            }
        } else if(path.equals(CN)) {
            JSONArray entries=data.getJSONObject("chinese").getJSONArray("items");
            for(int k=0;k<entries.length();k++) {
                JSONObject t=entries.getJSONObject(k);
                add(new Item("语文","篇目",t.optString("id"),t.getString("title"),t.optString("author","原文背诵"),"",0,-1,-1,t.getString("text")));
            }
        } else if(path.equals(WORDS)) {
            JSONObject words=data.getJSONObject("words"); JSONArray cards=data.getJSONArray("cards");
            for(int i=0;i<cards.length();i++) {
                JSONObject card=cards.getJSONObject(i);
                String head=card.optString("headword");
                if(head.isEmpty()) continue;
                StringBuilder body=new StringBuilder(card.optString("phonetic")).append("\n\n")
                        .append(card.optString("posFull")).append("  ").append(card.optString("meaning"));
                StringBuilder keys=new StringBuilder(head);
                JSONArray family=card.optJSONArray("members");
                if(family!=null) for(int j=0;j<family.length();j++) {
                    JSONObject member=family.getJSONObject(j);
                    if(member.optBoolean("isHeadword"))continue;
                    JSONObject word=words.optJSONObject(member.optString("wordId"));
                    if(word==null)continue;
                    String label=word.optString("display",word.optString("word"));
                    keys.append(" ").append(label);
                    body.append("\n\n").append(label).append("   ").append(member.optString("posFull"))
                            .append("\n").append(member.optString("meaning"));
                }
                add(new Item("英语","词族",keys.toString(),head,card.optString("chapter")+" · "+card.optString("phonetic"),
                        "",0,-1,-1,body.toString()));
            }
        } else if(path.equals(EN)) {
            JSONArray words=data.getJSONArray("all");
            for(int k=0;k<words.length();k++) {
                JSONArray t=words.getJSONArray(k);
                add(new Item("英语","阅读词汇","",t.getString(0),t.optString(4)+" · 阅读预习","",0,-1,-1,
                        t.optString(1)+"\n\n"+t.optString(2)+"\n\n"+t.optString(5)));
            }
        }
    }
    private void target(String s,String kind,String key,String topic,JSONObject t) {
        String path=t.optString("path"); int n=t.optInt("p",0);
        if(!path.endsWith(".pdf") || n<1 || path.startsWith("/") || path.contains("../")) return;
        JSONArray anchor=t.optJSONArray("anchor");
        double x=anchor==null?-1:anchor.optDouble(0,-1), y=anchor==null?-1:anchor.optDouble(1,-1);
        String printed=t.optString("printed");
        String desc=topic+"   ·   PDF "+n+(printed.isEmpty() || printed.equals(""+n)?"":"   ·   书本 "+printed);
        add(new Item(s,kind,key,t.optString("g")+"  "+t.optString("t"),desc,path,n,x,y,""));
    }
    List<Item> filter(String subject,String kind,String query,String path,int page) {
        String q=query.trim().toLowerCase(Locale.ROOT);
        List<Item> hits=new ArrayList<>();
        for(Item item:groups.get(subject)) {
            if(kind.equals("本页")) { if(!item.path.equals(path)||item.page!=page) continue; }
            else if(!kind.equals("全部")&&!kind.equals(item.kind)) continue;
            if(q.isEmpty()||item.query.contains(q)) hits.add(item);
        }
        String number="第"+q+"题";
        boolean numeric=q.matches("[0-9]+");
        if(numeric&&subject.equals("数学")&&hits.stream().anyMatch(i->i.key.equals(q)||i.title.contains(number)))
            hits.removeIf(i->!i.key.equals(q)&&!i.title.contains(number));
        hits.sort(Comparator.comparingInt((Item i)->{
            boolean missing=i.page>0 && resolve(i.path)==null;
            int match=!q.isEmpty()&&(i.key.equalsIgnoreCase(q)||i.title.equalsIgnoreCase(q))?0:
                    !q.isEmpty()&&i.title.contains(number)?1:2;
            return match*2+(missing?1:0);
        }));
        return hits;
    }
}
