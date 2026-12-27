package local.poyi.handnote;

import com.google.gson.*;
import java.util.*;
import java.util.regex.*;
import static local.poyi.handnote.StudyJson.*;

/** The atlas ships some default rows as static array/object literals, not in user state.
 * Accept only literals from named declarations. Never load or execute a module or a template. */
final class StudyAtlasSource {
    static final String BASE="生物语文/插件源码/atlas/";
    static final String COURSE=BASE+"course.local.mjs", MANUSCRIPT=BASE+"manuscript.mjs", QUESTIONS=BASE+"questions.local.mjs";
    private final String input;
    private int pos;
    private StudyAtlasSource(String source,int begin) { input=source; pos=begin; }
    static JsonElement literal(String source,String name) {
        Matcher m=Pattern.compile("(?m)^export\\s+const\\s+"+Pattern.quote(name)+"\\s*=\\s*").matcher(source);
        if(!m.find()) throw new IllegalArgumentException();
        StudyAtlasSource reader=new StudyAtlasSource(source,m.end());
        JsonElement result=reader.read(0);
        int end=reader.pos;
        reader.space();
        boolean nextExport=source.startsWith("export const ",reader.pos)&&source.substring(end,reader.pos).contains("\n");
        if(reader.pos<source.length() && source.charAt(reader.pos)!=';' &&
                !nextExport&&!(name.equals("baseQuestions")&&source.startsWith(".map(",reader.pos))) throw new IllegalArgumentException();
        return result;
    }
    private void space() {
        while(pos<input.length()) {
            if(Character.isWhitespace(input.charAt(pos))) { pos++; continue; }
            if(input.startsWith("//",pos)) { int nl=input.indexOf('\n',pos); pos=nl<0?input.length():nl+1; continue; }
            break;
        }
    }
    private boolean take(char ch) {
        space();
        if(pos>=input.length()||input.charAt(pos)!=ch) return false;
        pos++; return true;
    }
    private String token() {
        space(); int start=pos;
        while(pos<input.length() && (Character.isLetterOrDigit(input.charAt(pos))||"_-.".indexOf(input.charAt(pos))>=0)) pos++;
        if(pos==start) throw new IllegalArgumentException();
        return input.substring(start,pos);
    }
    private String quoted() {
        char quote=input.charAt(pos++);
        StringBuilder result=new StringBuilder();
        while(pos<input.length()) {
            char ch=input.charAt(pos++);
            if(ch==quote) return result.toString();
            if(ch=='\r'||ch=='\n') throw new IllegalArgumentException();
            if(ch=='\\') {
                ch=input.charAt(pos++);
                if(ch=='u') { ch=(char)Integer.parseInt(input.substring(pos,pos+4),16); pos+=4; }
                else if(ch=='n') ch='\n';
                else if(ch=='t') ch='\t';
                else if(ch=='r') ch='\r';
                else if("'\"\\/".indexOf(ch)<0) throw new IllegalArgumentException();
            }
            result.append(ch);
        }
        throw new IllegalArgumentException();
    }
    private boolean quotedStart() { space(); char ch=input.charAt(pos); return ch=='\''||ch=='"'; }
    private JsonElement read(int depth) {
        if(depth>12) throw new IllegalArgumentException();
        if(take('[')) {
            JsonArray array=new JsonArray();
            while(!take(']')) {
                array.add(read(depth+1));
                if(take(']')) break;
                if(!take(',')) throw new IllegalArgumentException();
            }
            return array;
        }
        if(take('{')) {
            JsonObject result=new JsonObject();
            while(!take('}')) {
                String key=quotedStart()?quoted():token();
                if(result.has(key)||!take(':')) throw new IllegalArgumentException();
                result.add(key,read(depth+1));
                if(take('}')) break;
                if(!take(',')) throw new IllegalArgumentException();
            }
            return result;
        }
        if(quotedStart()) return new JsonPrimitive(quoted());
        return parse(token());
    }

    static Map<String,JsonObject> rows(String input) {
        Map<String,JsonObject> rows=new LinkedHashMap<>();
        JsonObject text=literal(input,"text").getAsJsonObject();
        for(JsonElement el:literal(input,"rows").getAsJsonArray()) {
            JsonArray row=el.getAsJsonArray();
            String id=str(row,0), body=or(str(text,id),str(row,3));
            if(id.isEmpty()||body.isEmpty()||rows.containsKey(id)) throw new IllegalArgumentException();
            rows.put(id,fields("id",id,"title",str(row,2),"body",body,"map","jj36"));
        }
        return rows;
    }
    static Map<String,String> labels(String input) {
        Map<String,String> labels=new HashMap<>();
        for(JsonElement el:literal(input,"labels").getAsJsonArray()) {
            JsonArray row=el.getAsJsonArray();
            String id=str(row,0),name=str(row,5).replace("\n","");
            if(id.isEmpty()||name.isEmpty()||labels.put(id,name)!=null) throw new IllegalArgumentException();
        }
        return labels;
    }
    static Map<String,JsonObject> questions(String input) {
        Map<String,JsonObject> items=new LinkedHashMap<>();
        for(JsonElement el:literal(input,"baseQuestions").getAsJsonArray()) {
            JsonArray q=el.getAsJsonArray();
            String key=str(q,0);
            if(key.isEmpty()||str(q,8).isEmpty()||items.containsKey(key)) throw new IllegalArgumentException();
            items.put(key,fields("key",key,"source",str(q,1),"number",str(q,2),"img",str(q,3),
                    "kind",str(q,6),"origin",str(q,7),"prompt",str(q,8),"thinking",str(q,9),"solution",str(q,10)));
        }
        return items;
    }
}
