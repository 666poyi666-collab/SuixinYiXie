package local.poyi.handnote;

import org.junit.Test;
import static org.junit.Assert.*;
import static local.poyi.handnote.PdfInkView.Mode;

public class PenBoxTest {
    @Test public void presetsRetainToolsPressureStyleOrderingAndStraightness(){
        PenBox box=new PenBox(null);
        assertEquals(5,box.pens.size());
        PenBox.Preset q=new PenBox.Preset(Mode.MARKER,0xffb493de,20.5f,.43f,false,true);
        assertTrue(box.save(-1,q));assertFalse(box.save(-1,q));
        assertTrue(box.move(5,0));
        PenBox recovered=new PenBox(box.encode());
        assertTrue(q.same(recovered.pens.get(0)));
        assertEquals(0,recovered.index(q));
        assertFalse(box.move(0,-1));
        assertFalse(box.move(0,box.pens.size()));
        assertTrue(box.save(0,new PenBox.Preset(Mode.PEN,0xffb493de,1.1f,.7f,false)));
        assertEquals(-1,box.index(q));
        box.pens.clear();
        assertTrue(new PenBox(box.encode()).pens.isEmpty());
    }
    @Test public void customColorsAndCorruptStorage(){
        PenBox b=new PenBox("oops");
        assertFalse(b.pens.isEmpty());
        for(int i=0;i<9;i++)b.remember(0xf01e00+i);
        b.remember(0xf01e04);
        b=new PenBox(b.encode());
        assertEquals(0xfff01e04,b.recent()[0]);
        assertEquals(0xfff01e04,b.favorites(false,PenBox.INKS[0])[4]);
        assertEquals(0xffcc98bb,b.favorites(true,0xffcc98bb)[4]);
        assertEquals("#0A1213",PenBox.hex(0xff0a1213));
    }
    @Test(expected=IllegalArgumentException.class) public void rejectInvalidPresets(){
        new PenBox.Preset(Mode.PEN,1,Float.NaN,.5f,true);
    }
}
