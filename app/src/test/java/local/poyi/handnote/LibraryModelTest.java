package local.poyi.handnote;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class LibraryModelTest {
    private final PdfEntry a=new PdfEntry("handout.pdf","a","x",null,"数学/handout.pdf",30);
    private final PdfEntry b=new PdfEntry("handout.pdf","b","y",null,"物理/handout.pdf",10);
    private LibraryModel library() {
        LibraryModel m=new LibraryModel();
        Map<String,Object> saved=new HashMap<>();
        saved.put("at:a",1L); saved.put("at:b",3L); saved.put("star:b",true);
        m.replace(Arrays.asList(a,b),saved); return m;
    }
    @Test public void pathsAndFavorites() {
        LibraryModel m=library();
        m.query="  物理/HAND "; m.apply(); assertEquals(Collections.singletonList(b),m.shown);
        m.query=""; m.category="@stars"; m.apply(); assertEquals(Collections.singletonList(b),m.shown);
        m.category="/数学"; m.apply(); assertEquals(Collections.singletonList(a),m.shown);
    }
    @Test public void orderingAndSwitchingVaults() {
        LibraryModel m=library();
        assertEquals(b,m.history.get(0)); m.sort=2; m.apply(); assertEquals(a,m.shown.get(0));
        m.category="@recent"; m.apply(); assertEquals(b,m.shown.get(0));
        m.replace(Collections.singletonList(a),Collections.emptyMap());
        assertTrue(m.stars.isEmpty()); assertTrue(m.history.isEmpty());
        assertEquals("",m.category); assertEquals(1,m.folders.size());
    }
}
