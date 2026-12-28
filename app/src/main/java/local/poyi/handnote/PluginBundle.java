package local.poyi.handnote;

import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;

/** Verified, bounded, data-only container. No extraction or filenames from a shared directory. */
final class PluginBundle {
    static final int ABI=1, BUILTIN=1, LIMIT=6*1024*1024;
    private static final String KEY="MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtYLvNxWoFWv823eGKub77KwGsXYiCgnw2bH1C6c2tin8khcDHQB7Mh4kxtcqRBQ9riruWot71wBIraVSq3hQLA==";
    private static final String[] FILES={"index.html","app.js","app.css"};
    final int revision;
    private final Map<String,byte[]> assets=new HashMap<>();
    private PluginBundle(int revision){this.revision=revision;}
    InputStream stream(String name)throws IOException{
        byte[] data=assets.get(name);
        if(data==null)throw new IOException("缺少插件资源");
        return new ByteArrayInputStream(data);
    }
    static PluginBundle parse(byte[] bytes,String code)throws Exception{
        return verify(bytes,code,KeyFactory.getInstance("EC").generatePublic(
                new X509EncodedKeySpec(Base64.getDecoder().decode(KEY))));
    }
    static PluginBundle verify(byte[] bytes,String code,PublicKey key)throws Exception{
        if(bytes.length<80||bytes.length>LIMIT)throw new IOException();
        DataInputStream in=new DataInputStream(new ByteArrayInputStream(bytes));
        int n=in.readUnsignedShort();if(n<8||n>80)throw new IOException();
        byte[] signature=new byte[n];in.readFully(signature);
        Signature signer=Signature.getInstance("SHA256withECDSA");
        signer.initVerify(key);signer.update(bytes,n+2,bytes.length-n-2);
        if(!signer.verify(signature))throw new IOException("插件签名不匹配");
        if(in.readInt()!=0x53585859||in.readInt()!=ABI)throw new IOException();
        int version=in.readInt();
        if(version<=0||!code.equals(in.readUTF()))throw new IOException("插件版本或科目不符");
        PluginBundle result=new PluginBundle(version);
        for(String file:FILES){
            int length=in.readInt();
            if(length<1||length>in.available())throw new IOException();
            byte[] part=new byte[length];in.readFully(part);
            if(file.equals("index.html")&&!new String(part,StandardCharsets.UTF_8).contains("<!--SUBJECT_DATA-->"))
                throw new IOException("入口不完整");
            result.assets.put(file,part);
        }
        if(in.available()!=0)throw new IOException();
        return result;
    }
}
