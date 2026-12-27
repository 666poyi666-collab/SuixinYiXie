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
    private Uri tree;
    private boolean scanning;
    private String vaultName="";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=getSharedPreferences("handnote",MODE_PRIVATE);
        previews=new Previews(this);
        session=new ReaderSession(this,prefs,this);
        String saved=prefs.getString("treeUri",null);
        tree=saved==null?null:Uri.parse(saved);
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
        library=new LibraryScreen(ui,model,prefs,previews,this);
        reader=session.attach(ui,previews);
        root.addView(library.root,new FrameLayout.LayoutParams(-1,-1));
        root.addView(reader.root,new FrameLayout.LayoutParams(-1,-1));
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        root.addView(progress,new FrameLayout.LayoutParams(-1,ui.d(5),Gravity.TOP));
        progress.setVisibility(session.loading()?View.VISIBLE:View.GONE);
        if(scanning) library.scanning();
        else if(model.populated) library.data(vaultName);
        switchScreen(session.active());
        setContentView(root);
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
        int flags=data.getFlags()&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try { getContentResolver().takePersistableUriPermission(selected,flags); }
        catch(SecurityException e) { error("请重新授权讲义目录"); return; }
        tree=selected; prefs.edit().putString("treeUri",tree.toString()).apply();
        reload();
    }
    @Override public void reload() {
        if(scanning || session.loading()) return;
        if(tree==null) { choose(); return; }
        model.populated=false; scanning=true; library.scanning(); previews.clearQueue();
        Uri selected=tree;
        String id=DocumentsContract.getTreeDocumentId(selected);
        vaultName=id.substring(Math.max(id.lastIndexOf('/'),id.lastIndexOf(':'))+1);
        scanner.execute(()->{
            try {
                List<PdfEntry> result=new VaultIndex(getContentResolver(),selected).scan();
                runOnUiThread(()->{
                    if(isDestroyed()) return;
                    scanning=false; model.replace(result,prefs.getAll()); library.data(vaultName);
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
        if(scanning || session.loading() || session.active()) return;
        library.rememberScroll(); library.hideKeyboard(); previews.clearQueue();
        progress.setVisibility(View.VISIBLE); session.open(entry,tree);
    }
    @Override public void error(String message) {
        progress.setVisibility(View.GONE);
        new AlertDialog.Builder(this).setTitle("HandNote").setMessage(message).setPositiveButton("知道了",null).show();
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
    private void back() {
        if(session.active()) session.back();
        else if(!session.loading()) finish();
    }
    @Override public void onBackPressed() { back(); }
    @Override protected void onPause() { session.save(); super.onPause(); }
    @Override protected void onDestroy() {
        scanner.shutdownNow(); previews.close(); session.close(); super.onDestroy();
    }
}
