package local.poyi.handnote;

import org.junit.Test;
import static org.junit.Assert.*;

public class PressureGestureTest {
    private final PressureGesture g=new PressureGesture();
    @Test public void pressureMustRiseAndStayAboveThreshold(){
        g.begin(10,80,2,1);
        assertFalse(g.sample(10,80,.22f,0));
        assertFalse(g.sample(11,80,.95f,25));
        assertEquals(90,g.deadline());
        assertFalse(g.due(89));assertTrue(g.due(90));
        assertFalse(g.travelled());
        g.clear();assertFalse(g.due(300));
    }
    @Test public void heavyWritingAndFlatPressureDoNotErase(){
        g.begin(0,0,1,0);
        for(int i=0;i<50;i++){
            assertFalse(g.sample(i*5,0,i%2==0?.32f:1f,i*9));assertFalse(g.due(i*9+100));
        }
        assertTrue(g.travelled());
        for(float raw:new float[]{1,.8f,0,Float.NaN,Float.POSITIVE_INFINITY}){
            g.begin(0,0,2,1);
            for(int i=0;i<80;i++)assertFalse(g.sample(0,0,raw,i*8));
            assertEquals(0,g.deadline());
        }
    }
    @Test public void jitterReleaseTravelAndNewContactCancelTheDeadline(){
        g.begin(0,0,1,1);g.sample(0,0,.2f,1);g.sample(0,0,.82f,10);
        assertEquals(115,g.deadline());
        g.sample(0,0,.55f,77);assertEquals(0,g.deadline());
        g.sample(0,0,.93f,90);g.sample(10,0,.99f,106);
        assertFalse(g.due(250));assertTrue(g.travelled());
        g.sample(10,0,.3f,260);g.sample(10,0,.93f,300);assertTrue(g.due(365));
        g.begin(0,0,1,2);assertFalse(g.travelled());assertFalse(g.due(400));
    }
    @Test public void thresholdsAreIndependentAndBounded(){
        for(int i=0;i<=2;i++){
            g.begin(0,0,1,i);g.sample(0,0,.27f,0);g.sample(0,0,.8f,10);
            assertEquals(i<2,g.due(200));
        }
        assertEquals(0,PressureGesture.level(-1));assertEquals(2,PressureGesture.level(10));
    }
}
