package local.poyi.handnote;

import android.content.*;
import android.graphics.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.R.drawable.*;

final class LibraryScreen {
    interface Actions {
        void updates(); void subjects(); void subject(String subject); void theme(int selected); void settings();
        void sync(); void choose(); void reload(); void open(PdfEntry book);
    }
    final LinearLayout root;
    private final Ui u;
    private final TextView update;
    void updateHint(String name){
        update.setVisibility(name==null?View.GONE:View.VISIBLE);
        update.setText(wide?"发现新版本  "+name:"更新");
        if(name!=null)u.label(update,"更新至 "+name);
    }
    private final Actions actions;
    private final SharedPreferences prefs;
    private final Previews previews;
    private final LibraryModel model;
    private final LinearLayout nav, recent, shelf, empty, segment;
    private final TextView heading, count, vault, activity, section;
    private final EditText search;
    private final ListView list;
    private final ScrollView emptyScroll;
    private final ImageView gridButton, listButton;
    private final boolean wide;
    private final int inner;
    private final TextView syncHint;
    private final ImageView syncIcon;
    private boolean grid;
    private final int cols,coverHeight;
    private final Rows rows;
    private final int[] tints={0xffeaf0fb,0xffe5f3ef,0xfff7eddf,0xfff1edfc,0xfffcf0eb,0xffe7f3f7};
    private final int[] colors={0xff567adf,0xff2d9977,0xffcc8f41,0xff8770cc,0xffd57368,0xff4b95b0};

