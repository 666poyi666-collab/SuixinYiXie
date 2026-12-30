package local.poyi.handnote;

import android.content.*;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/** UI owns each page's edit history. Jobs capture document, index and version, never a mutable cursor. */
final class ReaderSession implements ReaderScreen.Actions, PdfInkView.Callback {
    interface Host {
        void subjects(); void opened(); void library(); void error(String message);
        default void sync(){}
        default void updateStatus(){}
        default void readerPage(){}
        default void penStarted(){}
        default void persisted(Uri tree,String path,int page,String revision){}
    }
    public void sync(){
        if(writing())return;
        // Checking a pending save should not accept restored drafts or retry a conflict.
        if(doc!=null)for(Sheet p:doc.sheets.values())
            if(p.dirty&&!p.saving&&p.error==null)enqueue(p);
        host.sync();
    }
    private static final String LOCAL_SAVED="本机已保存";
    String status(){return status;}
    boolean locallySaved(){return LOCAL_SAVED.equals(status)&&!hasChanges();}
    boolean readOnly(){return doc!=null&&doc.store.readOnly();}
    boolean refreshPending(){return doc!=null&&doc.refreshError!=null&&!hasChanges();}
    @Override public void retryInk(){checkInk(true);}
    String revision(){
        Sheet p=selected();
        return p==null||p.dirty||p.saving||!p.edits.clean()||p.owner.refreshError!=null?null:p.edits.revision;
    }
    private static final ExecutorService files=Executors.newSingleThreadExecutor();
    private static final ExecutorService journal=Executors.newSingleThreadExecutor();
    private static final ExecutorService render=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Host host;
    private final Context app;
    private final SharedPreferences prefs;
    private final PdfInkView inkView;
    private ReaderScreen screen;
    private boolean destroyed,opening;
    private long generation,changeId;
    private Document doc;
    private int currentPage,first,last;
    private Runnable onSaved;
    private String status="";
    private final ArrayDeque<Location> previous=new ArrayDeque<>();
    private final class Sheet {
        final int index;
        final Document owner;
        InkStore.Page edits;
        volatile long version;
        boolean dirty,saving,saveDue;
        JSONArray inFlight;
        long firstEditAt;
        String error;
        final Runnable delayed=()->enqueue(this);
        final ArrayDeque<JSONArray> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
        Sheet(Document d,int i,InkStore.Page e){owner=d;index=i;edits=e;}
    }
    private final class Document {
        final PdfEntry entry;
        final Uri tree;
        final InkStore store;
        final Map<Integer,Sheet> sheets=new HashMap<>();
        final Map<Integer,String> errors=new HashMap<>();
        PdfBook pdf;
        int count;
        boolean loading,checkingInk,forceInk;
        String refreshError;
        int failedChecks;
        long retryAt,lastWrite;
        volatile boolean closed;
        Document(PdfEntry e,Uri t) {
            entry=e;tree=t;store=new InkStore(app,t,e.parentId,e.name);store.bind(e);
        }
        void close() {
            closed=true;
            for(Sheet p:sheets.values())ui.removeCallbacks(p.delayed);
            render.execute(()->{if(pdf!=null)pdf.close();pdf=null;});
        }
    }
    private static final class Location {
        final PdfEntry book; final int page; final float[] viewport;
        Location(PdfEntry entry,int page,float[] viewport){book=entry;this.page=page;this.viewport=viewport;}
    }

