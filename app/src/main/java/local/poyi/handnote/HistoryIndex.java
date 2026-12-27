package local.poyi.handnote;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;

/** Page-local, in painter's order. Grid cells select groups, never split or duplicate a stroke. */
final class HistoryIndex<T extends HistoryIndex.Mark> {
    static final int GROUP_SIZE = 32;
    private static final int COLS = 16, ROWS = 24;

    interface Builder<T> {
        T build(JSONObject stroke, int width, int height);
    }

    static class Mark {
        JSONObject source;
        float left, top, right, bottom;
        // Raw samples can include an excursion omitted by fountain rendering.
        float eraseLeft = Float.POSITIVE_INFINITY, eraseTop = Float.POSITIVE_INFINITY;
        float eraseRight = Float.NEGATIVE_INFINITY, eraseBottom = Float.NEGATIVE_INFINITY;
        Mark(JSONObject source) { this.source = source; }

        void includeSample(float x, float y) {
            if (!Float.isFinite(x) || !Float.isFinite(y)) return;
            eraseLeft = Math.min(eraseLeft, x);
            eraseTop = Math.min(eraseTop, y);
            eraseRight = Math.max(eraseRight, x);
            eraseBottom = Math.max(eraseBottom, y);
        }
    }

    static final class Group<T extends Mark> {
        final ArrayList<T> marks = new ArrayList<>(GROUP_SIZE);
        int start;
        float left = Float.POSITIVE_INFINITY, top = Float.POSITIVE_INFINITY;
        float right = Float.NEGATIVE_INFINITY, bottom = Float.NEGATIVE_INFINITY;
        boolean active = true;

        void add(T mark) {
            marks.add(mark);
            if (mark.left >= mark.right || mark.top >= mark.bottom) return;
            left = Math.min(left, mark.left);
            top = Math.min(top, mark.top);
            right = Math.max(right, mark.right);
            bottom = Math.max(bottom, mark.bottom);
        }

        boolean matches(ArrayList<T> next, int start) {
            if (start + marks.size() > next.size()) return false;
            for (int i = 0; i < marks.size(); i++)
                if (marks.get(i) != next.get(start + i)) return false;
            return true;
        }
    }

    private final Builder<T> builder;
    private final ArrayList<Group<T>> groups = new ArrayList<>();
    private final BitSet[] cells = new BitSet[COLS * ROWS];
    private final BitSet[] eraseCells = new BitSet[COLS * ROWS];
    private final BitSet visible = new BitSet();
    private ArrayList<T> ordered = new ArrayList<>();
    private int width, height;

    HistoryIndex(Builder<T> builder) { this.builder = builder; }

    void clear() {
        for (Group<T> group : groups) group.active = false;
        groups.clear();
        Arrays.fill(cells, null);
        Arrays.fill(eraseCells, null);
        visible.clear();
        ordered.clear();
        width = height = 0;
    }

    // ReaderSession treats committed objects as immutable. The common append shares every
    // prefix object. Save/merge can reparse a page, so equal IDs alone are insufficient.
    void update(JSONArray strokes, int w, int h) {
        if (strokes == null || strokes.length() == 0 || w <= 0 || h <= 0) {
            clear();
            return;
        }
        if (width != w || height != h) clear();
        width = w;
        height = h;
        if (strokes.length() >= ordered.size() && samePrefix(strokes)) {
            Group<T> tail = groups.isEmpty() ? null : groups.get(groups.size() - 1);
            for (int i = ordered.size(); i < strokes.length(); i++) {
                T mark = builder.build(strokes.optJSONObject(i), w, h);
                ordered.add(mark);
                indexErase(mark, i);
                tail = append(tail, mark, i);
            }
        } else {
            replace(strokes);
        }
    }

    private boolean samePrefix(JSONArray strokes) {
        for (int i = 0; i < ordered.size(); i++)
            if (strokes.optJSONObject(i) != ordered.get(i).source) return false;
        return true;
    }

    int size() { return ordered.size(); }
    T mark(int index) { return ordered.get(index); }
    T[] copyTo(T[] out) { return ordered.toArray(out); }

    private Group<T> append(Group<T> tail, T mark, int index) {
        if (tail == null || tail.marks.size() == GROUP_SIZE) {
            tail = new Group<>();
            tail.start = index;
            groups.add(tail);
        }
        tail.add(mark);
        index(mark, groups.size() - 1);
        return tail;
    }

    private void replace(JSONArray strokes) {
        IdentityHashMap<JSONObject, T> byObject = new IdentityHashMap<>();
        HashMap<String, T> byId = new HashMap<>();
        IdentityHashMap<T, Group<T>> starts = new IdentityHashMap<>();
        for (Group<T> group : groups) {
            starts.put(group.marks.get(0), group);
            group.active = false;
            for (T mark : group.marks) {
                byObject.put(mark.source, mark);
                String id = id(mark.source);
                if (!id.isEmpty()) byId.put(id, mark);
            }
        }

        ArrayList<T> next = new ArrayList<>(strokes.length());
        for (int i = 0; i < strokes.length(); i++) {
            JSONObject source = strokes.optJSONObject(i);
            T mark = byObject.get(source);
            if (mark == null) {
                String key = id(source);
                T candidate = byId.get(key);
                if (source != null && key.isEmpty() && i < ordered.size()
                        && ordered.get(i).source != null && id(ordered.get(i).source).isEmpty())
                    candidate = ordered.get(i);
                if (candidate != null && sameDrawing(candidate.source, source)) {
                    mark = candidate;
                    mark.source = source;
                } else {
                    mark = builder.build(source, width, height);
                }
            }
            next.add(mark);
        }

        ordered = next;
        Arrays.fill(eraseCells, null);
        for (int i = 0; i < next.size(); i++) indexErase(next.get(i), i);
        // A deletion need not renumber every recorded group that follows the gap.
        groups.clear();
        Arrays.fill(cells, null);
        Group<T> tail = null;
        for (int i = 0; i < next.size();) {
            Group<T> old = starts.remove(next.get(i));
            if (old != null && old.matches(next, i)) {
                old.active = true;
                old.start = i;
                groups.add(old);
                for (T mark : old.marks) index(mark, groups.size() - 1);
                i += old.marks.size();
                tail = null;
            } else {
                tail = append(tail, next.get(i), i);
                i++;
            }
        }
    }

