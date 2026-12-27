package local.poyi.handnote;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class GitHubReleasesTest {
    static final String PKG="local.poyi.handnote";
    static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static final String HASH="ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    static byte[] manifest(String name,int code)throws Exception{
        return bytes(new JSONObject().put("schema",1).put("versionCode",code).put("versionName",name)
            .put("package",PKG).put("channel","preview").put("notes","公开预览")
            .put("bytes",3).put("sha256",HASH).toString());
    }
    static byte[] feed(String... versions){
        StringBuilder s=new StringBuilder("<feed xmlns='http://www.w3.org/2005/Atom'>");
        for(String v:versions)s.append("<entry><link rel='alternate' href='").append(GitHubReleases.WEB)
            .append("/tag/v").append(v).append("'/></entry>");
        return bytes(s.append("</feed>").toString());
    }
    GitHubReleases.Offer resolve(byte[] list,byte[] info)throws IOException{
        return GitHubReleases.check((url,limit)->{
            if(url.equals(GitHubReleases.FEED))return list;
            assertEquals(GitHubReleases.WEB+"/download/v0.10.0/latest.json",url);
            assertEquals(12288,limit);
            return info;
        },PKG,"0.9.3",13);
    }
    @Test public void newestPreviewIsChosenNumericallyWithoutApiOrLogin()throws Exception{
        GitHubReleases.Offer found=resolve(feed("0.9.7","0.10.0","0.9.8","1.0.0/other"),manifest("0.10.0",14));
        assertEquals("0.10.0",found.record.name);
        assertEquals(GitHubReleases.WEB+"/download/v0.10.0/SuixinYiXie-0.10.0.apk",found.apk());
        assertNull(resolve(feed("0.9.1","0.9.3"),null));
    }
    @Test public void rejectWrongTagVersionAndMissingFeed()throws Exception{
        assertThrows(IOException.class,()->resolve(feed("0.10.0"),manifest("99.0.0",14)));
        assertThrows(IOException.class,()->resolve(feed("0.10.0"),manifest("0.10.0",13)));
        assertThrows(IOException.class,()->resolve(feed(),null));
        assertThrows(IOException.class,()->resolve(feed("0.10.0"),bytes("invalid")));
    }
    @Test public void onlyDirectMatchingAtomEntryLinksAreUsed()throws Exception{
        String xml=new String(feed("0.10.0"),StandardCharsets.UTF_8);
        assertThrows(IOException.class,()->GitHubReleases.newest(bytes(xml.replace("github.com","example.org"))));
        assertThrows(IOException.class,()->GitHubReleases.newest(bytes(xml.replace("<entry>","<entry><content>").replace("</entry>","</content></entry>"))));
        assertThrows(IOException.class,()->GitHubReleases.newest(bytes("<!DOCTYPE feed>"+xml)));
        assertThrows(IOException.class,()->GitHubReleases.newest(bytes(xml.replace("alternate","self"))));
    }
    static class Mock extends HttpsURLConnection{
        final int status;final String target;final byte[] data;
        Mock(URL u,int status,String target,byte[] body){super(u);this.status=status;this.target=target;data=body;}
        public void disconnect(){}
        public boolean usingProxy(){return false;}
        public void connect(){}
        public int getResponseCode(){return status;}
        public String getHeaderField(String key){return "Location".equals(key)?target:null;}
        public InputStream getInputStream(){return new ByteArrayInputStream(data);}
        public String getCipherSuite(){return "";}
        public Certificate[] getLocalCertificates(){return null;}
        public Certificate[] getServerCertificates(){return null;}
    }
    @Test public void anonymousReleaseRedirectAndDigest()throws Exception{
        GitHubReleases.Offer offer=resolve(feed("0.10.0"),manifest("0.10.0",14));
        List<Mock> sent=new ArrayList<>();
        GitHubReleases.Client api=new GitHubReleases.Client(url->{
            Mock next=sent.isEmpty()?new Mock(url,302,"https://release-assets.githubusercontent.com/test",null):
                new Mock(url,200,null,bytes("abc"));
            sent.add(next);return next;
        });
        ByteArrayOutputStream out=new ByteArrayOutputStream();api.download(offer,out);
        assertArrayEquals(bytes("abc"),out.toByteArray());assertEquals(2,sent.size());
        assertNull(sent.get(0).getRequestProperty("Authorization"));
        assertEquals("application/octet-stream",sent.get(0).getRequestProperty("Accept"));
        assertNull(sent.get(1).getRequestProperty("Authorization"));
        assertFalse(sent.get(0).getInstanceFollowRedirects());
    }
    @Test public void strictHostsAndReadLimits()throws Exception{
        for(String u:new String[]{"http://objects.githubusercontent.com/test","https://objects.githubusercontent.com.example.org/a",
                "https://example.org/a","https://release-assets.githubusercontent.com:8888/test"})
            assertFalse(GitHubReleases.approvedCDN(new URL(u)));
        GitHubReleases.Client api=new GitHubReleases.Client(u->new Mock(u,200,null,new byte[31]));
        assertThrows(IOException.class,()->api.read(GitHubReleases.manifest("0.10.0"),30));
        assertThrows(IOException.class,()->api.read("https://example.org/data",32));
        assertThrows(IOException.class,()->api.read(GitHubReleases.WEB+"/download/v0.9.4/SuixinYiXie-0.9.5.apk",32));
        assertTrue(GitHubReleases.response(404).getMessage().contains("附件"));
        assertTrue(GitHubReleases.response(429).getMessage().contains("限制"));
    }
}
