package local.poyi.handnote;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.view.*;
import android.widget.*;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.R.drawable.*;

/** Shelf-only preferences. No storage picker or data mutation is attached to the rail. */
final class SettingsPanel {
    private static final String[] TITLES={"书库与外观","阅读","手写","同步","仓库与存储","学科插件","关于"};
    private static final int[] ICONS={ic_sun,ic_books,ic_pen,ic_cloud,ic_folder,ic_subject,ic_device};
    final FrameLayout root;
    private final Ui u;
    private final MainActivity host;
    private final SharedPreferences prefs;
    private final Previews previews;
    private final LinearLayout menu,body;
    private final TextView heading;
    private final ScrollView scroll;
    private final boolean compact;
    private int page;
    private boolean dirty;

    SettingsPanel(Ui ui,MainActivity activity,SharedPreferences prefs,Previews previews) {
        this.u=ui;this.host=activity;this.prefs=prefs;this.previews=previews;
        compact=u.width<600;
        root=new FrameLayout(u.c);root.setBackgroundColor(0x45101d38);
        root.setVisibility(View.GONE);root.setOnClickListener(v->hide());
        LinearLayout window=u.row();window.setClickable(true);
        window.setBackground(u.shape(PAPER,20,0));window.setClipToOutline(true);window.setElevation(u.d(10));
        int height=u.c.getResources().getConfiguration().screenHeightDp;
        root.addView(window,new FrameLayout.LayoutParams(
                u.d(Math.min(756,Math.max(288,u.width-40))),u.d(Math.min(536,Math.max(276,height-96))),Gravity.CENTER));
        LinearLayout rail=u.col();rail.setBackgroundColor(RAIL);u.pad(rail,compact?6:10,0);
        u.add(window,rail,compact?60:Math.min(190,u.width/4),-1);
        TextView settings=u.text("设置",compact?14:20,TEXT,true);
        if(compact)settings.setGravity(Gravity.CENTER);else u.pad(settings,14,0);
        u.add(rail,settings,-1,68);
        ScrollView railScroll=new ScrollView(u.c);
        railScroll.setVerticalScrollBarEnabled(false);menu=u.col();railScroll.addView(menu);
        u.add(rail,railScroll,-1,0);
        LinearLayout main=u.col();u.add(window,main,0,-1);
        LinearLayout top=u.row();top.setPadding(u.d(compact?14:26),0,u.d(10),0);
        heading=u.text("",18,TEXT,true);u.add(top,heading,0,-1);
        u.add(top,u.button(ic_close,"关闭设置",this::hide),44,44);
        u.add(main,top,-1,65);u.divider(main,false);
        scroll=new ScrollView(u.c);body=u.col();u.pad(body,compact?14:26,6);
        scroll.addView(body);u.add(main,scroll,-1,0);
    }
    int selected(){return visible()?page:-1;}
    boolean visible(){return root.getVisibility()==View.VISIBLE;}
    void show(int selected) {
        page=selected;
        root.setVisibility(View.VISIBLE);
        heading.setText(TITLES[page]);menu.removeAllViews();body.removeAllViews();
        for(int i=0;i<TITLES.length;i++) {
            int tab=i;boolean on=tab==page;
            LinearLayout row=u.row();u.pad(row,compact?0:12,0);
            if(compact)row.setGravity(Gravity.CENTER);
            u.add(row,u.icon(ICONS[tab],on?BLUE:SUB,0),19,19);
            if(!compact) {u.gap(row,10);u.add(row,u.text(TITLES[i],14,on?BLUE:TEXT,on),0,-1);}
            u.label(row,TITLES[i]);row.setSelected(on);u.tap(row,on?TINT:0,12,()->show(tab));
            u.add(menu,row,-1,43);u.gap(menu,2);
        }
        scroll.scrollTo(0,0);
        switch(page){
            case 0: appearance();break;
            case 1:
                section("打开讲义");
                toggle("适合宽度","关闭后，新打开的讲义默认整页显示。","fitWidth",true);
                toggle("从上次的位置继续","再次打开时回到上次阅读的页码。","resumePage",true);
                section("工具栏");
                toggle("紧凑手写栏","缩小工具栏，保留常用画笔。","compactToolbar",true);
                break;
            case 2:
                section("橡皮");
                toggle("压感橡皮","笔尖停稳后加力可临时擦除，抬笔恢复。长按橡皮可调触发力度。",PressureGesture.ENABLED,true);
                section("直线辅助");
                toggle("钢笔停笔拉直","画完一条线，停住笔尖即可拉直。","holdStraightPEN",true);
                toggle("荧光笔停笔拉直","","holdStraightMARKER",true);
                toggle("荧光笔始终画直线","不必停笔，按起点和终点连线。","straightMarker",false);
                toggle("角度吸附","画直线或调整端点时使用。","angleSnap",true);
                note("用手写笔书写，手指滚动或缩放。颜色和笔宽可在阅读时点选当前画笔调整。");
                break;
            case 3:
                section("同步监测");
                link("同步中心","本机保存、电脑回执、学习记录和冲突副本",host::sync);
                toggle("在书库显示状态文字","关闭后仍可点右上角的云查看详情。","syncLabel",true);
                section("文件传输");
                note("两台平板和电脑通过 Syncthing 同步。切换设备前，请先确认文件传输完成，再打开同一份讲义。");
                if(SyncCenter.launchIntent(u.c)!=null)link("打开 Syncthing","查看连接和实时传输进度",()->SyncCenter.launch(u.c));
                break;
            case 4: storage();break;
            case 5: plugins();break;
            case 6:
                section("随心一写");
                String version="";
                try{version=host.getPackageManager().getPackageInfo(host.getPackageName(),0).versionName;}
                catch(android.content.pm.PackageManager.NameNotFoundException ignored){}
                link("检查更新","当前版本  "+version,host::updates);
                note("直接检查 GitHub 公开发布，包含预览版。无需登录，安装前核对原签名。");
                break;
        }
        u.gap(body,16);
    }
    void hide(){
        root.setVisibility(View.GONE);
        if(dirty){dirty=false;host.rebuildShelf();}
    }
    private void appearance(){
        section("外观");
        LinearLayout choices=u.row();u.add(body,choices,-1,100);
        String[] names={"明亮","暖纸","深色"};
        for(int i=0;i<3;i++){
            int value=i;boolean on=prefs.getInt("studioTheme",0)==i;
            LinearLayout item=u.col();u.pad(item,5,2);
            FrameLayout sample=new FrameLayout(u.c);
            sample.addView(new Skyline(u,i),new FrameLayout.LayoutParams(-1,-1));
            sample.setForeground(u.shape(0,10,on?BLUE:LINE));
            if(on){
                ImageView mark=u.icon(ic_check,0xffffffff,3);
                mark.setBackground(u.shape(0xff315bea,11,0));
                FrameLayout.LayoutParams pin=new FrameLayout.LayoutParams(u.d(19),u.d(19),Gravity.TOP|Gravity.START);
                pin.setMargins(u.d(7),u.d(7),0,0);sample.addView(mark,pin);
            }
            u.add(item,sample,-1,62);
            u.add(item,u.center(names[i],13,on?BLUE:SUB,on),-1,31);
            item.setSelected(on);u.label(item,names[i]);u.tap(item,0,11,()->{if(!on)host.theme(value);});
            u.add(choices,item,0,-1);
        }
        section("书库");
        toggle("显示继续阅读","在书库顶部显示讲义和阅读进度。","showResume",true);
        toggle("小封面","每行显示更多讲义。","smallCovers",false);
    }
    private void plugins() {
        section("从书库打开");
        note("开启后，从书库直接进入电脑插件。点「学科中心」即可作答和提交。");
        for(int i=0;i<SubjectCatalog.SUBJECTS.length;i++){
            String name=SubjectCatalog.SUBJECTS[i];
            if(host.hasPlugin(name))toggle(name,"电脑插件  ·  只读","desktop:"+name,true);
            else link(name,"学科中心  ·  "+Subjects.HINTS[i],()->host.nativeSubject(name));
        }
    }
    private void storage(){
        section("当前仓库");
        note(host.vaultPath());
        link("重新扫描","刷新讲义列表和学科资料",host::reload);
        link(host.hasVault()?"切换仓库":"选择仓库","授权平板上已有的同步文件夹",host::choose);
        section("本机缓存");
        TextView space=note("正在统计缩略图…");
        previews.storage(false,space::setText);
        TextView clear=u.text("清除缩略图缓存",14,BLUE,true);
        u.tap(clear,0,5,()->u.showDialog(new AlertDialog.Builder(u.c)
            .setTitle("清除缩略图缓存？")
            .setMessage("讲义、笔迹和草稿会保留。下次浏览时会重新生成缩略图。")
            .setNegativeButton("取消",null).setPositiveButton("清除",(d,i)->{
                dirty=true;clear.setEnabled(false);clear.setText("正在清除…");
                previews.storage(true,label->{space.setText(label);clear.setText("已清除");});
            }).create(),398));
        u.add(body,clear,-1,44);
        note("缩略图最多占用 "+Previews.DISK_MB+" MB，空间不足时可重新生成。");
    }
    private void section(String text) {
        u.gap(body,12);u.add(body,u.text(text,12,FAINT,true),-1,25);
    }
    private TextView note(String message) {
        TextView label=u.text(message,13,SUB,false);
        label.setMaxLines(6);label.setLineSpacing(u.d(3),1);
        u.pad(label,0,6);u.add(body,label,-1,-2);return label;
    }
    private LinearLayout line(String label,String detail){
        LinearLayout row=u.row();u.pad(row,0,10);
        LinearLayout labels=u.col();u.add(labels,u.text(label,15,TEXT,false),-1,24);
        if(!detail.isEmpty()){
            TextView sub=u.text(detail,12,FAINT,false);sub.setMaxLines(3);sub.setLineSpacing(u.d(2),1);
            u.add(labels,sub,-1,-2);u.gap(labels,3);
        }
        u.add(row,labels,0,-2);u.gap(row,8);
        u.add(body,row,-1,-2);u.divider(body,false);
        return row;
    }
    private void link(String label,String detail,Runnable action){
        LinearLayout row=line(label,detail);
        u.add(row,u.icon(ic_right,FAINT,0),18,18);
        u.tap(row,0,10,()->{hide();action.run();});
    }
    private void toggle(String label,String detail,String key,boolean defaultOn){
        LinearLayout row=line(label,detail);
        Switch toggle=new Switch(u.c);toggle.setShowText(false);
        toggle.setChecked(prefs.getBoolean(key,defaultOn));toggle.setContentDescription(label);
        int[][] states={{android.R.attr.state_checked},{}};
        toggle.setThumbTintList(new ColorStateList(states,new int[]{BLUE,dark?0xff98a4bd:0xfffcfcfc}));
        toggle.setTrackTintList(new ColorStateList(states,new int[]{blend(PAPER,BLUE,.45f),blend(PAPER,SUB,.38f)}));
        toggle.setOnCheckedChangeListener((button,on)->{
            prefs.edit().putBoolean(key,on).apply();
            dirty=true;
        });
        u.add(row,toggle,-2,38);u.tap(row,0,10,toggle::toggle);
    }
}
