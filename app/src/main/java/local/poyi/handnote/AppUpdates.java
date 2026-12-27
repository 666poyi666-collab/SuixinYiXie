package local.poyi.handnote;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static local.poyi.handnote.Ui.*;

/** A foreground-only, read-only inbox. Never auto-installs or asks for a network credential. */
final class AppUpdates {
    private final MainActivity host;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Runnable poll=()->check(false);
    private final String appId,version;
    private final long installed;
    private final PackageInfo self;
    private boolean resumed,busy,destroyed;
    private int generation;
    private Uri tree;
    private LibraryScreen shelf;
    private AlertDialog dialog;
    private UpdateRecord record;
    private String status="";
    private boolean ready;
    private static final int REFRESH=90000;
    private static int flags(){
        return Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
    }
    private static long code(PackageInfo p){
        return Build.VERSION.SDK_INT>=28?p.getLongVersionCode():p.versionCode;
    }
    AppUpdates(MainActivity host,Uri tree){
        this.host=host;this.tree=tree;
        appId=host.getPackageName();
        try{self=host.getPackageManager().getPackageInfo(appId,flags());}
        catch(PackageManager.NameNotFoundException impossible){throw new IllegalStateException(impossible);}
        installed=code(self);version=self.versionName;
    }
    void attach(LibraryScreen view){dismiss();shelf=view;badge();}
    private void dismiss(){if(dialog!=null){dialog.dismiss();dialog=null;}}
    void change(Uri folder){
        generation++;busy=false;tree=folder;record=null;ready=false;status="";dismiss();badge();check(false);
    }
    void resume(){resumed=true;check(false);}
    void pause(){resumed=false;main.removeCallbacks(poll);}
    void close(){
        destroyed=true;pause();dismiss();generation++;worker.shutdown();
    }
    private void later(){
        main.removeCallbacks(poll);
        if(resumed&&!destroyed)main.postDelayed(poll,REFRESH);
    }
    private void badge(){if(shelf!=null)shelf.updateHint(record!=null?record.name:null);}
    void open(){
        if(!host.canUpdate())return;
        if(!busy)check(true);
        else show();
    }
    private void check(boolean manual){
        if(destroyed||!resumed||busy)return;
        main.removeCallbacks(poll);
        if(!manual&&!host.canUpdate()){later();return;}
        if(tree==null){
            status="先连接讲义库，应用会从已授权的同步目录接收更新。";
            if(manual)show();
            return;
        }
        busy=true;
        int key=++generation;Uri source=tree;
        if(manual){status="正在检查同步目录…";show();}
        worker.execute(()->{
            UpdateRecord newer=null;String message;boolean complete=false;
            try{
                VaultFiles store=new VaultFiles(host.getContentResolver(),source);
                Uri folder=store.folder(UpdateRecord.FOLDER);
                Uri index=folder==null?null:store.child(folder,UpdateRecord.INDEX,false);
                if(index==null)message="同步目录里还没有版本清单。请检查 Syncthing 是否已连接电脑。";
                else{
                    UpdateRecord found=new UpdateRecord(store.read(index,12288),appId);
                    if(found.newerThan(installed)){
                        newer=found;
                        complete=store.child(folder,found.file,false)!=null;
                        message=complete?"安装前会核对内容和签名。更新时保留原书库与笔迹。":"已收到版本信息，正在等待安装包同步。";
                    }else message="已是当前目录中的最新版本。";
                }
            }catch(Exception problem){message=reason(problem);}
            final String info=message;final UpdateRecord candidate=newer;final boolean available=complete;
            main.post(()->{
                if(destroyed||generation!=key)return;
                busy=false;record=candidate;ready=available;status=info;badge();later();
                if(isShowing()&&resumed)show();
            });
        });
    }
    private static String reason(Exception e){
        return e instanceof IOException && e.getCause() instanceof org.json.JSONException?
            "更新清单无法读取，请等同步完成后重试。":"更新目录暂不可读，请检查目录授权和同步状态。";
    }
    private boolean isShowing(){return dialog!=null&&dialog.isShowing();}
    private TextView lines(Ui u,String text,int size,int color){
        TextView t=u.text(text,size,color,false);t.setSingleLine(false);t.setMaxLines(22);
        t.setEllipsize(null);t.setLineSpacing(u.d(3),1.05f);return t;
    }
    private void show(){
        if(destroyed||!resumed||!host.canUpdate()||host.isFinishing())return;
        dismiss();
        Ui u=new Ui(host);
        LinearLayout box=u.col();box.setBackground(u.shape(PAPER,22,0));u.pad(box,21,19);
        LinearLayout header=u.row();
        u.add(header,u.icon(R.drawable.mark,0,0),43,43);u.gap(header,13);
        LinearLayout titles=u.col();
        u.add(titles,u.text("随心一写",17,TEXT,true),-1,24);
        u.add(titles,u.text("当前版本  "+version,12,SUB,false),-1,22);
        u.add(header,titles,0,-2);
        u.add(header,u.button(R.drawable.ic_close,"关闭更新",this::dismiss),40,40);
        u.add(box,header,-1,48);u.gap(box,17);
        UpdateRecord offered=record;
        if(offered!=null){
            LinearLayout card=u.col();card.setBackground(u.shape(TINT,15,0));u.pad(card,15,13);
            String label="preview".equals(offered.channel)?"预览版":"正式版";
            u.add(card,u.text(label+"  "+offered.name,18,BLUE,true),-1,29);
            u.gap(card,5);
            u.add(card,lines(u,offered.summary,14,TEXT),-1,-2);
            u.gap(card,8);
            u.add(card,u.text(String.format(Locale.ROOT,"%.1f MB   ·   %s",offered.size/1048576.0,ready?"安装包已到达":"等待接收"),12,SUB,false),-1,20);
            u.add(box,card,-1,-2);u.gap(box,14);
        }
        u.add(box,lines(u,status,13,SUB),-1,-2);
        u.gap(box,17);
        LinearLayout row=u.row();
        if(offered!=null&&ready&&!busy){
            TextView check=u.center("重新检查",14,BLUE,true);u.tap(check,SOFT,11,()->check(true));
            u.add(row,check,0,43);u.gap(row,10);
            u.add(row,u.primary("校验并安装",()->install(offered)) ,0,43);
        }else{
            TextView btn=u.primary(busy?"请稍候…":tree==null?"选择仓库":"重新检查",()->{
                if(tree==null){dismiss();host.choose();}else check(true);
            });
            btn.setEnabled(!busy);btn.setAlpha(busy?.55f:1);u.add(row,btn,0,43);
        }
        u.add(box,row,-1,43);
        ScrollView scroll=new ScrollView(host);
        scroll.addView(box,new FrameLayout.LayoutParams(-1,-2));
        dialog=new AlertDialog.Builder(host).setView(scroll).create();
        if(dialog.getWindow()!=null)dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        u.showDialog(dialog,402);
    }
    @SuppressWarnings("deprecation")
    private static Signature[] signers(PackageInfo p){
        if(Build.VERSION.SDK_INT>=28)return p.signingInfo==null?null:p.signingInfo.getApkContentsSigners();
        return p.signatures;
    }
    private File verify(Uri source,UpdateRecord wanted)throws IOException{
        VaultFiles store=new VaultFiles(host.getContentResolver(),source);
        Uri dir=store.folder(UpdateRecord.FOLDER);
        if(dir==null)throw new IOException("更新目录已改变，请重新检查。");
        Uri apk=store.child(dir,wanted.file,false);
        if(apk==null)throw new IOException("安装包还没到达，请稍后检查。");
        File cache=new File(host.getCacheDir(),"verified-updates");
        if(!cache.isDirectory()&&!cache.mkdirs())throw new IOException("无法准备安装，请检查空间。");
        File tmp=File.createTempFile("pending-",".apk",cache);
        try{
            try(InputStream in=store.resolver.openInputStream(apk);FileOutputStream out=new FileOutputStream(tmp)){
                if(in==null)throw new IOException("安装包暂时无法读取。");
                wanted.copyAndVerify(in,out);out.getFD().sync();
            }
            PackageInfo archive=host.getPackageManager().getPackageArchiveInfo(tmp.getAbsolutePath(),flags());
            if(archive==null||!appId.equals(archive.packageName)||!wanted.name.equals(archive.versionName)
                    ||code(archive)!=wanted.code||!wanted.newerThan(installed))
                throw new IOException("应用名称或版本不符，已阻止安装。");
            Signature[] ours=signers(self),theirs=signers(archive);
            if(ours==null||ours.length==0||!Arrays.equals(ours,theirs))
                throw new IOException("安装包与当前应用的签名不一致，已阻止安装。");
            File dest=new File(cache,wanted.file);
            if(!tmp.renameTo(dest))throw new IOException("无法保存安装包，请检查剩余空间。");
            return dest;
        }finally{if(tmp.exists())tmp.delete();}
    }
    private void install(UpdateRecord wanted){
        if(busy||wanted!=record||!ready||!host.canUpdate())return;
        busy=true;main.removeCallbacks(poll);status="正在核对安装包大小、内容、版本和签名…";show();
        int key=++generation;Uri source=tree;
        worker.execute(()->{
            File result=null;String issue="";
            try{result=verify(source,wanted);}
            catch(Exception ex){issue=ex instanceof IOException&&ex.getMessage()!=null&&ex.getMessage().matches("[\\p{IsHan}，。]+")?
                    ex.getMessage():"校验未通过，请重新同步后再试。";}
            final File verified=result;final String message=issue;
            main.post(()->{
                if(destroyed||generation!=key)return;
                busy=false;later();
                status=verified==null?message:"已通过校验。请在系统安装界面确认更新。";
                if(!resumed||!isShowing()||!host.canUpdate())return;
                if(verified==null){show();return;}
                try{
                    if(!host.getPackageManager().canRequestPackageInstalls()){
                        status="已通过校验。请在系统中允许「随心一写」安装应用，返回后再点「校验并安装」。";
                        show();
                        host.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+appId)));
                    }else{
                        Uri apk=InstallerFiles.getUriForFile(host,appId+".updates",verified);
                        Intent view=new Intent(Intent.ACTION_VIEW).setDataAndType(apk,"application/vnd.android.package-archive");
                        view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        show();host.startActivity(view);
                    }
                }catch(RuntimeException ex){status="系统暂时无法打开安装界面，请检查安装权限。";show();}
            });
        });
    }
}
