package local.poyi.handnote;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class GitHubReleasesTest {
    static final String PKG="local.poyi.handnote";
    static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static String hash(byte[] b)throws Exception{
        StringBuilder hex=new StringBuilder();
        for(byte x:MessageDigest.getInstance("SHA-256").digest(b))hex.append(String.format("%02x",x));
        return hex.toString();
    }
    byte[] manifest;
    JSONObject release(String name,boolean preview)throws Exception{
        String apk=hash(bytes("abc"));
        manifest=bytes(new JSONObject().put("schema",1).put("versionCode",11).put("versionName",name)
            .put("package",PKG).put("channel",preview?"preview":"stable").put("notes","本轮预览")
            .put("bytes",3).put("sha256",apk).toString());
        return new JSONObject().put("tag_name","v"+name).put("draft",false).put("prerelease",preview)
            .put("assets",new JSONArray().put(file("SuixinYiXie-"+name+".apk",123,3,apk))
            .put(file("latest.json",456,manifest.length,hash(manifest))));
    }
    JSONObject file(String name,long id,int size,String digest)throws Exception{
        return new JSONObject().put("name",name).put("id",id).put("size",size).put("state","uploaded")
            .put("digest","sha256:"+digest).put("url","https://unused.invalid/");
    }
    GitHubReleases.Offer resolve(JSONArray list)throws IOException{
        return GitHubReleases.check((url,limit)->{
            if(url.equals(GitHubReleases.API+"?per_page=50"))return bytes(list.toString());
            assertEquals(GitHubReleases.API+"/assets/456",url);return manifest;
        },PKG,"0.9.0",10);
    }
    @Test public void picksPreviewEvenWhenLatestStableIsOlder()throws Exception{
        JSONArray list=new JSONArray().put(release("3.0.0",false).put("draft",true))
            .put(release("0.6.1",false)).put(release("0.9.1",true)).put(release("0.10.0",true));
        GitHubReleases.Offer found=resolve(list);
        assertEquals("0.10.0",found.record.name);assertEquals(123,found.id);
        assertNull(resolve(new JSONArray().put(release("0.9.0",true))));
    }
    @Test public void ambiguousUploadsAndChangedDigestsFailClosed()throws Exception{
        JSONObject item=release("0.9.1",true);
        JSONArray assets=item.getJSONArray("assets");
        assets.put(assets.getJSONObject(0));
        assertThrows(IOException.class,()->resolve(new JSONArray().put(item)));
        assets.remove(2);assets.getJSONObject(0).put("size",4);
        assertThrows(IOException.class,()->resolve(new JSONArray().put(item)));
        assets.getJSONObject(0).put("size",3).put("digest","sha256:incorrect");
        assertThrows(IOException.class,()->resolve(new JSONArray().put(item)));
        JSONObject valid=release("0.9.1",true);
        manifest[4]^=1;
        assertThrows(IOException.class,()->resolve(new JSONArray().put(valid)));
    }
    @Test public void rejectsMissingManifestAndWrongTagOrChannel()throws Exception{
        JSONObject item=release("0.9.1",true);
        JSONArray list=new JSONArray().put(item);
        item.put("prerelease",false);
        assertThrows(IOException.class,()->resolve(list));
        item.put("prerelease",true).put("tag_name","v0.9.2");
        assertThrows(IOException.class,()->resolve(list));
        item.put("tag_name","v0.9.1");item.getJSONArray("assets").remove(1);
        assertThrows(IOException.class,()->resolve(list));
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
    @Test public void authenticatedApiRedirectDoesNotForwardAccess()throws Exception{
        GitHubReleases.Offer offer=resolve(new JSONArray().put(release("0.9.1",true)));
        List<Mock> sent=new ArrayList<>();
        GitHubReleases.Client api=new GitHubReleases.Client("not-a-token",url->{
            Mock next=sent.isEmpty()?new Mock(url,302,"https://release-assets.githubusercontent.com/test",null):
                new Mock(url,200,null,bytes("abc"));
            sent.add(next);return next;
        });
        ByteArrayOutputStream out=new ByteArrayOutputStream();api.download(offer,out);
        assertArrayEquals(bytes("abc"),out.toByteArray());assertEquals(2,sent.size());
        assertEquals("Bearer not-a-token",sent.get(0).getRequestProperty("Authorization"));
        assertEquals("application/octet-stream",sent.get(0).getRequestProperty("Accept"));
        assertNull(sent.get(1).getRequestProperty("Authorization"));
        assertFalse(sent.get(0).getInstanceFollowRedirects());
    }
    @Test public void strictHostsAndReadLimits()throws Exception{
        for(String u:new String[]{"http://objects.githubusercontent.com/test","https://objects.githubusercontent.com.example.org/a",
                "https://example.org/a","https://release-assets.githubusercontent.com:8888/test"})
            assertFalse(GitHubReleases.approvedCDN(new URL(u)));
        GitHubReleases.Client api=new GitHubReleases.Client("test",u->new Mock(u,200,null,new byte[31]));
        assertThrows(IOException.class,()->api.read(GitHubReleases.asset(5),30));
        assertThrows(IOException.class,()->api.read("https://example.org/data",32));
        assertThrows(IOException.class,()->GitHubReleases.asset(-1));
        assertTrue(GitHubReleases.response(401,false).getMessage().contains("授权"));
        assertTrue(GitHubReleases.response(403,true).getMessage().contains("上限"));
    }
}
