package local.poyi.handnote;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.BitSet;
import java.util.Random;

import static org.junit.Assert.*;

public class HistoryIndexTest {
    private int builds;
    private final HistoryIndex<HistoryIndex.Mark> index = new HistoryIndex<>((s, w, h) -> {
        builds++;
        HistoryIndex.Mark mark = new HistoryIndex.Mark(s);
        if (s != null) {
            JSONArray point = s.optJSONArray("p").optJSONArray(0);
            float radius = (float)s.optDouble("w", 2) / 2 + 2;
            float x = (float)point.optDouble(0) * w, y = (float)point.optDouble(1) * h;
            mark.left = x - radius;
            mark.right = x + radius;
            mark.top = y - radius;
            mark.bottom = y + radius;
        }
        return mark;
    });

    private static JSONObject dot(int id, double x, double y) throws Exception {
        JSONArray point = new JSONArray().put(x).put(y).put(.5).put(0);
        return new JSONObject().put("id", "s" + id).put("t", "highlighter")
                .put("p", new JSONArray().put(point));
    }

    private static JSONArray copy(JSONArray from, int omit) {
        JSONArray a = new JSONArray();
        for (int i = 0; i < from.length(); i++) if (i != omit) a.put(from.opt(i));
        return a;
    }

    @Test public void appendKeepsOldGeometryAndEraseKeepsUnaffectedGroups() throws Exception {
        index.update(null, 0, 0);
        index.update(new JSONArray(), 1000, 1000);
        assertTrue(index.query(0, 0, 1000, 1000).isEmpty());
        int n = HistoryIndex.GROUP_SIZE;
        JSONArray initial = new JSONArray();
        for (int i = 0; i < n * 3; i++) initial.put(dot(i, .2, .3));
        index.update(initial, 1000, 1000);
        HistoryIndex.Group<?> first = index.group(0), middle = index.group(1), last = index.group(2);
        JSONArray added = copy(initial, -1).put(dot(500, .7, .8));
        index.update(added, 1000, 1000);
        assertEquals(3 * n + 1, builds);
        assertSame(first, index.group(0));
        assertSame(last, index.group(2));
        assertEquals(3, index.query(690, 790, 710, 810).nextSetBit(0));
        index.update(copy(added, n + 2), 1000, 1000);
        assertEquals(3 * n + 1, builds);
        assertSame(first, index.group(0));
        assertFalse(middle.active);
        assertSame(last, index.group(2));
        assertEquals(n - 1, index.group(1).marks.size());
        index.update(initial, 1000, 1000);
        assertEquals(3 * n + 2, builds); // Only the restored stroke was absent.
        assertTrue(index.query(690, 790, 710, 810).isEmpty());
        index.update(initial, 2000, 2000);
        assertFalse(first.active);
        assertEquals(6 * n + 2, builds);
        assertFalse(index.query(395, 595, 405, 605).isEmpty());
        index.clear();
        assertTrue(index.query(0, 0, 2000, 2000).isEmpty());
    }

    @Test public void sameIdIsNotProofOfSameGeometryOrStyle() throws Exception {
        JSONObject pen = dot(10, .2, .3).put("t", "pen").put("engine", 2)
                .put("input", 2).put("penProfile", "android");
        JSONArray a = new JSONArray().put(pen).put(dot(11, .8, .6));
        index.update(a, 1000, 1000);
        HistoryIndex.Group<?> original = index.group(0);
        JSONArray same = new JSONArray(a.toString());
        index.update(same, 1000, 1000);
        assertEquals(2, builds);
        assertSame(original, index.group(0));
        JSONArray changed = new JSONArray(a.toString());
        changed.getJSONObject(0).getJSONArray("p").getJSONArray(0).put(2, .9);
        index.update(changed, 1000, 1000);
        assertFalse(original.active);
        assertEquals(3, builds);
        JSONArray recolored = new JSONArray(changed.toString());
        recolored.getJSONObject(1).put("c", "#FF0022");
        index.update(recolored, 1000, 1000);
        assertEquals(4, builds);
        JSONArray reversed = new JSONArray().put(recolored.get(1)).put(recolored.get(0));
        index.update(reversed, 1000, 1000);
        assertSame(recolored.get(1), index.group(0).marks.get(0).source);
        assertEquals(4, builds);
    }

