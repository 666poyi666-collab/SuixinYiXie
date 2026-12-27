package local.poyi.handnote;

import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import org.json.JSONArray;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Transient visual state of exactly one page. No derived bitmap ever goes to the vault.
 * The base preview covers a stable prefix; later strokes retain painter order above it.
 */
final class PageLayers {
    private static final int PREVIEW_LIMIT = 7_500_000;
    private static final int FLATTEN_AFTER = 12;
    // Small transparent batches bridge rapid writing and the next pan/zoom. Never
    // debounce these behind the next stroke. Budget per page in ARGB pixels.
    private static final int PATCH_LIMIT = 1_200_000, PATCH_BUDGET = 3_000_000;
    private final ArrayList<Patch> patches=new ArrayList<>();
    private int patchPixels, covered,origin,visibleAtMove;
    private boolean batching, bakeScheduled, detailScheduled;
    private static final class Patch {
        final int start,end;
        final Bitmap ink;
        final RectF rect;
        final float scale;
        Patch(int start,int end,Bitmap ink,RectF rect,float scale){
            this.start=start;this.end=end;this.ink=ink;this.rect=rect;this.scale=scale;
        }
        int pixels(){return ink.getWidth()*ink.getHeight();}
    }
    private static final ExecutorService raster=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final View owner;
    private final Paint imagePaint=new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF pageBounds=new RectF();
    private final RectF tileBounds=new RectF();
    private final HistoryLayer history;
    private final Bitmap paper;
    private final Executor pdfWorker;
    private final PdfBook book;
    private final int page;
    private JSONArray strokes;
    private final PageTiles<Bitmap> tiles;
    private HistoryLayer.Snapshot frozen;
    private Bitmap preview;
    private int prefix;
    private volatile int revision;
    private volatile boolean disposed;
    private boolean building, suspended;
    private long zoomReadyAt;
    private float scale,left,top;
    private int viewWidth,viewHeight;

    // Production builds this while opening a page on the document worker.
    PageLayers(View owner, Bitmap paper, JSONArray strokes, Executor worker, PdfBook book, int page) {
        this.owner=owner; this.paper=paper; this.strokes=strokes;
        this.pdfWorker=worker; this.book=book; this.page=page;
        tiles=book==null || worker==null?null:new PageTiles<>(book.details,paper.getWidth(),paper.getHeight());
        pageBounds.set(0,0,paper.getWidth(),paper.getHeight());
        history=new HistoryLayer();
        history.update(strokes,paper.getWidth(),paper.getHeight());
        origin=visibleAtMove=covered=strokes.length();
        if(strokes.length()>0) {
            HistoryLayer.Snapshot snapshot=history.snapshot();
            preview=freeze(paper,snapshot);
            if(preview!=null) {
                prefix=strokes.length();
                if(tiles!=null)frozen=snapshot;
            }
        }
    }

    private static Bitmap freeze(Bitmap paper,HistoryLayer.Snapshot snapshot) {
        int w=paper.getWidth(),h=paper.getHeight();
        float k=(float)Math.min(1,Math.sqrt(PREVIEW_LIMIT/((double)w*h)));
        try {
            Bitmap base=Bitmap.createBitmap(Math.max(1,Math.round(w*k)),Math.max(1,Math.round(h*k)),Bitmap.Config.ARGB_8888);
            new Canvas(base).drawBitmap(paper,null,new Rect(0,0,base.getWidth(),base.getHeight()),
                    new Paint(Paint.FILTER_BITMAP_FLAG));
            snapshot.render(base,k,0,0);
            base.prepareToDraw();
            return base;
        } catch(OutOfMemoryError | RuntimeException failure) {
            return null; // Geometry is intact. Keep using display lists under memory pressure.
        }
    }

    private boolean appended(JSONArray next) {
        if(next.length()<=strokes.length())return false;
        for(int i=0;i<strokes.length();i++)if(strokes.opt(i)!=next.opt(i))return false;
        return true;
    }

