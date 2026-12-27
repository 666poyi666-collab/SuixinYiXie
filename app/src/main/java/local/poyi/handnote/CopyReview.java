package local.poyi.handnote;

import com.google.gson.stream.*;
import com.google.gson.Strictness;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** Read-only local comparison. A matching copy says nothing about another device's receipt. */
final class CopyReview {
    static final int LIMIT=12*1024*1024;
    static String original(String path){
        int dot=path.lastIndexOf(".pdf.ink");
        if(dot<path.lastIndexOf('/')+1)return "";
        String tail=path.substring(dot);
        if(!tail.startsWith(".pdf.ink.sync-conflict-")&&!tail.startsWith(".pdf.ink.json.sync-conflict-")&&
            !tail.startsWith(".pdf.ink.json.recovery-")&&!tail.startsWith(".pdf.ink.json.recovered-"))return "";
        return path.substring(0,dot+4);
    }
    static final class Result {
        final int count,extra,changed;
        Result(int count,int extra,int changed){this.count=count;this.extra=extra;this.changed=changed;}
        boolean covered(){return extra==0&&changed==0;}
        String detail(){
            if(covered())return count==0?"未发现手写笔迹，副本仍保留":"副本中 "+count+" 笔已全部包含在本机主文件中";
            return "仅副本有 "+extra+" 笔，同一笔内容不同 "+changed+" 笔。请保留两份，核对后再编辑";
        }
    }
    static Result compare(Map<String,byte[]> main,Map<String,byte[]> backup){
        int extra=0,changed=0;
        for(Map.Entry<String,byte[]> pair:backup.entrySet()){
            byte[] other=main.get(pair.getKey());
            if(other==null)extra++;
            else if(!Arrays.equals(other,pair.getValue()))changed++;
        }
        return new Result(backup.size(),extra,changed);
    }
    private static void mark(MessageDigest digest,int type,String text){
        digest.update((byte)type);
        byte[] b=text.getBytes(StandardCharsets.UTF_8);
        digest.update((byte)(b.length>>>24));digest.update((byte)(b.length>>>16));
        digest.update((byte)(b.length>>>8));digest.update((byte)b.length);digest.update(b);
    }
    // Stream point arrays instead of retaining two complete handwriting documents.
    private static void consume(JsonReader in,MessageDigest digest,int depth)throws IOException{
        if(depth>32)throw new IOException();
        switch(in.peek()){
            case BEGIN_OBJECT:
                digest.update((byte)'{');in.beginObject();
                while(in.hasNext()){mark(digest,'k',in.nextName());consume(in,digest,depth+1);}
                in.endObject();digest.update((byte)'}');break;
            case BEGIN_ARRAY:
                digest.update((byte)'[');in.beginArray();
                while(in.hasNext())consume(in,digest,depth+1);
                in.endArray();digest.update((byte)']');break;
            case NUMBER:
                String number=in.nextString();
                if(number.endsWith(".0"))number=number.substring(0,number.length()-2);
                mark(digest,'n',number);break;
            case STRING:mark(digest,'s',in.nextString());break;
            case BOOLEAN:digest.update((byte)(in.nextBoolean()?'t':'f'));break;
            case NULL:in.nextNull();digest.update((byte)'0');break;
            default:throw new IOException();
        }
    }
    static Map<String,byte[]> index(InputStream input)throws Exception{
        Map<String,byte[]> out=new HashMap<>();
        boolean version=false,pages=false;
        try(JsonReader in=new JsonReader(new InputStreamReader(input,StandardCharsets.UTF_8))){
            in.setStrictness(Strictness.STRICT);
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            in.beginObject();
            while(in.hasNext()){
                String key=in.nextName();
                if(key.equals("version")){
                    if(version||in.nextInt()!=3)throw new IOException();
                    version=true;continue;
                }
                if(!key.equals("pages")){in.skipValue();continue;}
                if(pages)throw new IOException();
                pages=true;in.beginObject();
                Set<String> seen=new HashSet<>();
                while(in.hasNext()){
                    String page=in.nextName();
                    if(!page.matches("[1-9][0-9]*")||!seen.add(page))throw new IOException();
                    in.beginArray();
                    while(in.hasNext()){
                        if(out.size()>=40000)throw new IOException();
                        String id=null;boolean points=false;
                        in.beginObject();
                        Set<String> fields=new HashSet<>();
                        while(in.hasNext()){
                            String field=in.nextName();
                            if(!fields.add(field))throw new IOException();
                            if(field.equals("id")){
                                if(in.peek()!=JsonToken.STRING)throw new IOException();
                                id=in.nextString();continue;
                            }
                            if(field.equals("p"))points=in.peek()==JsonToken.BEGIN_ARRAY;
                            mark(digest,'k',field);consume(in,digest,0);
                        }
                        in.endObject();
                        if(!points||id==null||id.isEmpty()||out.put(page+"/"+id,digest.digest())!=null)throw new IOException();
                    }
                    in.endArray();
                }
                in.endObject();
            }
            in.endObject();
            if(!version||!pages||in.peek()!=JsonToken.END_DOCUMENT)throw new IOException();
        }
        return out;
    }
}
