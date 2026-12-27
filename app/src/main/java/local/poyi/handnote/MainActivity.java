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
    private String vaultName="";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=getSharedPreferences("handnote",MODE_PRIVATE);
        previews=new Previews(this);
        session=new ReaderSession(this,prefs,this);
        String saved=prefs.getString("treeUri",null);
        tree=saved==null?null:Uri.parse(saved);
        updater=new AppUpdates(this,tree);
        build();
        if(tree!=null) reload();
        if(Build.VERSION.SDK_INT>=33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
    }
    private void build() {
        Ui ui=new Ui(this);
        root=new FrameLayout(this); root.setBackgroundColor(Ui.PAPER);
        if(Build.VERSION.SDK_INT>=30) getWindow().setDecorFitsSystemWindows(false);
        ui.inset(root);
        panel=new SubjectPanel(ui,study,this::selectStudy);
        library=new LibraryScreen(ui,model,prefs,previews,this);
        updater.attach(library);
        reader=session.attach(ui,previews);
        root.addView(library.root,new FrameLayout.LayoutParams(-1,-1));
        root.addView(reader.root,new FrameLayout.LayoutParams(-1,-1));
        root.addView(panel.root,new FrameLayout.LayoutParams(-1,-1));
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        root.addView(progress,new FrameLayout.LayoutParams(-1,ui.d(5),Gravity.TOP));
        progress.setVisibility(session.loading()?View.VISIBLE:View.GONE);
        if(scanning && !model.populated) library.scanning();
        else if(model.populated) library.data(vaultName);
        switchScreen(session.active());
        setContentView(root);
        if(study.open && vault!=null) panel.show(vault.subjects,session.path(),session.physicalPage(),false);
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
        reload();
    }
    @Override public void reload() {
        if(scanning || session.loading()) return;
        if(tree==null) { choose(); return; }
        vault=null; study.reset(); model.populated=false; scanning=true; library.scanning(); previews.clearQueue();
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
                runOnUiThread(()->{
                    if(isDestroyed()) return;
                    scanning=false; vault=next; library.status(result.size()+" 份讲义");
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
        progress.setVisibility(View.GONE); switchScreen(true);
    }
    @Override public void library() {
        previews.clearQueue();
        String id=prefs.getString("lastId","");
        model.times.put(id,prefs.getLong("at:"+id,1L));
        switchScreen(false); library.refresh(); library.restoreScroll();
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
        panel.show(vault.subjects,session.path(),session.physicalPage(),true);
    }
    private void selectStudy(SubjectCatalog.Item item) {
        if(session.loading()||session.writing()||vault==null) return;
        if(!item.text.isEmpty()) { panel.read(item.title,item.text); return; }
        if(SubjectCatalog.note(item.path)) {
            VaultIndex from=vault;
            scanner.execute(()->{
                try {
                    StudyNote note=new StudyNote(from.text(item.path,512*1024),item.title,item.kind.equals("错题"));
                    runOnUiThread(()->{if(!isDestroyed() && study.open && from==vault) panel.read(note.title,note.prompt,note.answer);});
                } catch(Exception e) { runOnUiThread(()->{if(!isDestroyed()) error(e.getMessage());}); }
            });
            return;
        }
        PdfEntry entry=vault.subjects.resolve(item.path);
        if(entry==null) { error("讲义未同步或路径重复\n"+item.path); return; }
        library.rememberScroll();
        panel.hide(); previews.clearQueue();
        if(!session.active()) progress.setVisibility(View.VISIBLE);
        session.visit(entry,tree,item);
    }
    private void back() {
        if(study.open) { panel.hide(); return; }
        if(session.active()) session.back();
        else if(!session.loading()) finish();
    }
    // Compatibility entry for API 26–32. API 33+ uses the platform dispatcher
    // registered in onCreate, including predictive back on Android 16.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() { back(); }
    @Override protected void onResume() {super.onResume();updater.resume();}
    @Override protected void onPause() { updater.pause();session.pause(); super.onPause(); }
    @Override protected void onDestroy() {
        updater.close();
        scanner.shutdownNow(); previews.close(); session.close(); super.onDestroy();
    }
}
