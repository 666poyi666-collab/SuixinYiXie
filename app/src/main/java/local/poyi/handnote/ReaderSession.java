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
        void subjects();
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
    boolean loading() { return busy || afterSave!=null; }
    private Uri tree;
    private final java.util.ArrayDeque<Location> previous=new java.util.ArrayDeque<>();
    private static final class Location {
        final PdfEntry book; final int page; final float[] viewport;
        Location(PdfEntry entry,int page,float[] viewport){this.book=entry;this.page=page;this.viewport=viewport;}
    }
    String path(){return document==null?"":document.path;}
    int physicalPage(){return currentPage+1;}
    boolean writing(){return inkView.writing();}
    @Override public void subjects(){host.subjects();}
    void open(PdfEntry entry,Uri tree) {
        if(busy || active()) return;
        this.tree=tree;
        load(entry,prefs.getInt("page:"+entry.id,0),null,null,false);
    }
    void visit(PdfEntry entry,Uri vault,SubjectCatalog.Item target) {
        if(busy || writing() || afterSave!=null) return;
        if(dirty) {leaveAfterSave(()->visit(entry,vault,target));return;}
        tree=vault;
        int page=target.page==0?prefs.getInt("page:"+entry.id,0):target.page-1;
        load(entry,page,target,null,active());
    }
    @Override public void jump(int index) {
        if(document==null || index<0 || index>=pageCount || busy || writing()) return;
        if(dirty) {leaveAfterSave(()->jump(index)); return;}
        load(document,index,null,null,false);
    }
    private void load(PdfEntry entry,int requested,SubjectCatalog.Item target,Location restore,boolean remember) {
        busy=true; inkView.setEnabled(false);
        Location origin=remember?new Location(document,currentPage,inkView.viewport()):null;
        boolean opening=document==null, switching=document!=entry;
        showStatus("正在载入页面");
        InkStore next=switching?new InkStore(app,tree,entry.parentId,entry.name):store;
        io.execute(()->{
            PdfBook candidate=null;
            try {
                candidate=switching?new PdfBook(app.getContentResolver(),entry):book;
                int count=candidate.count;
                if(target!=null && target.page>count) throw new java.io.IOException("题卡页码超出当前讲义，请检查版本");
                int index=Math.max(0,Math.min(count-1,requested));
                InkStore.Page loaded=next.load(index+1);
                Bitmap bitmap=candidate.render(index,0);
                PageLayers prepared=new PageLayers(inkView,bitmap,loaded.strokes,io,candidate,index);
                if(switching) { closeBook(); book=candidate; }
                mainHandler.post(()->{
                    if(destroyed) return;
                    if(origin!=null) {
                        previous.push(origin);
                        if(previous.size()>16) previous.removeLast();
                    }
                    if(restore!=null) previous.pop();
                    currentPage=index; pageCount=count; document=entry; store=next;
                    edits=loaded; dirty=loaded.strokes!=loaded.base;
                    busy=false; undo.clear(); redo.clear(); buttons();
                    inkView.bind(bitmap,edits.strokes,prepared);
                    inkView.setEnabled(true);
                    screen.render(entry,index,count);
                    prefs.edit().putInt("page:"+entry.id,index).putInt("total:"+entry.id,count)
                            .putLong("at:"+entry.id,System.currentTimeMillis()).putString("lastId",entry.id).apply();
                    showStatus(dirty?"本机草稿":"已载入");
                    if(opening) host.opened();
                    if(restore!=null) inkView.restore(restore.viewport);
                    else if(target!=null && target.page>0) inkView.locate(target.y);
                });
            } catch(Exception e) {
                if(switching && candidate!=null) candidate.close();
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
        if(busy || writing() || screen.exitFocus()) return;
        if(dirty) { leaveAfterSave(this::back); return; }
        if(!previous.isEmpty()) {
            Location place=previous.peek();
            load(place.book,place.page,null,place,false); return;
        }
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
        destroyed=true; inkView.releasePage(); mainHandler.removeCallbacksAndMessages(null); io.execute(this::closeBook);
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
                        // Preserve the existing immutable object identities after a byte-equivalent save.
                        edits = external?saved:new InkStore.Page(snapshot.strokes,snapshot.strokes,true);
                        dirty = false;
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
