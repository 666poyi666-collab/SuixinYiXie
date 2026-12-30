package local.poyi.handnote;

import android.content.Context;
import android.content.Intent;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import static local.poyi.handnote.R.drawable.*;
import static local.poyi.handnote.Ui.*;

/** Per-file receipts, explicit link checks and study imports have different meanings. */
final class SyncCenter {
    final FrameLayout root;
    private final Ui u;
    private final LinearLayout sheet,body;
    private final ScrollView scroll;
    private final MainActivity main;
    private final TextView probe;
    private int segment;
    private boolean showing,studyScheduled;
    private final SimpleDateFormat clock=new SimpleDateFormat("MM/dd  HH:mm",Locale.CHINA);
    private final SimpleDateFormat stamp=new SimpleDateFormat("HH:mm:ss",Locale.CHINA);
    private final Runnable check=this::checkAgain;
    static Intent launchIntent(Context context) {
        for(String name:new String[]{"com.github.catfriend1.syncthingfork","com.github.catfriend1.syncthingandroid","com.nutomic.syncthingandroid"}){
            Intent intent=context.getPackageManager().getLaunchIntentForPackage(name);
            if(intent!=null)return intent;
        }
        return null;
    }
    static void launch(Context context) {
        try {
            Intent target=launchIntent(context);
            if(target!=null){context.startActivity(target);return;}
        }catch(RuntimeException ignored){}
        Toast.makeText(context,"暂时无法启动同步应用",Toast.LENGTH_SHORT).show();
    }
    SyncCenter(Ui u,MainActivity main){
        this.u=u;this.main=main;
        root=new FrameLayout(u.c);root.setBackgroundColor(0x42101c32);root.setVisibility(View.GONE);
        root.setOnClickListener(v->hide());
        sheet=u.col();sheet.setClickable(true);sheet.setBackgroundColor(PAPER);
        sheet.setElevation(u.d(14));
        root.addView(sheet,new FrameLayout.LayoutParams(u.d(Math.min(Math.max(320,u.width-24),460)),-1,Gravity.END));
        LinearLayout title=u.row();title.setPadding(u.d(21),0,u.d(10),0);
        u.add(title,u.icon(ic_cloud,BLUE,0),24,24);u.gap(title,9);
        u.add(title,u.text("同步中心",19,TEXT,true),0,-1);
        u.add(title,u.button(ic_sync,"刷新笔迹和回执",main::checkSync),41,41);
        u.add(title,u.button(ic_close,"关闭同步中心",this::hide),41,41);
        u.add(sheet,title,-1,58);
        scroll=new ScrollView(u.c);scroll.setVerticalScrollBarEnabled(false);
        body=u.col();u.pad(body,20,1);scroll.addView(body);
        u.add(sheet,scroll,-1,0);
        LinearLayout foot=u.row();u.pad(foot,20,8);
        Intent launch=launchIntent(u.c);
        if(launch!=null){
            TextView open=u.center("打开 Syncthing",13,BLUE,true);u.tap(open,TINT,13,()->{
                try{u.c.startActivity(launch);}catch(RuntimeException ex){Toast.makeText(u.c,"暂时无法启动同步应用",Toast.LENGTH_SHORT).show();}
            });
            u.add(foot,open,0,42);u.gap(foot,10);
        }
        probe=u.primary("检测电脑连接",main::probeSync);u.add(foot,probe,0,42);
        u.divider(sheet,false);u.add(sheet,foot,-1,62);
    }
    private void checkAgain(){studyScheduled=false;if(showing&&root.isAttachedToWindow())main.pollSync();}
    void hide(){main.syncDetails(false);showing=false;studyScheduled=false;root.removeCallbacks(check);root.setVisibility(View.GONE);}
    boolean visible(){return showing;}
    void show(){
        showing=true;segment=0;root.setVisibility(View.VISIBLE);scroll.scrollTo(0,0);
        sheet.setTranslationX(u.d(28));sheet.setAlpha(.7f);
        sheet.animate().alpha(1).translationX(0).setDuration(200).start();main.syncDetails(true);
    }
    private TextView line(String value,int size,int color,boolean bold) {
        TextView label=u.text(value,size,color,bold);
        label.setMaxLines(4);label.setLineSpacing(u.d(2),1.04f);
        return label;
    }
    private void caption(String value){
        TextView label=line(value,12,SUB,false);u.pad(label,1,5);u.add(body,label,-1,-2);
    }
    private LinearLayout row(int icon,String name,String detail,String tag,int tone){
        LinearLayout row=u.row();u.pad(row,0,9);
        ImageView badge=u.icon(icon,tone,8);
        badge.setBackground(u.shape(blend(PAPER,tone,dark?.16f:.075f),11,0));
        u.add(row,badge,35,35);u.gap(row,11);
        LinearLayout text=u.col();
        TextView title=u.text(name,14,TEXT,true);
        u.add(text,title,-1,22);
        if(!detail.isEmpty()){
            u.gap(text,2);u.add(text,line(detail,12,SUB,false),-1,-2);
        }
        u.add(row,text,0,-2);
        if(!tag.isEmpty()){
            u.gap(row,6);u.add(row,u.text(tag,12,tone,true),-2,26);
        }
        u.add(body,row,-1,-2);return row;
    }
    private void section(String name,String count){
        u.gap(body,14);
        LinearLayout head=u.row();
        u.add(head,u.text(name,15,TEXT,true),0,-1);
        u.add(head,u.text(count,12,FAINT,false),-2,-1);u.add(body,head,-1,30);
    }
    private void message(String title,String detail){
        u.showDialog(new android.app.AlertDialog.Builder(u.c).setTitle(title)
                .setMessage(detail).setPositiveButton("关闭",null).create(),408);
    }
    private void devices(SyncMonitor sync,StudyStats stats){
        if(sync==null)return;
        DeviceSnapshot d=sync.devices;
        if(d==null){
            section("三端同步","等待电脑报告");
            caption("保持电脑 Obsidian 和两端同步应用运行。收到设备报告后，这里会分开显示电脑、华为和联想。");
            return;
        }
        boolean expired=d.stale(System.currentTimeMillis());
        boolean older=d.predates(sync.book.latestSave());
        boolean stale=expired||older;
        section("设备收件",(expired?clock:stamp).format(new Date(d.at))+(stale?" · 上次记录":" · 电脑报告"));
        int local=DeviceSnapshot.device(android.os.Build.BRAND,android.os.Build.MANUFACTURER);
        for(int i=0;i<3;i++){
            DeviceSnapshot.Device dev=d.rows[i];
            String name=DeviceSnapshot.NAMES[i]+(i==local?" · 本机":"");
            String tag=dev.label(stale);
            int tone=!stale&&(dev.outstanding()>0||"error".equals(dev.state))?GOLD:SUB;
            String detail=dev.outstanding()==0?"":dev.detail();
            if(!detail.isEmpty()&&(stale||!"online".equals(dev.state)))detail="上次记录  ·  "+detail;
            LinearLayout item=row(i==0?ic_device:ic_tablet,name,detail,tag,tone);
            String seen=dev.seen>0?clock.format(new Date(dev.seen)):"尚无记录";
            String extra=dev.other<0?"":("\n其他文件 "+dev.other+" 项，页面缓存 "+dev.cache+" 项。");
            u.tap(item,0,10,()->message(name,"电脑核对时间  "+clock.format(new Date(d.at))+
                "\n最近联机  "+seen+"\n当时状态  "+dev.label(false)+"\n\n"+dev.detail()+extra+
                "\n\n只反映已入索引的文件。离线后的新改动、未提交草稿和正式导入需另行核实。"));
        }
        if(expired)caption("报告已过期，请确认 Syncthing 与电脑 Obsidian 正在运行。");
        else if(older)caption("报告早于本机最近一次保存，正在等待新报告。");
        else caption("只统计报告中的讲义、笔迹和学习进度。换设备前请核对最后一笔。");
        if(!stale&&stats!=null&&!stats.latest.isEmpty()){
            String reached=d.arrivals(stats.latest);
            String topic=Subjects.index(stats.subject)>=0?stats.subject:"学习";
            caption("最近提交  ·  "+topic+" "+clock.format(new Date(stats.latestTime))+
                    (reached.isEmpty()?"  ·  等待设备回报":"  ·  已到"+reached));
        }
        u.gap(body,5);u.divider(body,false);
    }
    private void summary(SyncMonitor sync,ReaderSession session,ReceiptBook records){
        int pending=records.pending(),total=records.records.size(),diff=records.different();
        String title,description;
        int tone=BLUE,icon=ic_cloud;
        if(sync==null){
            title="先选择讲义库";description="选择与电脑共享的文件夹，才能核对笔迹。";
        }else if(session.active()&&!session.locallySaved()){
            title=session.status().isEmpty()?"正在保存本机笔迹":session.status();
            if(session.refreshPending())description="正在保留原画面。可点右上角刷新，读到新内容后再继续写。";
            else if(session.readOnly())description="可查看旧笔迹，当前讲义不会写回。";
            else description="等本机保存完成后再换设备。";
            tone=GOLD;icon=ic_clock;
        }else if(!sync.issue.isEmpty()){
            title=sync.missingFolder?"未接入电脑回执":"暂时读不到回执";
            description=sync.issue;tone=GOLD;icon=ic_alert;
        }else if(sync.waitingToWrite){
            title="本机已保存";description="正在写入电脑确认请求。";icon=ic_clock;
        }else if(diff>0){
            title=diff+" 份笔迹需要核对";tone=GOLD;icon=ic_alert;
            description="电脑记录的版本与本机尚未核对一致。请先等传输完成，保留两端文件。";
        }else if(pending>0){
            title="本机已保存";icon=ic_clock;
            description=pending+" 份笔迹在等电脑确认。请保持两端同步和电脑 Obsidian 运行。";
        }else if(total>0){
            tone=GREEN;icon=ic_cloud_check;
            title=records.aligned()>0?"近期笔迹已核实":"电脑已收到笔迹";
            if(records.aligned()==0)description="最近 "+total+" 份笔迹均有对应的电脑回执。";
            else if(records.aligned()==total)description="最近 "+total+" 份笔迹与电脑上的文件内容一致。";
            else description="电脑收到 "+(total-records.aligned())+" 份，另有 "+records.aligned()+" 份与电脑内容一致。";
        }else if(sync.lastCheck==0){
            title="正在检查笔迹";description="正在读取本机保存记录和电脑回执。";
        }else{
            title="暂无笔迹待确认";description="在这台平板保存笔迹后，可在这里查看电脑是否收到。";
        }
        LinearLayout panel=u.row();panel.setBackground(u.shape(blend(PAPER,tone,dark?.16f:.075f),16,0));
        u.pad(panel,15,16);u.add(panel,u.icon(icon,tone,2),31,31);u.gap(panel,12);
        LinearLayout text=u.col();u.add(text,line(title,18,tone,true),-1,-2);u.gap(text,5);
        u.add(text,line(description,13,SUB,false),-1,-2);
        u.add(panel,text,0,-2);u.add(body,panel,-1,-2);u.gap(body,3);
    }
    private void recent(SyncMonitor sync,ReaderSession session,ReceiptBook records){
        String path=session.path();
        ReceiptBook.Stamp active=records.records.get(path);
        boolean dirty=session.active()&&!session.locallySaved();
        boolean separate=!path.isEmpty()&&(active==null||dirty||!active.matchesView(session.revision()));
        if(records.records.isEmpty()&&!separate)return;
        section("最近笔迹",sync!=null&&sync.lastCheck>0?stamp.format(new Date(sync.lastCheck))+" 核对":"");
        if(separate){
            String label="暂无本版回执";
            if(session.refreshPending())label="刷新待重试";
            else if(session.readOnly())label="旧版只读";
            else if(dirty)label=session.status().contains("失败")?"保存失败":"本机处理中";
            row(ic_page,path.substring(path.lastIndexOf('/')+1),"当前讲义 · 第 "+session.physicalPage()+" 页",
                    label,dirty?GOLD:SUB);
        }
        ArrayList<ReceiptBook.Stamp> list=new ArrayList<>(records.records.values());
        Collections.reverse(list);
        if(active!=null&&!separate){list.remove(active);list.add(0,active);}
        for(ReceiptBook.Stamp s:list){
            boolean current=s==active&&!separate;
            String name=s.path.substring(s.path.lastIndexOf('/')+1);
            String detail=s.aligned?"两端当前文件内容相同":s.current!=null?"电脑已有另一版本":
                    "第 "+s.page+" 页 · "+clock.format(new Date(s.savedAt));
            if(s==active&&separate)detail="上次保存 · "+detail;
            if(current)detail="当前讲义 · "+detail;
            int tone=s.resolved()?GREEN:s.current!=null?GOLD:SUB;
            LinearLayout item=row(s.resolved()?ic_check:s.current!=null?ic_alert:ic_clock,name,detail,s.label(),tone);
            u.tap(item,0,9,()->{
                String info=s.path+"\n\n本机保存  "+clock.format(new Date(s.savedAt))+"  ·  第 "+s.page+" 页"+
                        "\n保存版本  "+s.revision.substring(0,8);
                if(s.confirmed())info+="\n电脑确认  "+clock.format(new Date(s.confirmedAt));
                if(s.current!=null)info+="\n电脑现版  "+s.current.substring(0,8)+"\n\n"+(s.aligned?
                        "平板与电脑现版的文件摘要一致。此次核对只适用于现版。":
                        "平板尚未核实这份电脑版本。请先核对同步进度，保留原件和副本。");
                else if(!s.confirmed())info+="\n等待对应版本的电脑回执。";
                message("笔迹详情",info);
            });
        }
        u.gap(body,6);
    }
    private void connection(SyncMonitor sync){
        if(sync==null){probe.setText("选择讲义库");probe.setEnabled(true);probe.setAlpha(1);return;}
        LinkCheck link=sync.link;
        boolean waiting=link!=null&&link.waiting(System.currentTimeMillis())&&sync.issue.isEmpty();
        boolean answered=link!=null&&link.replied();
        String info=waiting?(sync.checkPublished?"请求已发出，等待回应":"正在写入检测请求"):
            answered?"上次回应 "+clock.format(new Date(link.seenAt))+"  ·  往返 "+
                    String.format(Locale.CHINA,"%.1f",Math.max(0,link.seenAt-link.sentAt)/1000.)+" 秒":
            link==null?"通过共享目录检测往返，不发送笔迹。":"上次没有收到回应。请检查两端 Syncthing 和电脑插件。";
        probe.setText(waiting?"正在检测…":"检测电脑连接");
        probe.setEnabled(!waiting);probe.setAlpha(waiting?.55f:1);
        if(waiting||segment==3||link!=null&&!answered)
            row(ic_device,"连接检测",info,waiting?"检测中":answered?"已回应":link==null?"":"未回应",
                    waiting?BLUE:answered?GREEN:link==null?SUB:GOLD);
    }
    private void copies(List<String> copies){
        for(String alert:main.shelfAlerts())row(ic_folder,"移动或配对",alert,"待核对",GOLD);
        for(String f:copies){
            CopyReview.Result result=main.review(f);
            String normal=CopyReview.original(f);
            boolean covered=result!=null&&result.covered();
            String detail=result==null?"文件缺失、过大或格式暂不可比，请保留并核对":result.detail();
            String type=f.contains("sync-conflict-")?"冲突副本":"恢复副本";
            LinearLayout item=row(ic_copy,normal.substring(normal.lastIndexOf('/')+1),type+" · "+detail,
                    covered?"已包含":result==null?"未核实":"有差异",covered?SUB:GOLD);
            u.tap(item,0,10,()->message(type,f+"\n\n"+detail+"。\n这里只比较本机的笔迹和副本。"));
        }
        if(copies.isEmpty()&&main.shelfAlerts().isEmpty())caption("没有发现冲突副本或恢复副本。");
    }
    private void study(StudyStats stats,String issue){
        if(!issue.isEmpty())caption(issue);
        if(stats==null){caption("等待学科资料载入。");return;}
        row(ic_tablet,"已提交","仅统计提交过的学习操作",stats.total+" 条",SUB);
        row(ic_clock,"等电脑收件","",stats.pending+" 条",stats.pending>0?GOLD:SUB);
        row(ic_device,"已收件",stats.applied+" 条已导入",stats.received+" 条",GREEN);
        if(stats.conflicts>0||stats.invalid>0)
            row(ic_alert,"需要核对","冲突 "+stats.conflicts+" 条，异常 "+stats.invalid+" 条","已保留",GOLD);
        caption("在电脑 Obsidian 里选「核对并导入已收记录」，查看内容和排期。");
    }
    private void expand(int id,int icon,String label,String tag,int color,Runnable show){
        LinearLayout item=row(icon,label,"",tag,color);
        u.gap(item,4);ImageView arrow=u.icon(ic_right,SUB,1);
        if(segment==id)arrow.setRotation(90);
        u.add(item,arrow,17,17);
        u.tap(item,0,10,()->{segment=segment==id?0:id;main.refreshSync();});
        if(segment==id)show.run();
    }
    void display(SyncMonitor sync,ReaderSession session,List<String> copies,StudyStats stats,String studyIssue){
        if(!showing)return;
        if(stats!=null&&stats.pending>0&&!studyScheduled)studyScheduled=root.postDelayed(check,16000);
        int scrollY=scroll.getScrollY();
        body.removeAllViews();
        ReceiptBook records=sync==null?new ReceiptBook():sync.book;
        if(sync==null||sync.devices==null||!sync.issue.isEmpty()||sync.waitingToWrite||records.pending()>0||
                session.active()&&!session.locallySaved())summary(sync,session,records);
        devices(sync,stats);
        recent(sync,session,records);
        u.divider(body,false);connection(sync);
        int unresolved=main.unverifiedCopies()+main.shelfAlerts().size();
        expand(1,ic_copy,"笔迹副本",unresolved>0?unresolved+" 份待查":copies.isEmpty()?"无异常":copies.size()+" 份已包含",
                unresolved>0?GOLD:SUB,()->copies(copies));
        boolean issue=!studyIssue.isEmpty()||stats!=null&&(stats.conflicts>0||stats.invalid>0);
        expand(2,ic_subject,"学习记录",issue?"需核对":stats==null?"读取中":stats.pending>0?stats.pending+" 条等收件":
                stats.total==0?"暂无提交":"已收件",issue?GOLD:SUB,()->study(stats,studyIssue));
        expand(3,ic_folder,"目录与服务",main.shelfWarning()?"检查目录":"详情",main.shelfWarning()?GOLD:SUB,()->{
            LinearLayout shelf=row(ic_folder,"书库目录",main.shelfReport(),session.active()?"回书库刷新":"检查",BLUE);
            u.tap(shelf,0,10,main::inspectShelf);
            if(sync!=null&&sync.link!=null&&sync.link.replied())
                row(ic_device,"批改服务","上次检测时的状态",sync.link.ready?"当时就绪":"未连接",SUB);
            caption("笔迹仅显示这台平板最近保存的 8 份讲义。文件传输进度请在 Syncthing 查看。");
        });
        u.gap(body,18);scroll.post(()->scroll.scrollTo(0,scrollY));
    }
}
