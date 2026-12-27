package local.poyi.handnote;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Picture;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.BitSet;
import java.util.Iterator;
import java.util.LinkedHashMap;

import local.poyi.handnote.HistoryIndex.Group;

/** UI-thread history in bitmap coordinates. No page-sized backing bitmap or raster zoom levels. */
final class HistoryLayer {
    private static final int MAX_GROUPS = 256;
    private static final long MAX_DISPLAY_BYTES = 12L << 20;
    private final HistoryIndex<Stroke> index = new HistoryIndex<>(Stroke::new);
    private final LinkedHashMap<Group<Stroke>, Display> cache = new LinkedHashMap<>(32, .75f, true);
    private final Rect clip = new Rect();
    private final Paint paint = newPaint();
    private long displayBytes, frame;

    private static Paint newPaint() {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        return paint;
    }

    interface Snapshot {
        void render(Bitmap dest, float scale, float dx, float dy);
    }

    /** Capture on the UI thread. Only the shallow copy escapes, never this layer or its index. */
    Snapshot snapshot() {
        return new Frozen(index.copyTo(new Stroke[index.size()]));
    }

    Snapshot snapshot(int count){
        if(count==index.size())return snapshot();
        Stroke[] marks=new Stroke[count];
        for(int i=0;i<count;i++)marks[i]=index.mark(i);
        return new Frozen(marks);
    }

    /** Only capture a bounded suffix. The worker never reads the mutable spatial index. */
    Snapshot slice(int first,int limit,RectF bounds) {
        Stroke[] marks=new Stroke[limit-first];
        bounds.setEmpty();
        for(int i=first;i<limit;i++) {
            Stroke s=marks[i-first]=index.mark(i);
            bounds.union(s.left,s.top,s.right,s.bottom);
        }
        return new Frozen(marks);
    }

    /** UI thread. Bitmap pixels, original array indices. Caller performs the exact hit test. */
    void candidates(float x, float y, float radiusX, float radiusY, BitSet out) {
        index.candidates(x, y, radiusX, radiusY, out);
    }

    private static final class Frozen implements Snapshot {
        private final Stroke[] strokes;

        Frozen(Stroke[] strokes) { this.strokes = strokes; }

        @Override public void render(Bitmap dest, float scale, float dx, float dy) {
            Canvas target = new Canvas(dest);
            target.translate(dx, dy);
            target.scale(scale, scale);
            Rect bounds = new Rect();
            if (!target.getClipBounds(bounds)) return;
            Paint brush = newPaint();
            for (Stroke stroke : strokes) drawMark(target, stroke, brush, bounds);
        }
    }

    /** Zero-based inclusive suffix of the original JSON array, including empty positions. */
    void drawFrom(Canvas canvas, int startStrokeIndex) {
        int count = index.size();
        if (startStrokeIndex <= 0 && count > HistoryIndex.GROUP_SIZE) {
            draw(canvas);
            return;
        }
        drawRange(canvas,startStrokeIndex,count);
    }

    void drawRange(Canvas canvas,int start,int end) {
        if(start>=end || !canvas.getClipBounds(clip))return;
        for(int i=start;i<end;i++)drawMark(canvas,index.mark(i),paint,clip);
    }

    void clear() {
        index.clear();
        cache.clear();
        displayBytes = 0;
    }

    void update(JSONArray strokes, int bitmapWidth, int bitmapHeight) {
        index.update(strokes, bitmapWidth, bitmapHeight);
        Iterator<Display> it = cache.values().iterator();
        while (it.hasNext()) {
            Display d = it.next();
            if (!d.group.active || d.count != d.group.marks.size()) {
                displayBytes -= d.bytes;
                it.remove();
            }
        }
    }

    void draw(Canvas canvas) {
        drawEditing(canvas,null,0,0,null,0,0);
    }

