package local.poyi.handnote;

import android.content.*;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.*;
import java.util.concurrent.*;
import org.json.*;

/** Owns one open document and its save queue across window changes. */
final class ReaderSession implements ReaderScreen.Actions, PdfInkView.Callback {
    interface Host {
        void opened();
        void library();
        void error(String message);
    }
    private static final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Handler mainHandler=new Handler(Looper.getMainLooper());
    private final Host host;
    private final Context app;
    private final SharedPreferences prefs;
    private final PdfInkView inkView;
    private PdfBook book;
    private ReaderScreen screen;
    private InkStore store;
    private InkStore.Page edits;
    private PdfEntry document;
    private boolean busy, saving, destroyed;
    private Runnable afterSave;
    private final java.util.ArrayDeque<JSONArray> undo=new java.util.ArrayDeque<>(), redo=new java.util.ArrayDeque<>();
    private int currentPage,pageCount;
    private boolean dirty;
    private volatile int saveVersion;
    private final Runnable delayedSave=this::enqueueSave;
    private String status="";

    ReaderSession(Context context,SharedPreferences prefs,Host host) {
        this.host=host; app=context.getApplicationContext(); this.prefs=prefs;
        inkView=new PdfInkView(context,this);
    }
    ReaderScreen attach(Ui ui,Previews previews) {
        screen=new ReaderScreen(ui,inkView,prefs,previews,this);
        if(document!=null) { screen.render(document,currentPage,pageCount); buttons(); showStatus(status); }
        return screen;
    }
    boolean active() { return document!=null; }
    boolean loading() { return busy; }
    void open(PdfEntry entry,Uri tree) {
        if(busy || active()) return;
        store=new InkStore(app,tree,entry.parentId,entry.name);
        load(entry,prefs.getInt("page:"+entry.id,0),true);
    }
    @Override public void jump(int index) {
        if(document==null || index<0 || index>=pageCount || busy || inkView.writing()) return;
        if(dirty) { leaveAfterSave(()->jump(index)); return; }
        load(document,index,false);
    }
    private void load(PdfEntry entry,int requested,boolean opening) {
        busy=true; inkView.setEnabled(false);
        showStatus("正在载入页面");
        InkStore target=store;
        io.execute(()->{
            try {
                if(opening) book=new PdfBook(app.getContentResolver(),entry);
                int count=book.count;
                int index=Math.max(0,Math.min(count-1,requested));
                InkStore.Page loaded=target.load(index+1);
                Bitmap bitmap=book.render(index,0);
                mainHandler.post(()->{
                    if(destroyed) return;
                    currentPage=index; pageCount=count; document=entry;
                    edits=loaded; dirty=loaded.strokes!=loaded.base;
                    busy=false; undo.clear(); redo.clear(); buttons();
                    inkView.setPage(bitmap,edits.strokes,index+1,count);
                    inkView.setEnabled(true);
                    screen.render(entry,index,count);
                    prefs.edit().putInt("page:"+entry.id,index).putInt("total:"+entry.id,count)
                            .putLong("at:"+entry.id,System.currentTimeMillis()).putString("lastId",entry.id).apply();
                    showStatus(dirty?"本机草稿":"已载入");
                    if(opening) host.opened();
                });
            } catch(Exception e) {
                if(opening) closeBook();
                mainHandler.post(()->{
                    if(destroyed) return;
                    busy=false; inkView.setEnabled(true);
                    String message="打开失败："+shortError(e);
                    if(opening) host.error(message); else showStatus(message);
                });
            }
        });
    }
    @Override public void back() {
        if(busy || inkView.writing() || screen.exitFocus()) return;
        if(dirty) { leaveAfterSave(this::back); return; }
        document=null; edits=null; store=null; undo.clear(); redo.clear();
        inkView.setPage(null,null,0,0);
        io.execute(this::closeBook); host.library();
    }
    @Override public void undo() { history(undo,redo); }
    @Override public void redo() { history(redo,undo); }
    @Override public void save() { if(dirty) enqueueSave(); }
    private void showStatus(String message) {
        if(destroyed) return;
        status=message;
        screen.status(message,message.contains("失败"));
    }
    private String shortError(Exception e) { return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage(); }
    private void closeBook() { if(book!=null) { book.close(); book=null; } }
    void close() {
        destroyed=true; mainHandler.removeCallbacksAndMessages(null); io.execute(this::closeBook);
    }

