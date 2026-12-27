package local.poyi.handnote;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.json.*;

/** A local sync manifest is an untrusted hint. It never selects a URL or a directory. */
final class UpdateRecord {
    static final String FOLDER=".sxxy-updates", INDEX="latest.json";
    static final int LIMIT=64*1024*1024;
    final int code,size;
    final String name,digest,summary,channel,file;
    private static String string(JSONObject data,String key)throws JSONException {
        Object v=data.get(key);
        if(!(v instanceof String))throw new JSONException("字段类型异常");
        return (String)v;
    }
    private static int integer(JSONObject data,String key)throws JSONException {
        Object v=data.get(key);
        if(!(v instanceof Integer))throw new JSONException("字段类型异常");
        return (Integer)v;
    }
    UpdateRecord(String json,String expected)throws IOException {
        try{
            JSONObject data=new JSONObject(json);
            code=integer(data,"versionCode");size=integer(data,"bytes");
            name=string(data,"versionName");digest=string(data,"sha256");
            summary=string(data,"notes").trim();channel=string(data,"channel");
            if(integer(data,"schema")!=1||!expected.equals(string(data,"package"))
                    ||code<1||size<1||size>LIMIT||!digest.matches("[0-9a-f]{64}")
                    ||!name.matches("[0-9]{1,4}\\.[0-9]{1,4}\\.[0-9]{1,4}")
                    ||!("preview".equals(channel)||"stable".equals(channel))
                    ||summary.length()>680||summary.isEmpty()||summary.matches("(?s).*[\\x00-\\x08\\x0b-\\x1f\\u202a-\\u202e\\u2066-\\u2069].*"))
                throw new JSONException("版本信息不匹配");
            file="sxxy-"+code+"-"+digest.substring(0,12)+".apk";
        }catch(JSONException invalid){throw new IOException("版本清单不完整，请等同步完成后重试。",invalid);}
    }
    boolean newerThan(long installed){return code>installed;}
    void copyAndVerify(InputStream in,OutputStream out)throws IOException {
        MessageDigest hash;
        try{hash=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException ex){throw new IOException("无法核对安装包。",ex);}
        byte[] buffer=new byte[32768];int count=0;
        for(int n;(n=in.read(buffer))!=-1;){
            if(n>size-count)throw new IOException("安装包大小异常，请重新同步。");
            count+=n;hash.update(buffer,0,n);out.write(buffer,0,n);
        }
        if(count!=size)throw new IOException("安装包还没收全，请稍后重试。");
        StringBuilder actual=new StringBuilder();
        for(byte b:hash.digest())actual.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        if(!digest.contentEquals(actual))throw new IOException("安装包校验失败，请重新同步。");
    }
}