    // Draw over clean paper once. Reuse unaffected vector groups and preview the
    // selected geometry in painter order, including when dragging an endpoint.
    private final Rect movedClip=new Rect();
    void drawEditing(Canvas canvas,BitSet selected,float dx,float dy,InkGeometry line,int w,int h) {
        if (!canvas.getClipBounds(clip)) return;
        BitSet visible = index.query(clip.left, clip.top, clip.right, clip.bottom);
        if(selected!=null) {
            index.includeSelected(selected,visible);
            movedClip.left=(int)Math.floor(clip.left-dx);
            movedClip.top=(int)Math.floor(clip.top-dy);
            movedClip.right=(int)Math.ceil(clip.right-dx);
            movedClip.bottom=(int)Math.ceil(clip.bottom-dy);
        }
        boolean hardware = Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated();
        frame++;
        for (int i = visible.nextSetBit(0); i >= 0; i = visible.nextSetBit(i + 1)) {
            Group<Stroke> group = index.group(i);
            if(selected!=null) {
                int next=selected.nextSetBit(group.start);
                if(next>=0&&next<group.start+group.marks.size()) {
                    int save=canvas.save();
                    boolean moved=false;
                    for(int k=0;k<group.marks.size();k++) {
                        Stroke s=group.marks.get(k);
                        boolean moving=selected.get(group.start+k);
                        if(moving&&line!=null) {
                            paint.setColor(s.color);paint.setStyle(Paint.Style.STROKE);
                            paint.setStrokeWidth(s.width);
                            canvas.drawLine((float)line.ax*w,(float)line.ay*h,(float)line.bx*w,(float)line.by*h,paint);
                            continue;
                        }
                        if(moved!=moving) {
                            canvas.translate(moving?dx:-dx,moving?dy:-dy);
                            moved=moving;
                        }
                        drawMark(canvas,s,paint,moving?movedClip:clip);
                    }
                    canvas.restoreToCount(save);
                    continue;
                }
            }
            Display d = cache.get(group);
            if (d != null && !d.usable(hardware)) {
                displayBytes -= d.bytes;
                cache.remove(group);
                d = null;
            }
            if (d == null) {
                d = record(group, hardware);
                if (d == null) {
                    // Oversize or over-budget: replay prepared geometry without dropping ink.
                    drawMarks(canvas, group, paint, clip);
                    continue;
                }
                cache.put(group, d);
                displayBytes += d.bytes;
            }
            d.frame = frame;
            d.draw(canvas);
        }
    }

    private Display record(Group<Stroke> group, boolean hardware) {
        // Immutable paths are shared with the current page. Budget the recording separately.
        long estimate = 1024L + 512L * group.marks.size();
        if (!reserve(estimate)) return null;
        Display result;
        if (hardware && Build.VERSION.SDK_INT >= 29) {
            result = new NodeDisplay(group, paint, estimate);
        } else {
            result = new PictureDisplay(group, paint, estimate);
        }
        return result.bytes <= estimate || reserve(result.bytes) ? result : null;
    }

    private boolean reserve(long bytes) {
        if (bytes > MAX_DISPLAY_BYTES) return false;
        while (cache.size() >= MAX_GROUPS || displayBytes + bytes > MAX_DISPLAY_BYTES) {
            Iterator<Display> it = cache.values().iterator();
            Display oldest = it.next();
            if (oldest.frame == frame) return false;
            displayBytes -= oldest.bytes;
            // A parent recording may still reference the old node. Do not discard its list.
            it.remove();
        }
        return true;
    }

    private static void drawMarks(Canvas canvas, Group<Stroke> group, Paint paint, Rect clip) {
        for (int i = 0; i < group.marks.size(); i++)
            drawMark(canvas, group.marks.get(i), paint, clip);
    }

    private static void drawMark(Canvas canvas, Stroke s, Paint paint, Rect clip) {
        if (s.left >= s.right || s.top >= s.bottom) return;
        if (clip != null && (s.left >= clip.right || s.top >= clip.bottom
                || s.right <= clip.left || s.bottom <= clip.top)) return;
        paint.setColor(s.color);
        paint.setStyle(s.fill ? Paint.Style.FILL : Paint.Style.STROKE);
        if (!s.fill) paint.setStrokeWidth(s.width);
        if (s.path == null) canvas.drawPoint(s.x, s.y, paint);
        else canvas.drawPath(s.path, paint);
    }

    private static final class Stroke extends HistoryIndex.Mark {
        Path path;
        boolean fill;
        float width, x, y;
        int color;

