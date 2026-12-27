package local.poyi.handnote;

import com.google.gson.JsonObject;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static local.poyi.handnote.StudyJson.*;

/** Private draft, one per vault/card/attempt. A grade starts a new attempt without deleting evidence. */
final class StudyDraft {
    private static final Object LOCK=new Object();
    private final File folder;
    StudyDraft(File root,String scope) {
        folder=root==null?null:new File(new File(root,"study-drafts"),hash(scope));
    }
    private Path file(StudyCard card,String attempt) throws IOException {
        if(folder==null) throw new IOException("未配置应用私有草稿目录");
        if(!card.canWrite) throw new IOException("此卡不支持重做手写");
        return new File(folder,hash(card.item.data.key()+"\n"+attempt)+".json").toPath();
    }
    private static String load(Path p) throws IOException {
        if(Files.notExists(p)) return null;
        if(Files.size(p)>MAX_EVENT) throw new IOException("本地草稿过大，已保留原件");
        return new String(Files.readAllBytes(p),StandardCharsets.UTF_8);
    }
    JSONArray read(StudyCard card,String attempt) throws IOException {
        synchronized(LOCK) {
            String raw=load(file(card,attempt));
            if(raw==null) { card.draftVersion=NONE; return new JSONArray(); }
            try {
                JsonObject doc=parse(raw).getAsJsonObject();
                if(num(doc,"version")!=3 || !card.version.equals(str(doc,"source")) ||
                        !attempt.equals(str(doc,"attempt"))) throw new IOException("题面版本已改变，旧草稿已保留");
                JSONArray strokes=decode(doc.getAsJsonArray("strokes").toString());
                card.draftVersion=hash(raw);
                return strokes;
            } catch(RuntimeException e) { throw new IOException("草稿格式异常，已保留原件"); }
        }
    }
    private static void check(StudyCard card,Path p) throws IOException {
        if(card.draftVersion==null) throw new IOException("请先载入当前练习的草稿");
        if(!card.draftVersion.equals(hash(load(p)))) throw new IOException("草稿已由另一窗口更新，请重新打开");
    }
    void verify(StudyCard card,String attempt) throws IOException {
        synchronized(LOCK) { check(card,file(card,attempt)); }
    }
    void save(StudyCard card,String attempt,JSONArray strokes) throws IOException {
        synchronized(LOCK) {
            Path path=file(card,attempt);
            check(card,path);
            String encoded=encode(strokes);
            if(strokes.length()==0 && NONE.equals(card.draftVersion)) return;
            String raw="{\"version\":3,\"source\":\""+card.version+"\",\"attempt\":\""+attempt+"\",\"strokes\":"+encoded+"}";
            String version=hash(raw);
            if(version.equals(card.draftVersion)) return;
            Files.createDirectories(path.getParent());
            Path tmp=Files.createTempFile(path.getParent(),"edit-",".tmp");
            try {
                try(FileOutputStream out=new FileOutputStream(tmp.toFile())) {
                    out.write(raw.getBytes(StandardCharsets.UTF_8)); out.getFD().sync();
                }
                if(!raw.equals(load(tmp))) throw new IOException("私有草稿回读失败");
                check(card,path);
                Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                card.draftVersion=version;
            } finally { Files.deleteIfExists(tmp); }
        }
    }

    static JSONArray decode(String text) throws IOException {
        try {
            JSONArray strokes=new JSONArray(text);
            validate(strokes);
            return strokes;
        } catch(JSONException bad) { throw new IOException("笔迹格式异常"); }
    }
    static String encode(JSONArray strokes) throws IOException {
        validate(strokes);
        String raw=strokes.toString();
        if(raw==null||raw.getBytes(StandardCharsets.UTF_8).length>MAX_EVENT-65536) throw new IOException("手写页过大，请先保留草稿");
        return raw;
    }
    private static void validate(JSONArray strokes) throws IOException {
        if(strokes==null) throw new IOException("缺少手写页");
        Set<String> ids=new HashSet<>();
        for(int n=0;n<strokes.length();n++) {
            JSONObject stroke=strokes.optJSONObject(n);
            if(stroke==null) throw new IOException("笔迹数据异常");
            String id=stroke.optString("id","");
            JSONArray points=stroke.optJSONArray("p");
            if(!(stroke.opt("id") instanceof String)||id.trim().isEmpty()||id.matches("(?s).*\\p{Cntrl}.*")||
                    !ids.add(id)||points==null||points.length()==0)
                throw new IOException("笔迹编号重复或缺少坐标");
            boolean shape="shape".equals(stroke.optString("t",""));
            for(int j=0;j<points.length();j++) {
                JSONArray p=points.optJSONArray(j);
                if(p==null||p.length()<2) throw new IOException("笔迹缺少坐标");
                for(int k=0;k<p.length();k++) {
                    double v=p.optDouble(k,Double.NaN);
                    if(!(p.opt(k) instanceof Number)||!Double.isFinite(v)||(k<2&&(v<(shape?-3:0)||v>(shape?4:1))))
                        throw new IOException("笔迹坐标范围异常");
                }
            }
        }
    }
}
