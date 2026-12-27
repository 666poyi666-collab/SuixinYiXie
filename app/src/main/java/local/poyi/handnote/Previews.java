package local.poyi.handnote;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.*;
import android.util.LruCache;
import android.widget.ImageView;
import java.lang.ref.WeakReference;
import java.util.concurrent.*;

final class Previews {
    private final Context context;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1,1,0L,TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(48),new ThreadPoolExecutor.DiscardOldestPolicy());
    private final LruCache<String,Bitmap> cache = new LruCache<String,Bitmap>(20*1024*1024) {
        @Override protected int sizeOf(String key, Bitmap b) { return b.getAllocationByteCount(); }
    };
    private volatile int generation;
    Previews(Context app) { context=app.getApplicationContext(); }
    void clearQueue() { generation++; worker.getQueue().clear(); }
    void close() { clearQueue(); worker.shutdownNow(); cache.evictAll(); }
    void bind(ImageView view,PdfEntry entry,int page) {
        final String key=entry.uri+"#"+entry.modified+"-"+page;
        view.setTag(key);
        Bitmap available=cache.get(key);
        view.setImageBitmap(available);
        if(available!=null || worker.isShutdown()) return;
        int token=generation;
        WeakReference<ImageView> reference = new WeakReference<>(view);
        worker.execute(()->{
            if(token!=generation || reference.get()==null) return;
            Bitmap result=cache.get(key);
            if(result==null) {
                try(PdfBook book=new PdfBook(context.getContentResolver(),entry)) {
                    result=book.render(Math.min(page,book.count-1),300);
                    cache.put(key,result);
                } catch(Exception ignored) { return; }
            }
            Bitmap image=result;
            ui.post(()->{
                ImageView target=reference.get();
                if(token==generation && target!=null && key.equals(target.getTag())) target.setImageBitmap(image);
            });
        });
    }
}