    void update(JSONArray next) {
        if(next==strokes)return;
        boolean append=appended(next);
        if(!append) {
            revision++; preview=null; frozen=null; prefix=0;
            patches.clear();patchPixels=covered=0;
            origin=visibleAtMove=next.length();
            if(tiles!=null)tiles.clear();
        }
        strokes=next;
        history.update(next,paper.getWidth(),paper.getHeight());
        if(append)batch();
        if(!append || stableEnd()-prefix>=FLATTEN_AFTER)queueBake(append?620:95);
        if(!append)scheduleDetail(0);
    }

    // Keep the last group vector-sharp at rest, including after an arbitrary
    // background completion. A new gesture may reuse all available batches.
    private int stableEnd() {
        int n=strokes.length();
        return Math.min(n,Math.max(visibleAtMove,origin+Math.max(0,n-origin-1)/FLATTEN_AFTER*FLATTEN_AFTER));
    }

    private void batch(){
        if(disposed||suspended||batching||scale<=0)return;
        int start=Math.max(prefix,covered),end=start+FLATTEN_AFTER;
        if(end>strokes.length())return;
        if(patches.size()>=16||patchPixels>=PATCH_BUDGET) {queueBake(0);return;}
        // Align at the current physical pixel origin. No downsampling at pen lift.
        RectF area=new RectF();
        HistoryLayer.Snapshot marks=history.slice(start,end,area);
        if(area.isEmpty()){covered=end;return;}
        float s=scale;
        float dx=left-(float)Math.floor(area.left*s+left)+1;
        float dy=top-(float)Math.floor(area.top*s+top)+1;
        int w=(int)Math.ceil(area.right*s+dx)+1,h=(int)Math.ceil(area.bottom*s+dy)+1;
        if(w<=0||h<=0||(long)w*h>Math.min(PATCH_LIMIT,PATCH_BUDGET-patchPixels)) {
            if(strokes.length()-prefix>=48)queueBake(0);
            return;
        }
        int token=revision;
        batching=true;
        raster.execute(()->{
            Patch built=null;
            if(!disposed && revision==token)try{
                Bitmap image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                marks.render(image,s,dx,dy);
                image.prepareToDraw();
                built=new Patch(start,end,image,new RectF(-dx/s,-dy/s,(w-dx)/s,(h-dy)/s),s);
            }catch(RuntimeException|OutOfMemoryError ignored){/* retain paths */}
            Patch result=built;
            ui.post(()->{
                batching=false;
                if(disposed||suspended)return;
                if(token!=revision||start<Math.max(prefix,covered)){batch();return;}
                if(result==null)return;
                patches.add(result);patchPixels+=result.pixels();covered=end;
                owner.postInvalidateOnAnimation();batch();
            });
        });
    }

    private void discardBaked(){
        while(!patches.isEmpty()&&patches.get(0).end<=prefix)patchPixels-=patches.remove(0).pixels();
        covered=Math.max(covered,prefix);
    }

    private void drawSuffix(Canvas canvas,int start) {
        if(start==strokes.length())return;
        if(patches.isEmpty()){history.drawFrom(canvas,start);return;}
        int stable=stableEnd();
        for(int i=0;i<patches.size();i++){
            Patch patch=patches.get(i);
            if(patch.end>stable)break;
            if(patch.start<start)continue; // A partial overlap must never darken translucent strokes.
            if(scale>patch.scale*1.05f)continue; // Let the range below replay vectors on zoom-in.
            history.drawRange(canvas,start,patch.start);
            canvas.drawBitmap(patch.ink,null,patch.rect,imagePaint);
            start=patch.end;
        }
        history.drawFrom(canvas,start);
    }

    private final Runnable bake=this::rebuild;
    private void queueBake(int delay) {
        if(disposed||strokes.length()==0||building)return;
        if(bakeScheduled && delay>0)return;
        ui.removeCallbacks(bake);
        bakeScheduled=true;
        ui.postDelayed(bake,delay);
    }

