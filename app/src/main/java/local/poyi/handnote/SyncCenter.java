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
    private boolean showing;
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
        u.add(title,u.button(ic_sync,"刷新回执",main::checkSync),41,41);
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
        }else{
            TextView refresh=u.center("刷新回执",14,BLUE,true);u.tap(refresh,TINT,13,main::checkSync);
            u.add(foot,refresh,0,42);u.gap(foot,10);
        }
        probe=u.primary("检测电脑连接",main::probeSync);u.add(foot,probe,0,42);
        u.divider(sheet,false);u.add(sheet,foot,-1,62);
    }
    private void checkAgain(){if(showing&&root.isAttachedToWindow())main.checkSync();}
    void hide(){showing=false;root.removeCallbacks(check);root.setVisibility(View.GONE);}
    boolean visible(){return showing;}
    void show(){
        showing=true;root.setVisibility(View.VISIBLE);scroll.scrollTo(0,0);
        sheet.setTranslationX(u.d(28));sheet.setAlpha(.7f);
        sheet.animate().alpha(1).translationX(0).setDuration(200).start();main.checkSync();
    }
    private TextView copy(String message,int color){
        TextView view=u.text(message,12,color,false);view.setMaxLines(6);
        view.setLineSpacing(u.d(3),1.02f);return view;
    }
    private LinearLayout item(int icon,String name,String detail,String tag,int color){
        LinearLayout row=u.row();u.pad(row,0,8);
        ImageView badge=u.icon(icon,color,8);badge.setBackground(u.shape(blend(PAPER,color,dark?.19f:.08f),11,0));
        u.add(row,badge,35,35);u.gap(row,10);
        LinearLayout labels=u.col();
        TextView title=u.text(name,14,TEXT,true);title.setTooltipText(name);
        u.add(labels,title,-1,22);
        if(!detail.isEmpty())u.add(labels,copy(detail,SUB),-1,-2);
        u.add(row,labels,0,-2);u.gap(row,7);
        if(!tag.isEmpty())u.add(row,u.text(tag,12,color,true),-2,30);
        return row;
    }
    private void add(View v){u.add(body,v,-1,-2);}
    private void stage(LinearLayout row,int icon,String name,String tag,int tone){
        LinearLayout unit=u.col();unit.setGravity(Gravity.CENTER);
        ImageView badge=u.icon(icon,tone,9);badge.setBackground(u.shape(PAPER,16,0));
        u.add(unit,badge,38,38);u.gap(unit,3);
        u.add(unit,u.center(name,12,TEXT,true),-1,21);
        u.add(unit,u.center(tag,11,tone,false),-1,19);u.add(row,unit,0,-2);
    }
    private void join(LinearLayout row,boolean on){
        LinearLayout box=u.col();u.gap(box,18);
        View track=new View(u.c);track.setBackgroundColor(on?blend(PAPER,GREEN,.53f):blend(PAPER,SUB,.21f));
        u.add(box,track,-1,2);u.add(row,box,24,78);
    }
    private void connection(SyncMonitor sync,String issue){
        LinkCheck link=sync==null?null:sync.link;
        boolean answered=link!=null&&link.replied();
        boolean waiting=link!=null&&link.waiting(System.currentTimeMillis())&&issue.isEmpty();
        boolean ready=answered&&link.ready;
        String title=sync==null?"还未选择仓库":!issue.isEmpty()?"回执暂不可用":
                waiting?"已发起检测，等待电脑回应":answered?"上次检测已收到电脑回应":link!=null?"尚未收到检测回执":"检查电脑连接";
        String sub=sync==null?"选择与电脑同步的讲义目录":!issue.isEmpty()?issue:waiting?
                (sync.checkPublished?"检测请求已写入同步目录":"正在写入检测请求"):
                answered?"上次检测  "+clock.format(new Date(link.seenAt))+"  ·  往返 "+
                        String.format(Locale.CHINA,"%.1f",Math.max(0,link.seenAt-link.sentAt)/1000.)+" 秒":
                link!=null?"检查两端 Syncthing 和电脑 Obsidian，可稍后重试。":"通过同步目录发送一条检测请求，不含笔迹。";
        probe.setText(sync==null?"选择仓库":waiting?"正在检测…":answered?"再次检测":"检测电脑连接");
        probe.setEnabled(!waiting);probe.setAlpha(waiting?.55f:1);
        int tone=answered?GREEN:waiting||link!=null||!issue.isEmpty()?GOLD:BLUE;
        LinearLayout hero=u.col();u.pad(hero,15,13);
        hero.setBackground(u.shape(blend(PAPER,tone,dark?.13f:.065f),18,0));
        u.add(hero,u.text(title,17,TEXT,true),-1,26);u.gap(hero,3);
        u.add(hero,copy(sub,SUB),-1,-2);
        u.gap(hero,13);
        LinearLayout flow=u.row();
        stage(flow,ic_tablet,"本机",sync==null?"未选择":"已授权",sync==null?SUB:BLUE);
        boolean folder=sync!=null&&sync.available;
        join(flow,folder);stage(flow,ic_folder,"同步目录",folder?"可访问":"待检查",folder?GREEN:SUB);
        join(flow,answered);stage(flow,ic_device,"电脑端",answered?"已响应":waiting?"等待中":"未确认",answered?GREEN:SUB);
        join(flow,ready);stage(flow,ic_cloud_check,"批改服务",ready?"当时就绪":answered?"当时未连接":"未确认",ready?GREEN:SUB);
        u.add(hero,flow,-1,82);add(hero);u.gap(body,10);
    }
    void display(SyncMonitor sync,ReaderSession session,List<String> copies,StudyStats stats,String studyIssue){
        if(!showing)return;
        root.removeCallbacks(check);
        if(stats!=null&&stats.pending>0)root.postDelayed(check,16000);
        int scrollY=scroll.getScrollY();
        body.removeAllViews();
        ReceiptBook records=sync==null?new ReceiptBook():sync.book;
        int pending=records.pending(),size=records.records.size();
        String path=session.path(),status=session.status();
        boolean edit=session.active()&&(session.hasChanges()||!"已保存".equals(status));
        connection(sync,sync==null?"":sync.issue);
        LinearLayout shelf=item(ic_folder,"书库目录",main.shelfReport(),session.active()?"回书库后更新":"检查",main.shelfWarning()?GOLD:BLUE);
        u.tap(shelf,0,10,main::inspectShelf);add(shelf);
        add(copy("这里检查的是平板本地文件。跨设备传输进度请查看 Syncthing。",SUB));
        if(!copies.isEmpty()){
            int unresolved=main.unverifiedCopies(),covered=copies.size()-unresolved;
            String reason=unresolved==0?"副本笔迹都已包含在本机主文件中。原副本已保留。":
                    "有 "+unresolved+" 份未核实或有差异，点此查看来源。";
            LinearLayout note=item(ic_copy,"本机笔迹副本",reason,"已核对 "+covered+"/"+copies.size(),unresolved==0?SUB:GOLD);
            u.tap(note,0,10,()->{segment=3;scroll.scrollTo(0,0);display(sync,session,copies,stats,studyIssue);});
            add(note);
        }
        if(!path.isEmpty()){
            ReceiptBook.Stamp record=records.records.get(path);
            boolean same=record!=null&&record.revision.equals(session.revision());
            boolean confirmed=!edit&&same&&record.confirmed();
            String filename=path.substring(path.lastIndexOf('/')+1);
            String detail=edit?status:!same?"已载入第 "+session.physicalPage()+" 页，本版本暂无回执":
                "第 "+record.page+" 页  ·  "+stamp.format(new Date(record.savedAt))+" 已保存";
            String tag=edit?"本机":!same?"未确认":confirmed?"电脑已收到":sync.waitingToWrite?"等待写入":"等待电脑";
            add(item(ic_page,filename,detail,tag,edit||same&&!confirmed?GOLD:confirmed?GREEN:SUB));
            u.gap(body,7);
        }
        LinearLayout tabs=u.row();tabs.setBackground(u.shape(SOFT,12,0));
        int tasks=stats==null?0:stats.total;
        String[] names={"笔迹 "+size,"待确认 "+pending,"学习 "+tasks,"副本 "+(copies.size()+main.shelfAlerts().size())};
        for(int n=0;n<names.length;n++){
            int tab=n;
            TextView b=u.center(names[n],13,segment==n?BLUE:SUB,segment==n);
            u.tap(b,0,10,()->{segment=tab;scroll.scrollTo(0,0);display(sync,session,copies,stats,studyIssue);});
            u.surface(b,segment==n?PAPER:0,9,4);b.setSelected(segment==n);u.add(tabs,b,0,-1);
        }
        u.add(body,tabs,-1,42);u.gap(body,6);
        if(segment<2){
            ArrayList<ReceiptBook.Stamp> list=new ArrayList<>(records.records.values());Collections.reverse(list);
            for(ReceiptBook.Stamp s:list){
                if(segment==1&&s.confirmed())continue;
                String filename=s.path.substring(s.path.lastIndexOf('/')+1);
                String details="第 "+s.page+" 页 · "+clock.format(new Date(s.savedAt));
                if(s.ready)details+=" · 批改当时就绪";
                LinearLayout row=item(s.confirmed()?ic_cloud_check:ic_clock,filename,details,s.label(),s.confirmed()?GREEN:GOLD);
                row.setOnClickListener(v->{
                    String info=s.path+"\n\n本机保存   "+clock.format(new Date(s.savedAt))+
                            "\n版本   "+s.revision.substring(0,8)+(s.confirmed()?"\n电脑确认   "+clock.format(new Date(s.confirmedAt)):"\n电脑尚未确认此版本");
                    u.showDialog(new android.app.AlertDialog.Builder(u.c).setTitle("版本详情").setMessage(info).setPositiveButton("关闭",null).create(),408);
                });add(row);
            }
            if(size==0 || segment==1&&pending==0) {
                u.gap(body,12);add(copy(size==0?"在平板上保存手写后，这里会显示讲义、页码和电脑接收时间。":"最近的笔迹版本都已确认。",SUB));
            }
            u.gap(body,14);
            if(stats!=null&&stats.pending>0)add(copy("另有 "+stats.pending+" 条学习记录待收件，可在「学习」查看。",GOLD));
        }else if(segment==2){
            if(!studyIssue.isEmpty())add(copy(studyIssue,ERROR));
            if(stats==null) add(item(ic_subject,"学习记录","等待学科资料载入","",SUB));
            else{
                add(item(ic_tablet,"平板已提交","仅统计明确提交的学习操作",stats.total+" 条",BLUE));
                add(item(ic_clock,"等待电脑收件","请保持仓库同步",stats.pending+" 条",stats.pending>0?GOLD:SUB));
                add(item(ic_device,"电脑已收件","已收 "+stats.received+" 条，其中 "+stats.applied+" 条已导入",
                        (stats.received-stats.applied)+" 待导入",GREEN));
                if(stats.conflicts>0||stats.invalid>0)add(item(ic_alert,"需要核对","冲突 "+stats.conflicts+" 条，异常 "+stats.invalid+" 条","已保留",GOLD));
                u.gap(body,6);
                add(copy("电脑收件后，在 Obsidian 的「核对并导入已收记录」中查看内容和排期。",SUB));
            }
        }else {
            for(String alert:main.shelfAlerts())add(item(ic_folder,"移动或配对",alert,"待核对",GOLD));
            for(String f:copies){
                CopyReview.Result result=main.review(f);
                String normal=CopyReview.original(f);
                boolean covered=result!=null&&result.covered();
                String detail=result==null?"文件缺失、过大或格式暂不可比，请保留并核对":result.detail();
                String type=f.contains("sync-conflict-")?"冲突副本":"恢复副本";
                LinearLayout row=item(ic_copy,normal.substring(normal.lastIndexOf('/')+1),type+" · "+detail,
                        covered?"已包含":result==null?"未核实":"有差异",covered?SUB:GOLD);
                u.tap(row,0,10,()->u.showDialog(new android.app.AlertDialog.Builder(u.c).setTitle(type)
                    .setMessage(f+"\n\n"+detail+"。\n仅比较本机文件，电脑接收情况请看笔迹回执。")
                    .setPositiveButton("关闭",null).create(),408));
                add(row);
            }
            if(copies.isEmpty()&&main.shelfAlerts().isEmpty()){u.gap(body,12);add(copy("上次扫描没有发现同步冲突或恢复副本。",SUB));}
        }
        u.gap(body,13);u.divider(body,false);u.gap(body,12);
        String time=sync!=null&&sync.lastCheck>0?"回执刷新于 "+stamp.format(new Date(sync.lastCheck))+"。":"";
        add(copy(time+"笔迹只列最近 8 份讲义。回执只代表对应版本，实时文件进度请在 Syncthing 查看。",FAINT));
        u.gap(body,20);scroll.post(()->scroll.scrollTo(0,scrollY));
    }
}