        @SuppressWarnings("deprecation") // Two-argument computeBounds also works on API 26.
        Stroke(JSONObject s, int w, int h) {
            super(s);
            JSONArray points = s == null ? null : s.optJSONArray("p");
            if (points == null || points.length() == 0) return;
            fill = InkV3Adapter.fountain(s);
            int alpha = InkV3Adapter.alpha(s);
            try { color = Color.parseColor(s.optString("c", "#2457D6")); }
            catch (IllegalArgumentException | IndexOutOfBoundsException invalid) { color = Color.BLUE; }
            color = (color & 0xffffff) | (alpha << 24);
            RectF bounds = new RectF();
            if (fill) {
                for (int i = 0; i < points.length(); i++) {
                    JSONArray p = points.optJSONArray(i);
                    if (p != null) includeSample((float)p.optDouble(0) * w, (float)p.optDouble(1) * h);
                }
                path = new Path();
                InkV3Adapter.build(points, s.optDouble("w", 1.5), 1000.0 * h / w, true)
                        .draw(new InkPainter(path, w / 1000.0));
                if (path.isEmpty()) return;
                path.computeBounds(bounds, true);
            } else {
                width = InkPainter.width(s.optDouble("w", 2),w);
                String tool=s.optString("t","");
                if(!"shape".equals(tool)&&!"highlighter".equals(tool))width=Math.max(1.2f,width);
                boolean straight=InkV3Adapter.straightMarker(s);
                int count = 0;
                for (int i = 0; i < points.length(); i++) {
                    if(straight&&i>0)i=points.length()-1;
                    JSONArray p = points.optJSONArray(i);
                    if (p == null) continue;
                    float px = (float)p.optDouble(0) * w, py = (float)p.optDouble(1) * h;
                    if (!Float.isFinite(px) || !Float.isFinite(py)) continue;
                    includeSample(px, py);
                    if (count++ == 0) {
                        x = px;
                        y = py;
                    } else {
                        if (path == null) {
                            path = new Path();
                            path.moveTo(x, y);
                        }
                        path.lineTo(px, py);
                    }
                }
                if (count == 0) return;
                if (path == null) bounds.set(x, y, x, y);
                else path.computeBounds(bounds, true);
            }
            // The fountain path already includes the full outline. Round joins/caps on
            // legacy centre lines extend by half a width. Keep an antialias fringe on both.
            float pad = 2f + width * .5f;
            left = bounds.left - pad;
            right = bounds.right + pad;
            top = bounds.top - pad;
            bottom = bounds.bottom + pad;
        }
    }

    private abstract static class Display {
        final Group<Stroke> group;
        final int count, left, top, right, bottom;
        long frame, bytes;

        Display(Group<Stroke> group, long bytes) {
            this.group = group;
            count = group.marks.size();
            left = (int)Math.floor(group.left);
            top = (int)Math.floor(group.top);
            right = (int)Math.ceil(group.right);
            bottom = (int)Math.ceil(group.bottom);
            this.bytes = bytes;
        }

        final void record(Canvas target, Paint paint) {
            target.translate(-left, -top);
            drawMarks(target, group, paint, null);
        }

        abstract boolean usable(boolean hardware);
        abstract void draw(Canvas target);
    }

    // Keep all references to API 29 graphics types inside this class.
    @TargetApi(29)
    private static final class NodeDisplay extends Display {
        private final RenderNode node = new RenderNode("Ink history");

        NodeDisplay(Group<Stroke> group, Paint paint, long estimate) {
            super(group, estimate);
            node.setPosition(left, top, right, bottom);
            node.setClipToBounds(false);
            Canvas target = node.beginRecording();
            try { record(target, paint); }
            finally { node.endRecording(); }
            bytes = Math.max(bytes, node.computeApproximateMemoryUsage());
        }

        @Override boolean usable(boolean hardware) { return hardware && node.hasDisplayList(); }
        @Override void draw(Canvas target) { target.drawRenderNode(node); }
    }

    private static final class PictureDisplay extends Display {
        private final Picture picture = new Picture();

        PictureDisplay(Group<Stroke> group, Paint paint, long estimate) {
            super(group, estimate);
            Canvas target = picture.beginRecording(right - left, bottom - top);
            try { record(target, paint); }
            finally { picture.endRecording(); }
        }

        @Override boolean usable(boolean hardware) { return !hardware; }

        @Override void draw(Canvas target) {
            int save = target.save();
            try {
                target.translate(left, top);
                target.drawPicture(picture);
            } finally { target.restoreToCount(save); }
        }
    }
}