    ReaderSession(Context context,SharedPreferences prefs,Host host) {
        this.host=host;app=context.getApplicationContext();this.prefs=prefs;
        inkView=new PdfInkView(context,this);
    }
    ReaderScreen attach(Ui u,Previews previews) {
        screen=new ReaderScreen(u,inkView,prefs,previews,this);
        if(doc!=null){screen.render(doc.entry,currentPage,doc.count);buttons();screen.status(status,status.contains("失败"));}
        return screen;
    }
    boolean active(){return doc!=null;}
    boolean loading(){return opening;}
    boolean writing(){return inkView.writing();}
    String path(){return doc==null?"":doc.entry.path;}
    int physicalPage(){return currentPage+1;}
    int pageCount(){return doc==null?0:doc.count;}
    private Sheet selected(){return doc==null?null:doc.sheets.get(currentPage);}
    @Override public void subjects(){inkView.stopMotion();host.subjects();}
    void open(PdfEntry entry,Uri tree) {
        if(opening||active())return;
        openDocument(entry,tree,prefs.getBoolean("resumePage",true)?prefs.getInt("page:"+entry.id,0):0,null,null);
    }
    void visit(PdfEntry entry,Uri tree,SubjectCatalog.Item target) {
        if(opening||writing())return;
        inkView.stopMotion();
        int index=target.page==0?prefs.getInt("page:"+entry.id,0):target.page-1;
        if(doc!=null&&doc.entry.id.equals(entry.id)){
            if(index>=doc.count||index<0){host.error("题卡页码超出当前讲义，请检查版本");return;}
            remember();
            jumpTo(index,target.page>0?target.y:-1);
        } else leave(()->openDocument(entry,tree,index,target,null));
    }
    private void remember() {
        if(doc==null)return;
        previous.push(new Location(doc.entry,currentPage,inkView.viewport()));
        if(previous.size()>16)previous.removeLast();
    }
    private void openDocument(PdfEntry entry,Uri tree,int requested,SubjectCatalog.Item target,Location place) {
        if(!entry.hold.isEmpty()){host.error(entry.hold);return;}
        if(!active())inkView.applyReadingPreferences();
        if(opening||destroyed)return;
        opening=true;long token=++generation;
        Document candidate=new Document(entry,tree);
        inkView.stopMotion();show("正在打开讲义");
        render.execute(()->{
            try {
                candidate.pdf=new PdfBook(app.getContentResolver(),entry);
                candidate.count=candidate.pdf.count;
                if(target!=null&&target.page>candidate.count)throw new java.io.IOException("题卡页码超出当前讲义");
                int index=Math.max(0,Math.min(candidate.count-1,requested));
                fetch(candidate,index,null,(loaded,b,layers)->{
                    if(destroyed||token!=generation||writing()||hasChanges()){
                        layers.dispose();candidate.close();
                        if(token==generation){opening=false;refresh();}
                        return;
                    }
                    if(place!=null)previous.pop();else if(doc!=null)remember();
                    if(doc!=null)doc.close();
                    doc=candidate;opening=false;currentPage=first=last=index;
                    doc.sheets.put(index,new Sheet(doc,index,loaded));
                    inkView.setReadOnly(candidate.store.readOnly());
                    inkView.bind(b,loaded.strokes,layers,index,doc.count);
                    if(place!=null)inkView.restore(place.viewport);
                    else if(target!=null&&target.page>0)inkView.locate(target.y);
                    screen.render(entry,currentPage,doc.count);host.opened();
                    rememberPage();refresh();pump();
                },e->openError(token,candidate,e));
            }catch(Exception|OutOfMemoryError e){openError(token,candidate,e);}
        });
    }
    private interface Loaded {void show(InkStore.Page p,Bitmap b,PageLayers layers);}
    private void fetch(Document d,int index,InkStore.Page known,Loaded done,java.util.function.Consumer<Throwable> error){
        files.execute(()->{
            if(d.closed)return;
            try{
                InkStore.Page data=known!=null?known:d.store.load(index+1);
                render.execute(()->{
                    if(d.closed)return;
                    try{
                        Bitmap b=d.pdf.render(index,0);
                        PageLayers layer=new PageLayers(inkView,b,data.strokes,render,d.pdf,index);
                        ui.post(()->done.show(data,b,layer));
                    }catch(Exception|OutOfMemoryError e){error.accept(e);}
                });
            }catch(Exception|OutOfMemoryError e){error.accept(e);}
        });
    }
    private void openError(long token,Document candidate,Throwable error) {
        candidate.close();
        ui.post(()->{
            if(destroyed||token!=generation)return;
            opening=false;refresh();host.error("打开失败："+reason(error));
        });
    }
    @Override public void jump(int index){jumpTo(index,-1);}
    private void jumpTo(int index,double anchor){
        if(doc==null||index<0||index>=doc.count||opening||writing())return;
        doc.errors.remove(index);inkView.showPage(index,anchor);pump();
    }
    @Override public void onViewport(int center,int low,int high){
        if(doc==null||destroyed)return;
        first=low;last=high;focus(center);trim();pump();
    }
    @Override public void onPenPage(int index){
        if(doc==null)return;
        host.penStarted();
        onSaved=null;
        if(opening){generation++;opening=false;}
        focus(index);
    }
    private void focus(int index){
        if(currentPage!=index){
            Sheet old=selected();
            if(old!=null&&old.dirty)enqueue(old);
            currentPage=index;
            screen.render(doc.entry,index,doc.count);host.readerPage();host.updateStatus();
            ui.removeCallbacks(persistPage);ui.postDelayed(persistPage,300);
        }
        refresh();
    }
    private final Runnable persistPage=this::rememberPage;
    private void rememberPage(){
        if(doc==null)return;
        PdfEntry e=doc.entry;
        prefs.edit().putInt("page:"+e.id,currentPage).putInt("total:"+e.id,doc.count)
                .putLong("at:"+e.id,System.currentTimeMillis()).putString("lastId",e.id).apply();
    }
    private int low(){return Math.max(0,first-1);}
    private int high(){return Math.min(doc.count-1,last+1);}
    private void trim(){
        if(doc==null)return;
        int low=low(),high=high();
        inkView.keep(low,high);
        Iterator<Sheet> it=doc.sheets.values().iterator();
        while(it.hasNext()){
            Sheet sheet=it.next();
            if((sheet.index<low||sheet.index>high)&&!sheet.dirty&&!sheet.saving&&sheet.index!=currentPage)it.remove();
        }
    }
    private boolean needed(int i) {
        return i>=low()&&i<=high()&&!inkView.ready(i)&&!doc.errors.containsKey(i);
    }
    // ShelfWatch also runs while a PDF is open. Only refresh the ink of
    // resident, clean pages, leaving zoom, PDF tiles and unsaved work alone.
    void checkInk(boolean force){
        Document d=doc;
        if(d==null||d.closed||destroyed)return;
        d.forceInk|=force;
        if(!d.forceInk&&SystemClock.uptimeMillis()<d.retryAt)return;
        if(opening||writing()||d.checkingInk||d.loading||hasChanges()||inkView.hasSelection())return;
        Map<Integer,InkStore.Page> before=new HashMap<>();
        for(Sheet p:d.sheets.values()){
            if(p.edits.clean()&&p.error==null)before.put(p.index+1,p.edits);
        }
        if(before.isEmpty())return;
        // A failed read must not become a false success from a matching hint.
        boolean full=d.forceInk||d.refreshError!=null;
        d.forceInk=false;d.checkingInk=true;
        files.execute(()->{
            if(d.closed)return;
            try{
                Map<Integer,InkStore.Page> next=d.store.refresh(before,full);
                ui.post(()->finishCheck(d,before,next,null,full));
            }catch(Exception|OutOfMemoryError e){
                String message=refreshProblem(e);
                ui.post(()->finishCheck(d,before,null,message,full));
            }
        });
    }

