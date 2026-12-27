package local.poyi.handnote;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

public class InkPageTest {
    private static JSONObject stroke(String id, int x) throws Exception {
        return new JSONObject().put("id",id).put("p",new JSONArray("[[" + x + ",0]]"));
    }
    private static JSONArray list(JSONObject... ss) throws Exception {
        JSONArray out = new JSONArray();
        for (JSONObject s : ss) out.put(s);
        return out;
    }
    @Test public void separateChanges() throws Exception {
        JSONObject a = stroke("a",1), b = stroke("b",0), c = stroke("c",1);
        assertEquals(list(c,b).toString(), InkPage.merge(list(a),list(b),list(a,c)).toString());
        assertEquals(list(b).toString(), InkPage.merge(list(a),list(a,b),list()).toString());
        assertEquals(list(c).toString(), InkPage.merge(list(),list(c),list(c)).toString());
    }
    @Test public void concurrentEditsDoNotOverwrite() throws Exception {
        JSONArray base = list(stroke("a",0)), local = list(stroke("a",1)), remote = list(stroke("a",2));
        assertThrows(IOException.class, () -> InkPage.merge(base,local,remote));
        assertThrows(IOException.class, () -> InkPage.merge(base,list(),remote));
        assertThrows(IOException.class, () -> InkPage.merge(base,local,list()));
        assertThrows(IOException.class, () -> InkPage.merge(list(),list(stroke("a",0),stroke("a",0)),list()));
    }
    private static InputStream input(String json) { return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)); }
    @Test public void rejectBrokenDocuments() {
        for (String json : new String[]{"", "{}", "{\"version\":3,\"pages\":null}",
                "{\"version\":3,\"pages\":{\"1\":[]},\"transaction\":{}}",
                "{\"version\":3,\"pages\":{\"1\":[],\"1\":[]}}",
                "{\"version\":3,\"pages\":{\"1\":[{}]}}","{\"version\":3,\"pages\":{}}x"})
            assertThrows(Exception.class, () -> InkPage.read(input(json),1));
    }
    @Test public void roundTrip() throws Exception {
        String json = "{\"version\":3,\"reviewRevision\":\"old\",\"saved\":{\"1\":{\"x\":true}},\"pages\":{\"2\":[]},\"scratch\":{\"5\":[1]},\"other\":[null,9007199254740993]}";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        JSONArray page = list(stroke("new",1));
        InkPage.write(input(json),1,page,out);
        JSONObject actual = new JSONObject(out.toString("UTF-8"));
        JSONObject expected = new JSONObject(json);
        assertTrue(actual.getString("reviewRevision").matches("[a-f0-9]{32}"));
        expected.put("reviewRevision",actual.getString("reviewRevision"));
        expected.getJSONObject("pages").put("1",page);
        assertEquals(com.google.gson.JsonParser.parseString(expected.toString()), com.google.gson.JsonParser.parseString(actual.toString()));
    }

    @Test public void optionalLocalFixtures() throws Exception {
        String folder = System.getenv("HANDNOTE_TEST_DIR");
        org.junit.Assume.assumeTrue(folder != null);
        for (int n : new int[]{5,6,257,258,1}) {
            File src = new File(folder, (n == 1 ? "large" : n < 7 ? "sx" : "master") + ".json");
            JSONArray page = InkPage.read(new FileInputStream(src),n);
            System.out.println("page=" + n + " count=" + page.length());
            File out = new File(folder, "result-" + n + ".json");
            page.put(stroke("test-only",1));
            InkPage.write(new FileInputStream(src),n,page,new FileOutputStream(out));
            assertEquals(page.toString(),InkPage.read(new FileInputStream(out),n).toString());
        }
    }
}
