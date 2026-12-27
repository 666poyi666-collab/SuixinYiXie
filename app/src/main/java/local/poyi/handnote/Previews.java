package local.poyi.handnote;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.*;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.File;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Share work across the shelf, the page strip and the study panel. Only encoded
 * thumbnails live on disk. Scrolling must never open or decode a PDF on the UI thread. */
final class Previews {
    static final int DISK_MB=128;
    private final Context context;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->new Thread(()->{
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    },"Shelf previews"));
    private final LruCache<String,Bitmap> memory=new LruCache<String,Bitmap>((int)
            Math.min(28L<<20,Math.max(6L<<20,Runtime.getRuntime().maxMemory()/12))) {
        @Override protected int sizeOf(String key, Bitmap b){return b.getAllocationByteCount();}
    };
    private final CoverStore disk;
    private final LinkedHashMap<String,Job> visible=new LinkedHashMap<>(), ahead=new LinkedHashMap<>();
    private boolean running;
    private volatile int generation;

    private final class Job {
        final PdfEntry entry;
        final String key;
        final int page, token;
        final List<WeakReference<ImageView>> views=new ArrayList<>();
        Job(PdfEntry entry,int page,String key) {
            this.entry=entry;this.page=page;this.key=key;token=generation;
        }
        boolean valid(){return token==generation&&!worker.isShutdown();}
    }
    Previews(Context app) {
        context=app.getApplicationContext();
        disk=new CoverStore(new File(context.getCacheDir(),"book-covers-v2"),DISK_MB*1024L*1024);
    }

    void clearQueue(){generation++;visible.clear();ahead.clear();}
    void close(){clearQueue();worker.shutdown();memory.evictAll();}
    void trim(){memory.trimToSize(memory.maxSize()/4);ahead.clear();}
    void bind(ImageView view,PdfEntry entry,int page){enqueue(view,entry,page);}
    void prefetch(PdfEntry entry){enqueue(null,entry,0);}
    private void enqueue(ImageView view,PdfEntry entry,int page) {
        if(worker.isShutdown())return;
        String key=CoverStore.key(entry.uri.toString(),entry.modified,entry.bytes,page)+"/mode"+entry.annotationMode;
        Bitmap bitmap=memory.get(key);
        if(view!=null){
            // A bound view may still hold a valid cover evicted from the shared LRU.
            if(bitmap==null&&entry.modified>0&&key.equals(view.getTag())&&view.getDrawable()!=null)return;
            view.setTag(key);
            view.setImageBitmap(bitmap);
        }
        if(bitmap!=null)return;
        Job job=visible.get(key);
        if(job==null) {
            job=ahead.remove(key);
            if(job==null)job=new Job(entry,page,key);
            if(view!=null){visible.put(key,job);}
            else {
                if(ahead.size()>=20)ahead.remove(ahead.keySet().iterator().next());
                ahead.put(key,job);
            }
        }
        if(view!=null) {
            for(WeakReference<ImageView> ref:job.views)if(ref.get()==view)return;
            job.views.add(new WeakReference<>(view));
        }
        pump();
    }
    // Only one in-flight job. A recycled row cancels stale requests before doing IO.
    private void pump() {
        if(running||worker.isShutdown())return;
        Iterator<Job> jobs=visible.values().iterator();
        while(jobs.hasNext()){
            Job next=jobs.next();
            next.views.removeIf(ref->{ImageView v=ref.get();return v==null||!next.key.equals(v.getTag());});
            if(next.views.isEmpty()){jobs.remove();continue;}
            start(next);return;
        }
        if(!ahead.isEmpty())start(ahead.values().iterator().next());
    }
    private void start(Job job) {
        running=true;
        worker.execute(()->{
            Bitmap result=null;
            try {
                if(job.valid())result=load(job);
            } catch(Exception unavailable) {
                // A damaged or revoked document must not prevent the other covers from loading.
            } catch(OutOfMemoryError lowMemory){memory.evictAll();}
            Bitmap image=result;
            ui.post(()->{
                running=false;
                visible.remove(job.key,job);ahead.remove(job.key,job);
                if(job.valid()&&image!=null){
                    memory.put(job.key,image);
                    for(WeakReference<ImageView> ref:job.views){
                        ImageView v=ref.get();
                        if(v!=null&&job.key.equals(v.getTag()))v.setImageBitmap(image);
                    }
                }
                pump();
            });
        });
    }
    private Bitmap load(Job job)throws Exception {
        // Providers without version metadata can only reuse a cover during this scan.
        boolean persistent=job.entry.modified>0;
        if(persistent) {
            File file=disk.find(job.key);
            if(file!=null) {
                BitmapFactory.Options opts=new BitmapFactory.Options();
                opts.inJustDecodeBounds=true;
                BitmapFactory.decodeFile(file.getPath(),opts);
                if(opts.outWidth==300&&opts.outHeight>0&&opts.outHeight<=4000) {
                    opts.inJustDecodeBounds=false;
                    Bitmap bmp=BitmapFactory.decodeFile(file.getPath(),opts);
                    if(bmp!=null){return bmp;}
                }
                disk.remove(job.key);
            }
        }
        if(!job.valid())return null;
        try(PdfBook book=new PdfBook(context.getContentResolver(),job.entry)) {
            if(job.page<0||job.page>=book.count)return null;
            Bitmap bmp=book.render(job.page,300);
            if(persistent&&job.valid())disk.save(job.key,out->bmp.compress(Bitmap.CompressFormat.JPEG,91,out));
            return bmp;
        }
    }
    void rescan() {
        clearQueue();
        for(String k:memory.snapshot().keySet())if(CoverStore.transientKey(k))memory.remove(k);
    }
    void storage(boolean clear,Consumer<String> done) {
        if(worker.isShutdown())return;
        if(clear){clearQueue();memory.evictAll();}
        worker.execute(()->{
            if(clear)disk.clear();
            String size=String.format(Locale.CHINA,"%d 张  ·  %.1f MB",disk.count(),disk.bytes()/1048576.);
            ui.post(()->{if(!worker.isShutdown())done.accept(size);});
        });
    }
}
