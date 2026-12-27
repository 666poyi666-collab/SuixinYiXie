package local.poyi.handnote;

import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public class PageFlowTest {
    @Test public void adjacentPagesCanBothReceiveInkAndGapIsInert(){
        PageFlow f=new PageFlow(3,0,1.5,10);
        f.layout(1000,800);f.jump(0,0,10);
        f.move(-1100);
        assertEquals(0,f.first());assertEquals(1,f.last());
        assertEquals(0,f.hit(409));assertEquals(-1,f.hit(415));assertEquals(1,f.hit(421));
        double y=f.top(1);
        f.move(-100);assertEquals(1,f.center());assertEquals(y-100,f.top(1),1e-6);
        f.move(100);assertEquals(y,f.top(1),1e-6);
    }
    @Test public void pinchAnchorAndRelativeRestoration(){
        PageFlow f=new PageFlow(603,257,1.414,8);
        f.layout(1200,800);f.jump(257,.42,260);
        f.zoom(2500,260,300);
        assertEquals(300,f.top(257)+f.pageHeight(257)*.42,1e-6);
        double old=f.position(f.center());
        f.layout(860,1450);assertEquals(old,f.position(f.center()),1e-6);
        f.aspect(f.center(),.7);assertEquals(old,f.position(f.center()),1e-6);
    }
    @Test public void pinchUsesThePageUnderTheFingersAcrossASeam(){
        PageFlow f=new PageFlow(4,1,1.4,22);
        f.layout(1000,900);f.aspect(2,.75);f.jump(1,.65,240);
        assertEquals(1,f.center());assertEquals(2,f.hit(805));
        double fraction=(805-f.top(2))/f.pageHeight(2);
        f.zoom(2600,805,730);
        assertEquals(730,f.top(2)+fraction*f.pageHeight(2),1e-6);
    }
    @Test public void hugeFlicksStopAtBookEdges(){
        PageFlow f=new PageFlow(603,100,1.5,12);
        f.layout(1000,730);f.move(-1e7);
        assertEquals(602,f.center());assertEquals(718,f.top(602)+f.pageHeight(602),1e-6);
        assertFalse(f.move(-20)); f.move(1e7);
        assertEquals(0,f.center());assertEquals(12,f.top(0),1e-6);assertFalse(f.move(1));
    }
    @Test public void mixedPageSizesPreserveSeams(){
        Random r=new Random(90);
        PageFlow f=new PageFlow(57,19,1.4,9);
        f.layout(760,1500);
        for(int i=0;i<57;i++)f.aspect(i,.4+1.6*r.nextFloat());
        for(int n=0;n<2000;n++){
            f.move(4000*(r.nextDouble()-.5));
            int first=f.first(),last=f.last();
            assertTrue(first>=0&&last<57&&first<=last);
            for(int i=first;i<last;i++)assertEquals(f.top(i)+f.pageHeight(i)+9,f.top(i+1),1e-6);
            for(int y=1;y<1500;y+=25) {
                int hit=f.hit(y);
                if(hit>=0)assertTrue(hit>=first && hit<=last && f.top(hit)<=y&&f.top(hit)+f.pageHeight(hit)>y);
            }
        }
    }
    @Test public void equalFingerSpanRestoresMagnificationAfterRepeatedPinches(){
        float zoom=1f;
        for(int i=0;i<100;i++){
            PageFlow.Pinch p=new PageFlow.Pinch(400,550,600,550,zoom);
            assertEquals(500,p.x,0);assertEquals(550,p.y,0);
            assertEquals(1.17f,p.at(234),1e-6);
            assertEquals(3.3f,p.at(660),1e-6);
            assertEquals(5,p.at(2500),1e-6);
            assertEquals(.55f,p.at(20),1e-6);
            zoom=p.at(200);
        }
        assertEquals(1,zoom,0);
        assertEquals(2,new PageFlow.Pinch(20,20,20,20,2).at(16),0);
    }
    @Test public void flickThresholdAndCeiling(){
        assertEquals(0,PageFlow.releaseSpeed(60,10000,2),0);
        assertTrue(PageFlow.releaseSpeed(3000,10000,2)>PageFlow.releaseSpeed(500,10000,2));
        assertEquals(-10000,PageFlow.releaseSpeed(-12000,10000,2),0);
        assertEquals(0,PageFlow.releaseSpeed(Float.NaN,10000,2),0);
    }
}
