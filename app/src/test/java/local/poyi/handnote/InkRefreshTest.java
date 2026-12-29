package local.poyi.handnote;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class InkRefreshTest {
    private static final String A="11111111111111111111111111111111";
    private static final String B="22222222222222222222222222222222";
    private static InputStream stream(String s){return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));}
    private static String book(String id,String data){
        return "{\"version\":3,\"reviewRevision\":\""+id+"\",\"pages\":{"+data+"}}";
    }
    private static InkSource source(String s,long time)throws Exception{
        return new InkSource("same",s.length(),time,stream(s));
    }
    @Test public void revisionChangesWithSameSizeAndTime()throws Exception{
        InkSource a=source(book(A,""),77);
        assertTrue(a.same(source(book(A,""),77)));
        assertFalse(a.same(source(book(B,""),77)));
        assertFalse(a.same(source(book(A,""),78)));
        assertFalse(a.same(null));
        assertFalse(a.same(new InkSource(null,-1,-1,null)));
    }
    @Test public void partialHeaderNeverMeansErase(){
        assertThrows(IOException.class,()->new InkSource("x",9,0,stream("")));
        assertThrows(IOException.class,()->new InkSource("x",9999,0,stream("{}")));
    }
    @Test public void providerMayReportUnknownSize()throws Exception{
        String json=book(A,"");
        for(long size:new long[]{-1,0}){
            InkSource unknown=new InkSource("x",size,1,stream(json));
            assertTrue(unknown.same(new InkSource("x",size,1,stream(json))));
            assertThrows(IOException.class,()->new InkSource("x",size,1,stream("")));
        }
    }
    @Test public void probeReadsAtMost512Bytes()throws Exception {
        InputStream shortReads=new InputStream(){
            int n;
            public int read(){
                if(++n>512)throw new AssertionError();
                return 65;
            }
            public int read(byte[] a,int off,int len){
                int count=Math.min(11,len);
                for(int i=0;i<count;i++)a[off+i]=(byte)read();
                return count;
            }
        };
        char[] sample=new char[512];Arrays.fill(sample,'A');
        assertTrue(new InkSource("x",50000000,0,shortReads).same(
                new InkSource("x",50000000,0,stream(new String(sample)))));
    }
    @Test public void snapshotTracksDeletedAndUnrelatedPages()throws Exception{
        String one="[{\"id\":\"x\",\"p\":[[0.2,0.4]]}]";
        String raw=book(B,"\"1\":"+one+",\"2\":[],\"141\":"+one);
        InkPage.Batch b=InkPage.readPages(stream(raw),Arrays.asList(1,2,140));
        assertEquals(B,b.revision);
        assertEquals(3,b.pages.size());
        assertEquals("x",b.pages.get(1).getJSONObject(0).getString("id"));
        assertEquals(0,b.pages.get(2).length());
        assertEquals(0,b.pages.get(140).length());
        assertFalse(b.pages.containsKey(141));
    }
    @Test public void invalidBatchIsNeverPublished(){
        for(String raw:new String[]{book(A,"\"1\":[],\"2\":[{}]"),
                book(A,"\"1\":[],\"1\":[]"),book(A,"\"1\":[]")+"xx",
                "{\"version\":3,\"transaction\":{},\"pages\":{\"1\":[]}}"})
            assertThrows(Exception.class,()->InkPage.readPages(stream(raw),Arrays.asList(1,2)));
    }
    @Test public void oldPencilIsVisibleButCannotBeEdited()throws Exception{
        String raw="{\"version\":2,\"pages\":{\"1\":[{\"t\":\"pencil\",\"p\":[[0.2,0.3,1]]}],\"2\":[]}}";
        InkPage.Batch old=InkPage.readForDisplay(stream(raw),Arrays.asList(1,2));
        assertTrue(old.legacy);
        assertNull(old.revision);
        assertEquals("pencil",old.pages.get(1).getJSONObject(0).getString("t"));
        assertEquals(0,old.pages.get(2).length());
        assertThrows(IOException.class,()->InkDirectory.open(raw.getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class,()->InkPage.read(stream(raw),1));
        assertThrows(IOException.class,()->InkPage.write(stream(raw),1,old.pages.get(1),new ByteArrayOutputStream()));
        for(String broken:new String[]{raw.replace(":2,",":4,"),raw+"x",raw.replace("\"p\":","\"x\":")})
            assertThrows(Exception.class,()->InkPage.readForDisplay(stream(broken),Collections.singleton(1)));
    }
    @Test public void oldAndReorderedV3StillRead()throws Exception {
        String pages="{\"version\":3,\"pages\":{\"1\":[]}";
        assertEquals(A,InkPage.readPages(stream(pages+",\"reviewRevision\":\""+A+"\"}"),Collections.singleton(1)).revision);
        assertNull(InkPage.readPages(stream(pages+"}"),Collections.singleton(1)).revision);
    }
}