    private static String id(JSONObject s) { return s == null ? "" : s.optString("id", ""); }

    private static boolean sameDrawing(JSONObject a, JSONObject b) {
        boolean fountain = InkV3Adapter.fountain(a);
        if (fountain != InkV3Adapter.fountain(b)
                || InkV3Adapter.alpha(a) != InkV3Adapter.alpha(b)
                || InkV3Adapter.straightMarker(a) != InkV3Adapter.straightMarker(b)
                || !a.optString("t", "").equals(b.optString("t", ""))
                || !a.optString("c", "").equals(b.optString("c", ""))
                || a.optDouble("w", fountain ? 1.5 : 2) != b.optDouble("w", fountain ? 1.5 : 2))
            return false;
        JSONArray p = a.optJSONArray("p"), q = b.optJSONArray("p");
        if (p == q) return true;
        if (p == null || q == null || p.length() != q.length()) return false;
        for (int i = 0; i < p.length(); i++) {
            JSONArray x = p.optJSONArray(i), y = q.optJSONArray(i);
            if (x == y) continue;
            if (x == null || y == null || x.optDouble(0) != y.optDouble(0)
                    || x.optDouble(1) != y.optDouble(1)) return false;
            if (fountain && (x.optDouble(2, .6) != y.optDouble(2, .6)
                    || x.optLong(3, i * 8L) != y.optLong(3, i * 8L))) return false;
        }
        return true;
    }

    private int col(float x) { return Math.max(0, Math.min(COLS - 1, (int)(x * COLS / width))); }
    private int row(float y) { return Math.max(0, Math.min(ROWS - 1, (int)(y * ROWS / height))); }

    private void index(T mark, int group) {
        if (mark.left >= mark.right || mark.top >= mark.bottom) return;
        insert(cells, group, mark.left, mark.top, mark.right, mark.bottom);
    }

    private void indexErase(T mark, int i) {
        // Include painted caps as well as all raw points. Exact eraser semantics stay in the view.
        if (mark.left < mark.right && mark.top < mark.bottom) {
            mark.includeSample(mark.left, mark.top);
            mark.includeSample(mark.right, mark.bottom);
        }
        if (mark.eraseLeft > mark.eraseRight) return;
        insert(eraseCells, i, mark.eraseLeft, mark.eraseTop, mark.eraseRight, mark.eraseBottom);
    }

    private void insert(BitSet[] grid, int item, float left, float top, float right, float bottom) {
        int x0 = col(left), x1 = col(right), y1 = row(bottom);
        for (int y = row(top); y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                int k = y * COLS + x;
                if (grid[k] == null) grid[k] = new BitSet();
                grid[k].set(item);
            }
        }
    }

    void candidates(float x, float y, float radiusX, float radiusY, BitSet out) {
        out.clear();
        if (ordered.isEmpty()) return;
        // Include tangencies and roundoff from normalized coordinates converted to float.
        float rx = Math.abs(radiusX) + .01f, ry = Math.abs(radiusY) + .01f;
        float left = x - rx, right = x + rx, top = y - ry, bottom = y + ry;
        collect(eraseCells, left, top, right, bottom, out);
        for (int i = out.nextSetBit(0); i >= 0; i = out.nextSetBit(i + 1)) {
            T mark = ordered.get(i);
            if (mark.eraseLeft > right || mark.eraseTop > bottom
                    || mark.eraseRight < left || mark.eraseBottom < top) out.clear(i);
        }
    }

    private void collect(BitSet[] grid, float left, float top, float right, float bottom, BitSet out) {
        int x0 = col(left), x1 = col(right), y1 = row(bottom);
        for (int y = row(top); y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                BitSet cell = grid[y * COLS + x];
                if (cell != null) out.or(cell);
            }
        }
    }

    // Reused until the next query. Ascending bits preserve alpha compositing order.
    BitSet query(float left, float top, float right, float bottom) {
        visible.clear();
        if (groups.isEmpty() || left >= right || top >= bottom) return visible;
        collect(cells, left, top, right, bottom, visible);
        for (int i = visible.nextSetBit(0); i >= 0; i = visible.nextSetBit(i + 1)) {
            Group<T> g = groups.get(i);
            if (g.left >= right || g.top >= bottom || g.right <= left || g.bottom <= top)
                visible.clear(i);
        }
        return visible;
    }

    Group<T> group(int index) { return groups.get(index); }

    // A selected group can move into the viewport from outside its old bounds.
    // Include it at its original z position, even after groups have been reused.
    void includeSelected(BitSet selected,BitSet inView) {
        int next=selected.nextSetBit(0);
        for(int i=0;next>=0&&i<groups.size();i++) {
            Group<T> group=groups.get(i);
            int end=group.start+group.marks.size();
            if(next<end) {
                inView.set(i);
                next=selected.nextSetBit(end);
            }
        }
    }
}
