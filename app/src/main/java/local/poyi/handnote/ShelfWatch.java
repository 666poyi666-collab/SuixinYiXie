package local.poyi.handnote;

import android.content.ContentResolver;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.*;
import java.util.concurrent.*;

/** Debounce provider notifications, with a fallback for providers that do not notify on sync. */
final class ShelfWatch {
    private final ContentResolver resolver;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable refresh;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile ShelfTracker indexing;
    private boolean registered,active;
    private Uri tree;
    private final ContentObserver observer=new ContentObserver(ui){
        @Override public void onChange(boolean selfChange){soon();}
    };
    ShelfWatch(ContentResolver resolver,Runnable refresh){this.resolver=resolver;this.refresh=refresh;}
    private final Runnable tick=this::tick;
    private void tick(){
        if(!active)return;
        ui.postDelayed(tick,6000);
        refresh.run();
    }
    private boolean queued;
    private final Runnable quick=this::requested;
    private void requested(){queued=false;if(active)refresh.run();}
    void soon(){
        if(!active)return;
        if(queued)return;queued=true;
        ui.postDelayed(quick,850);
    }
    void attach(Uri selected,boolean on){
        if(registered){resolver.unregisterContentObserver(observer);registered=false;}
        ui.removeCallbacks(tick);ui.removeCallbacks(quick);queued=false;
        active=on&&selected!=null;tree=selected;
        if(!active){indexing=null;return;}
        try{resolver.registerContentObserver(tree,true,observer);registered=true;}
        catch(RuntimeException unsupported){ /* Timed scans continue with the granted tree. */ }
        ui.postDelayed(tick,6000);soon();
    }
    void index(ShelfTracker tracker,Runnable done){
        if(!active||indexing==tracker||tracker==null||tracker.remaining==0)return;
        indexing=tracker;
        worker.execute(()->{
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            tracker.prepare(()->indexing==tracker&&!Thread.currentThread().isInterrupted(),(book,hash)->ui.post(()->{
                if(indexing!=tracker)return;
                tracker.accept(book,hash);
                if(tracker.remaining%12==0)tracker.store();
            }));
            ui.post(()->{
                if(indexing==tracker){
                    tracker.store();done.run();
                    if(tracker.remaining!=0)ui.postDelayed(()->{
                        if(indexing==tracker){indexing=null;soon();}
                    },30000);
                }
            });
        });
    }
    void stopIndex(){indexing=null;}
    void close(){attach(null,false);worker.shutdownNow();}
}
