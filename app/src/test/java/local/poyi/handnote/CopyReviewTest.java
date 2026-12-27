package local.poyi.handnote;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class CopyReviewTest {
    private static final String A="{\"id\":\"a\",\"p\":[[0.1,0.7,1]],\"color\":\"blue\"}";
    private static final String B=A.replace("\"a\"","\"b\"");
    private static Map<String,byte[]> read(String page,String items)throws Exception{
        String data="{\"version\":3,\"pages\":{\""+page+"\":["+items+"]},\"saved\":{}}";
        return CopyReview.index(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
    }
    @Test public void copiesCompareByPageAndStableId()throws Exception{
        Map<String,byte[]> main=read("1",A+","+B);
        assertTrue(CopyReview.compare(main,read("1",B)).covered());
        assertEquals(1,CopyReview.compare(main,read("2",A)).extra);
        assertEquals(1,CopyReview.compare(main,read("1",A.replace("0.7","0.71"))).changed);
        assertFalse(CopyReview.compare(main,read("1",B.replace("blue","red"))).covered());
        assertTrue(CopyReview.compare(main,read("1",A.replace("1]]","1.0]]"))).covered());
        assertEquals(0,CopyReview.compare(main,read("1","")).count);
    }
    @Test public void unknownCopiesCannotBeCleared()throws Exception{
        assertThrows(IOException.class,()->read("1",A+","+A));
        assertThrows(IOException.class,()->read("1","{\"p\":[]}"));
        assertThrows(IOException.class,()->read("0",A));
        assertThrows(Exception.class,()->read("1","{}"));
        assertThrows(Exception.class,()->read("1","{\"id\":"));
    }
    @Test public void identifiesKnownFilesOnly(){
        String path="英语/讲义.pdf";
        for(String suffix:new String[]{".ink.sync-conflict-000.json",".ink.json.recovery-abc.log",".ink.json.recovered-abc.log",".ink.json.sync-conflict-s.json"})
            assertEquals(path,CopyReview.original(path+suffix));
        assertEquals("",CopyReview.original(path+".ink.json"));
        assertEquals("",CopyReview.original(path+".ink.recovery-1.log"));
    }
    @Test public void noCopyCanConfirmADownload(){
        ReceiptBook book=new ReceiptBook();
        assertEquals("同步中心",SyncLabel.of(false,false,0,false,false,false,book,0).text);
        ReceiptBook.Stamp item=new ReceiptBook.Stamp("a.pdf",String.format("%032x",1),2,10);
        book.put(item);
        assertFalse(SyncLabel.of(false,false,0,false,false,false,book,0).confirmed);
        item.confirmedAt=30;
        assertTrue(SyncLabel.of(false,false,0,false,false,false,book,0).confirmed);
        assertEquals("未接入回执",SyncLabel.of(false,false,0,false,false,true,book,3).text);
        assertEquals("1 份副本待查",SyncLabel.of(false,false,1,false,false,false,book,0).text);
        assertEquals("讲义待核对",SyncLabel.of(false,true,3,false,false,false,book,0).text);
        assertEquals("回执不可读",SyncLabel.of(false,false,0,false,true,false,book,0).text);
        assertEquals("学习记录异常",SyncLabel.of(false,false,0,true,false,false,book,0).text);
    }
}