    private void rebuild() {
        bakeScheduled=false;
        if(disposed || building || strokes.length()==0)return;
        if(writing()){queueBake(180);return;}
        int token=revision, count=stableEnd();
        if(count<=prefix)return;
        HistoryLayer.Snapshot snapshot=history.snapshot(count);
        // Capture the appended bounds while idle, before another pen contact can
        // start. Even a long burst of local writing can leave most cores intact.
        RectF area=new RectF();
        if(tiles!=null && (tiles.size()>0 || tiles.busy()) && (prefix>0 || origin==0))
            history.slice(prefix,count,area);
        else area.set(pageBounds);
        building=true;
        raster.execute(()->{
            Bitmap result=disposed||revision!=token?null:freeze(paper,snapshot);
            ui.post(()->{
                building=false;
                if(disposed)return;
                if(token!=revision) {queueBake(80);return;}
                if(result!=null) {
                    if(tiles!=null) {
                        // Retain unaffected cores. For affected ones replay just the
                        // missing interval under their clip until a fresh tile lands.
                        tiles.advance(prefix,count,area.left,area.top,area.right,area.bottom);
                        frozen=snapshot;
                    }
                    preview=result; prefix=count;discardBaked();
                    if(stableEnd()-prefix>=FLATTEN_AFTER)queueBake(0);
                    owner.postInvalidateOnAnimation();
                }
                scheduleDetail(0);
            });
        });
    }

    void draw(Canvas canvas,float x,float y,float zoom) {
        if(suspended||left!=x||top!=y||scale!=zoom||viewWidth!=owner.getWidth()||viewHeight!=owner.getHeight()) {
            suspended=false;visibleAtMove=strokes.length();
            // Coalesce changing pinch scales only. Panning never resets this clock.
            if(scale>0 && scale!=zoom)zoomReadyAt=SystemClock.uptimeMillis()+32;
            left=x;top=y;scale=zoom;viewWidth=owner.getWidth();viewHeight=owner.getHeight();
            if(tiles!=null)tiles.move(x,y,zoom,viewWidth,viewHeight);
            scheduleDetail(8);
            if(stableEnd()-prefix>=FLATTEN_AFTER)queueBake(160);
        }
        tileBounds.set(x,y,x+paper.getWidth()*zoom,y+paper.getHeight()*zoom);
        canvas.drawBitmap(preview!=null?preview:paper,null,tileBounds,imagePaint);
        if(tiles!=null && tiles.active()) {
            drawTiles(canvas,false);
            drawTiles(canvas,true);
        }
        // Preview and every opaque core now contain exactly [0,prefix).
        // Paint the live suffix once, even for translucent strokes crossing seams.
        if(prefix<strokes.length()) {
            int old=canvas.save();
            canvas.translate(x,y);canvas.scale(zoom,zoom);
            drawSuffix(canvas,prefix);
            canvas.restoreToCount(old);
        }
    }

    private void drawTiles(Canvas canvas,boolean exact) {
        for(int i=0;i<tiles.size();i++) {
            PageTiles.Entry<Bitmap> e=tiles.drawable(i,exact);
            if(e==null)continue;
            PageTiles.Tile t=e.tile;
            int save=canvas.save();
            if(canvas.clipRect(left+t.left*scale,top+t.top*scale,left+t.right*scale,top+t.bottom*scale)) {
                // At native scale the source and destination rectangles are
                // identical in size, with integer edges in view pixels.
                float x=t.imageX(left,scale),y=t.imageY(top,scale),ratio=scale/t.scale;
                tileBounds.set(x,y,x+t.width*ratio,y+t.height*ratio);
                canvas.drawBitmap(e.image,null,tileBounds,ratio==1?null:imagePaint);
                if(e.prefix<prefix) {
                    canvas.translate(left,top);canvas.scale(scale,scale);
                    history.drawRange(canvas,e.prefix,prefix);
                }
            }
            canvas.restoreToCount(save);
        }
    }

