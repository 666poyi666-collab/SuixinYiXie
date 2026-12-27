package local.poyi.handnote;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ReceiptsTest {
    private ReceiptBook.Stamp save(String path,int page,long time,int id) {
        return new ReceiptBook.Stamp(path,String.format("%032x",id),page,time);
    }
    private String receipt(ReceiptBook.Stamp s,String status,long time)throws Exception {
        return new JSONObject().put("entries",new JSONArray().put(s.json().put("state",status).put("confirmedAt",time))).toString();
    }
    @Test public void onlyMatchingFilePageRevisionAndSaveTimeCanBeConfirmed() throws Exception {
        ReceiptBook b=new ReceiptBook();
        String p="数学/同名.pdf";ReceiptBook.Stamp last=save(p,257,1000,1);b.put(last);
        b.accept(receipt(save("同名.pdf",257,1000,1),"ready",1120));
        b.accept(receipt(save(p,258,1000,1),"ready",1120));
        b.accept(receipt(save(p,257,1001,1),"ready",1120));
        b.accept(receipt(save(p,257,1000,2),"ready",1120));
        b.accept(receipt(last,"ready",0));
        b.accept(receipt(last,"unknown",1120));b.accept(null);
        assertEquals(1,b.pending());assertFalse(last.confirmed());assertFalse(last.ready);
        b.accept(receipt(last,"received",1140));
        assertEquals(0,b.pending());assertTrue(last.confirmed());assertFalse(last.ready);
        b.accept(receipt(last,"ready",1200));b.accept(receipt(last,"received",1140));
        assertTrue(last.ready);
        ReceiptBook c=ReceiptBook.parse(b.payload());
        assertEquals(1,c.pending());c.accept(b.confirmations());
        assertEquals(0,c.pending());assertTrue(c.records.get(p).ready);
        c.put(save(p,257,1300,3));c.accept(b.confirmations());assertEquals(1,c.pending());
    }
    @Test public void boundHistoryAndRejectAmbiguousPaths() throws Exception {
        ReceiptBook b=new ReceiptBook();
        for(int i=0;i<10;i++)b.put(save(i+"/数学.pdf",7,1000,i));
        assertEquals(8,b.records.size());assertFalse(b.records.containsKey("1/数学.pdf"));
        assertEquals(8,ReceiptBook.parse(b.payload()).pending());
        for(String path:new String[]{"/n.pdf","../n.pdf","foo/../n.pdf","foo//n.pdf","foo\\n.pdf","./n.pdf","foo.md"})
            assertFalse(save(path,7,1000,1).valid());
    }
    @Test public void heartbeatCannotConfirmInkOrBeSatisfiedByAnOldReply() throws Exception {
        LinkCheck c=LinkCheck.start(12000);
        assertFalse(c.replied());assertTrue(c.waiting(12001));
        assertFalse(c.waiting(12000+LinkCheck.TIMEOUT));
        LinkCheck earlier=LinkCheck.start(11000);
        JSONObject reply=new JSONObject(earlier.request()).put("state","ready").put("confirmedAt",11900);
        assertFalse(c.accept(reply.toString(),14000).replied());
        reply=new JSONObject(c.request()).put("state","unknown").put("confirmedAt",12500);
        assertFalse(c.accept(reply.toString(),14000).replied());
        assertFalse(c.accept("broken",14000).replied());
        LinkCheck valid=c.accept(reply.put("state","ready").toString(),14000);
        assertTrue(valid.replied());assertFalse(valid.waiting(14001));assertTrue(valid.ready);
        assertEquals(14000,LinkCheck.restore(valid.encode()).seenAt);
        LinkCheck offline=c.accept(reply.put("state","received").toString(),15000);
        assertTrue(offline.replied());assertFalse(offline.ready);
        assertFalse(LinkCheck.restore(c.encode()).replied());
        assertNull(LinkCheck.restore("broken"));
    }
}
