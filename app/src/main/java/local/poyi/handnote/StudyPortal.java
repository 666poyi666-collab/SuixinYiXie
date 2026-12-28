package local.poyi.handnote;

import java.io.*;
import java.util.*;
import org.json.*;

/** A per-subject capability. The page can address catalog keys, never files or arbitrary events. */
final class StudyPortal {
    private final String subject;
    private final SubjectCatalog catalog;
    private final StudyStore store;
    private final Map<String,SubjectCatalog.Item> items=new LinkedHashMap<>();
    private final LinkedHashMap<Integer,StudyCard> opened=new LinkedHashMap<>();
    private int serial;
    StudyPortal(String subject,SubjectCatalog catalog,StudyStore store){
        this.subject=subject;this.catalog=catalog;this.store=store;
        for(SubjectCatalog.Item item:catalog.groups.get(subject))items.putIfAbsent(item.data.key(),item);
    }
    private JSONObject listing(JSONObject input)throws Exception{
        String type=input.optString("type"),query=input.optString("query").trim().toLowerCase(Locale.ROOT);
        int skip=Math.min(100000,Math.max(0,input.optInt("offset")));
        if(query.length()>150)throw new IOException("关键词太长");
        JSONArray list=new JSONArray();
        int count=0;
        Collection<SubjectCatalog.Item> options=input.optBoolean("due")?
                catalog.filter(subject,"待复习","","",0):items.values();
        for(SubjectCatalog.Item item:options){
            SubjectData d=item.data;
            if(!type.isEmpty()&&!d.type.equals(type)||!query.isEmpty()&&!item.query.contains(query))continue;
            if(input.optBoolean("logged")&&!d.status.recorded)continue;
            if(count++<skip||list.length()>=48)continue;
            list.put(new JSONObject().put("key",d.key()).put("name",item.title).put("kind",item.kind)
                    .put("info",shorten(item.detail)).put("page",item.page)
                    .put("status",catalog.status(item)).put("due",d.status.due<=catalog.clock.millis()));
        }
        return new JSONObject().put("items",list).put("total",count);
    }
    private String shorten(String text){return text.length()>105?text.substring(0,104)+"…":text;}
    private JSONObject open(String key)throws Exception{
        SubjectCatalog.Item item=items.get(key);
        if(item==null||!item.subject.equals(subject))throw new IOException("没有匹配的本机资料，请核对同步");
        StudyCard card=store.open(item);
        JSONArray actions=new JSONArray();
        for(StudyAction a:card.actions)actions.put(new JSONObject().put("id",a.id).put("label",a.label)
                .put("text",a.needsText).put("hint",a.hint).put("rating",a.rating));
        int handle=++serial;
        JSONObject out=new JSONObject().put("handle",handle).put("key",key).put("title",card.title)
                .put("prompt",card.prompt).put("answer",card.answer).put("hint",card.hint)
                .put("status",card.status).put("actions",actions).put("kind",item.kind)
                .put("picture",!card.image.isEmpty()).put("solution",!card.answerImage.isEmpty())
                .put("page",item.page).put("hand",card.canWrite);
        if(card.canWrite)out.put("draft",store.readDraft(card));
        if(item.data.type.equals("document")||item.page>0)
            out.put("book",item.path);
        if(!card.previous.isEmpty())out.put("recorded",true);
        opened.put(handle,card);
        if(opened.size()>24)opened.remove(opened.keySet().iterator().next());
        return out;
    }
    private StudyCard checked(JSONObject req)throws Exception{
        StudyCard card=opened.get(req.getInt("handle"));
        if(card==null||!subject.equals(card.item.subject))throw new IOException("练习已更新，请重新打开");
        return card;
    }
    synchronized JSONObject handle(JSONObject req)throws Exception{
        String op=req.getString("op");
        if(op.equals("list"))return listing(req);
        if(op.equals("open"))return open(req.getString("key"));
        if(op.equals("status")){
            StudyStats s=store.stats();
            return new JSONObject().put("pending",s.pending).put("received",s.received)
                    .put("applied",s.applied).put("conflicts",s.conflicts+s.invalid);
        }
        StudyCard card=checked(req);
        if(op.equals("photo")){
            String name=req.optBoolean("answer")?card.answerImage:card.image;
            if(name.isEmpty())throw new IOException("没有对应插图");
            byte[] img=store.image(name);
            return new JSONObject().put("base64",Base64.getEncoder().encodeToString(img));
        }
        if(op.equals("previous")&&card.canWrite)
            return new JSONObject().put("ink",store.lastInk(card));
        if(op.equals("draft")&&card.canWrite){
            store.saveDraft(card,req.getJSONArray("ink"));return new JSONObject().put("ok",true);
        }
        if(!op.equals("submit"))throw new IOException("不支持的插件操作");
        StudyAction selected=null;
        for(StudyAction a:card.actions)if(a.id.equals(req.getString("action")))selected=a;
        if(selected==null)throw new IOException("该题当前不可提交");
        String text=selected.needsText?req.getString("text"):"";
        JSONArray strokes=card.canWrite&&selected.rating?store.readDraft(card):null;
        StudyResult result=store.save(card,selected,text,0,strokes);
        opened.remove(req.getInt("handle"));
        JSONObject reply=new JSONObject().put("saved",true).put("duplicate",result.duplicate)
                .put("status",result.card.status).put("message",result.message);
        if(card.item.data.type.equals("word")&&result.card.context.has("progress"))
            reply.put("progress",new JSONObject(result.card.context.get("progress").toString()));
        return reply;
    }
}
