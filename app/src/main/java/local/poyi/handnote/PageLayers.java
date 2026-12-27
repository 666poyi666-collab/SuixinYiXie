package local.poyi.handnote;

import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import org.json.JSONArray;
import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Transient visual state of exactly one page. No derived bitmap ever goes to the vault.
 * The base preview covers a stable prefix; later strokes retain painter order above it.
 */
final class PageLayers {
    private static final int PREVIEW_LIMIT = 7_500_000;
    private static final int DETAIL_LIMIT = 5_000_000;
    private static final int FLATTEN_AFTER = 12;
    private static final ExecutorService raster=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final View owner;
    private final Paint imagePaint=new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF pageBounds=new RectF();
    private final HistoryLayer history;
    private final Bitmap paper;
    private final Executor pdfWorker;
    private final PdfBook book;
    private final int page;
    private JSONArray strokes;
    private Bitmap preview, detail;
    private int prefix,detailPrefix;
    private volatile int revision,viewRevision;
    private volatile boolean disposed;
    private boolean building, requestPending;
    private float scale,left,top;
    private int viewWidth,viewHeight;

    // Production builds this while opening a page on the document worker.
    PageLayers(View owner, Bitmap paper, JSONArray strokes, Executor worker, PdfBook book, int page) {
        this.owner=owner; this.paper=paper; this.strokes=strokes;
        this.pdfWorker=worker; this.book=book; this.page=page;
        pageBounds.set(0,0,paper.getWidth(),paper.getHeight());
        history=new HistoryLayer();
        history.update(strokes,paper.getWidth(),paper.getHeight());
        if(strokes.length()>0) {
            preview=freeze(paper,history.snapshot());
            if(preview!=null)prefix=strokes.length();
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
            revision++; preview=null; prefix=0;
            dropDetail();
        }
        strokes=next;
        history.update(next,paper.getWidth(),paper.getHeight());
        if(!append || next.length()-prefix>=FLATTEN_AFTER) queueBake(append?0:95);
        if(!append) scheduleDetail();
    }

    private final Runnable bake=this::rebuild;
    private void queueBake(int delay) {
        if(disposed||strokes.length()==0||building)return;
        ui.removeCallbacks(bake);
        ui.postDelayed(bake,delay);
    }

    private void rebuild() {
        if(disposed || building || strokes.length()==0)return;
        int token=revision, count=strokes.length();
        HistoryLayer.Snapshot snapshot=history.snapshot();
        building=true;
        raster.execute(()->{
            Bitmap result=disposed||revision!=token?null:freeze(paper,snapshot);
            ui.post(()->{
                building=false;
                if(disposed)return;
                if(token!=revision) {queueBake(80);return;}
                if(result!=null) {
                    preview=result; prefix=count;
                    if(detail!=null && count-detailPrefix>=FLATTEN_AFTER){dropDetail();scheduleDetail();}
                    if(strokes.length()-prefix>=FLATTEN_AFTER)queueBake(0);
                    owner.postInvalidateOnAnimation();
                }
            });
        });
    }

    void draw(Canvas canvas,float x,float y,float zoom) {
        if(left!=x||top!=y||scale!=zoom||viewWidth!=owner.getWidth()||viewHeight!=owner.getHeight()) {
            left=x;top=y;scale=zoom;viewWidth=owner.getWidth();viewHeight=owner.getHeight();
            dropDetail();scheduleDetail();
        }
        int old=canvas.save();
        if(detail!=null) {
            canvas.drawBitmap(detail,0,0,imagePaint);
            canvas.translate(x,y);canvas.scale(zoom,zoom);
            history.drawFrom(canvas,detailPrefix);
        } else {
            canvas.translate(x,y);canvas.scale(zoom,zoom);
            canvas.drawBitmap(preview!=null?preview:paper,null,pageBounds,imagePaint);
            if(prefix>0 || strokes.length()<FLATTEN_AFTER) history.drawFrom(canvas,prefix);
            else history.draw(canvas);
        }
        canvas.restoreToCount(old);
    }

    private final Runnable refine=this::requestDetail;
    private void dropDetail() {
        viewRevision++; detail=null; detailPrefix=0; ui.removeCallbacks(refine);
    }
    private void scheduleDetail() {
        if(book==null||disposed||scale<=1.04f||viewWidth<=0||viewHeight<=0||
                (long)viewWidth*viewHeight>DETAIL_LIMIT)return;
        ui.removeCallbacks(refine);
        ui.postDelayed(refine,190);
    }
    private void requestDetail() {
        if(disposed||requestPending||detail!=null)return;
        int token=viewRevision, count=strokes.length(), w=viewWidth,h=viewHeight;
        float s=scale,x=left,y=top;
        HistoryLayer.Snapshot marks=history.snapshot();
        requestPending=true;
        pdfWorker.execute(()->{
            Bitmap tile=null;
            if(!disposed && token==viewRevision) {
                try {
                    tile=book.viewport(page,w,h,s*paper.getWidth(),s*paper.getHeight(),x,y);
                } catch(IOException | RuntimeException | OutOfMemoryError ignored) { /* keep preview */ }
            }
            final Bitmap target=tile;
            raster.execute(()->{
                Bitmap ready=null;
                if(target!=null&&!disposed&&token==viewRevision) {
                    try {marks.render(target,s,x,y);target.prepareToDraw();ready=target;}
                    catch(RuntimeException | OutOfMemoryError ignored) { /* keep preview */ }
                }
                final Bitmap result=ready;
                ui.post(()->{
                    requestPending=false;
                    if(disposed)return;
                    if(token!=viewRevision){scheduleDetail();return;}
                    if(result!=null){detail=result; detailPrefix=count; owner.postInvalidateOnAnimation();}
                });
            });
        });
    }

    void candidates(float x, float y, float radius, java.util.BitSet out) {
        history.candidates(x*paper.getWidth(),y*paper.getHeight(),
                radius*paper.getWidth(),radius*paper.getHeight(),out);
    }

    void dispose() {
        disposed=true; revision++;dropDetail();ui.removeCallbacks(bake);
        preview=null; history.clear();
    }
}
