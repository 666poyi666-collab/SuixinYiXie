package local.poyi.handnote;

import org.junit.Test;
import static org.junit.Assert.*;
import org.json.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.*;

public class InkDirectoryTest {
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static JSONObject pen(String id)throws Exception{return new JSONObject().put("id",id).put("p",new JSONArray("[[0.1,0.2,0.3]]"));}
    @Test public void escapedStringsAndUnknownFields()throws Exception {
        String other="[{\"id\":\"not ] a \\\" }\",\"p\":[[0.1000,0.02]],\"other\":9007199254740993}]";
        String raw="{\"version\":3, \"metadata\":{\"pages\":{},\"s\":\"{}[]\\\\\"},\"pages\": { \"1\" : "+other+" , \"9\" : [ ] },\"reviewRevision\":\"old\"}";
        InkDirectory idx=InkDirectory.open(bytes(raw));
        byte[] out=idx.rewrite(9,new JSONArray().put(pen("new")));
        assertTrue(new String(out,StandardCharsets.UTF_8).contains(other));
        assertEquals("new",InkDirectory.open(out).read(9).getJSONObject(0).getString("id"));
        assertEquals(1,InkDirectory.open(out).read(1).length());
    }
    @Test public void addEditClearPagesAndHandleRevisionOrder()throws Exception{
        for(String json:new String[]{"{\"version\":3,\"pages\":{ }}","{\"version\":3,\"reviewRevision\":\"x\",\"pages\":{\"2\":[]}}","{\"pages\":{\"2\":[]},\"reviewRevision\":null,\"version\":3}"}){
            InkDirectory d=InkDirectory.open(bytes(json));
            byte[] one=d.rewrite(1,new JSONArray().put(pen("a")));
            InkDirectory next=InkDirectory.open(one);
            assertEquals(1,next.read(1).length());
            assertEquals(1,InkPage.read(new ByteArrayInputStream(one),1).length());
            byte[] two=next.rewrite(3,new JSONArray().put(pen("b")));
            byte[] three=InkDirectory.open(two).rewrite(1,new JSONArray());
            assertEquals(0,InkDirectory.open(three).read(1).length());
            assertEquals("b",InkDirectory.open(three).read(3).getJSONObject(0).getString("id"));
        }
    }
    @Test public void draftsKeepExternalEditsAndDeletes()throws Exception{
        JSONObject a=pen("a"),b=pen("b"),c=pen("c");
        JSONArray base=new JSONArray().put(a);
        JSONObject delta=DraftCodec.encode(base,new JSONArray().put(a).put(b),true);
        assertTrue(delta.optBoolean("appendOnly"));
        assertEquals(1,delta.getJSONArray("local").length());
        JSONArray combined=DraftCodec.recover(delta,new JSONArray().put(c));
        assertEquals(2,combined.length());
        assertEquals("c",combined.getJSONObject(0).getString("id"));
        assertEquals("b",combined.getJSONObject(1).getString("id"));
        assertEquals(2,DraftCodec.recover(delta,combined).length());
        JSONObject erased=DraftCodec.encode(base,new JSONArray(),true);
        assertFalse(erased.optBoolean("appendOnly"));
        assertEquals(0,DraftCodec.recover(erased,base).length());
        assertThrows(IOException.class,()->DraftCodec.recover(erased,new JSONArray().put(pen("a").put("w",8))));
    }
    @Test public void undoOverlappingSaveSurvivesBothPossibleCrashTimings()throws Exception{
        JSONObject a=pen("a"),b=pen("b"),c=pen("c");
        JSONArray base=new JSONArray().put(a);
        JSONArray saving=new JSONArray().put(a).put(b);
        JSONObject draft=new JSONObject(DraftCodec.encode(base,base,true,saving).toString());
        JSONArray result=DraftCodec.recover(draft,new JSONArray(saving.toString()).put(c));
        assertEquals(2,result.length());
        assertEquals("c",result.getJSONObject(1).getString("id"));
        assertEquals(base.toString(),DraftCodec.recover(draft,base).toString());
        // The same race in reverse: a deletion has reached disk just before undo.
        JSONObject undoErase=DraftCodec.encode(saving,saving,true,base);
        assertEquals(saving.toString(),DraftCodec.recover(undoErase,base).toString());
        assertEquals(saving.toString(),DraftCodec.recover(undoErase,saving).toString());
    }
    @Test public void concurrentRedoPreservesExternalStrokeAndRejectsRealDivergence()throws Exception {
        JSONObject a=pen("a"),b=pen("b");
        JSONArray base=new JSONArray().put(a);
        JSONArray writing=new JSONArray().put(pen("a").put("w",3));
        JSONArray latest=new JSONArray().put(pen("a").put("w",4));
        JSONObject draft=DraftCodec.encode(base,latest,true,writing);
        JSONArray recovered=DraftCodec.recover(draft,new JSONArray(writing.toString()).put(b));
        assertEquals(2,recovered.length());
        assertEquals(4,recovered.getJSONObject(0).getInt("w"));
        assertThrows(IOException.class,()->DraftCodec.recover(draft,new JSONArray().put(pen("a").put("w",5))));
    }
    @Test public void onlyTheChangedPageAdvancesItsBaseline()throws Exception{
        InkDirectory a=InkDirectory.open(bytes("{\"version\":3,\"pages\":{\"4\":[],\"5\":[]}}"));
        InkDirectory b=InkDirectory.open(a.rewrite(4,new JSONArray().put(pen("a"))));
        assertArrayEquals(a.fingerprint(5),b.fingerprint(5));
        assertFalse(java.util.Arrays.equals(a.fingerprint(4),b.fingerprint(4)));
        InkDirectory c=InkDirectory.open(b.rewrite(5,new JSONArray().put(pen("b"))));
        assertArrayEquals(b.fingerprint(4),c.fingerprint(4));
        assertFalse(java.util.Arrays.equals(b.fingerprint(5),c.fingerprint(5)));
        InkDirectory d=InkDirectory.open(c.rewrite(4,new JSONArray().put(pen("c"))));
        assertFalse(java.util.Arrays.equals(c.fingerprint(4),d.fingerprint(4)));
    }
    @Test public void invalidOrConcurrentInputRejected(){
        for(String raw:new String[]{"", "{\"version\":3,\"pages\":{\"1\":[],\"1\":[]}}","{\"version\":3,\"pages\":{},\"transaction\":{}}","{\"version\":3,\"pages\":{\"9\":[", "{\"version\":3,\"pages\":{}} x"})
            assertThrows(Exception.class,()->InkDirectory.open(bytes(raw)));
    }
    @Test public void fixturePagesMatchStreamingReader()throws Exception {
        String dir=System.getenv("HANDNOTE_TEST_DIR");
        org.junit.Assume.assumeTrue(dir!=null);
        for(String name:new String[]{"sx.json","master.json"}){
            byte[] raw=Files.readAllBytes(Paths.get(dir,name)); InkDirectory d=InkDirectory.open(raw);
            for(int n:new int[]{5,6,257,258}){
                assertEquals(InkPage.read(new ByteArrayInputStream(raw),n).toString(),d.read(n).toString());
                JSONArray a=d.read(n).put(pen("inserted-"+n));
                byte[] next=d.rewrite(n,a);
                assertEquals(a.toString(),InkPage.read(new ByteArrayInputStream(next),n).toString());
            }
        }
    }
}
