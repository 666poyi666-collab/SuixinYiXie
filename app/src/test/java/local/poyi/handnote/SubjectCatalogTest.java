package local.poyi.handnote;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;

public class SubjectCatalogTest {
    static PdfEntry entry(String path) {return new PdfEntry("book.pdf",path,path,null,path,0);}
    @Test public void exactPathsAndPhysicalPages() throws Exception {
        SubjectCatalog c=new SubjectCatalog();
        PdfEntry math=entry("数学/course/book.pdf");
        c.documents(Arrays.asList(entry("book.pdf"),math));
        c.read(SubjectCatalog.MATH,"{\"items\":{\"993\":{\"path\":\"数学/course/book.pdf\",\"p\":258,\"printed\":\"251\",\"t\":\"第993题\",\"anchor\":[0.08,0.068]},\"x\":{\"path\":\"missing/book.pdf\",\"p\":5,\"t\":\"第993题\"}}}");
        assertSame(math,c.resolve("数学/course/book.pdf"));
        assertNull(c.resolve("missing/book.pdf"));
        List<SubjectCatalog.Item> results=c.filter("数学","题卡","993","",0);
        assertEquals(2,results.size());
        assertEquals("993",results.get(0).key);
        assertEquals(258,results.get(0).page);
        assertEquals(.068,results.get(0).y,.0001);
        assertEquals(1,c.filter("数学","本页","",math.path,258).size());
        assertEquals(0,c.filter("数学","本页","",math.path,251).size());
    }
    @Test public void noAmbiguousMappingOrUnsafePaths() throws Exception {
        SubjectCatalog c=new SubjectCatalog();
        c.documents(Arrays.asList(entry("数学/book.pdf"),entry("数学/book.pdf")));
        assertNull(c.resolve("数学/book.pdf"));
        assertEquals("",c.subject("生物语文/共同材料.pdf"));
        c.read(SubjectCatalog.MATH,"{\"items\":{\"x\":{\"path\":\"../book.pdf\",\"p\":1},\"y\":{\"path\":\"数学/book.pdf\",\"p\":0}}}");
        assertTrue(c.filter("数学","题卡","","",0).isEmpty());
        assertFalse(SubjectCatalog.note("英语/私人笔记.md"));
    }
    @Test public void mistakeAnswerHidden() {
        StudyNote note=new StudyNote("---\r\nsection: \"5.3\"\r\nlabel: \"例2\"\r\ntopic: \"导数\"\r\n---\r\n# 例2\r\n## 题面\r\n题目\r\n## 标准答案\r\nA\r\n## 解析\r\n说明","sample",true);
        assertEquals("例2",note.title); assertEquals("题目",note.prompt);
        assertTrue(note.answer.contains("说明"));assertTrue(note.summary.contains("5.3"));
    }
    @Test public void subjectsReadOnly() throws Exception {
        SubjectCatalog c=new SubjectCatalog();
        c.read(SubjectCatalog.CN,"{\"chinese\":{\"items\":[{\"id\":\"a\",\"title\":\"篇名\",\"text\":\"正文\"}]}}");
        c.read(SubjectCatalog.SCHEDULE,"[{\"day\":\"2026-12-27\",\"newIds\":[\"a\"]}]");
        assertEquals("正文",c.filter("语文","排期","篇名","",0).get(0).text);
        c.read(SubjectCatalog.WORDS,"{\"words\":{\"x\":{\"display\":\"child\"}},\"cards\":[{\"headword\":\"children\",\"members\":[{\"wordId\":\"x\",\"meaning\":\"孩子\"}]}]}");
        assertTrue(c.filter("英语","词族","child","",0).get(0).text.contains("孩子"));
        c.read(SubjectCatalog.EN,"{\"all\":[[\"test\",\"测试\",\"demo\",0,\"D1\"]]}");
        assertEquals(1,c.filter("英语","阅读词汇","test","",0).size());
        c.noteEntry("物理/物理笔记/第一课.md");
        assertEquals(1,c.filter("物理","笔记","第一课","",0).size());
        for(String type:new String[]{SubjectCatalog.BIO,SubjectCatalog.CHEM}) {
            String subject=type.equals(SubjectCatalog.BIO)?"生物":"化学";
            c.read(type,"{\"rows\":[{\"topic\":\"主题\",\"do\":[{\"t\":\"A1\",\"path\":\""+subject+"/book.pdf\",\"p\":3}],\"learn\":[]}]}");
            assertEquals(1,c.filter(subject,"题卡","A1","",0).size());
        }
    }
}
