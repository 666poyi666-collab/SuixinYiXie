package local.poyi.handnote;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static local.poyi.handnote.Ui.*;

/** GitHub Releases only. The vault has no role in discovering, downloading or installing updates. */
final class AppUpdates {
    private final MainActivity host;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Runnable poll=()->check(false);
    private final String appId,version;
    private final long installed;
    private final PackageInfo self;
    private final ReleaseAccess access; // Legacy removal only. No update request uses it.
    private boolean resumed,busy,destroyed;
    private int generation;
    private LibraryScreen shelf;
    private AlertDialog dialog;
    private GitHubReleases.Offer offer;
    private volatile GitHubReleases.Client client;
    private String status="";
    private long lastCheck;
    private TextView progressLabel;
    private ProgressBar progressBar;
    private static final int REFRESH=30*60*1000;
    private static int flags(){
        return Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
    }
    private static long code(PackageInfo p){
        return Build.VERSION.SDK_INT>=28?p.getLongVersionCode():p.versionCode;
    }
    AppUpdates(MainActivity host){
        this.host=host;access=new ReleaseAccess(host);
        appId=host.getPackageName();
        try{self=host.getPackageManager().getPackageInfo(appId,flags());}
        catch(PackageManager.NameNotFoundException impossible){throw new IllegalStateException(impossible);}
        installed=code(self);version=self.versionName;
    }
    void attach(LibraryScreen view){dismiss();shelf=view;badge();}
    private void dismiss(){
        progressLabel=null;progressBar=null;
        if(dialog!=null){dialog.dismiss();dialog=null;}
    }
    void resume(){
        resumed=true;
        if(isShowing()&&!busy)show();
        if(!busy){
            if(!isShowing()&&(lastCheck==0||SystemClock.elapsedRealtime()-lastCheck>=REFRESH))check(false);
            else later();
        }
    }
    void pause(){resumed=false;main.removeCallbacks(poll);}
    void close(){
        destroyed=true;pause();dismiss();generation++;
        GitHubReleases.Client request=client;
        if(request!=null)request.stop();
        worker.shutdownNow();
    }
    private void later(){
        main.removeCallbacks(poll);
        if(resumed&&!destroyed)main.postDelayed(poll,REFRESH);
    }
    private void badge(){if(shelf!=null)shelf.updateHint(offer==null?null:offer.record.name);}
    void open(){
        if(!host.canUpdate())return;
        if(!busy)check(true);else show();
    }
    private void browser(String url){
        try{host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}
        catch(RuntimeException ex){Toast.makeText(host,"无法打开浏览器，请检查系统浏览器设置。",Toast.LENGTH_LONG).show();}
    }
    private void forget(){
        main.removeCallbacks(poll);offer=null;badge();busy=true;
        worker.execute(()->{
            boolean failed=false;
            try{access.forget();}catch(Exception ex){failed=true;}
            final boolean problem=failed;
            main.post(()->{
                if(destroyed)return;
                busy=false;status=problem?"未能移除本机授权，请在 GitHub 撤销令牌。":"本机授权已移除。可在 GitHub 撤销令牌。";
                show();
            });
        });
    }
    private static String reason(Exception e){
        if(e instanceof GitHubReleases.Problem)return e.getMessage();
        if(e instanceof java.net.SocketTimeoutException)return "GitHub 连接超时，请稍后重试。";
        if(e instanceof IOException&&e.getMessage()!=null&&e.getMessage().matches("[\\p{IsHan}，。、 ]+"))return e.getMessage();
        return "连接或校验失败，请检查网络及 GitHub 发布附件后重试。";
    }
    private void check(boolean manual){
        if(destroyed||!resumed||busy)return;
        main.removeCallbacks(poll);
        if(!manual&&(!host.canUpdate()||isShowing())){later();return;}
        busy=true;int key=++generation;
        status="正在检查 GitHub 发布（含预览版）…";
        if(manual)show();
        worker.execute(()->{
            GitHubReleases.Offer found=null;String message;
            try{
                GitHubReleases.Client api=new GitHubReleases.Client();
                client=api;
                found=GitHubReleases.check(api,appId,version,installed);
                message=found==null?"已是 GitHub 上的最新版本。":"将直接从 GitHub 下载安装包，校验后由系统确认更新。";
            }catch(Exception e){found=null;message=reason(e);}
            finally{client=null;}
            final GitHubReleases.Offer candidate=found;final String info=message;
            main.post(()->{
                if(destroyed||generation!=key)return;
                busy=false;offer=candidate;status=info;lastCheck=SystemClock.elapsedRealtime();badge();later();
                if(isShowing()&&resumed)show();
            });
        });
    }
    private boolean isShowing(){return dialog!=null&&dialog.isShowing();}
    private TextView lines(Ui u,String text,int size,int color){
        TextView t=u.text(text,size,color,false);t.setSingleLine(false);t.setMaxLines(24);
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
        u.add(titles,u.text("当前 "+version+"   ·   GitHub Releases",12,SUB,false),-1,22);
        u.add(header,titles,0,-2);
        u.add(header,u.button(R.drawable.ic_close,"关闭更新",this::dismiss),40,40);
        u.add(box,header,-1,48);u.gap(box,17);
        GitHubReleases.Offer offered=offer;
        if(offered!=null){
            UpdateRecord r=offered.record;
            LinearLayout card=u.col();card.setBackground(u.shape(TINT,15,0));u.pad(card,15,13);
            String label="preview".equals(r.channel)?"预览版":"正式版";
            u.add(card,u.text(label+"  "+r.name+"    "+String.format(Locale.ROOT,"%.1f MB",r.size/1048576.0),17,BLUE,true),-1,29);
            u.gap(card,5);u.add(card,lines(u,r.summary,14,TEXT),-1,-2);
            u.add(box,card,-1,-2);u.gap(box,14);
        }
        TextView hint=lines(u,status.isEmpty()?"直接从 GitHub 获取更新，无需登录。":status,13,SUB);
        u.add(box,hint,-1,-2);u.gap(box,16);
        if(busy){
            progressLabel=hint;
            ProgressBar bar=new ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
            progressBar=bar;
            bar.setIndeterminate(true);u.add(box,bar,-1,9);
        }else{
            if(offered!=null){
                u.add(box,u.primary("从 GitHub 下载并安装",()->install(offered)),-1,45);u.gap(box,8);
            }
            LinearLayout row=u.row();
            TextView web=u.center("GitHub 发布页",14,BLUE,true);
            u.tap(web,TINT,11,()->browser(GitHubReleases.WEB));
            u.add(row,web,0,43);u.gap(row,9);
            u.add(row,u.primary("重新检查",()->check(true)),0,43);
            u.add(box,row,-1,43);
            if(access.connected()){
                u.gap(box,8);
                TextView clear=u.center("移除本机旧版授权",13,SUB,true);
                u.tap(clear,SOFT,11,()->u.showDialog(new AlertDialog.Builder(host)
                    .setTitle("移除旧版授权？")
                    .setMessage("公开更新已无需令牌。只移除设备里的旧凭据，GitHub 上的权限可另行撤销。")
                    .setPositiveButton("移除",(d,i)->forget()).setNegativeButton("取消",null).create(),370));
                u.add(box,clear,-1,41);
            }
        }
        ScrollView scroll=new ScrollView(host);scroll.addView(box,new FrameLayout.LayoutParams(-1,-2));
        dialog=new AlertDialog.Builder(host).setView(scroll).create();
        if(dialog.getWindow()!=null)dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        u.showDialog(dialog,414);
    }
    @SuppressWarnings("deprecation")
    private static Signature[] signers(PackageInfo p){
        if(Build.VERSION.SDK_INT>=28)return p.signingInfo==null?null:p.signingInfo.getApkContentsSigners();
        return p.signatures;
    }
    private File verify(GitHubReleases.Offer offered,int serial)throws Exception{
        UpdateRecord wanted=offered.record;
        File cache=new File(host.getCacheDir(),"verified-updates");
        if(!cache.isDirectory()&&!cache.mkdirs())throw new IOException("无法准备安装，请检查空间。");
        File tmp=File.createTempFile("pending-",".apk",cache);
        try{
            GitHubReleases.Client api=new GitHubReleases.Client();client=api;
            try(FileOutputStream out=new FileOutputStream(tmp)){
                api.download(offered,new FilterOutputStream(out){
                    int received,last=-5;
                    @Override public void write(byte[] b,int off,int len)throws IOException{
                        out.write(b,off,len);received+=len;
                        int percent=(int)(received*100L/wanted.size);
                        if(percent<100&&percent-last<2)return;
                        last=percent;
                        main.post(()->{
                            if(destroyed||serial!=generation||!busy||!isShowing()||progressLabel==null)return;
                            progressBar.setIndeterminate(false);progressBar.setProgress(percent);
                            progressLabel.setText(percent==100?"正在核对版本和签名…":"正在从 GitHub 下载  "+percent+"%");
                        });
                    }
                });out.getFD().sync();
            }finally{client=null;}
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
    private void install(GitHubReleases.Offer wanted){
        if(busy||wanted!=offer||!host.canUpdate())return;
        if(!host.getPackageManager().canRequestPackageInstalls()){
            status="请允许「随心一写」安装应用。返回后再次点下载，安装仍需你确认。";
            show();
            try{host.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+appId)));}
            catch(RuntimeException unsupported){status="请在系统设置中允许「随心一写」安装应用。";show();}
            return;
        }
        busy=true;main.removeCallbacks(poll);status="正在从 GitHub 下载并校验安装包…";show();
        int key=++generation;
        worker.execute(()->{
            File result=null;String issue="";
            try{result=verify(wanted,key);}catch(Exception ex){issue=reason(ex);}
            final File verified=result;final String message=issue;
            main.post(()->{
                if(destroyed||generation!=key)return;
                busy=false;later();
                status=verified==null?message:"校验通过，请在 Android 安装界面确认。";
                if(!resumed||!isShowing()||!host.canUpdate())return;
                if(verified==null){show();return;}
                try{
                    Uri apk=InstallerFiles.getUriForFile(host,appId+".updates",verified);
                    Intent view=new Intent(Intent.ACTION_VIEW).setDataAndType(apk,"application/vnd.android.package-archive");
                    view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    show();host.startActivity(view);
                }catch(RuntimeException ex){status="系统暂时无法打开安装界面，请检查安装权限。";show();}
            });
        });
    }
}