    LibraryScreen(Ui u, LibraryModel model, SharedPreferences prefs, Previews previews, Actions actions) {
        this.model=model; this.u=u; this.prefs=prefs; this.previews=previews; this.actions=actions;
        grid=prefs.getBoolean("grid",true);
        model.sort=prefs.getInt("sort",0);
        wide=u.width>=860;
        int side=wide?Math.min(214,Math.round(u.width*.185f)):68;
        inner=u.width-side-(wide?52:32);
        boolean small=prefs.getBoolean("smallCovers",false);
        cols=Math.max(1,Math.min(8,Math.round((inner+12)/(small?132f:174f))));
        coverHeight=small?120:148;
        rows=new Rows();
        root=u.row(); root.setBackgroundColor(PAPER);
        LinearLayout rail=u.col(); rail.setBackgroundColor(RAIL);
        u.add(root,rail,side,-1);
        LinearLayout brand=u.row(); u.pad(brand,wide?19:16,0);
        u.add(brand,u.icon(mark,0,0),35,35);
        if(wide) { u.gap(brand,10); TextView app=u.text(u.c.getString(R.string.app_name),18,TEXT,true);
            app.setLetterSpacing(.025f);u.add(brand,app,0,-1); }
        u.tap(brand,0,14,actions::updates);u.label(brand,"随心一写 · 检查更新");
        update=u.center("检查更新",13,BLUE,true);
        u.tap(update,TINT,12,actions::updates);update.setVisibility(View.GONE);
        u.add(rail,brand,-1,68);
        LinearLayout upgrade=u.row();u.pad(upgrade,wide?10:6,0);
        u.add(upgrade,update,-1,38);u.add(rail,upgrade,-1,-2);
        ScrollView scroll=new ScrollView(u.c); scroll.setVerticalScrollBarEnabled(false);
        nav=u.col(); u.pad(nav,wide?9:6,0); scroll.addView(nav);
        u.add(rail,scroll,-1,0);
        LinearLayout railFoot=u.col();u.pad(railFoot,wide?10:6,3);
        LinearLayout style=wide?u.row():railIcon(dark?ic_moon:ic_sun,SUB,"外观");
        if(wide) {
            u.pad(style,11,0);u.add(style,u.icon(dark?ic_moon:ic_sun,SUB,0),19,19);u.gap(style,11);
            u.add(style,u.text("外观",14,TEXT,false),0,-1);
            u.add(style,u.text(dark?"深色":warm?"暖纸":"明亮",12,FAINT,false),-2,-1);
        }
        u.tap(style,0,10,()->{
            Ui.Menu menu=u.new Menu();
            menu.item(ic_sun,"明亮",!dark&&!warm,()->actions.theme(0));
            menu.item(ic_bio,"暖纸",warm,()->actions.theme(1));
            menu.item(ic_moon,"深色",dark,()->actions.theme(2));
            menu.show(style,178);
        });
        u.label(style,"切换外观");u.add(railFoot,style,-1,wide?43:52);
        u.add(rail,railFoot,-1,-2);u.divider(rail,false);
        LinearLayout account=wide?u.row():u.col();account.setGravity(Gravity.CENTER);
        u.pad(account,wide?8:0,0);
        TextView avatar=u.center("随",15,BLUE,true);
        avatar.setBackground(u.shape(TINT,20,0));
        vault=u.text("未连接",13,TEXT,true);
        vault.setAutoSizeTextTypeUniformWithConfiguration(11,13,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        vault.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        activity=u.text("",11,SUB,false);
        LinearLayout profile=u.row();
        profile.setGravity(wide?Gravity.CENTER_VERTICAL:Gravity.CENTER);
        if(wide)profile.setPadding(u.d(4),0,0,0);
        u.add(profile,avatar,30,30);
        if(wide) {
            LinearLayout labels=u.col();labels.setGravity(Gravity.CENTER_VERTICAL);
            u.gap(profile,7);u.add(profile,labels,0,-1);
            u.add(labels,vault,-1,21);u.add(labels,activity,-1,18);
        }
        u.add(account,profile,wide?0:46,46);
        u.label(profile,"设置");u.tap(profile,0,12,actions::settings);
        ImageView more=u.icon(ic_more,SUB,11);
        u.add(account,more,wide?42:46,44);
        Runnable shortcuts=()->{
            Ui.Menu menu=u.new Menu();
            menu.item(ic_settings,"设置",actions::settings);
            menu.item(ic_sync,"重新扫描",actions::reload);
            menu.item(ic_download,"检查更新",actions::updates);
            menu.show(wide?account:more,178);
        };
        u.label(more,"更多选项");u.tap(more,0,12,shortcuts);
        u.add(rail,account,-1,wide?60:96);

        LinearLayout content=u.col(); u.add(root,content,0,-1);
        LinearLayout header=u.row(); u.pad(header,wide?26:16,0);
        heading=u.text("我的书库",wide?24:21,TEXT,true);
        u.add(header,heading,0,-1);
        boolean shortHeader=u.width<440;
        if(shortHeader) heading.setVisibility(View.GONE);
        LinearLayout field=u.row(); field.setBackground(u.shape(SOFT,22,0)); field.setPadding(u.d(11),0,u.d(3),0);
        u.add(field,u.icon(ic_search,SUB,0),18,18); u.gap(field,7);
        search=new EditText(u.c); search.setTextSize(14); search.setHint(u.width<640?"搜索讲义":"搜索讲义或路径");
        search.setHintTextColor(FAINT); search.setSingleLine(); search.setBackground(null); search.setPadding(0,0,0,0);
        search.setTextColor(TEXT); search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        u.add(field,search,0,-1);
        ImageView reset=u.button(ic_close,"清空搜索",()->search.setText(""));
        u.pad(reset,12,12); reset.setVisibility(View.GONE); u.add(field,reset,44,44);
        u.add(header,field,shortHeader?0:Math.min(308,Math.min(u.width/3,Math.max(138,inner-245))),40);
        u.gap(header,10);
        LinearLayout cloud=u.row();cloud.setGravity(Gravity.CENTER);
        syncIcon=u.icon(ic_cloud,SUB,0);
        syncHint=u.text("同步中心",13,SUB,true);
        u.add(cloud,syncIcon,20,20);
        if(inner>=486&&prefs.getBoolean("syncLabel",true)){u.gap(cloud,7);u.add(cloud,syncHint,-2,-1);}
        u.tap(cloud,0,21,actions::sync);u.press(cloud);u.pad(cloud,12,0);
        cloud.setForeground(u.shape(0,21,LINE));u.label(cloud,"同步中心");
        u.add(header,cloud,-2,40);
        u.gap(header,8);
        segment=u.row(); segment.setBackground(u.shape(SOFT,10,0));
        gridButton=u.button(ic_grid,"封面视图",()->viewMode(true));
        listButton=u.button(ic_list,"列表视图",()->viewMode(false));
        u.pad(gridButton,11,11); u.pad(listButton,11,11);
        u.add(segment,gridButton,44,44); u.add(segment,listButton,44,44);
        u.add(content,header,-1,68);
        FrameLayout body=new FrameLayout(u.c); u.add(content,body,-1,0);
        list=new ListView(u.c); list.setDivider(null); list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false); list.setVerticalScrollBarEnabled(false);
        u.pad(list,wide?20:10,0);
        body.addView(list,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout intro=u.col();
        recent=u.col(); u.add(intro,recent,-1,-2);
        shelf=u.row(); u.pad(shelf,6,0);
        section=u.text("全部讲义",18,TEXT,true);
        count=u.text("",13,SUB,false); u.add(shelf,section,-2,40); u.gap(shelf,10); u.add(shelf,count,0,40);
        LinearLayout order=u.row(); u.add(order,u.icon(ic_sort,SUB,0),19,19); u.gap(order,6);
        String[] labels={"名称","阅读时间","修改时间"};
        TextView sorting=u.text(labels[model.sort],13,SUB,false); u.add(order,sorting,-2,40);
        u.gap(order,4); u.add(order,u.icon(ic_down,SUB,0),15,15);
        u.tap(order,0,8,()->{
            Ui.Menu menu=u.new Menu();
            for(int i=0;i<labels.length;i++) {
                int index=i;
                menu.item(0,labels[i],model.sort==i,()->{
                    model.sort=index;
                    sorting.setText(labels[index]);
                    prefs.edit().putInt("sort",index).apply();
                    refresh();
                });
            }
            menu.show(order,148);
        });
        u.add(shelf,order,-2,44);
        u.gap(shelf,14); u.add(shelf,segment,88,40);
        u.add(intro,shelf,-1,55);
        list.addHeaderView(intro,null,false);
        list.setAdapter(rows);
        list.setOnScrollListener(new AbsListView.OnScrollListener(){
            private int before;
            public void onScrollStateChanged(AbsListView v,int state){}
            public void onScroll(AbsListView v,int first,int size,int total){
                if(size==0||model.shown.isEmpty()||list.getVisibility()!=View.VISIBLE)return;
                int columns=grid?cols:1;
                int start=first<before?(first-3)*columns:(first+size-1)*columns;
                before=first;
                for(int i=Math.max(0,start);i<Math.min(start+2*columns,model.shown.size());i++)
                    previews.prefetch(model.shown.get(i));
            }
        });
        empty=u.col(); empty.setGravity(Gravity.CENTER); u.pad(empty,12,12);
        emptyScroll=new ScrollView(u.c); emptyScroll.setFillViewport(true);
        emptyScroll.addView(empty,new ScrollView.LayoutParams(-1,-2));
        body.addView(emptyScroll,new FrameLayout.LayoutParams(-1,-1));
        search.setOnEditorActionListener((view,action,event)->{hideKeyboard();return true;});
        search.addTextChangedListener(new TextWatcher(){
            public void onTextChanged(CharSequence s,int a,int b,int c) {
                model.query=s.toString();
                reset.setVisibility(s.length()==0?View.GONE:View.VISIBLE); refresh();
            }
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(Editable s){}
        });
        root.setFocusableInTouchMode(true); root.requestFocus();
        empty("连接你的讲义库","选择平板上存放 PDF 的仓库文件夹。","选择仓库",actions::choose);
        navigation(); styleMode();
    }

    private void empty(String title,String hint,String button,Runnable click) {
        list.setVisibility(View.GONE); emptyScroll.setVisibility(View.VISIBLE); empty.removeAllViews();
        u.add(empty,new Skyline(u),Math.max(180,Math.min(inner-28,480)),140);
        u.gap(empty,19);
        TextView t=u.text(title,20,TEXT,true); t.setGravity(Gravity.CENTER); u.add(empty,t,-1,40);
        TextView h=u.text(hint,14,SUB,false); h.setGravity(Gravity.CENTER); h.setMaxLines(2); u.add(empty,h,-1,42);
        u.gap(empty,12);
        if(button!=null) u.add(empty,u.primary(button,click),150,44);
    }

    void syncState(String text,int tint,boolean verified) {
        syncHint.setText(text);syncHint.setTextColor(tint);
        syncIcon.setImageResource(verified?ic_cloud_check:ic_cloud); syncIcon.setColorFilter(tint);
        u.label((View)syncIcon.getParent(),"同步中心，"+text);
    }
    void status(String label){activity.setText(label);}
    void scanning() { activity.setText("正在扫描"); empty("正在整理讲义","正在读取文件夹和 PDF 列表",null,null); }
    void problem(String error) { empty("暂时无法载入",error,"重新选择仓库",actions::choose); }
    void data(String name) {
        vault.setText(name);vault.setTooltipText(name);activity.setText(model.all.size()+" 份讲义");
        if(!search.getText().toString().equals(model.query)) search.setText(model.query); else refresh();
        restoreScroll();
    }
    void rememberScroll() {
        if(list.getVisibility()==View.VISIBLE && list.getChildAt(0)!=null) {
            // Row zero is the header. Keep the first book offset across column changes.
            int row=list.getFirstVisiblePosition();
            model.row=row==0?0:1+(row-1)*(grid?cols:1);
            model.inset=list.getChildAt(0).getTop();
        }
    }
    void restoreScroll() {
        int row=model.row==0?0:1+(model.row-1)/(grid?cols:1);
        if(row>0 || model.inset!=0) list.setSelectionFromTop(row,model.inset);
    }
    void hideKeyboard() {
        search.clearFocus();
        ((InputMethodManager)u.c.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(root.getWindowToken(),0);
    }
    private boolean starred(PdfEntry e) { return model.stars.contains(e.id); }
    private long last(PdfEntry e) { return model.times.getOrDefault(e.id,0L); }
    private int page(PdfEntry e) { return prefs.getInt("page:"+e.id,0); }
    private int tone(PdfEntry e) { return Math.floorMod(e.title.hashCode(),tints.length); }
    private void choose(String key) {
        model.category=key; model.row=model.inset=0; hideKeyboard();
        if(search.length()==0)refresh();else search.setText("");
    }
    boolean up(){
        if(!model.category.startsWith("/"))return false;
        choose(model.parent());return true;
    }
    private String folderName(String key){return key.isEmpty()?"根目录":key;}
    private void folderBar(){
        LinearLayout path=u.row();
        TextView back=u.center("‹  上一级",13,BLUE,true);
        u.tap(back,TINT,12,this::up);u.add(path,back,90,38);u.gap(path,12);
        TextView trail=u.text("我的书库  ›  "+folderName(model.category.substring(1)).replace("/","  ›  "),13,SUB,false);
        trail.setEllipsize(TextUtils.TruncateAt.START);trail.setSingleLine(true);
        trail.setTooltipText(model.category.substring(1));u.add(path,trail,0,42);
        u.add(recent,path,-1,46);
        Map<String,Integer> children=model.children();
        if(children.isEmpty())return;
        HorizontalScrollView scroll=new HorizontalScrollView(u.c);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout line=u.row();scroll.addView(line);
        for(Map.Entry<String,Integer> child:children.entrySet()){
            String key=child.getKey(),name=key.substring(key.lastIndexOf('/')+1);
            LinearLayout b=u.row();u.tap(b,SOFT,12,()->choose(key));u.pad(b,12,0);
            u.add(b,u.icon(ic_folder,BLUE,0),18,18);u.gap(b,8);
            TextView label=u.text(name,14,TEXT,true);label.setMaxWidth(u.d(180));u.add(b,label,-2,-1);
            u.gap(b,10);u.add(b,u.text(""+child.getValue(),12,SUB,false),-2,-1);
            u.label(b,"进入 "+key.substring(1));b.setTooltipText(name);
            u.add(line,b,-2,44);u.gap(line,9);
        }
        u.gap(recent,7);u.add(recent,scroll,-1,46);
    }
    private LinearLayout railIcon(int icon,int color,String label) {
        LinearLayout item=u.col(); item.setGravity(Gravity.CENTER);
        u.add(item,u.icon(icon,color,0),20,20);
        u.gap(item,3);
        TextView text=u.text(label,11,color,true);
        text.setGravity(Gravity.CENTER);
        u.add(item,text,-1,17);
        return item;
    }
    private void navigation() {
        nav.removeAllViews();
        navItem("","我的书库",ic_books,model.all.size(),SUB);
        int favorites=model.stars.size(), read=model.times.size();
        navItem("@recent","最近阅读",ic_clock,read,SUB);
        navItem("@stars","星标讲义",ic_star,favorites,SUB);
        LinearLayout study=wide?u.row():railIcon(ic_subject,BLUE,"学科");
        if(wide) {
            u.pad(study,10,0);
            u.add(study,u.icon(ic_subject,BLUE,0),20,20);
            u.gap(study,10); u.add(study,u.text("学科中心",14,BLUE,true),0,-1);
            u.add(study,u.icon(ic_right,BLUE,0),16,16);
        }
        study.setContentDescription("学科中心"); study.setTooltipText("学科中心");
        u.tap(study,0,10,actions::subjects); u.add(nav,study,-1,wide?43:54);
        u.gap(nav,wide?14:3);
        if(wide) {
            TextView foldersTitle=u.text("文件夹",12,FAINT,true); u.pad(foldersTitle,10,0);
            u.add(nav,foldersTitle,-1,30);
            int i=0;
            for(Map.Entry<String,Integer> f:model.folders.entrySet())
                navItem("/"+f.getKey(),folderName(f.getKey()),ic_folder,f.getValue(),colors[i++%colors.length]);
        } else {
            boolean active=model.category.startsWith("/");
            LinearLayout b=railIcon(ic_folder,active?BLUE:SUB,"文件夹");
            u.label(b,"文件夹");
            u.tap(b,active?TINT:0,10,()->{
                String[] names=model.folders.keySet().toArray(new String[0]);
                if(names.length==0) { Toast.makeText(u.c,"暂无可选文件夹",Toast.LENGTH_SHORT).show(); return; }
                u.showDialog(new android.app.AlertDialog.Builder(u.c).setTitle("文件夹")
                        .setItems(Arrays.stream(names).map(this::folderName).toArray(String[]::new),(dialog,i)->choose("/"+names[i])).create(),360);
            });
            u.add(nav,b,-1,54);
        }
    }
    private void navItem(String key,String label,int icon,int number,int color) {
        boolean active=model.category.equals(key)||(key.startsWith("/")&&!key.equals("/")&&model.category.startsWith(key+"/"));
        LinearLayout item=wide?u.row():railIcon(icon,active?BLUE:color,key.isEmpty()?"书库":label.substring(0,2));
        if(wide) {
            u.pad(item,10,0);
            u.add(item,u.icon(icon,active?BLUE:color,0),20,20);
            u.gap(item,10); u.add(item,u.text(label,14,active?BLUE:TEXT,active),0,-1);
            u.add(item,u.text(""+number,12,active?BLUE:FAINT,false),-2,-1);
        }
        item.setContentDescription(label); item.setTooltipText(label);
        item.setSelected(active); u.tap(item,active?TINT:0,12,()->choose(key));
        u.add(nav,item,-1,wide?43:54); u.gap(nav,3);
    }
    private void viewMode(boolean useGrid) {
        if(grid==useGrid) return;
        rememberScroll();
        if(model.row>0) model.inset=0;
        grid=useGrid; prefs.edit().putBoolean("grid",grid).apply(); styleMode(); refresh();
        restoreScroll();
    }
    private void styleMode() {
        gridButton.setColorFilter(grid?BLUE:SUB); listButton.setColorFilter(grid?SUB:BLUE);
        gridButton.setSelected(grid); listButton.setSelected(!grid);
        u.surface(gridButton,grid?PAPER:0,8,3); u.surface(listButton,grid?0:PAPER,8,3);
        u.pad(gridButton,11,11); u.pad(listButton,11,11);
    }
    void refresh() {
        if(!model.populated) return;
        model.apply();
        navigation();
        String name=model.category.equals("")?"我的书库":model.category.equals("@recent")?"最近阅读":
                model.category.equals("@stars")?"星标讲义":folderName(model.category.substring(model.category.lastIndexOf('/')+1));
        heading.setText(name); heading.setTooltipText(name);
        section.setText(!model.query.isEmpty()?"搜索结果":model.category.isEmpty()?"全部讲义":model.children().isEmpty()?"讲义":"含子目录讲义");
        count.setText(model.shown.size()+" 份");
        rows.notifyDataSetChanged();
        if(model.shown.isEmpty()) {
            if(model.all.isEmpty()) empty("这里还没有讲义","所选文件夹中没有可用的 PDF。","选择其他仓库",actions::choose);
            else empty(model.query.isEmpty()?"暂无讲义":"没有找到匹配的讲义",model.category.equals("@stars")?
                    "轻点封面上的星标，就能在这里快速找到它。":"试试其他文件名或文件夹。","返回全部讲义",()->choose(""));
            return;
        }
        emptyScroll.setVisibility(View.GONE); list.setVisibility(View.VISIBLE); recent.removeAllViews();
        if(model.category.startsWith("/"))folderBar();
        if(model.category.isEmpty() && model.query.isEmpty()) {
            if(prefs.getBoolean("showResume",true)){
                PdfEntry head=model.history.isEmpty()?model.shown.get(0):model.history.get(0);
                u.add(recent,resume(head),-1,inner>=660?142:136);
                u.gap(recent,10);
            }
            LinearLayout quick=u.row();
            for(int n=0;n<SubjectCatalog.SUBJECTS.length;n++){
                final String subject=SubjectCatalog.SUBJECTS[n];
                u.add(quick,Subjects.shortcut(u,n,inner/6,()->actions.subject(subject)),0,-1);
            }
            u.add(recent,quick,-1,inner<612?72:60);
        }
        list.setSelection(0);
    }

    private View resume(PdfEntry e) {
        FrameLayout wrap=new FrameLayout(u.c);u.pad(wrap,6,0);
        wrap.addView(new Skyline(u),new FrameLayout.LayoutParams(-1,-1));
        LinearLayout info=u.col();info.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout sub=u.row();
        boolean started=last(e)>0&&prefs.getBoolean("resumePage",true);
        int theme=warm?0xff83512c:BLUE;
        u.add(sub,u.icon(started?ic_clock:ic_books,theme,0),15,15);u.gap(sub,6);
        u.add(sub,u.text(started?"继续阅读":"打开讲义",12,theme,true),-2,-1);
        u.gap(sub,9);u.add(sub,u.text(" / ",12,FAINT,false),-2,-1);
        u.gap(sub,9);u.add(sub,u.text(e.folder,12,SUB,false),0,-1);
        u.add(info,sub,-1,22);u.gap(info,4);
        TextView title=u.text(e.title,inner<590?19:22,TEXT,true);
        title.setTooltipText(e.path);
        u.add(info,title,-1,34);
        u.gap(info,12);
        LinearLayout actionsRow=u.row();
        LinearLayout start=u.row();start.setGravity(Gravity.CENTER);
        u.add(start,u.text(started?"继续书写":"开始阅读",13,0xffffffff,true),-2,-1);
        u.gap(start,8);u.add(start,u.icon(ic_arrow,0xffffffff,0),16,16);
        start.setBackground(u.shape(warm?0xff90552a:0xff315ae6,19,0));
        u.add(actionsRow,start,108,36);
        if(started) {
            int total=prefs.getInt("total:"+e.id,0);
            String at="第 "+(page(e)+1)+" 页"+(total>0?"  /  "+total:"");
            u.gap(actionsRow,14);u.add(actionsRow,u.text(at,12,SUB,false),0,-1);
        }
        u.add(info,actionsRow,-1,38);
        FrameLayout.LayoutParams loc=new FrameLayout.LayoutParams(u.d(Math.max(170,(int)(inner*.56f))),-1,Gravity.START);
        loc.leftMargin=u.d(inner<600?17:26);wrap.addView(info,loc);
        u.label(wrap,(started?"继续书写 ":"开始阅读 ")+e.title);
        u.tap(wrap,0,19,()->actions.open(e));u.press(wrap);
        return wrap;
    }
    /** Recycle the image targets and labels themselves, not only a row container. */
    private final class Cell {
        final LinearLayout root;
        final ImageView paper,star;
        final FrameLayout mat;
        final TextView title,location;
        PdfEntry book;
        Cell(boolean gridMode) {
            root=gridMode?u.col():u.row();u.pad(root,6,gridMode?0:6);
            u.tap(root,0,12,()->{if(book!=null)actions.open(book);});
            u.press(root);
            root.setOnLongClickListener(v->{
                if(book==null)return false;
                PdfEntry item=book;
                u.showDialog(new android.app.AlertDialog.Builder(u.c).setTitle("文件位置")
                    .setMessage(item.path).setPositiveButton("打开",(d,i)->actions.open(item))
                    .setNeutralButton("原有批注",(d,i)->annotations(item))
                    .setNegativeButton("关闭",null).create(),428);
                return true;
            });
            paper=new ImageView(u.c);
            paper.setScaleType(ImageView.ScaleType.FIT_CENTER);
            paper.setBackgroundColor(PAPER);
            paper.setElevation(u.d(2));
            star=u.icon(ic_star,SUB,10);
            u.tap(star,0,10,this::toggleStar);
            if(gridMode) {
                mat=new FrameLayout(u.c);
                int height=coverHeight-28;
                mat.addView(paper,new FrameLayout.LayoutParams(u.d(Math.round(height*86f/120f)),u.d(height),Gravity.CENTER));
                u.surface(star,PAPER,15,8);u.pad(star,14,14);star.setTranslationZ(u.d(3));
                FrameLayout.LayoutParams pin=new FrameLayout.LayoutParams(u.d(44),u.d(44),Gravity.TOP|Gravity.END);
                pin.setMargins(0,u.d(1),u.d(1),0);mat.addView(star,pin);
                u.add(root,mat,-1,coverHeight);u.gap(root,7);
            } else {
                mat=null;
                u.add(root,paper,38,52);u.gap(root,13);
            }
            LinearLayout captions=u.col();captions.setGravity(gridMode?Gravity.TOP:Gravity.CENTER_VERTICAL);
            title=u.text("",14,TEXT,true);
            title.setMaxLines(gridMode?2:1);
            title.setLineSpacing(u.d(1),1);u.add(captions,title,-1,-2);
            location=u.text("",12,SUB,false);
            location.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            u.add(captions,location,-1,23);
            u.add(root,captions,gridMode?-1:0,-2);
            if(!gridMode)u.add(root,star,44,44);
        }
        void bind(PdfEntry e) {
            book=e;
            root.setVisibility(e==null?View.INVISIBLE:View.VISIBLE);
            if(e==null){paper.setTag(null);paper.setImageDrawable(null);return;}
            if(mat!=null){
                int tint=tints[tone(e)];
                mat.setBackground(u.shape(dark?blend(SOFT,tint,.055f):warm?blend(tint,SOFT,.55f):tint,14,0));
            }
            previews.bind(paper,e,0);
            title.setText(e.title);title.setTooltipText(e.title);
            root.setTooltipText("长按讲义可查看位置、切换 PDF 原有批注");
            String parent=e.path.contains("/")?e.path.substring(0,e.path.lastIndexOf('/')):"根目录";
            location.setText(!e.hold.isEmpty()?"等待核对 · "+parent:parent+(last(e)>0&&prefs.getBoolean("resumePage",true)?"   ·   第 "+(page(e)+1)+" 页":""));
            paintStar();
        }
        private void annotations(PdfEntry e){
            String[] labels={"跟随系统","显示原有批注","隐藏原有批注"};
            u.showDialog(new android.app.AlertDialog.Builder(u.c)
                .setTitle("PDF 原有批注 · 新手写始终保留")
                .setSingleChoiceItems(labels,e.annotationMode,(d,mode)->{
                    d.dismiss();
                    if(mode==e.annotationMode)return;
                    prefs.edit().putInt("annot:"+e.id,mode).apply();
                    e.annotationMode=mode;
                    for(PdfEntry live:model.all)if(live.id.equals(e.id))live.annotationMode=mode;
                    rememberScroll();previews.clearQueue();refresh();restoreScroll();
                    Toast.makeText(u.c,labels[mode]+" · 原文件未修改",Toast.LENGTH_SHORT).show();
                }).setNegativeButton("取消",null).create(),432);
        }
        private void paintStar() {
            boolean on=starred(book);
            star.setImageResource(on?ic_star_solid:ic_star);
            star.setColorFilter(on?GOLD:SUB);star.setSelected(on);
            u.label(star,(on?"取消星标 · ":"添加星标 · ")+book.title);
        }
        private void toggleStar() {
            if(book==null)return;
            boolean add=!starred(book);
            if(add)model.stars.add(book.id);else model.stars.remove(book.id);
            prefs.edit().putBoolean("star:"+book.id,add).apply();
            if(!model.category.equals("@stars")){paintStar();navigation();return;}
            rememberScroll();refresh();restoreScroll();
        }
    }
    private final class BookRow extends LinearLayout {
        final Cell[] cells;
        BookRow(int n) {
            super(u.c);setGravity(Gravity.TOP);cells=new Cell[n];
            for(int i=0;i<n;i++){
                cells[i]=new Cell(grid);
                u.add(this,cells[i].root,0,grid?coverHeight+79:68);
            }
        }
    }
    private final class Rows extends BaseAdapter {
        private int columns(){return grid?cols:1;}
        @Override public int getViewTypeCount(){return 2;}
        @Override public int getItemViewType(int i){return grid?0:1;}
        public int getCount(){return (model.shown.size()+columns()-1)/columns();}
        public Object getItem(int i){return model.shown.get(i*columns());}
        public long getItemId(int i){return i;}
        @Override public boolean areAllItemsEnabled(){return false;}
        public boolean isEnabled(int i){return false;}
        public View getView(int index,View reused,ViewGroup parent){
            int n=columns();
            BookRow row=reused instanceof BookRow?(BookRow)reused:new BookRow(n);
            for(int j=0;j<n;j++){
                int k=index*n+j;
                row.cells[j].bind(k<model.shown.size()?model.shown.get(k):null);
            }
            return row;
        }
    }
}
