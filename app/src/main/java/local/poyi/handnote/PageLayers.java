package local.poyi.handnote;

import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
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
    private static final int DETAIL_LIMIT = 5_000_000;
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
        Patch(int start,int end,Bitmap ink,RectF rect){
            this.start=start;this.end=end;this.ink=ink;this.rect=rect;
        }
        int pixels(){return ink.getWidth()*ink.getHeight();}
    }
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
    private boolean building, requestPending, suspended;
    private float scale,left,top;
    private int viewWidth,viewHeight,detailX,detailY;

    // Production builds this while opening a page on the document worker.
    PageLayers(View owner, Bitmap paper, JSONArray strokes, Executor worker, PdfBook book, int page) {
        this.owner=owner; this.paper=paper; this.strokes=strokes;
        this.pdfWorker=worker; this.book=book; this.page=page;
        pageBounds.set(0,0,paper.getWidth(),paper.getHeight());
        history=new HistoryLayer();
        history.update(strokes,paper.getWidth(),paper.getHeight());
        origin=visibleAtMove=covered=strokes.length();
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
            patches.clear();patchPixels=covered=0;
            origin=visibleAtMove=next.length();
            dropDetail();
        }
        strokes=next;
        history.update(next,paper.getWidth(),paper.getHeight());
        if(append)batch();
        if(!append || stableEnd()-prefix>=FLATTEN_AFTER)queueBake(append?620:95);
        if(!append || detail==null || stableEnd()-detailPrefix>=FLATTEN_AFTER)scheduleDetail();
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
                built=new Patch(start,end,image,new RectF(-dx/s,-dy/s,(w-dx)/s,(h-dy)/s));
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
        // The two backgrounds advance independently. A batch shared by them must
        // stay until both have caught up or the viewport has changed.
        int ready=detail==null?prefix:Math.min(prefix,detailPrefix);
        while(!patches.isEmpty()&&patches.get(0).end<=ready)patchPixels-=patches.remove(0).pixels();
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
        if(covered>=strokes.length()-FLATTEN_AFTER && patches.size()<16 && patchPixels<PATCH_BUDGET
                && owner instanceof PdfInkView && ((PdfInkView)owner).writing()) {queueBake(360);return;}
        int token=revision, count=stableEnd();
        if(count<=prefix)return;
        HistoryLayer.Snapshot snapshot=history.snapshot(count);
        building=true;
        raster.execute(()->{
            Bitmap result=disposed||revision!=token?null:freeze(paper,snapshot);
            ui.post(()->{
                building=false;
                if(disposed)return;
                if(token!=revision) {queueBake(80);return;}
                if(result!=null) {
                    preview=result; prefix=count;discardBaked();
                    // Keep the sharp viewport visible while a replacement is prepared.
                    if(detail!=null && count-detailPrefix>=FLATTEN_AFTER)scheduleDetail();
                    if(stableEnd()-prefix>=FLATTEN_AFTER)queueBake(0);
                    owner.postInvalidateOnAnimation();
                }
            });
        });
    }

    void draw(Canvas canvas,float x,float y,float zoom) {
        if(suspended||left!=x||top!=y||scale!=zoom||viewWidth!=owner.getWidth()||viewHeight!=owner.getHeight()) {
            suspended=false;visibleAtMove=strokes.length();
            left=x;top=y;scale=zoom;viewWidth=owner.getWidth();viewHeight=owner.getHeight();
            dropDetail();scheduleDetail();
        }
        int old=canvas.save();
        if(detail!=null) {
            canvas.drawBitmap(detail,detailX,detailY,imagePaint);
            canvas.translate(x,y);canvas.scale(zoom,zoom);
            drawSuffix(canvas,detailPrefix);
        } else {
            canvas.translate(x,y);canvas.scale(zoom,zoom);
            canvas.drawBitmap(preview!=null?preview:paper,null,pageBounds,imagePaint);
            drawSuffix(canvas,prefix);
        }
        canvas.restoreToCount(old);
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
    private void dropDetail() {
        viewRevision++; detail=null; detailPrefix=0; ui.removeCallbacks(refine);
        detailScheduled=false;discardBaked();
    }
    private void scheduleDetail() {
        if(book==null||disposed||suspended||scale<=0||viewWidth<=0||viewHeight<=0)return;
        if(detailScheduled)return;
        detailScheduled=true;
        ui.postDelayed(refine,detail==null?190:620);
    }
    private void requestDetail() {
        detailScheduled=false;
        if(disposed||suspended||requestPending||(detail!=null && stableEnd()-detailPrefix<FLATTEN_AFTER))return;
        if(owner instanceof PdfInkView && ((PdfInkView)owner).writing()) {scheduleDetail();return;}
        // One screen is shared between the visible pages. Only allocate the actual
        // intersection, aligned to display pixels, even in portrait or at fit-page zoom.
        int token=viewRevision, count=stableEnd();
        int ix=Math.max(0,(int)Math.floor(left)),iy=Math.max(0,(int)Math.floor(top));
        int w=Math.min(viewWidth,(int)Math.ceil(left+scale*paper.getWidth()))-ix;
        int h=Math.min(viewHeight,(int)Math.ceil(top+scale*paper.getHeight()))-iy;
        if(w<=0||h<=0||(long)w*h>DETAIL_LIMIT)return;
        float s=scale,x=left-ix,y=top-iy;
        HistoryLayer.Snapshot marks=history.snapshot(count);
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
                    if(result!=null){
                        detail=result;detailX=ix;detailY=iy;detailPrefix=count;discardBaked();
                        if(stableEnd()-count>=FLATTEN_AFTER)scheduleDetail();
                        owner.postInvalidateOnAnimation();
                    }
                });
            });
        });
    }

    void candidates(float x, float y, float radius, java.util.BitSet out) {
        candidates(x,y,radius,radius,out);
    }

    void candidates(double x,double y,double rx,double ry,java.util.BitSet out) {
        int w=paper.getWidth(),h=paper.getHeight();
        history.candidates((float)(x*w),(float)(y*h),(float)(rx*w),(float)(ry*h),out);
    }

    void suspend(){
        if(!suspended){suspended=true;dropDetail();}
    }

    void dispose() {
        disposed=true; revision++;dropDetail();ui.removeCallbacks(bake);
        preview=null; patches.clear();history.clear();
    }
}
