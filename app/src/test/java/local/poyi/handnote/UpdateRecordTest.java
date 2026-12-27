package local.poyi.handnote;

import org.json.JSONObject;
import java.io.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class UpdateRecordTest {
    static final String ID="local.poyi.handnote";
    private JSONObject info()throws Exception{
        return new JSONObject().put("schema",1).put("package",ID).put("versionName","0.7.0")
            .put("versionCode",8).put("channel","preview").put("notes","本轮更新").put("bytes",3)
            .put("sha256","ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
    private UpdateRecord parse(JSONObject data)throws IOException{return new UpdateRecord(data.toString(),ID);}
    @Test public void discoveryAndVersionBoundaries()throws Exception{
        UpdateRecord r=parse(info().put("file","../other/file.apk"));
        assertEquals("sxxy-8-ba7816bf8f01.apk",r.file);
        assertTrue(r.newerThan(7));assertFalse(r.newerThan(8));assertFalse(r.newerThan(10));
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        r.copyAndVerify(new ByteArrayInputStream(new byte[]{97,98,99}),out);
        assertArrayEquals(new byte[]{97,98,99},out.toByteArray());
    }
    @Test public void rejectBadManifestAndConfusingVersions()throws Exception{
        for(Object[] t:new Object[][]{{"schema",2},{"package","wrong"},{"versionCode","8"},{"versionCode",-1},
            {"versionCode",8.5},{"versionName","../0.7.0"},{"bytes",0},{"bytes",UpdateRecord.LIMIT+1},
            {"sha256","xx"},{"notes","a\u202eb"},{"channel","unknown"}}) {
            JSONObject data=info().put((String)t[0],t[1]);
            assertThrows(IOException.class,()->parse(data));
        }
        assertThrows(IOException.class,()->new UpdateRecord("[",ID));
    }
    @Test public void rejectTruncatedOversizedAndAlteredFiles()throws Exception{
        UpdateRecord r=parse(info());
        for(String s:new String[]{"","ab","abc!","abd"})
            assertThrows(IOException.class,()->r.copyAndVerify(new ByteArrayInputStream(s.getBytes("UTF-8")),new ByteArrayOutputStream()));
    }
}
