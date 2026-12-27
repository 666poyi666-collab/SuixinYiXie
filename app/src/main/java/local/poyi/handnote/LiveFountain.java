package local.poyi.handnote;

import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.graphics.Paint;
import android.graphics.Path;
import java.util.ArrayList;
import org.json.JSONArray;

/** UI-thread preview for a single opaque fountain contact in bitmap coordinates. */
final class LiveFountain {
    private static final int CHUNK_POINTS = 48;
    private static final int MAX_PIXELS = 2_000_000;
    private static final class Block {
        final Path path=new Path();
        final RectF bounds=new RectF();
        Bitmap frozen;
    }
    private final Paint pixels=new Paint(Paint.FILTER_BITMAP_FLAG);
    private int usedPixels, baked;
    private float resolution;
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
        prefix.clear(); usedPixels=baked=0;
        openChunk = tailPainter = null;
        tail.rewind();
    }

    // InkContact only appends to its array. A replacement, truncation or coordinate
    // change invalidates the cache. A Canvas pan or zoom leaves it untouched.
    void draw(Canvas canvas, Paint paint, JSONArray currentPoints, double width,
              int bitmapWidth, int bitmapHeight, float viewScale) {
        if (currentPoints == null || currentPoints.length() == 0 || bitmapWidth <= 0 || bitmapHeight <= 0) {
            reset();
            return;
        }
        if (!Double.isFinite(width) || width <= 0 || width > 1000) width = 1.5;
        int count = currentPoints.length();
        if (source != currentPoints || count < parsed || this.width != width
                || this.bitmapWidth != bitmapWidth || this.bitmapHeight != bitmapHeight) {
            reset();
            source = currentPoints;
            resolution=Math.max(1f,Math.min(5f,viewScale));
            this.width = width;
            this.bitmapWidth = bitmapWidth;
            this.bitmapHeight = bitmapHeight;
            pageHeight = 1000.0 * bitmapHeight / bitmapWidth;
            scale = bitmapWidth / 1000.0;
            stroke = new IncrementalStroke(FountainV2.Config.pen(width));
            tailPainter = new InkPainter(tail, scale);
        }
        if (parsed < count) {
            // Match InkV3Adapter.build, including its fallback time on malformed rows.
            for (int i = parsed; i < count; i++) {
                JSONArray p = source.optJSONArray(i);
                if (p == null) continue;
                stroke.append(new FountainV2.Sample(p.optDouble(0) * 1000, p.optDouble(1) * pageHeight,
                        p.optDouble(2, .6), p.optLong(3, i * 8L)));
            }
            parsed = count;
            if (stroke.update(false)) updatePaths();
        }
        // Only seal fully stable blocks. Cache bounded local patches at contact resolution.
        while(baked<emitted/CHUNK_POINTS) {
            Block b=prefix.get(baked++);
            b.path.computeBounds(b.bounds,true);
            float f=resolution;
            b.bounds.inset(-2/f,-2/f);
            int w=(int)Math.ceil(b.bounds.width()*f),h=(int)Math.ceil(b.bounds.height()*f);
            if(w<1||h<1||w>3072||h>3072||w*h>220000||usedPixels+w*h>MAX_PIXELS)continue;
            try {
                Bitmap patch=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                b.bounds.right=b.bounds.left+w/f;b.bounds.bottom=b.bounds.top+h/f;
                Canvas target=new Canvas(patch);
                target.scale(f,f);target.translate(-b.bounds.left,-b.bounds.top);
                target.drawPath(b.path,paint);
                b.frozen=patch; usedPixels+=w*h; b.path.reset();
            } catch(OutOfMemoryError ignored) { usedPixels=MAX_PIXELS; }
        }
        for(int i=0;i<prefix.size();i++) {
            Block b=prefix.get(i);
            if(b.frozen!=null)canvas.drawBitmap(b.frozen,null,b.bounds,pixels);
            else canvas.drawPath(b.path,paint);
        }
        if (!tail.isEmpty()) canvas.drawPath(tail, paint);
    }

    private void updatePaths() {
        int stable = stroke.stableCount();
        while (emitted < stable) {
            int offset = emitted % CHUNK_POINTS;
            if (offset == 0) {
                Block part = new Block();
                prefix.add(part);
                openChunk = new InkPainter(part.path, scale);
            }
            int end = Math.min(stable, emitted + CHUNK_POINTS - offset);
            stroke.draw(openChunk, emitted, end);
            emitted = end;
        }
        tail.rewind();
        stroke.draw(tailPainter, emitted, stroke.size());
        stroke.releaseRenderedPrefix();
    }
}
