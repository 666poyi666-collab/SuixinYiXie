package local.poyi.handnote;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import java.io.*;

public final class CoverStoreTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();

    @Test public void unknownVersionsStayInTheirScan(){
        assertTrue(CoverStore.transientKey(CoverStore.key("vault/one",0,13,0)));
        assertTrue(CoverStore.transientKey(CoverStore.key("vault/two",-1,22,7)));
        assertFalse(CoverStore.transientKey(CoverStore.key("scan/300/9/0/doc",10,0,9)));
    }
    @Test public void survivesRestartWithoutLeakingTitle()throws Exception{
        String key=CoverStore.key("vault/hidden.pdf",100,1000,0);
        CoverStore first=new CoverStore(temp.getRoot(),500);
        assertTrue(first.save(key,out->{out.write(new byte[30]);return true;}));
        CoverStore after=new CoverStore(temp.getRoot(),500);
        assertEquals(30,after.find(key).length());
        assertFalse(after.find(key).getName().contains("hidden"));
        for(String wrong:new String[]{CoverStore.key("other/hidden.pdf",100,1000,0),
                CoverStore.key("vault/hidden.pdf",101,1000,0),CoverStore.key("vault/hidden.pdf",100,998,0),
                CoverStore.key("vault/hidden.pdf",100,1000,1)})assertNull(after.find(wrong));
    }
    @Test public void boundedLruAndClearOnlyDerivedFiles()throws Exception{
        File original=temp.newFile("original.pdf.ink.json");
        CoverStore cache=new CoverStore(temp.getRoot(),60);
        CoverStore.Encoder block=out->{out.write(new byte[30]);return true;};
        assertTrue(cache.save("a",block));assertTrue(cache.save("b",block));
        assertNotNull(cache.find("a"));assertTrue(cache.save("c",block));
        assertNull(cache.find("b"));assertEquals(60,cache.bytes());
        assertFalse(cache.save("a",out->{out.write(3);throw new IOException();}));
        assertEquals(30,cache.find("a").length());
        assertFalse(cache.save("a",out->false));
        assertFalse(cache.save("a",out->{out.write(new byte[61]);return true;}));
        cache.clear();assertEquals(0,cache.count());assertEquals(0,cache.bytes());
        assertTrue(original.isFile());
    }
    @Test public void damagedOrRemovedFilesMissCleanly()throws Exception {
        CoverStore cache=new CoverStore(temp.getRoot(),120);
        assertTrue(cache.save("x",out->{out.write(new byte[60]);return true;}));
        try(FileOutputStream out=new FileOutputStream(cache.find("x"))){out.write(0);}
        assertNull(cache.find("x"));assertEquals(0,cache.bytes());
        temp.newFile("abandoned.part");
        assertEquals(0,new CoverStore(temp.getRoot(),120).count());
        assertEquals(0,temp.getRoot().list().length);
    }
}