    void drawEditing(Canvas canvas,float x,float y,float zoom,InkSelection selection,
                     double dx,double dy,InkGeometry line) {
        if(selection.source!=strokes){draw(canvas,x,y,zoom);return;}
        int save=canvas.save();
        canvas.translate(x,y);canvas.scale(zoom,zoom);
        canvas.drawBitmap(paper,null,pageBounds,imagePaint);
        int w=paper.getWidth(),h=paper.getHeight();
        history.drawEditing(canvas,selection.indices,(float)dx*w,(float)dy*h,line,w,h);
        canvas.restoreToCount(save);
    }

    private final Runnable refine=this::requestDetail;
    private boolean writing() {
        return owner instanceof PdfInkView && ((PdfInkView)owner).writing();
    }

    private void scheduleDetail(int delay) {
        if(tiles==null || !tiles.active() || disposed || suspended || tiles.busy() || detailScheduled)return;
        detailScheduled=true;
        ui.postDelayed(refine,delay);
    }

    private void requestDetail() {
        detailScheduled=false;
        if(disposed || suspended || !tiles.active() || tiles.busy())return;
        if(writing()){scheduleDetail(80);return;}
        long wait=zoomReadyAt-SystemClock.uptimeMillis();
        if(wait>0){scheduleDetail((int)wait);return;}
        // Following a replacement, let the new prefix arrive before rasterizing
        // a PDF-only tile that would immediately need to be replaced.
        if(prefix==0 && origin>0 && (building || bakeScheduled))return;
        if(tiles.full()){scheduleDetail(20);return;}
        PageTiles.Job job=tiles.begin(prefix);
        if(job==null)return;
        HistoryLayer.Snapshot marks=frozen;
        try {
            // A single small unit at a time on the document's serial executor.
            // No PDF work, snapshot copying or tile replay on the pen/patch queue.
            pdfWorker.execute(()->renderTile(job,marks));
        } catch(java.util.concurrent.RejectedExecutionException rejected) {
            tiles.finish(job);
        }
    }

    private void renderTile(PageTiles.Job job,HistoryLayer.Snapshot marks) {
        PageTiles.Tile tile=job.tile;
        Bitmap target=null;
        if(!job.cancelled)try {
            target=book.tile(page,tile,paper.getWidth(),paper.getHeight());
            if(!job.cancelled && marks!=null)marks.render(target,tile.scale,tile.dx,tile.dy);
            if(!job.cancelled)target.prepareToDraw();
        } catch(IOException | RuntimeException | OutOfMemoryError failure) {
            if(target!=null)target.recycle();
            target=null;
        }
        if(job.cancelled && target!=null){target.recycle();target=null;}
        Bitmap result=target;
        ui.post(()->acceptTile(job,result));
    }

    private void acceptTile(PageTiles.Job job,Bitmap result) {
        if(result!=null && !tiles.publish(job,result,result.getAllocationByteCount(),prefix)) {
            // The page can change after the worker posts. This image has never
            // been displayed. Keep its reservation until the worker frees it.
            raster.execute(()->{
                result.recycle();
                ui.post(()->finishTile(job,job.cancelled || job.prefix!=prefix));
            });
            return;
        }
        if(result!=null)owner.postInvalidateOnAnimation();
        // A failed allocation or render leaves the preview intact. Don't spin
        // on a bad cell; the next movement or content change can retry.
        finishTile(job,result!=null || job.cancelled);
    }

    private void finishTile(PageTiles.Job job,boolean more) {
        tiles.finish(job);
        if(more)scheduleDetail(0);
    }

    void candidates(float x, float y, float radius, java.util.BitSet out) {
        candidates(x,y,radius,radius,out);
    }

    void candidates(double x,double y,double rx,double ry,java.util.BitSet out) {
        int w=paper.getWidth(),h=paper.getHeight();
        history.candidates((float)(x*w),(float)(y*h),(float)(rx*w),(float)(ry*h),out);
    }

    void suspend(){
        if(suspended)return;
        suspended=true;
        if(tiles!=null)tiles.suspend();
        ui.removeCallbacks(refine);detailScheduled=false;
    }

    void dispose() {
        disposed=true; revision++;suspend();ui.removeCallbacks(bake);
        if(tiles!=null)tiles.clear();
        frozen=null;preview=null;patches.clear();history.clear();
    }
}
