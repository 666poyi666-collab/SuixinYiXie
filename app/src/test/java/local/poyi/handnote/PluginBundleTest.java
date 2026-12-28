package local.poyi.handnote;

import java.io.*;
import java.security.*;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class PluginBundleTest {
    private static byte[] pack(KeyPair pair,String subject,int abi,int version,String html)throws Exception{
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        DataOutputStream out=new DataOutputStream(data);
        out.writeInt(0x53585859);out.writeInt(abi);out.writeInt(version);out.writeUTF(subject);
        for(String file:new String[]{html,"app","style"}){
            out.writeInt(file.length());out.writeBytes(file);
        }
        byte[] payload=data.toByteArray();
        Signature s=Signature.getInstance("SHA256withECDSA");
        s.initSign(pair.getPrivate());s.update(payload);
        byte[] sig=s.sign();
        data.reset();out.writeShort(sig.length);out.write(sig);out.write(payload);
        return data.toByteArray();
    }
    @Test public void signedSubjectFilesAreBoundToSubjectVersionAndHost()throws Exception{
        KeyPairGenerator g=KeyPairGenerator.getInstance("EC");g.initialize(256);
        KeyPair pair=g.generateKeyPair();
        String html="<!--SUBJECT_DATA-->";
        PublicKey key=pair.getPublic();
        byte[] image=pack(pair,"en",1,2,html);
        PluginBundle next=PluginBundle.verify(image,"en",key);
        assertEquals(2,next.revision);
        assertEquals(3,next.stream("app.js").available());
        assertThrows(IOException.class,()->next.stream("other"));
        assertThrows(Exception.class,()->PluginBundle.parse(image,"en"));
        assertThrows(Exception.class,()->PluginBundle.verify(image,"math",key));
        assertThrows(Exception.class,()->PluginBundle.verify(Arrays.copyOf(image,image.length-4),"en",key));
        assertThrows(Exception.class,()->PluginBundle.verify(pack(pair,"en",2,3,html),"en",key));
        assertThrows(Exception.class,()->PluginBundle.verify(pack(pair,"en",1,0,html),"en",key));
        assertThrows(Exception.class,()->PluginBundle.verify(pack(pair,"en",1,2,"no marker"),"en",key));
        image[image.length-1]^=1;
        assertThrows(Exception.class,()->PluginBundle.verify(image,"en",key));
    }
}
