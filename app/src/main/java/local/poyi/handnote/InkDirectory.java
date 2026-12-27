package local.poyi.handnote;

import org.json.JSONArray;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * A disposable, byte-preserving index for bounded v3 sidecars. The first open always
 * validates the whole file with InkPage; an index is only used on those same bytes.
 * Replacements splice a single page and revision, leaving unknown fields byte-identical.
 */
final class InkDirectory {
    static final int LIMIT=20*1024*1024;
    private final byte[] bytes;
    private final Map<Integer,Span> pages=new HashMap<>();
    private int insert, revisionInsert;
    private Span revision;
    private int p;
    private static final class Span {
        final int begin,end;
        Span(int a,int b){begin=a;end=b;}
    }

    static InkDirectory open(byte[] raw) throws Exception {
        if(raw.length>LIMIT) throw new IOException("笔迹超出内存索引限制");
        InkPage.read(new ByteArrayInputStream(raw),0);
        return new InkDirectory(raw);
    }

    private InkDirectory(byte[] raw)throws IOException {
        bytes=raw;
        if(bytes.length>=3 && (bytes[0]&255)==239 && (bytes[1]&255)==187 && (bytes[2]&255)==191)p=3;
        expect('{');
        do {
            int keyPosition=p;
            String key=name();
            expect(':'); space();
            if("pages".equals(key)){
                revisionInsert=keyPosition;
                expect('{');space();
                if(peek()!='}') do {
                    String page=name();
                    int id;
                    try{id=Integer.parseInt(page);}catch(NumberFormatException e){throw new IOException("未知页码",e);}
                    if(id<=0 || !page.equals(Integer.toString(id))) throw new IOException("笔迹页码格式无效");
                    expect(':');space();
                    int start=p;
                    if(peek()!='[')throw new IOException("无效页面");
                    skip();
                    if(pages.put(id,new Span(start,p))!=null)throw new IOException("重复的页码");
                }while(comma());
                space(); insert=p;expect('}');
            } else {
                int start=p;skip();
                if("reviewRevision".equals(key))revision=new Span(start,p);
            }
        }while(comma());
        expect('}');space();
        if(insert==0||p!=bytes.length)throw new IOException("无效的笔迹索引");
    }
    private int peek()throws IOException {
        if(p>=bytes.length)throw new EOFException("笔迹索引不完整");
        return bytes[p]&255;
    }
    private void space(){while(p<bytes.length && (bytes[p]&255)<=32)p++;}
    private void expect(int value)throws IOException{
        space();if(peek()!=value)throw new IOException("笔迹结构与索引不符");p++;
    }
    private boolean comma()throws IOException{
        space();if(peek()!=',')return false;
        p++;space();return true;
    }
    // Deliberately fall back to streaming on escaped property names.
    private String name()throws IOException{
        expect('"');int start=p;
        while(peek()!='"') {
            if(bytes[p]=='\\')throw new IOException("转义字段改用流式读取");
            p++;
        }
        String text=new String(bytes,start,p-start,StandardCharsets.UTF_8);p++;
        return text;
    }
    private void string()throws IOException{
        p++;
        while(p<bytes.length) {
            byte b=bytes[p++];
            if(b=='"')return;
            if(b=='\\')p++;
        }
        throw new EOFException("字符串被截断");
    }
    private void skip()throws IOException{
        int c=peek();
        if(c=='"'){string();return;}
        if(c!='['&&c!='{'){
            while(p<bytes.length && bytes[p]!=',' && bytes[p]!='}' && (bytes[p]&255)>32)p++;
            return;
        }
        int depth=0;
        do {
            byte b=bytes[p];
            if(b=='"')string();
            else {
                if(b=='{'||b=='[')depth++;
                if(b=='}'||b==']')depth--;
                p++;
            }
            if(p>=bytes.length && depth>0)throw new EOFException("嵌套对象截断");
        }while(depth>0);
    }

    // Two independent guarantees. The full file is still checked before replacing
    // the sidecar. The per-page fingerprint only decides if this page needs a merge.
    byte[] fingerprint(int page)throws Exception{
        Span value=pages.get(page);
        java.security.MessageDigest sum=java.security.MessageDigest.getInstance("SHA-256");
        if(value!=null)sum.update(bytes,value.begin,value.end-value.begin);
        return sum.digest();
    }

    JSONArray read(int page)throws Exception{
        Span value=pages.get(page);
        if(value==null)return new JSONArray();
        JSONArray strokes=new JSONArray(new String(bytes,value.begin,value.end-value.begin,StandardCharsets.UTF_8));
        InkPage.validatePage(strokes);
        return strokes;
    }

    String revision() {
        if(revision==null||revision.end-revision.begin!=34)return null;
        String name=new String(bytes,revision.begin+1,32,StandardCharsets.UTF_8);
        return name.matches("[0-9a-f]{32}")?name:null;
    }

    byte[] rewrite(int page, JSONArray edited)throws Exception{
        return rewrite(page,edited,UUID.randomUUID().toString().replace("-",""));
    }
    byte[] rewrite(int page, JSONArray edited,String newRevision)throws Exception{
        if(!newRevision.matches("[a-f0-9]{32}"))throw new IOException("无效笔迹版本");
        if(page<1)throw new IOException("无效页码");
        InkPage.validatePage(edited);
        String replacement=edited.toString();
        if(replacement==null)throw new IOException("笔迹无法序列化");
        Span dest=pages.get(page);
        if(dest==null){
            dest=new Span(insert,insert);
            replacement=(pages.isEmpty()?"":",")+"\""+page+"\":"+replacement;
        }
        String revisionText="\""+newRevision+"\"";
        Span tag=revision;
        if(tag==null) {
            tag=new Span(revisionInsert,revisionInsert);
            revisionText="\"reviewRevision\":"+revisionText+",";
        }
        if(tag.begin>dest.begin) return splice(dest,replacement,tag,revisionText);
        return splice(tag,revisionText,dest,replacement);
    }

    private byte[] splice(Span a,String first,Span b,String second)throws IOException{
        byte[] x=first.getBytes(StandardCharsets.UTF_8), y=second.getBytes(StandardCharsets.UTF_8);
        if(a.end>b.begin)throw new IOException("笔迹索引重叠");
        byte[] output=new byte[bytes.length-(a.end-a.begin)-(b.end-b.begin)+x.length+y.length];
        int offset=0;
        System.arraycopy(bytes,0,output,0,a.begin);offset+=a.begin;
        System.arraycopy(x,0,output,offset,x.length);offset+=x.length;
        System.arraycopy(bytes,a.end,output,offset,b.begin-a.end);offset+=b.begin-a.end;
        System.arraycopy(y,0,output,offset,y.length);offset+=y.length;
        System.arraycopy(bytes,b.end,output,offset,bytes.length-b.end);
        return output;
    }
}