    @Override public void onStrokeCommitted(JSONObject stroke) {
        JSONArray next = new JSONArray();
        for (int i = 0; i < edits.strokes.length(); i++) next.put(edits.strokes.opt(i));
        next.put(stroke);
        onPageReplaced(next);
    }

    @Override public void onPageReplaced(JSONArray strokes) {
        undo.push(edits.strokes);
        if (undo.size() > 60) undo.removeLast();
        redo.clear();
        updatePage(strokes);
    }

    private void history(java.util.ArrayDeque<JSONArray> from, java.util.ArrayDeque<JSONArray> to) {
        if (from.isEmpty() || busy || inkView.writing() || afterSave != null) return;
        to.push(edits.strokes);
        updatePage(from.pop());
    }

    private void buttons() {
        screen.history(!undo.isEmpty(),!redo.isEmpty());
    }

    private void updatePage(JSONArray strokes) {
        edits = new InkStore.Page(edits.base, strokes, edits.existed);
        inkView.setStrokes(strokes);
        buttons();
        dirty = true;
        int version = ++saveVersion;
        InkStore target = store;
        InkStore.Page snapshot = edits;
        int page = currentPage + 1;
        io.execute(() -> {
            if (version != saveVersion) return;
            try { target.journal(page, snapshot); }
            catch (Exception e) { mainHandler.post(() -> {
                if (version == saveVersion && dirty) showStatus("草稿失败：" + shortError(e));
            }); }
        });
        mainHandler.removeCallbacks(delayedSave);
        mainHandler.postDelayed(delayedSave, 650);
        showStatus("正在保存");
    }

    private void leaveAfterSave(Runnable action) {
        if (afterSave != null) return;
        afterSave = action;
        inkView.setEnabled(false);
        enqueueSave();
    }

    private void enqueueSave() {
        if (!dirty || saving || destroyed) return;
        mainHandler.removeCallbacks(delayedSave);
        saving = true;
        int version = saveVersion, page = currentPage + 1;
        InkStore target = store;
        InkStore.Page snapshot = edits;
        showStatus("保存中");
        io.execute(() -> {
            try {
                InkStore.Page saved = target.save(page, snapshot);
                boolean external = !saved.strokes.toString().equals(snapshot.strokes.toString());
                mainHandler.post(() -> {
                    if (destroyed) return;
                    saving = false;
                    try {
                        if (external) { undo.clear(); redo.clear(); buttons(); }
                        if (version != saveVersion) {
                            JSONArray newer = external ? InkPage.merge(snapshot.strokes, edits.strokes, saved.strokes) : edits.strokes;
                            edits = new InkStore.Page(saved.base, newer, true);
                            inkView.setStrokes(newer);
                            enqueueSave();
                            return;
                        }
                        edits = saved; dirty = false;
                        if (external && inkView.writing()) inkView.rebaseErase(snapshot.strokes, saved.strokes);
                        else if (external) inkView.setStrokes(saved.strokes);
                        showStatus(external ? "已合并" : "已保存");
                        Runnable action = afterSave; afterSave = null;
                        inkView.setEnabled(true);
                        if (action != null) action.run();
                    } catch (Exception e) { failedSave(e); }
                });
            } catch (Exception e) { mainHandler.post(() -> { if (!destroyed) failedSave(e); }); }
        });
    }

    private void failedSave(Exception error) {
        saving = false; afterSave = null;
        inkView.setEnabled(true);
        showStatus("保存失败：" + shortError(error));
    }

}
