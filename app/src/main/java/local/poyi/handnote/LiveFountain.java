package local.poyi.handnote;

import android.annotation.TargetApi;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RenderNode;
import android.os.Build;
import java.util.ArrayList;
import org.json.JSONArray;

/** UI-thread preview for a single opaque fountain contact in bitmap coordinates. */
final class LiveFountain {
    private static final int CHUNK_POINTS = 48;

    // A sealed block stays vector at every scale. In particular, never allocate,
    // rasterize and upload a filtered bitmap on the input thread at a block boundary.
    private static class Block {
        final Path path;
        Block(Path path) { this.path = path; }
        void draw(Canvas canvas, Paint paint) { canvas.drawPath(path, paint); }
    }

    @TargetApi(29)
    private static final class RecordedBlock extends Block {
        private final RenderNode node = new RenderNode("Fountain");
        private int color;
        RecordedBlock(Path path, int w, int h) {
            super(path);
            node.setPosition(0, 0, w, h);
            node.setClipToBounds(false);
        }
        @Override void draw(Canvas canvas, Paint paint) {
            if (!canvas.isHardwareAccelerated()) {
                super.draw(canvas, paint);
                return;
            }
            if (!node.hasDisplayList() || color != paint.getColor()) {
                Canvas recording = node.beginRecording();
                try { recording.drawPath(path, paint); }
                finally { node.endRecording(); }
                color = paint.getColor();
            }
            canvas.drawRenderNode(node);
        }
    }

    private final ArrayList<Block> prefix = new ArrayList<>();
    private final Path tail = new Path();
    private InkPainter openChunk, tailPainter;
    private IncrementalStroke stroke;
    private JSONArray source;
    private int parsed, emitted, bitmapWidth, bitmapHeight;
    private double width, pageHeight, scale;

    void reset() {
        source = null;
        stroke = null;
        parsed = emitted = 0;
        prefix.clear();
        openChunk = tailPainter = null;
        tail.rewind();
    }

    // InkContact only appends. A different array, truncation, pen width or page
    // geometry invalidates the cache. The Canvas already applies viewScale.
    void draw(Canvas canvas, Paint paint, JSONArray currentPoints, double width,
              int bitmapWidth, int bitmapHeight, float viewScale) {
        if (currentPoints == null || currentPoints.length() == 0 || bitmapWidth <= 0 || bitmapHeight <= 0) {
            reset();
            return;
        }
        width = InkV3Adapter.penWidth(width);
        int count = currentPoints.length();
        if (source != currentPoints || count < parsed || this.width != width
                || this.bitmapWidth != bitmapWidth || this.bitmapHeight != bitmapHeight) {
            reset();
            source = currentPoints;
            this.width = width;
            this.bitmapWidth = bitmapWidth;
            this.bitmapHeight = bitmapHeight;
            pageHeight = 1000.0 * bitmapHeight / bitmapWidth;
            scale = bitmapWidth / 1000.0;
            stroke = new IncrementalStroke(FountainV2.Config.pen(width));
            tailPainter = new InkPainter(tail, scale);
        }
        // A late frame can contain a large input backlog. Compact between batches
        // instead of growing six geometry arrays to the length of the whole contact.
        while (parsed < count) {
            int end = parsed + Math.min(count - parsed, 2 * CHUNK_POINTS);
            while (parsed < end) {
                FountainV2.Sample point = InkV3Adapter.sample(source, parsed++, pageHeight);
                if (point != null) stroke.append(point);
            }
            // Show the exact contour that lifting the pen right now would commit.
            if (stroke.update(true)) updatePaths(canvas);
        }
        for (int i = 0; i < prefix.size(); i++) prefix.get(i).draw(canvas, paint);
        if (!tail.isEmpty()) canvas.drawPath(tail, paint);
    }

    private void updatePaths(Canvas canvas) {
        int stable = stroke.stableCount();
        while (emitted < stable) {
            int offset = emitted % CHUNK_POINTS;
            if (offset == 0) openChunk = new InkPainter(new Path(), scale);
            int end = Math.min(stable, emitted + CHUNK_POINTS - offset);
            stroke.draw(openChunk, emitted, end);
            emitted = end;
            if (end % CHUNK_POINTS == 0) {
                Path path = openChunk.path;
                prefix.add(Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated()
                        ? new RecordedBlock(path, bitmapWidth, bitmapHeight) : new Block(path));
                openChunk = null;
            }
        }
        // Draw the still-open block and tip as one winding fill. The antialias
        // boundary no longer slides by one point every time a new sample arrives.
        if (openChunk == null) tail.rewind();
        else tail.set(openChunk.path);
        stroke.draw(tailPainter, emitted, stroke.size());
        stroke.releaseRenderedPrefix();
    }
}