    @Test public void crossCellAlphaAndCapAreSelectedOnceInOrder() throws Exception {
        JSONArray a = new JSONArray();
        int n = HistoryIndex.GROUP_SIZE;
        for (int i = 0; i < n * 3; i++) {
            // The first group has a wide cap reaching the clip from another cell.
            JSONObject stroke = dot(i, i == 0 ? .42 : i >= 2 * n ? .52 : .9, .5);
            if (i == 0) stroke.put("w", 200);
            a.put(stroke);
        }
        index.update(a, 1000, 1000);
        BitSet selected = index.query(510, 490, 630, 610);
        assertEquals(2, selected.cardinality());
        assertEquals(0, selected.nextSetBit(0));
        assertEquals(2, selected.nextSetBit(1));
        assertEquals(3, index.query(0, 0, 1000, 1000).cardinality());
        assertTrue(index.query(0, 0, 0, 1000).isEmpty());
    }

    @Test public void snapshotAndSuffixKeepOriginalArrayPositions() throws Exception {
        JSONObject legacy = dot(1, .1, .2);
        legacy.remove("id");
        JSONArray page = new JSONArray().put(legacy).put(JSONObject.NULL).put(dot(2, .3, .4));
        index.update(page, 1000, 1000);
        HistoryIndex.Mark[] frozen = index.copyTo(new HistoryIndex.Mark[index.size()]);
        JSONArray appended = new JSONArray(page.toString()).put(dot(3, .9, .8));
        index.update(appended, 1000, 1000);
        assertEquals(4, index.size());
        assertEquals(4, builds);
        assertSame(frozen[0], index.mark(0));
        assertSame(frozen[2], index.mark(2));
        assertSame(appended.getJSONObject(3), index.mark(frozen.length).source);
        index.update(copy(appended, 0), 1000, 1000);
        index.clear();
        assertEquals(3, frozen.length);
        assertEquals(97f, frozen[0].left, 0f);
        assertNull(frozen[1].source);
        assertEquals(303f, frozen[2].right, 0f);
    }

    @Test public void eraserUsesRawBoundsAndReindexesAfterDelete() throws Exception {
        HistoryIndex<HistoryIndex.Mark> raw = new HistoryIndex<>((s, w, h) -> {
            HistoryIndex.Mark mark = new HistoryIndex.Mark(s);
            if (s == null) return mark;
            mark.left = mark.top = 90;
            mark.right = mark.bottom = 110;
            mark.includeSample(100, 100);
            if ("s2".equals(s.optString("id"))) mark.includeSample(800, 1400);
            return mark;
        });
        JSONArray a = new JSONArray().put(dot(1, .1, .1)).put(JSONObject.NULL).put(dot(2, .1, .1));
        raw.update(a, 1000, 2000);
        BitSet out = new BitSet();
        out.set(200);
        raw.candidates(818, 1436, 18, 36, out);
        assertEquals(1, out.cardinality());
        assertTrue(out.get(2));
        assertTrue(raw.query(770, 1350, 840, 1500).isEmpty());
        raw.update(copy(a, 0), 1000, 2000);
        raw.candidates(800, 1400, 0, 0, out);
        assertEquals(1, out.cardinality());
        assertTrue(out.get(1));
        raw.clear();
        raw.candidates(800, 1400, 0, 0, out);
        assertTrue(out.isEmpty());
    }

    @Test public void densePageQueriesNeverLoseAnIntersectingStroke() throws Exception {
        Random random = new Random(124);
        JSONArray a = new JSONArray();
        for (int i = 0; i < 5000; i++)
            a.put(dot(i, (i % 100) / 100.0, (i / 100) / 50.0));
        index.update(a, 1000, 1500);
        int total = (a.length() + HistoryIndex.GROUP_SIZE - 1) / HistoryIndex.GROUP_SIZE;
        for (int i = 0; i < 80; i++) {
            int x = random.nextInt(1100) - 50, y = random.nextInt(1600) - 50;
            BitSet selected = index.query(x, y, x + 100, y + 120);
            assertTrue(selected.cardinality() < total / 2);
            for (int g = 0; g < total; g++) {
                for (HistoryIndex.Mark s : index.group(g).marks) {
                    if (s.left < x + 100 && s.top < y + 120 && s.right > x && s.bottom > y)
                        assertTrue(selected.get(g));
                }
            }
        }
        assertEquals(5000, builds);
    }
}
