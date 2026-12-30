package local.poyi.handnote;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

/** Android lifecycle, permission and routing boundary. */
public final class MainActivity extends Activity implements LibraryScreen.Actions,ReaderSession.Host {
    private static final int PICK_TREE=1001;
    private final ExecutorService scanner=Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private Previews previews;
    private LibraryScreen library;
    private ReaderScreen reader;
    private JumpPanel jumpPanel;
    private String pendingJump;
    private ReaderSession session;
    private FrameLayout root;
    private ProgressBar progress;
    private final LibraryModel model=new LibraryModel();
    private VaultIndex vault;
    private StudyStore lessons;
    private boolean checkingLessons;
    private String studyIssue="";
    private final Handler checkHandler=new Handler(Looper.getMainLooper());
    private final Runnable studyTick=new Runnable(){
        @Override public void run(){
            if(!foreground||isDestroyed())return;
            if(!session.active()||plugins.active()||syncPanel!=null&&syncPanel.visible()||lessons!=null&&lessons.stats().pending>0)
                checkStudies();
            checkHandler.postDelayed(this,plugins.active()?6500:12000);
        }
    };
    private final SubjectWeb plugins=new SubjectWeb(this,scanner);
    private PluginUpdates updates;
    private long checkedBundles;
    private void refreshBundles(){
        if(updates==null||android.os.SystemClock.elapsedRealtime()-checkedBundles<30000)return;
        checkedBundles=android.os.SystemClock.elapsedRealtime();
        PluginUpdates target=updates;
        scanner.execute(()->{
            boolean changed=target.refresh();
            if(changed)runOnUiThread(()->{if(!isDestroyed()&&target==updates)plugins.trim();});
        });
    }
    String pluginVersion(){return updates==null?"未连接讲义库":updates.status;}
    private Uri tree;
    private AppUpdates updater;
    boolean canUpdate(){
        return !isFinishing()&&!isDestroyed()&&session!=null&&!session.active()&&!session.loading()
                &&!session.hasChanges()&&!session.writing()&&!plugins.active()&&(picker==null||!picker.isShowing());
    }
    @Override public void updates(){if(canUpdate()){library.hideKeyboard();updater.open();}}
    private boolean scanning, pendingSubjects;
    private SyncMonitor monitor;
    private SyncCenter syncPanel;
    private SettingsPanel options;
    private Dialog picker;
    private String pendingPlugin,pendingEntry;
    private boolean foreground;
    private String vaultName="";
    private ShelfWatch watch;
    private boolean refreshing;
    private long lastShelfCheck;
    private String shelfIssue="",shelfChange="";
    private void indexBooks(){
        if(vault!=null&&canUpdate())watch.index(vault.tracker,this::refreshSync);
    }
    String shelfReport(){
        if(tree==null)return "尚未连接讲义库";
        if(!shelfIssue.isEmpty())return shelfIssue;
        if(scanning||vault==null)return "正在读取本机书库";
        ShelfTracker t=vault.tracker;
        String time=android.text.format.DateFormat.format("HH:mm:ss",lastShelfCheck).toString();
        String result=time+" 检查本机目录  ·  "+model.all.size()+" 份讲义";
        if(!shelfChange.isEmpty())result+="\n"+shelfChange;
        if(!t.failure.isEmpty())result+="\n"+t.failure;
        else if(t.remaining>0) result+="\n正在核对移动关联，还剩 "+t.remaining+" 份";
        if(!t.result.warnings.isEmpty())result+="\n"+t.result.warnings.size()+" 项需核对，见下方副本";
        return result;
    }
    CopyReview.Result review(String path){return vault==null?null:vault.reviews.get(path);}
    int unverifiedCopies(){return vault==null?0:vault.pendingCopies();}
    List<String> shelfAlerts(){
        return vault==null?Collections.emptyList():vault.tracker.result.warnings;
    }
    boolean shelfWarning(){
        return !shelfIssue.isEmpty()||vault!=null&&(!vault.tracker.failure.isEmpty()||!vault.tracker.result.warnings.isEmpty());
    }
    void inspectShelf(){
        if(!foreground||refreshing||scanning||vault==null)return;
        if(session.active()){session.checkInk(false);return;}
        if(!canUpdate())return;
        refreshing=true;
        VaultIndex base=vault;
        Uri selected=tree;
        scanner.execute(()->{
            try{
                VaultIndex next=new VaultIndex(getContentResolver(),selected);
                List<PdfEntry> entries=next.scan();
                boolean changed=!base.same(next);
                StudyStore loaded=null;
                if(changed){
                    next.prepare(this);
                    next.reviewCopies(base);
                    next.indexSubjects();
                    loaded=new StudyStore(getContentResolver(),selected,next,getNoBackupFilesDir());
                    loaded.load();
                }
                StudyStore ready=loaded;
                runOnUiThread(()->{
                    refreshing=false;
                    if(base!=vault||scanning||!foreground||!canUpdate())return;
                    boolean recovered=!shelfIssue.isEmpty();
                    shelfIssue="";lastShelfCheck=System.currentTimeMillis();
                    if(changed){
                        library.rememberScroll();
                        watch.stopIndex();previews.rescan();
                        next.tracker.restore(prefs);next.tracker.store();
                        model.update(entries,prefs.getAll(),next.tracker.result.aliases);
                        vault=next;lessons=ready;checkingLessons=false;studyIssue="";plugins.trim();
                        if(monitor!=null&&!monitor.book.records.isEmpty())monitor.check();
                        int moved=next.tracker.result.movedIds.size();
                        shelfChange=moved==0?"目录或学习资料有更新":"已关联 "+moved+" 份移动的讲义";
                        library.data(vaultName);
                    }
                    indexBooks();
                    if(changed||recovered||syncPanel.visible())refreshSync();
                });
            }catch(Exception problem){
                runOnUiThread(()->{
                    refreshing=false;
                    if(base!=vault||isDestroyed())return;
                    shelfIssue="目录暂时不可读，已保留上次书库。请检查授权或等待传输完成。";
                    refreshSync();
                });
            }
        });
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=getSharedPreferences("handnote",MODE_PRIVATE);
        previews=new Previews(this);
        session=new ReaderSession(this,prefs,this);
        String saved=prefs.getString("treeUri",null);
        tree=saved==null?null:Uri.parse(saved);
        updater=new AppUpdates(this);
        watch=new ShelfWatch(getContentResolver(),this::inspectShelf);
        attachMonitor();
        build();
        if(tree!=null) reload();
        if(Build.VERSION.SDK_INT>=33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
    }
    private void build() {
        boolean pick=picker!=null&&picker.isShowing();
        if(pick)picker.dismiss();
        boolean reopen=syncPanel!=null && syncPanel.visible();
        int showOptions=options==null?-1:options.selected();
        Ui.palette(prefs.getInt("studioTheme",0));
        Ui ui=new Ui(this);
        root=new FrameLayout(this); root.setBackgroundColor(Ui.PAPER);
        if(Build.VERSION.SDK_INT>=30) getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Ui.PAPER);
        getWindow().setNavigationBarColor(Ui.RAIL);
        if(Build.VERSION.SDK_INT<30){
            int bars=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if(Build.VERSION.SDK_INT>=27)bars|=View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            View decor=getWindow().getDecorView();
            decor.setSystemUiVisibility(Ui.dark?decor.getSystemUiVisibility()&~bars:decor.getSystemUiVisibility()|bars);
        }
        ui.inset(root);
        library=new LibraryScreen(ui,model,prefs,previews,this);
        updater.attach(library);
        reader=session.attach(ui,previews);
        if(jumpPanel!=null)jumpPanel.attach(reader.paper());
        root.addView(library.root,new FrameLayout.LayoutParams(-1,-1));
        root.addView(reader.root,new FrameLayout.LayoutParams(-1,-1));
        options=new SettingsPanel(ui,this,prefs,previews);
        root.addView(options.root,new FrameLayout.LayoutParams(-1,-1));
        syncPanel=new SyncCenter(ui,this);
        root.addView(syncPanel.root,new FrameLayout.LayoutParams(-1,-1));
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        root.addView(progress,new FrameLayout.LayoutParams(-1,ui.d(5),Gravity.TOP));
        progress.setVisibility(session.loading()?View.VISIBLE:View.GONE);
        if(scanning && !model.populated) library.scanning();
        else if(model.populated) library.data(vaultName);
        switchScreen(session.active());
        setContentView(root);
        if(Build.VERSION.SDK_INT>=30) {
            WindowInsetsController controller=getWindow().getInsetsController();
            int light=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if(controller!=null)controller.setSystemBarsAppearance(Ui.dark?0:light,light);
        }
        if(pick&&vault!=null)showPicker();
        if(showOptions>=0)options.show(showOptions);
        if(reopen)syncPanel.show();
        refreshSync();
    }
    private void switchScreen(boolean reading) {
        watch.reading(reading);
        library.root.setVisibility(reading?View.GONE:View.VISIBLE);
        reader.root.setVisibility(reading?View.VISIBLE:View.GONE);
    }
    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if(!session.active()) library.rememberScroll();
        previews.clearQueue(); build();
    }
    @Override public void settings() {
        if(!canUpdate())return;
        library.hideKeyboard();options.show(0);
    }
    boolean hasVault(){return tree!=null;}
    String vaultPath(){
        if(tree==null)return "尚未连接讲义库";
        return DocumentsContract.getTreeDocumentId(tree).replaceFirst("^primary:","内部存储 / ");
    }
    void rebuildShelf(){
        if(!canUpdate())return;
        library.rememberScroll();previews.clearQueue();build();
    }
    @Override public void choose() {
        if(scanning || !canUpdate()){
            Toast.makeText(this,"请等待当前操作完成",Toast.LENGTH_SHORT).show();return;
        }
        if(tree==null){pickVault();return;}
        new Ui(this).showDialog(new AlertDialog.Builder(this).setTitle("切换仓库？")
                .setMessage("当前仓库  "+vaultPath()+"\n\n原文件和笔迹会保留。选择其他文件夹后，书库将显示新目录中的讲义。")
                .setNegativeButton("取消",null)
                .setPositiveButton("选择文件夹",(d,i)->pickVault()).create(),416);
    }
    private void pickVault(){
        if(scanning||!canUpdate())return;
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        startActivityForResult(intent,PICK_TREE);
    }
    @Override protected void onActivityResult(int code,int result,Intent data) {
        super.onActivityResult(code,result,data);
        if(code!=PICK_TREE || result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri selected=data.getData();
        if((data.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION)==0){error("请授予讲义目录读取权限");return;}
        try {
            if((data.getFlags()&Intent.FLAG_GRANT_WRITE_URI_PERMISSION)!=0)
                getContentResolver().takePersistableUriPermission(selected,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            else getContentResolver().takePersistableUriPermission(selected,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        catch(SecurityException e) { error("请重新授权讲义目录"); return; }
        tree=selected; prefs.edit().putString("treeUri",tree.toString()).apply();
        watch.attach(tree,foreground);
        model.row=model.inset=0;
        attachMonitor();
        reload();
    }
    @Override public void reload() {
        if(scanning || session.loading()) return;
        if(tree==null) { choose(); return; }
        checkedBundles=-30000;refreshBundles();
        watch.stopIndex();shelfIssue="";shelfChange="";
        vault=null;lessons=null;checkingLessons=false;studyIssue=""; plugins.trim(); model.populated=false; scanning=true; library.scanning(); previews.rescan();
        Uri selected=tree;
        String id=DocumentsContract.getTreeDocumentId(selected);
        vaultName=id.substring(Math.max(id.lastIndexOf('/'),id.lastIndexOf(':'))+1);
        scanner.execute(()->{
            try {
                VaultIndex next=new VaultIndex(getContentResolver(),selected);
                List<PdfEntry> result=next.scan();
                next.prepare(this);
                runOnUiThread(()->{
                    if(isDestroyed()) return;
                    next.tracker.restore(prefs);next.tracker.store();
                    model.replace(result,prefs.getAll()); library.data(vaultName);
                    library.status("正在整理学科资料");
                });
                next.reviewCopies(null);
                next.indexSubjects();
                StudyStore prepared=new StudyStore(getContentResolver(),selected,next,getNoBackupFilesDir());
                prepared.load();
                runOnUiThread(()->{
                    if(isDestroyed()) return;
                    scanning=false; vault=next;lessons=prepared;lastShelfCheck=System.currentTimeMillis();indexBooks(); library.status(result.size()+" 份讲义");
                    refreshSync();
                    root.postDelayed(plugins::prime,600);
                    if(pendingSubjects && !session.active() && !isFinishing()) {
                        String desired=pendingPlugin,entry=pendingEntry;pendingEntry=null;
                        pendingSubjects=false;pendingPlugin=null;
                        if(desired==null)subjects();else showPlugin(desired,entry);
                    }
                });
            } catch(Exception e) {
                runOnUiThread(()->{
                    if(isDestroyed()) return;
                    scanning=false; library.problem("请检查目录授权，或选择其他文件夹。");
                });
            }
        });
    }
    @Override public void open(PdfEntry entry) {
        if(!model.populated || session.loading() || session.active()) return;
        if(!entry.hold.isEmpty()){error(entry.hold);return;}
        watch.stopIndex();
        pendingSubjects=false;pendingPlugin=null;library.rememberScroll(); library.hideKeyboard(); previews.clearQueue();
        progress.setVisibility(View.VISIBLE); session.open(entry,tree);
    }
    @Override public void error(String message) {
        pendingJump=null;
        progress.setVisibility(View.GONE);
        new AlertDialog.Builder(this).setTitle(R.string.app_name).setMessage(message).setPositiveButton("知道了",null).show();
    }
    @Override public void opened() {
        progress.setVisibility(View.GONE); switchScreen(true);refreshSync();
        if(pendingJump!=null){String requested=pendingJump;pendingJump=null;openJump(requested);}
        readerPage();
    }
    @Override public void library() {
        closeJump();
        previews.clearQueue();refreshSync();
        String id=prefs.getString("lastId","");
        model.times.put(id,prefs.getLong("at:"+id,1L));
        switchScreen(false); library.refresh(); library.restoreScroll();watch.soon();
    }
    @Override public void theme(int choice) {
        if(session.active()||session.loading())return;
        plugins.trim();library.rememberScroll();
        prefs.edit().putInt("studioTheme",choice).apply();build();
    }
    private void showPlugin(String subject,String entry){
        if(session.loading()||session.writing()||isFinishing()||isDestroyed()||plugins.active())return;
        if(scanning){pendingSubjects=true;pendingPlugin=subject;pendingEntry=entry;return;}
        if(vault==null){choose();return;}
        library.hideKeyboard();
        plugins.show(tree,vault,lessons,updates,subject,entry,session.path(),session.physicalPage(),session.pageCount(),
                (item,withPanel)->{
                    if(withPanel&&!session.active())pendingJump=subject;
                    selectStudy(item);
                },this::pluginSaved,this::leftPlugin,()->{
                    if(!session.active()&&!scanning){
                        pendingSubjects=true;pendingPlugin=subject;pendingEntry=entry;
                        reload();
                    }
                });
        checkStudies();
    }
    private void showPicker(){
        if(picker!=null&&picker.isShowing())return;
        plugins.prime();refreshBundles();checkStudies();
        Dialog shown=PluginPicker.show(this,this::showPlugin);
        picker=shown;
        shown.setOnDismissListener(ignored->{if(picker==shown)picker=null;if(!isDestroyed())watch.soon();});
    }
    private void attachMonitor() {
        if(monitor!=null)monitor.close();
        updates=tree==null?null:new PluginUpdates(this,tree);
        checkedBundles=-30000;refreshBundles();
        monitor=tree==null?null:new SyncMonitor(this,tree,this::refreshSync);
        if(monitor!=null && foreground)monitor.foreground(true);
    }
    @Override public void persisted(Uri uri,String path,int page,String revision) {
        if(vault!=null&&uri.equals(tree))vault.tracker.saved(path);
        if(monitor!=null)monitor.saved(uri,path,page,revision);
    }
    @Override public void sync(){
        if(session.loading()||session.writing())return;
        library.hideKeyboard();syncPanel.show();
    }
    void probeSync(){
        if(monitor==null){syncPanel.hide();choose();return;}
        monitor.roundTrip();checkStudies();
    }
    void syncDetails(boolean visible){
        if(monitor!=null)monitor.details(visible);
        if(visible){session.checkInk(false);checkStudies();refreshSync();}
    }
    void checkSync(){session.checkInk(true);pollSync();}
    void pollSync(){
        if(monitor!=null)monitor.check();
        checkStudies();refreshSync();
    }
    void leftPlugin(){
        if(!isDestroyed()){watch.soon();checkStudies();}
    }
    void pluginSaved(){
        refreshSync();
        if(monitor!=null)monitor.check();
    }
    private void checkStudies(){
        if(lessons==null||checkingLessons||isDestroyed())return;
        checkingLessons=true;StudyStore current=lessons;
        scanner.execute(()->{
            String problem="";
            String old=current.fingerprint();
            try{current.refreshStats();}catch(Exception ex){problem="学习回执暂时无法读取，请检查同步目录。";}
            boolean changed=!old.equals(current.fingerprint());
            String finalMessage=problem;
            runOnUiThread(()->{
                if(isDestroyed()||current!=lessons)return;
                checkingLessons=false;studyIssue=finalMessage;
                if(changed)plugins.updated();
                refreshSync();
            });
        });
    }
    @Override public void updateStatus(){
        if(syncPanel==null||isDestroyed())return;
        if(syncPanel.visible())refreshSync();
        else updateReaderIndicator();
    }
    private void updateReaderIndicator(){
        if(reader==null||!session.active())return;
        ReceiptBook.Stamp stamp=monitor==null?null:monitor.book.records.get(session.path());
        if(stamp!=null&&(!stamp.matchesView(session.revision())||!session.locallySaved()))stamp=null;
        reader.receipt(stamp,monitor==null?"":monitor.issue);
    }
    void refreshSync(){
        if(isDestroyed()||syncPanel==null)return;
        StudyStats stats=lessons==null?null:lessons.stats();
        int tasks=stats==null?0:stats.pending;
        boolean unlinked=monitor!=null&&monitor.missingFolder;
        SyncLabel label=SyncLabel.of(!shelfIssue.isEmpty(),shelfWarning(),unverifiedCopies(),
                !studyIssue.isEmpty()||stats!=null&&(stats.conflicts>0||stats.invalid>0),
                monitor!=null&&!unlinked&&!monitor.issue.isEmpty(),unlinked,
                monitor==null?null:monitor.book,tasks);
        boolean useReport=monitor!=null&&monitor.devices!=null&&!label.alert&&!unlinked
                &&monitor.book.pending()==0&&tasks==0;
        String hint=useReport?monitor.devices.hint(System.currentTimeMillis(),monitor.book.latestSave()):label.text;
        // Empty queues are a snapshot, not a receipt for the last visible stroke.
        boolean ready=!useReport&&label.confirmed;
        library.syncState(hint,label.alert?Ui.GOLD:ready?Ui.GREEN:Ui.SUB,ready);
        updateReaderIndicator();
        syncPanel.display(monitor,session,vault==null?Collections.emptyList():vault.copies,stats,studyIssue);
    }
    @Override public void subjects() {
        if(scanning) {
            pendingSubjects=!session.active();pendingPlugin=null;
            Toast.makeText(this,"学科资料正在整理，请稍候",Toast.LENGTH_SHORT).show();
            return;
        }
        if(session.loading() || session.writing()) return;
        if(vault==null) { choose(); return; }
        library.hideKeyboard();
        if(!session.active()){showPicker();return;}
        if(jumpPanel==null)openJump(vault.subjects.subject(session.path()));
        else if(jumpPanel.folded())jumpPanel.fold(false);
        else closeJump();
    }
    private void openJump(String subject){
        if(!session.active()||jumpPanel!=null)return;
        jumpPanel=new JumpPanel(new Ui(this),reader.paper(),plugins,tree,vault,session,
                this::selectStudy,this::closeJump,subject);
    }
    private void closeJump(){
        pendingJump=null;
        if(jumpPanel!=null){jumpPanel.close();jumpPanel=null;}
    }
    @Override public void readerPage(){
        if(jumpPanel!=null)jumpPanel.pageChanged();
    }
    @Override public void penStarted(){
        if(jumpPanel!=null&&!jumpPanel.folded())jumpPanel.fold(true);
    }
    private void selectStudy(SubjectCatalog.Item item) {
        if(session.loading()||session.writing()||vault==null) return;
        PdfEntry entry=vault.subjects.resolve(item.path);
        if(entry==null) { error("讲义未同步或路径重复\n"+item.path); return; }
        library.rememberScroll();
        previews.clearQueue();
        if(!session.active()) progress.setVisibility(View.VISIBLE);
        watch.stopIndex();
        session.visit(entry,tree,item);
    }
    private void back() {
        if(syncPanel.visible()){syncPanel.hide();return;}
        if(options.visible()){options.hide();return;}
        if(jumpPanel!=null){closeJump();return;}
        if(session.active()) session.back();
        else if(!session.loading()&&!library.up()) finish();
    }
    // Compatibility entry for API 26–32. API 33+ uses the platform dispatcher
    // registered in onCreate, including predictive back on Android 16.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() { back(); }
    @Override protected void onResume() {
        super.onResume();foreground=true;updater.resume();
        watch.attach(tree,true);refreshBundles();
        // A provider may preserve size and timestamps after replacing older
        // files without a revision. Bypass hints once on foreground entry.
        session.checkInk(true);
        checkHandler.removeCallbacks(studyTick);checkHandler.post(studyTick);
        if(monitor!=null)monitor.foreground(true);
    }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if(previews!=null&&level>=TRIM_MEMORY_RUNNING_LOW){previews.trim();plugins.trim();}
    }
    @Override protected void onPause() {
        checkHandler.removeCallbacks(studyTick);watch.attach(tree,false);
        updater.pause();foreground=false;if(monitor!=null)monitor.foreground(false);
        session.pause(); super.onPause();
    }
    @Override protected void onDestroy() {
        if(picker!=null)picker.dismiss();
        checkHandler.removeCallbacks(studyTick);watch.close();
        updater.close();
        if(monitor!=null)monitor.close();
        closeJump();plugins.destroy();scanner.shutdown(); previews.close(); session.close(); super.onDestroy();
    }
}
