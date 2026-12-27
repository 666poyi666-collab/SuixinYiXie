package local.poyi.handnote;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;

/** Read only the editable page into memory. Other pages and plugin metadata pass through. */
final class InkPage {
    static JSONArray read(InputStream input, int page) throws Exception {
        try (JsonReader r = new JsonReader(new BufferedReader(new InputStreamReader(input,
                StandardCharsets.UTF_8.newDecoder()), 65536))) {
            return process(r, page, null, null,null);
        }
    }

    static void write(InputStream input, int page, JSONArray strokes, OutputStream output) throws Exception {
        write(input,page,strokes,output,UUID.randomUUID().toString().replace("-",""));
    }
    static void write(InputStream input, int page, JSONArray strokes, OutputStream output, String newRevision) throws Exception {
        if(!newRevision.matches("[a-f0-9]{32}"))throw new IOException("无效笔迹版本");
        try (JsonReader r = new JsonReader(new BufferedReader(new InputStreamReader(input,
                StandardCharsets.UTF_8.newDecoder()), 65536));
             JsonWriter w = new JsonWriter(new BufferedWriter(new OutputStreamWriter(output,
                     StandardCharsets.UTF_8), 65536))) {
            process(r, page, w, strokes,newRevision);
        }
    }

    private static JSONArray process(JsonReader r, int page, JsonWriter w, JSONArray replacement,String newRevision) throws Exception {
        r.setStrictness(Strictness.STRICT);
        String key = Integer.toString(page);
        JSONArray result = new JSONArray();
        Set<String> fields = new HashSet<>();
        r.beginObject();
        if (w != null) w.beginObject();
        while (r.hasNext()) {
            String field = r.nextName();
            if (!fields.add(field)) throw new IOException("笔迹文件中字段重复");
            if (field.equals("transaction") && r.peek() != JsonToken.NULL)
                throw new IOException("电脑端正在处理笔迹，稍后重试");
            if (field.equals("version")) {
                if (r.nextInt() != 3) throw new IOException("暂不支持此笔迹版本");
                if (w != null) w.name(field).value(3);
            } else if (field.equals("reviewRevision") && w != null) {
                r.skipValue();
            } else if (field.equals("pages")) {
                if (w != null) {
                    w.name("reviewRevision").value(newRevision);
                    w.name(field).beginObject();
                }
                Set<String> keys = new HashSet<>();
                r.beginObject();
                while (r.hasNext()) {
                    String name = r.nextName();
                    if (!keys.add(name) || r.peek() != JsonToken.BEGIN_ARRAY)
                        throw new IOException("笔迹页格式错误");
                    if (w != null) w.name(name);
                    if (!key.equals(name)) {
                        if (w == null) r.skipValue(); else transfer(r, w, 0);
                    } else if (w != null) {
                        r.skipValue();
                        w.jsonValue(replacement.toString());
                    } else {
                        StringWriter buffer = new StringWriter();
                        try (JsonWriter tmp = new JsonWriter(buffer)) { transfer(r, tmp, 0); }
                        result = new JSONArray(buffer.toString());
                        index(result);
                    }
                }
                r.endObject();
                if (w != null) {
                    if (!keys.contains(key)) w.name(key).jsonValue(replacement.toString());
                    w.endObject();
                }
            } else if (w == null) r.skipValue();
            else transfer(r, w.name(field), 0);
        }
        r.endObject();
        if (!fields.contains("pages") || !fields.contains("version") || r.peek() != JsonToken.END_DOCUMENT)
            throw new IOException("笔迹文件不完整，已停止写入");
        if (w != null) w.endObject();
        return result;
    }

    private static void transfer(JsonReader r, JsonWriter w, int depth) throws IOException {
        if (depth > 128) throw new IOException("笔迹文件嵌套过深");
        switch (r.peek()) {
            case BEGIN_OBJECT:
                r.beginObject(); w.beginObject();
                while (r.hasNext()) transfer(r, w.name(r.nextName()), depth + 1);
                r.endObject(); w.endObject(); break;
            case BEGIN_ARRAY:
                r.beginArray(); w.beginArray();
                while (r.hasNext()) transfer(r, w, depth + 1);
                r.endArray(); w.endArray(); break;
            case NULL: r.nextNull(); w.nullValue(); break;
            case BOOLEAN: w.value(r.nextBoolean()); break;
            case STRING: w.value(r.nextString()); break;
            case NUMBER: w.jsonValue(r.nextString()); break;
            default: throw new IOException("笔迹数据异常");
        }
    }

    static void validatePage(JSONArray page)throws Exception { index(page); }

    private static Map<String, JSONObject> index(JSONArray strokes) throws Exception {
        Map<String, JSONObject> map = new LinkedHashMap<>();
        for (int i = 0; i < strokes.length(); i++) {
            JSONObject s = strokes.getJSONObject(i);
            if (s.optJSONArray("p") == null) throw new IOException("笔迹缺少坐标");
            String id = s.optString("id", "");
            String key = id.isEmpty() ? "legacy:" + s : "id:" + id;
            if (map.put(key, s) != null) throw new IOException("同一页出现重复笔迹编号");
        }
        return map;
    }

    private static boolean same(JSONObject a, JSONObject b) {
        return a == b || (a != null && b != null && a.toString().equals(b.toString()));
    }

    static JSONArray merge(JSONArray base, JSONArray local, JSONArray remote) throws Exception {
        return merge(base,local,remote,null);
    }

    static JSONArray merge(JSONArray base, JSONArray local, JSONArray remote, JSONArray writing) throws Exception {
        Map<String, JSONObject> b = index(base), l = index(local), r = index(remote);
        Map<String, JSONObject> pending = writing==null?null:index(writing);
        // A split creates new IDs in the middle of a drawing. When the shared page is unchanged
        // preserve local painter order (and the exact draft) instead of moving those fragments on top.
        if(b.size()==r.size()){
            Iterator<Map.Entry<String,JSONObject>> other=r.entrySet().iterator();
            boolean identical=true;
            for(Map.Entry<String,JSONObject> e:b.entrySet()){
                Map.Entry<String,JSONObject> item=other.next();
                if(!e.getKey().equals(item.getKey())||!same(e.getValue(),item.getValue())){identical=false;break;}
            }
            if(identical)return local;
        }
        Set<String> ids = new LinkedHashSet<>(r.keySet());
        ids.addAll(l.keySet());
        JSONArray result = new JSONArray();
        for (String id : ids) {
            JSONObject original = b.get(id), here = l.get(id), there = r.get(id);
            if(pending!=null&&!same(original,there)&&same(pending.get(id),there))original=there;
            boolean edited = !same(original, here);
            if (edited && !same(original, there) && !same(here, there))
                throw new IOException("两端改动了同一笔，已暂停写回");
            JSONObject chosen = edited ? here : there;
            if (chosen != null) result.put(chosen);
        }
        return result;
    }
}
