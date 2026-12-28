package local.poyi.handnote;

import android.content.*;
import android.net.Uri;
import android.os.*;
import java.util.*;
import java.util.concurrent.*;

/** Observer for one granted folder. Disk work is off the UI and ink queues, in save order. */
final class SyncMonitor {
    private static final ExecutorService wire=Executors.newSingleThreadExecutor();
    private static final Handler ui=new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private final VaultFiles files;
    private final String device;
    private final Runnable render;
    private final Runnable poll=()->request(null,null);
    private boolean closed,foreground,wantPoll,busy,details;
    private long generation;
    private int rounds;
    long lastCheck;
    DeviceSnapshot devices;
    private long nextDevices;
    private DeviceSnapshot readDevices(){
        try{
            Uri folder=files.folder("随心一写","设备状态");
            if(folder==null)return null;
            return DeviceSnapshot.parse(files.read(files.child(folder,"电脑.json",false),16384));
        }catch(Exception ignored){return null;}
    }
    ReceiptBook book=new ReceiptBook();
    LinkCheck link;
    String issue="";
    boolean available,waitingToWrite,checkPublished,missingFolder;
    SyncMonitor(Context app,Uri tree,Runnable render) {
        this.render=render;
        files=new VaultFiles(app.getApplicationContext().getContentResolver(),tree);
        String id=UUID.nameUUIDFromBytes(tree.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        prefs=app.getSharedPreferences("receipts-"+id,Context.MODE_PRIVATE);
        device=prefs.getString("client",UUID.randomUUID().toString().replace("-","").substring(0,24));
        prefs.edit().putString("client",device).apply();
    }
    void close(){closed=true;ui.removeCallbacks(poll);}
    void foreground(boolean active){
        foreground=active;ui.removeCallbacks(poll);
        if(active&&!closed)check();
    }
    void details(boolean visible){
        details=visible;
        if(visible)check();
    }
    void check(){rounds=0;request(null,null);}
    void roundTrip(){
        if(closed)return;
        if(link!=null&&link.waiting(System.currentTimeMillis())&&issue.isEmpty()){ check();return; }
        link=LinkCheck.start(System.currentTimeMillis());checkPublished=false;rounds=0;
        request(null,link);render.run();
    }
    boolean checking(){return busy;}
    void saved(Uri tree,String path,int page,String revision){
        if(!files.tree.equals(tree)||revision==null||revision.isEmpty())return;
        ReceiptBook.Stamp stamp=new ReceiptBook.Stamp(path,revision,page,System.currentTimeMillis());
        if(!stamp.valid())return;
        rounds=0;book.put(stamp);waitingToWrite=true;
        if(!closed)render.run();
        request(stamp,null);
    }
    private void request(ReceiptBook.Stamp stamp,LinkCheck manual) {
        ui.removeCallbacks(poll);
        if(stamp==null&&manual==null&&(closed||busy)){wantPoll=!closed;return;}
        wantPoll=false;busy=true;
        long serial=++generation;
        boolean read=details||rounds==0||SystemClock.elapsedRealtime()>=nextDevices;
        DeviceSnapshot previous=devices;
        wire.execute(()->{
            ReceiptBook next=new ReceiptBook();
            LinkCheck check=LinkCheck.restore(prefs.getString("check",null));
            String problem="";
            boolean found=false,missing=false;
            try {
                next=ReceiptBook.parse(prefs.getString("outbox",""));
                next.accept(prefs.getString("verified",""));
                if(stamp!=null){
                    next.put(stamp);
                    if(!prefs.edit().putString("outbox",next.payload()).putBoolean("unsent",true).commit())
                        throw new java.io.IOException("未能暂存回执请求");
                }
                if(manual!=null){
                    check=manual;
                    if(!prefs.edit().putString("check",check.encode()).putBoolean("publishCheck",true).commit())
                        throw new java.io.IOException("未能暂存链路检测");
                }
                boolean send=prefs.getBoolean("unsent",false),test=prefs.getBoolean("publishCheck",false);
                Uri folder=files.reviewFolder(send||test);
                if(folder==null){missing=true;problem="未找到电脑回执目录。请确认两端选中了同一仓库，并已同步 PDF 直写插件。";}
                else{
                    found=true;
                    if(send&&!next.records.isEmpty()){
                        files.request(folder,device,"request",next.payload());
                        prefs.edit().putBoolean("unsent",false).apply();
                    }
                    if(check!=null&&!check.replied()){
                        if(test&&check.waiting(System.currentTimeMillis())){
                            files.request(folder,device,"check",check.request());
                            prefs.edit().putBoolean("publishCheck",false).apply();
                        }
                        check=check.accept(files.read(files.child(folder,device+".reply.json",false),2048),System.currentTimeMillis());
                        if(check.replied())prefs.edit().putString("check",check.encode()).apply();
                    }
                    if(!next.records.isEmpty()){
                        next.accept(files.read(files.child(folder,device+".receipt.json",false),32768),files::inkDigest);
                        String verified=next.confirmations();
                        if(!verified.equals(prefs.getString("verified","")))prefs.edit().putString("verified",verified).apply();
                    }
                }
            } catch(Exception failure){
                problem="暂时无法核对电脑回执，请检查目录权限和同步应用。";
            }
            DeviceSnapshot snapshot=read?readDevices():previous;
            ReceiptBook result=next;String message=problem;boolean ok=found,noFolder=missing;
            boolean waiting=prefs.getBoolean("unsent",false),sent=!prefs.getBoolean("publishCheck",false);
            LinkCheck state=check;
            ui.post(()->{
                if(closed||serial!=generation)return;
                lastCheck=System.currentTimeMillis();book=result;link=state;
                devices=snapshot;
                if(read)nextDevices=SystemClock.elapsedRealtime()+30000;
                checkPublished=sent;waitingToWrite=waiting;
                issue=message;available=ok;missingFolder=noFolder;busy=false;
                render.run();
                if(!foreground)return;
                if(wantPoll)ui.postDelayed(poll,80);
                else if(link!=null&&link.waiting(lastCheck))ui.postDelayed(poll,2200);
                else if(details||!book.records.isEmpty()||waitingToWrite||!issue.isEmpty()){
                    // Late Syncthing deliveries used to be missed after the first 12 attempts.
                    boolean waitingForPc=book.pending()>0||waitingToWrite||!issue.isEmpty();
                    if(waitingForPc||rounds<3||details){
                        long delay=rounds<3?2200:details?6500:rounds<10?12000:45000;
                        rounds=Math.min(12,rounds+1);
                        ui.postDelayed(poll,delay);
                    }else ui.postDelayed(poll,30000);
                }else ui.postDelayed(poll,30000);
            });
        });
    }
}