    private static String refreshProblem(Throwable error){
        if(error instanceof OutOfMemoryError)return "内存不足，请关闭其他讲义后重试";
        String detail=error.getMessage();
        if(detail!=null&&(detail.startsWith("讲义已经")||detail.startsWith("笔迹格式改变")
                ||detail.startsWith("检测到同名")||detail.startsWith("暂不支持")))return detail;
        return "暂未读到完整笔迹，已保留当前页，将自动重试";
    }

    private void finishCheck(Document d,Map<Integer,InkStore.Page> before,Map<Integer,InkStore.Page> next,
                             String error,boolean full){
        d.checkingInk=false;
        if(d!=doc||destroyed||d.closed)return;
        if(opening||writing()||hasChanges()||inkView.hasSelection()){
            d.forceInk|=full;
            return;
        }
        boolean retry=d.forceInk;
        d.failedChecks=error==null?0:d.failedChecks+1;
        d.retryAt=error==null?0:SystemClock.uptimeMillis()+InkSyncTiming.retryDelay(d.failedChecks);
        boolean update=!Objects.equals(error,d.refreshError)||d.failedChecks==2;
        d.refreshError=error;
        if(next!=null)for(Map.Entry<Integer,InkStore.Page> entry:next.entrySet()){
            int index=entry.getKey()-1;
            Sheet sheet=d.sheets.get(index);
            // A resumed save, recovered draft, page eviction or another edit
            // invalidates the result even if the page number still matches.
            if(sheet==null||sheet.edits!=before.get(index+1)||!sheet.edits.clean()
                    ||sheet.dirty||sheet.saving||sheet.error!=null)continue;
            InkStore.Page loaded=entry.getValue();
            boolean changed=loaded.strokes!=sheet.edits.strokes;
            sheet.edits=loaded;
            if(changed){
                sheet.undo.clear();sheet.redo.clear();
                inkView.setStrokes(index,loaded.strokes);
            }
            update=true;
        }
        if(update){refresh();host.updateStatus();}
        if(retry)checkInk(false);
    }
    private void pump() {
        if(doc==null||doc.loading||destroyed||doc.closed)return;
        int next=-1;
        if(needed(currentPage))next=currentPage;
        else {
            for(int i=first;i<=last;i++)if(needed(i)){next=i;break;}
            if(next<0&&needed(last+1))next=last+1;
            if(next<0&&needed(first-1))next=first-1;
        }
        if(next<0)return;
        final int index=next;
        Document d=doc;
        d.loading=true;
        Sheet existing=d.sheets.get(index);
        fetch(d,index,existing==null?null:existing.edits,(data,paper,layer)->{
            if(d!=doc||destroyed){layer.dispose();return;}
            d.loading=false;
            if(needed(index)){
                Sheet page=d.sheets.get(index);
                if(page==null){page=new Sheet(d,index,data);d.sheets.put(index,page);}
                if(page.edits.strokes!=data.strokes)layer.update(page.edits.strokes);
                inkView.supply(index,paper,page.edits.strokes,layer);
            }else layer.dispose();
            refresh();trim();pump();
        },error->ui.post(()->{
            if(d!=doc||destroyed)return;
            d.loading=false;d.errors.put(index,reason(error));
            inkView.loadError(index,"载入失败，点击页码重试");refresh();pump();
        }));
    }
    @Override public void back(){
        if(writing()||screen.exitFocus())return;
        if(opening&&active()){opening=false;generation++;refresh();return;}
        inkView.stopMotion();
        if(!previous.isEmpty()){
            Location p=previous.peek();
            if(doc.entry.id.equals(p.book.id)){
                previous.pop();jump(p.page);inkView.restore(p.viewport);
            }else leave(()->openDocument(p.book,doc.tree,p.page,null,p));
            return;
        }
        leave(()->{rememberPage();doc.close();doc=null;inkView.releasePage();host.library();});
    }
    boolean hasChanges(){
        if(doc!=null)for(Sheet sheet:doc.sheets.values())if(sheet.saving||sheet.dirty)return true;
        return false;
    }
    private void leave(Runnable action) {
        if(!hasChanges()){action.run();return;}
        onSaved=action;flush();show("正在保存后切换，落笔可取消切换");
    }
    @Override public void undo(){history(false);}
    @Override public void redo(){history(true);}
    private void history(boolean redo) {
        Sheet p=selected();
        if(p==null || writing() || !inkView.ready(currentPage))return;
        ArrayDeque<JSONArray> from=redo?p.redo:p.undo, to=redo?p.undo:p.redo;
        if(from.isEmpty())return;
        to.push(p.edits.strokes);change(p,from.pop());
    }
    private void buttons(){
        Sheet p=selected(); boolean ok=p!=null&&inkView.ready(currentPage);
        screen.history(ok&&!p.undo.isEmpty(),ok&&!p.redo.isEmpty());
    }
    @Override public void onStrokeCommitted(JSONObject stroke) {
        Sheet p=selected();
        JSONArray next=new JSONArray();
        for(int i=0;i<p.edits.strokes.length();i++)next.put(p.edits.strokes.opt(i));
        next.put(stroke);onPageReplaced(next);
    }
    @Override public void onPageReplaced(JSONArray strokes) {
        Sheet p=selected();
        p.undo.push(p.edits.strokes);if(p.undo.size()>60)p.undo.removeLast();
        p.redo.clear(); change(p,strokes);
    }
    private void change(Sheet p,JSONArray strokes){
        onSaved=null;p.edits=p.edits.edit(strokes);p.error=null;p.dirty=true;
        long version=p.version=++changeId;
        inkView.setStrokes(p.index,strokes);
        InkStore.Page snapshot=p.edits;
        JSONArray pending=p.inFlight;
        journal.execute(()->{
            if(version!=p.version)return;
            try{p.owner.store.journal(p.index+1,snapshot,version,pending);}
            catch(Exception e){ui.post(()->{if(!destroyed&&p.owner==doc&&p.version==version&&p.dirty)show("草稿失败："+reason(e));});}
        });
        long now=SystemClock.uptimeMillis();
        if(p.firstEditAt==0)p.firstEditAt=now;
        ui.removeCallbacks(p.delayed);
        long bytes=p.edits.source==null?-1:p.edits.source.bytes();
        ui.postAtTime(p.delayed,InkSyncTiming.saveAt(now,p.firstEditAt,p.owner.lastWrite,bytes));
        refresh();
    }
    @Override public void save(){
        Sheet p=selected();
        // Manual save also accepts this page's recovered draft. Merely opening
        // its neighbour or pausing the activity must not overwrite the original.
        if(p!=null && !p.dirty && p.edits.strokes!=p.edits.base){
            p.dirty=true;p.version=++changeId;
        }
        flush();
    }
    private void flush(){
        if(doc==null)return;
        for(Sheet p:doc.sheets.values())enqueue(p);
    }
    private void enqueue(Sheet p) {
        if(!p.dirty||destroyed||p.owner.closed)return;
        if(p.saving){p.saveDue=true;return;}
        ui.removeCallbacks(p.delayed);
        p.saving=true;p.error=null;p.saveDue=false;p.firstEditAt=0;
        p.owner.lastWrite=SystemClock.uptimeMillis();
        p.inFlight=p.edits.strokes;
        long version=p.version;
        InkStore.Page snapshot=p.edits;
        files.execute(()->{
            try {
                InkStore.Page saved=p.owner.store.save(p.index+1,snapshot,version);
                String stamp=p.owner.store.verifiedRevision;
                if(stamp!=null)ui.post(()->host.persisted(p.owner.tree,p.owner.entry.path,p.index+1,stamp));
                boolean external=saved.strokes!=snapshot.strokes && !saved.strokes.toString().equals(snapshot.strokes.toString());
                ui.post(()->{
                    if(destroyed||p.owner!=doc)return;
                    p.saving=false;p.inFlight=null;
                    try {
                        if(external){p.undo.clear();p.redo.clear();}
                        if(p.version!=version) {
                            JSONArray latest=external?InkPage.merge(snapshot.strokes,p.edits.strokes,saved.strokes):p.edits.strokes;
                            // A different page can advance the sidecar version. If
                            // this page was unchanged, preserve identities for delta drafts.
                            p.edits=external?saved.edit(latest):saved.savedAs(snapshot.strokes,latest);
                            if(external)updateFromDisk(p,snapshot.strokes,latest);
                            if(onSaved!=null || p.index!=currentPage || p.saveDue)enqueue(p);
                        } else {
                            p.edits=external?saved:saved.savedAs(snapshot.strokes,snapshot.strokes);
                            p.dirty=false;
                            if(external)updateFromDisk(p,snapshot.strokes,saved.strokes);
                        }
                        refresh();trim();
                        if(onSaved!=null&&!hasChanges()&&!writing()){
                            Runnable action=onSaved;onSaved=null;action.run();
                        }
                    } catch(Exception e){failed(p,e);}
                });
            } catch(Exception|OutOfMemoryError e){ui.post(()->failed(p,e));}
        });
    }
    private void updateFromDisk(Sheet p,JSONArray original,JSONArray newer)throws Exception {
        if(p.index==currentPage&&writing())inkView.rebaseErase(original,newer);
        else inkView.setStrokes(p.index,newer);
    }
    private void failed(Sheet p,Throwable e) {
        if(destroyed||p.owner!=doc)return;
        p.saving=false;p.inFlight=null;p.error=reason(e);p.dirty=true;onSaved=null;
        refresh();
    }
    private void refresh() {
        if(destroyed||doc==null)return;
        buttons();
        if(doc.errors.containsKey(currentPage)){show("打开失败："+doc.errors.get(currentPage));return;}
        for(Sheet p:doc.sheets.values())if(p.error!=null){show("保存失败 · 第 "+(p.index+1)+" 页 · "+p.error);return;}
        if(opening)show("正在打开讲义");
        else if(!inkView.ready(currentPage))show("正在载入页面");
        else if(hasChanges())show("保存中");
        else if(selected()!=null&&selected().edits.strokes!=selected().edits.base)show("本机草稿");
        else if(doc.refreshError!=null)show((doc.failedChecks<2?"正在重试 · ":"笔迹刷新失败 · ")+doc.refreshError);
        else if(readOnly())show("旧版笔迹 · 只读");
        else show(LOCAL_SAVED);
    }
    private void show(String message){
        if(destroyed || message.equals(status))return;
        status=message; screen.status(message,message.contains("失败"));host.updateStatus();
    }
    private static String reason(Throwable e) {
        if(e instanceof OutOfMemoryError)return "当前页面内存不足";
        return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();
    }
    void pause(){inkView.cancelInteraction();onSaved=null;rememberPage();flush();}
    void close() {
        if(doc!=null){flush();doc.close();doc=null;}
        destroyed=true;generation++;inkView.releasePage();ui.removeCallbacksAndMessages(null);
    }
}
