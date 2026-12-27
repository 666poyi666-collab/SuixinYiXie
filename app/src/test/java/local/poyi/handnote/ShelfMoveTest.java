package local.poyi.handnote;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static java.util.Collections.*;

public class ShelfMoveTest {
    static PdfEntry book(String path){
        return new PdfEntry(path.substring(path.lastIndexOf('/')+1),"id:"+path,"parent",null,path,1,123);
    }
    final PdfEntry a=book("英语/练习/本周/讲义.pdf"), b=book("英语/复习/第一天/讲义.pdf"),
            c=book("数学/讲义.pdf"), root=book("卷.pdf");
    final ShelfHistory h=new ShelfHistory();
    ShelfHistory.Result scan(PdfEntry e,String sha,boolean ink){
        return h.reconcile(singletonList(e),singletonMap(e.path,sha),ink?singleton(e.path):emptySet(),emptySet());
    }
    @Test public void nestedNavigation(){
        LibraryModel m=new LibraryModel();
        m.replace(Arrays.asList(a,b,c,root,book("英语/练习册/新.pdf")),emptyMap());
        m.category="/英语";m.apply();assertEquals(3,m.children().size());assertEquals(3,m.shown.size());
        m.category="/英语/练习";m.apply();assertEquals(singletonList(a),m.shown);
        assertEquals("/英语",m.parent());assertEquals(Integer.valueOf(1),m.children().get("/英语/练习/本周"));
        m.category="/";m.apply();assertEquals(singletonList(root),m.shown);assertEquals("",m.parent());
    }
    @Test public void movesKeepFocusAndQuery(){
        LibraryModel m=new LibraryModel();
        m.replace(singletonList(a),emptyMap());m.category="/英语/练习/本周";m.query="讲义";
        m.update(singletonList(b),singletonMap("star:"+b.id,true),singletonMap(a.path,b));
        assertEquals("/英语/复习/第一天",m.category);assertEquals("讲义",m.query);
        assertTrue(m.stars.contains(b.id));assertEquals(singletonList(b),m.shown);
        m.update(singletonList(c),emptyMap(),emptyMap());assertEquals("",m.category);
    }
    @Test public void splitArrivalAndRenameChain(){
        scan(a,"A",true);
        assertTrue(scan(b,"A",false).movedIds.isEmpty());assertFalse(b.hold.isEmpty());
        ShelfHistory.Result ok=scan(b,"A",true);
        assertEquals(b.id,ok.movedIds.get(a.id));assertEquals("",b.hold);
        assertSame(b,ok.aliases.get(a.path));
        ShelfHistory.Result again=scan(c,"A",true);
        assertSame(c,again.aliases.get(a.path));assertSame(c,again.aliases.get(b.path));
        ShelfHistory.Result back=scan(a,"A",true);
        assertFalse(back.aliases.containsKey(a.path));assertSame(a,back.aliases.get(b.path));
    }
    @Test public void unrelatedSameTitleAndSize(){
        scan(a,"A",true);ShelfHistory.Result r=scan(c,"C",true);
        assertTrue(r.aliases.isEmpty());assertTrue(r.movedIds.isEmpty());
    }
    @Test public void differentSidecarsNeverPair(){
        scan(a,"A",true);
        ShelfHistory.Result r=h.reconcile(singletonList(b),singletonMap(b.path,"A"),singleton(b.path),emptySet(),singleton(b.path));
        assertTrue(r.movedIds.isEmpty());assertTrue(b.hold.contains("内容不同"));
        assertTrue(h.marks.containsKey(a.path));assertFalse(h.marks.containsKey(b.path));
    }
    @Test public void oldDraftBlocksMove(){
        scan(a,"A",true);
        ShelfHistory.Result r=h.reconcile(singletonList(b),singletonMap(b.path,"A"),singleton(b.path),singleton(a.path));
        assertTrue(r.aliases.isEmpty());assertTrue(b.hold.contains("草稿"));
    }
    @Test public void duplicateDestinationsNeverReceiveAliases(){
        scan(a,"A",true);
        Map<String,String> hashes=new HashMap<>();hashes.put(b.path,"A");hashes.put(c.path,"A");
        ShelfHistory.Result r=h.reconcile(Arrays.asList(b,c),hashes,emptySet(),emptySet());
        assertTrue(r.movedIds.isEmpty());assertFalse(b.hold.isEmpty());assertFalse(c.hold.isEmpty());
        assertTrue(r.aliases.isEmpty());
    }
    @Test public void samePathReplacedOrInkDisappeared(){
        scan(a,"A",true);
        assertFalse(scan(a,"B",true).warnings.isEmpty());
        assertFalse(scan(a,"A",false).warnings.isEmpty());
        assertTrue(scan(a,"A",true).warnings.isEmpty());
    }
    @Test public void incompleteDigestDoesNotAssignInk(){
        scan(a,null,true);
        assertFalse(scan(b,"B",false).warnings.isEmpty());assertFalse(b.hold.isEmpty());
        assertTrue(scan(b,"B",true).movedIds.isEmpty());
    }
    @Test public void previousPathNeverMasksCurrentDocument(){
        scan(a,"A",true);scan(b,"A",true);
        Map<String,String> hashes=new HashMap<>();hashes.put(b.path,"A");hashes.put(a.path,"B");
        assertFalse(h.reconcile(Arrays.asList(a,b),hashes,singleton(b.path),emptySet()).aliases.containsKey(a.path));
    }
    @Test public void grammarOnlyAndOverride(){
        PdfEntry g=book("英语/01 语法填空（题目+答案，答案在最后）.pdf");
        LibraryModel m=new LibraryModel();m.replace(Arrays.asList(g,c),emptyMap());
        assertEquals(2,g.annotationMode);assertEquals(0,c.annotationMode);
        m.update(Arrays.asList(g,c),singletonMap("annot:"+g.id,1),emptyMap());
        assertEquals(1,g.annotationMode);
    }
}
