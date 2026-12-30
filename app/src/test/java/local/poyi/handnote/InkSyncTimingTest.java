package local.poyi.handnote;
import java.io.ByteArrayInputStream;
import org.junit.Test;
import static org.junit.Assert.*;

public class InkSyncTimingTest {
    private static final long M=1024L*1024;
    @Test public void delayTracksWrittenBytesAndUnknownProviders() throws Exception {
        assertEquals(1350,InkSyncTiming.saveAt(1000,1000,0,0));
        assertEquals(1350,InkSyncTiming.saveAt(1000,1000,0,4*M));
        assertEquals(1500,InkSyncTiming.saveAt(1000,1000,0,4*M+1));
        assertEquals(1500,InkSyncTiming.saveAt(1000,1000,0,20*M));
        assertEquals(1700,InkSyncTiming.saveAt(1000,1000,0,20*M+1));
        assertEquals(1700,InkSyncTiming.saveAt(1000,1000,0,-1));
        assertEquals(0,new InkSource(null,-1,0,null).bytes());
        assertEquals(-1,new InkSource("p",0,0,new ByteArrayInputStream(new byte[]{1})).bytes());
    }
    @Test public void ongoingStrokesCannotKeepPostponingLocalSave(){
        long[] size={32,8*M,55*M};
        long[] cap={3000,4000,6000};
        for(int i=0;i<3;i++){
            long first=1000,deadline=first+cap[i];
            for(long now=first;now<=deadline;now+=100){
                long due=InkSyncTiming.saveAt(now,first,0,size[i]);
                assertTrue(due>=now&&due<=deadline);
                if(deadline-now<=300)assertEquals(deadline,due);
            }
            assertEquals(deadline+60,InkSyncTiming.saveAt(deadline+60,first,0,size[i]));
        }
    }
    @Test public void burstRespectsRecentWholeFileWrite(){
        assertEquals(3600,InkSyncTiming.saveAt(1100,1100,1000,58*M));
        assertEquals(2400,InkSyncTiming.saveAt(1100,1100,1000,8*M));
        assertEquals(1750,InkSyncTiming.saveAt(1100,1100,1000,512));
        assertEquals(4850,InkSyncTiming.saveAt(4150,4100,1000,58*M));
    }
    @Test public void onlyOpenReaderGetsFastPolling(){
        assertEquals(6000,InkSyncTiming.poll(false));
        assertEquals(850,InkSyncTiming.notifyDelay(false));
        assertEquals(1200,InkSyncTiming.poll(true));
        assertEquals(180,InkSyncTiming.notifyDelay(true));
        assertEquals(0,InkSyncTiming.retryDelay(1));
        assertEquals(2400,InkSyncTiming.retryDelay(2));
        assertEquals(6000,InkSyncTiming.retryDelay(50));
    }
}
