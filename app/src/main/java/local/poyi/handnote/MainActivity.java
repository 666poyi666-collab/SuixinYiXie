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
    private ReaderSession session;
    private FrameLayout root;
    private ProgressBar progress;
    private final LibraryModel model=new LibraryModel();
    private VaultIndex vault;
    private StudyStore lessons;
    private boolean checkingLessons;
    private String studyIssue="";
    private SubjectPanel panel;
    private final SubjectPanel.State study=new SubjectPanel.State();
    private Uri tree;
    private AppUpdates updater;
    boolean canUpdate(){
        return !isFinishing()&&!isDestroyed()&&session!=null&&!session.active()&&!session.loading()
                &&!session.hasChanges()&&!session.writing()&&!study.open;
    }
    @Override public void updates(){if(canUpdate()){library.hideKeyboard();updater.open();}}
    private boolean scanning, pendingSubjects;
    private SyncMonitor monitor;
    private SyncCenter syncPanel;
    private boolean foreground;
    private String vaultName="";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=getSharedPreferences("handnote",MODE_PRIVATE);
        previews=new Previews(this);
        session=new ReaderSession(this,prefs,this);
        String saved=prefs.getString("treeUri",null);
        tree=saved==null?null:Uri.parse(saved);
        updater=new AppUpdates(this,tree);
        attachMonitor();
        build();
        if(tree!=null) reload();
        if(Build.VERSION.SDK_INT>=33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
    }
    private void build() {
        boolean reopen=syncPanel!=null && syncPanel.visible();
        if(panel!=null)panel.detach();
        Ui.palette(prefs.getInt("studioTheme",0));
        Ui ui=new Ui(this);
        root=new FrameLayout(this); root.setBackgroundColor(Ui.PAPER);
        if(Build.VERSION.SDK_INT>=30) getWindow().setDecorFitsSystemWindows(false);
        ui.inset(root);
        panel=new SubjectPanel(ui,study,scanner,previews,this::selectStudy,this::sync);
        library=new LibraryScreen(ui,model,prefs,previews,this);
        updater.attach(library);
        reader=session.attach(ui,previews);
        root.addView(library.root,new FrameLayout.LayoutParams(-1,-1));
        root.addView(reader.root,new FrameLayout.LayoutParams(-1,-1));
        root.addView(panel.root,new FrameLayout.LayoutParams(-1,-1));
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
        if(reopen)syncPanel.show();
        refreshSync();
        if(study.open && vault!=null) panel.show(vault.subjects,lessons,session.path(),session.physicalPage(),false);
    }
    private void switchScreen(boolean reading) {
        library.root.setVisibility(reading?View.GONE:View.VISIBLE);
        reader.root.setVisibility(reading?View.VISIBLE:View.GONE);
    }
    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if(!session.active()) library.rememberScroll();
        previews.clearQueue(); build();
    }
    @Override public void choose() {
        if(scanning || session.loading()) return;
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
        tree=selected;updater.change(tree); prefs.edit().putString("treeUri",tree.toString()).apply();
        attachMonitor();
        reload();
    }
    @Override public void reload() {
        if(scanning || session.loading()) return;
        if(tree==null) { choose(); return; }
        vault=null;lessons=null;checkingLessons=false;studyIssue=""; study.reset(); model.populated=false; scanning=true; library.scanning(); previews.clearQueue();
        Uri selected=tree;
        String id=DocumentsContract.getTreeDocumentId(selected);
        vaultName=id.substring(Math.max(id.lastIndexOf('/'),id.lastIndexOf(':'))+1);
        scanner.execute(()->{
            try {
                VaultIndex next=new VaultIndex(getContentResolver(),selected);
                List<PdfEntry> result=next.scan();
                runOnUiThread(()->{
                    if(isDestroyed()) return;
                    model.replace(result,prefs.getAll()); library.data(vaultName);
                    library.status("正在整理学科资料");
                });
                next.indexSubjects();
                StudyStore prepared=new StudyStore(getContentResolver(),selected,next,getNoBackupFilesDir());
                prepared.load();
                runOnUiThread(()->{
                    if(isDestroyed()) return;
                    scanning=false; vault=next;lessons=prepared; library.status(result.size()+" 份讲义");
                    refreshSync();
                    if(pendingSubjects && !session.active() && !isFinishing()) {pendingSubjects=false;subjects();}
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
        pendingSubjects=false; library.rememberScroll(); library.hideKeyboard(); previews.clearQueue();
        progress.setVisibility(View.VISIBLE); session.open(entry,tree);
    }
    @Override public void error(String message) {
        progress.setVisibility(View.GONE);
        new AlertDialog.Builder(this).setTitle(R.string.app_name).setMessage(message).setPositiveButton("知道了",null).show();
    }
    @Override public void opened() {
        progress.setVisibility(View.GONE); switchScreen(true);refreshSync();
    }
    @Override public void library() {
        previews.clearQueue();refreshSync();
        String id=prefs.getString("lastId","");
        model.times.put(id,prefs.getLong("at:"+id,1L));
        switchScreen(false); library.refresh(); library.restoreScroll();
    }
    @Override public void theme(int choice) {
        if(session.active()||session.loading())return;
        library.rememberScroll();
        prefs.edit().putInt("studioTheme",choice).apply();build();
    }
    @Override public void subject(String subject) {
        study.initialized=false;study.subject=subject;study.query="";study.kind="全部";study.position=0;
        subjects();
    }
    private void attachMonitor() {
        if(monitor!=null)monitor.close();
        monitor=tree==null?null:new SyncMonitor(this,tree,this::refreshSync);
        if(monitor!=null && foreground)monitor.foreground(true);
    }
    @Override public void persisted(Uri uri,String path,int page,String revision) {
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
    void checkSync(){
        if(monitor!=null)monitor.check();
        checkStudies();refreshSync();
    }
    private void checkStudies(){
        if(lessons==null||checkingLessons||isDestroyed())return;
        checkingLessons=true;StudyStore current=lessons;
        scanner.execute(()->{
            String problem="";
            try{current.refreshStats();}catch(Exception ex){problem="学习回执暂时无法读取，请检查同步目录。";}
            String finalMessage=problem;
            runOnUiThread(()->{
                if(isDestroyed()||current!=lessons)return;
                checkingLessons=false;studyIssue=finalMessage;refreshSync();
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
        if(stamp!=null&&(!stamp.revision.equals(session.revision())||!"已保存".equals(session.status())))stamp=null;
        reader.receipt(stamp,monitor==null?"":monitor.issue);
    }
    private void refreshSync(){
        if(isDestroyed()||syncPanel==null)return;
        StudyStats stats=lessons==null?null:lessons.stats();
        int tasks=stats==null?0:stats.pending;
        int pending=monitor==null?tasks:tasks+monitor.book.pending();
        boolean alert=stats!=null&&(stats.conflicts>0||stats.invalid>0);
        boolean confirmed=monitor!=null&&monitor.issue.isEmpty()&&pending==0&&!monitor.book.records.isEmpty();
        library.syncState(alert?"待核对":pending>0?pending+" 待确认":confirmed?"电脑已收":"同步中心",
                alert||pending>0?Ui.GOLD:confirmed?Ui.GREEN:Ui.SUB,confirmed&&!alert);
        updateReaderIndicator();
        syncPanel.display(monitor,session,vault==null?Collections.emptyList():vault.copies,stats,studyIssue);
    }
    @Override public void subjects() {
        if(scanning) {
            pendingSubjects=!session.active();
            Toast.makeText(this,"学科资料正在整理，请稍候",Toast.LENGTH_SHORT).show();
            return;
        }
        if(session.loading() || session.writing()) return;
        if(vault==null) { choose(); return; }
        library.hideKeyboard();
        panel.show(vault.subjects,lessons,session.path(),session.physicalPage(),true);
    }
    private void selectStudy(SubjectCatalog.Item item) {
        if(session.loading()||session.writing()||vault==null) return;
        PdfEntry entry=vault.subjects.resolve(item.path);
        if(entry==null) { error("讲义未同步或路径重复\n"+item.path); return; }
        library.rememberScroll();
        previews.clearQueue();
        if(!session.active()) progress.setVisibility(View.VISIBLE);
        session.visit(entry,tree,item);
    }
    private void back() {
        if(syncPanel.visible()){syncPanel.hide();return;}
        if(study.open) { panel.back(); return; }
        if(session.active()) session.back();
        else if(!session.loading()) finish();
    }
    // Compatibility entry for API 26–32. API 33+ uses the platform dispatcher
    // registered in onCreate, including predictive back on Android 16.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() { back(); }
    @Override protected void onResume() {
        super.onResume();foreground=true;updater.resume();
        if(monitor!=null)monitor.foreground(true);
    }
    @Override protected void onPause() {
        updater.pause();foreground=false;if(monitor!=null)monitor.foreground(false);
        panel.pause();session.pause(); super.onPause();
    }
    @Override protected void onDestroy() {
        updater.close();
        if(monitor!=null)monitor.close();
        panel.detach();scanner.shutdown(); previews.close(); session.close(); super.onDestroy();
    }
}
