package local.poyi.handnote;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.junit.*;
import static org.junit.Assert.*;

public final class StudyReceiptTest {
    @Test public void desktopAcknowledgementsReloadWithoutCountingTwice() throws Exception {
        String input=System.getProperty("study.roundtrip","");
        Assume.assumeFalse(input.isEmpty());
        Path root=Paths.get(input);
        StudyStoreTest.Memory io=new StudyStoreTest.Memory();
        SubjectCatalog catalog=new SubjectCatalog();
        try(java.util.stream.Stream<Path> paths=Files.walk(root)) {
            for(Path p:(Iterable<Path>)paths.filter(Files::isRegularFile)::iterator) {
                String rel=root.relativize(p).toString().replace('\\','/');
                String raw=new String(Files.readAllBytes(p),StandardCharsets.UTF_8);
                io.data.put(rel,raw);
                if(SubjectCatalog.note(rel)) catalog.noteEntry(rel,new StudyNote(raw,rel,rel.startsWith("数学/错题/")));
            }
        }
        StudyStore store=new StudyStore(catalog,io,null,"demo");
        store.load();
        assertTrue(catalog.errors.toString(),catalog.errors.isEmpty());
        StudyStats stats=store.refreshStats();
        assertEquals(21,stats.total); assertEquals(21,stats.received); assertEquals(21,stats.applied);
        assertEquals(0,stats.pending+stats.conflicts+stats.invalid);
        StudyCard card=store.open(catalog.filter("数学","错题","代数重做","",0).get(0));
        assertEquals(3,StudyJson.num(card.context,"reps"));
        assertEquals("corrected",StudyJson.str(card.context,"correction"));
        assertEquals(1,store.lastInk(card).length());
        assertEquals(0,io.writes);
    }
}
