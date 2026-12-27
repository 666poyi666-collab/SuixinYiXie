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
    interface Actions { void updates(); void subjects(); void choose(); void reload(); void open(PdfEntry book); }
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
    private boolean grid;
    private final int cols;
    private final int[] tints={0xffe4edff,0xffe5f2ed,0xfff8eee1,0xffeae7fb,0xfff9e9e6,0xffe4f0f5};
    private final int[] colors={0xff567adf,0xff2d9977,0xffcc8f41,0xff8770cc,0xffd57368,0xff4b95b0};

    LibraryScreen(Ui u, LibraryModel model, SharedPreferences prefs, Previews previews, Actions actions) {
        this.model=model; this.u=u; this.prefs=prefs; this.previews=previews; this.actions=actions;
        grid=prefs.getBoolean("grid",true);
        model.sort=prefs.getInt("sort",0);
        wide=u.width>=872;
        int side=wide ? 184 : 68;
        cols=Math.max(1,Math.min(7,(u.width-side-(wide?32:16))/158));
        root=u.row(); root.setBackgroundColor(PAPER);
        LinearLayout rail=u.col(); rail.setBackgroundColor(SOFT);
        u.add(root,rail,side,-1);
        LinearLayout brand=u.row(); u.pad(brand,wide?16:18,0);
        u.add(brand,u.icon(mark,0,0),32,32);
        if(wide) { u.gap(brand,10); u.add(brand,u.text(u.c.getString(R.string.app_name),18,TEXT,true),0,-1); }
        u.tap(brand,0,14,actions::updates);u.label(brand,"随心一写 · 检查更新");
        update=u.center("检查更新",13,BLUE,true);
        u.tap(update,TINT,12,actions::updates);update.setVisibility(View.GONE);
        u.add(rail,brand,-1,62);
        LinearLayout upgrade=u.row();u.pad(upgrade,wide?10:6,0);
        u.add(upgrade,update,-1,38);u.add(rail,upgrade,-1,-2);
        ScrollView scroll=new ScrollView(u.c); scroll.setVerticalScrollBarEnabled(false);
        nav=u.col(); u.pad(nav,wide?9:6,0); scroll.addView(nav);
        u.add(rail,scroll,-1,0);
        LinearLayout account=wide?u.row():railIcon(ic_vault,BLUE,"仓库");
        if(wide) { u.pad(account,12,0); u.add(account,u.icon(ic_vault,BLUE,5),31,31); }
        vault=u.text("连接仓库",14,TEXT,true);
        activity=u.text("",12,SUB,false);
        if(wide) {
            LinearLayout labels=u.col(); labels.setGravity(Gravity.CENTER_VERTICAL);
            u.gap(account,7); u.add(account,labels,0,-1);
            u.add(labels,vault,-1,23); u.add(labels,activity,-1,20);
            u.add(account,u.icon(ic_more,SUB,0),21,21);
        }
        u.divider(rail,false);
        u.add(rail,account,-1,60);
        u.label(account,"仓库选项");
        u.tap(account,0,10,()->{
            Ui.Menu menu=u.new Menu();
            menu.item(ic_sync,"重新扫描",actions::reload);
            menu.item(ic_folder,"选择仓库",actions::choose);
            menu.item(ic_sync,"检查更新",actions::updates);
            menu.show(account,166);
        });

        LinearLayout content=u.col(); u.add(root,content,0,-1);
        LinearLayout header=u.row(); u.pad(header,wide?22:14,0);
        heading=u.text("我的书库",wide?22:19,TEXT,true);
        u.add(header,heading,0,-1);
        boolean shortHeader=u.width<440;
        if(shortHeader) heading.setVisibility(View.GONE);
        LinearLayout field=u.row(); field.setBackground(u.shape(SOFT,10,0)); field.setPadding(u.d(11),0,u.d(3),0);
        u.add(field,u.icon(ic_search,SUB,0),18,18); u.gap(field,7);
        search=new EditText(u.c); search.setTextSize(14); search.setHint(u.width<640?"搜索讲义":"搜索讲义或路径");
        search.setHintTextColor(FAINT); search.setSingleLine(); search.setBackground(null); search.setPadding(0,0,0,0);
        search.setTextColor(TEXT); search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        u.add(field,search,0,-1);
        ImageView reset=u.button(ic_close,"清空搜索",()->search.setText(""));
        u.pad(reset,12,12); reset.setVisibility(View.GONE); u.add(field,reset,44,44);
        u.add(header,field,shortHeader?0:Math.min(288,u.width/3),44);
        u.gap(header,8);
        segment=u.row(); segment.setBackground(u.shape(SOFT,10,0));
        gridButton=u.button(ic_grid,"封面视图",()->viewMode(true));
        listButton=u.button(ic_list,"列表视图",()->viewMode(false));
        u.pad(gridButton,11,11); u.pad(listButton,11,11);
        u.add(segment,gridButton,44,44); u.add(segment,listButton,44,44);
        u.add(header,segment,88,44);
        u.add(content,header,-1,62);
        FrameLayout body=new FrameLayout(u.c); u.add(content,body,-1,0);
        list=new ListView(u.c); list.setDivider(null); list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false); list.setVerticalScrollBarEnabled(false);
        u.pad(list,wide?16:8,0);
        body.addView(list,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout intro=u.col();
        recent=u.col(); u.add(intro,recent,-1,-2);
        shelf=u.row(); u.pad(shelf,6,0);
        section=u.text("全部讲义",16,TEXT,true);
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
        u.add(shelf,order,-2,44); u.add(intro,shelf,-1,46);
        list.addHeaderView(intro,null,false);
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
        u.add(empty,new PaperArt(u.c),204,130);
        TextView t=u.text(title,20,TEXT,true); t.setGravity(Gravity.CENTER); u.add(empty,t,-1,40);
        TextView h=u.text(hint,14,SUB,false); h.setGravity(Gravity.CENTER); h.setMaxLines(2); u.add(empty,h,-1,42);
        u.gap(empty,12);
        if(button!=null) u.add(empty,u.primary(button,click),150,44);
    }

    void status(String label){activity.setText(label);}
    void scanning() { activity.setText("正在扫描"); empty("正在整理讲义","正在读取文件夹和 PDF 列表",null,null); }
    void problem(String error) { empty("暂时无法载入",error,"重新选择仓库",actions::choose); }
    void data(String name) {
        vault.setText(name); activity.setText(model.all.size()+" 份讲义");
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
    private void choose(String key) { model.category=key; hideKeyboard(); search.setText(""); }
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
        navItem("","全部讲义",ic_books,model.all.size(),SUB);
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
        u.tap(study,PAPER,10,actions::subjects); u.add(nav,study,-1,wide?44:54);
        u.gap(nav,wide?9:3);
        if(wide) {
            TextView foldersTitle=u.text("文件夹",12,FAINT,true); u.pad(foldersTitle,10,0);
            u.add(nav,foldersTitle,-1,30);
            int i=0;
            for(Map.Entry<String,Integer> f:model.folders.entrySet())
                navItem("/"+f.getKey(),f.getKey(),ic_folder,f.getValue(),colors[i++%colors.length]);
        } else {
            boolean active=model.category.startsWith("/");
            LinearLayout b=railIcon(ic_folder,active?BLUE:SUB,"文件夹");
            u.label(b,"文件夹");
            u.tap(b,active?TINT:0,10,()->{
                String[] names=model.folders.keySet().toArray(new String[0]);
                if(names.length==0) { Toast.makeText(u.c,"暂无可选文件夹",Toast.LENGTH_SHORT).show(); return; }
                u.showDialog(new android.app.AlertDialog.Builder(u.c).setTitle("文件夹")
                        .setItems(names,(dialog,i)->choose("/"+names[i])).create(),360);
            });
            u.add(nav,b,-1,54);
        }
    }
    private void navItem(String key,String label,int icon,int number,int color) {
        boolean active=model.category.equals(key);
        LinearLayout item=wide?u.row():railIcon(icon,active?BLUE:color,label.substring(0,2));
        if(wide) {
            u.pad(item,10,0);
            u.add(item,u.icon(icon,active?BLUE:color,0),20,20);
            u.gap(item,10); u.add(item,u.text(label,14,active?BLUE:TEXT,active),0,-1);
            u.add(item,u.text(""+number,12,active?BLUE:FAINT,false),-2,-1);
        }
        item.setContentDescription(label); item.setTooltipText(label);
        item.setSelected(active); u.tap(item,active?TINT:0,10,()->choose(key));
        u.add(nav,item,-1,wide?44:54); u.gap(nav,3);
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
                model.category.equals("@stars")?"星标讲义":model.category.substring(1);
        heading.setText(name); heading.setTooltipText(name);
        section.setText(!model.query.isEmpty()?"搜索结果":model.category.isEmpty()?"全部讲义":"讲义");
        count.setText(model.shown.size()+" 份");
        if(model.shown.isEmpty()) {
            if(model.all.isEmpty()) empty("这里还没有讲义","所选文件夹中没有可用的 PDF。","选择其他仓库",actions::choose);
            else empty(model.query.isEmpty()?"暂无讲义":"没有找到匹配的讲义",model.category.equals("@stars")?
                    "轻点封面上的星标，就能在这里快速找到它。":"试试其他文件名或文件夹。","返回全部讲义",()->choose(""));
            return;
        }
        emptyScroll.setVisibility(View.GONE); list.setVisibility(View.VISIBLE); recent.removeAllViews();
        if(model.category.isEmpty() && model.query.isEmpty() && !model.history.isEmpty()) {
            TextView title=u.text("继续阅读",16,TEXT,true); u.pad(title,6,0); u.add(recent,title,-1,36);
            LinearLayout row=u.row();
            int slots=Math.min(model.history.size(),cols>=5?3:cols>=3?2:1);
            for(int i=0;i<slots;i++) {
                u.add(row,resume(model.history.get(i),i),0,-1);
            }
            u.add(recent,row,-1,106); u.gap(recent,4);
        }
        list.setAdapter(new Rows());
    }

    private View resume(PdfEntry e,int i) {
        FrameLayout wrap=new FrameLayout(u.c); u.pad(wrap,6,3);
        LinearLayout box=u.row(); u.pad(box,12,9); u.tap(box,new int[]{0xffe9eeff,0xffe5f4ee,0xfff9efe1}[i],15,()->actions.open(e));
        wrap.addView(box,new FrameLayout.LayoutParams(-1,-1));
        ImageView paper=paper(e,page(e)); u.add(box,paper,54,76); u.gap(box,12);
        LinearLayout info=u.col(); info.setGravity(Gravity.CENTER_VERTICAL);
        TextView t=u.text(e.title,14,TEXT,true); t.setMaxLines(2); u.add(info,t,-1,38);
        int total=prefs.getInt("total:"+e.id,0);
        u.add(info,u.text("第 "+(page(e)+1)+" 页"+(total>0?"   /   "+total:""),12,SUB,false),-1,23);
        if(total>0) {
            u.gap(info,5);
            LinearLayout meter=u.row(); meter.setBackground(u.shape(0x18000000,3,0));
            View fill=new View(u.c); fill.setBackground(u.shape(new int[]{BLUE,GREEN,GOLD}[i],3,0));
            meter.setWeightSum(total); meter.addView(fill,new LinearLayout.LayoutParams(0,-1,Math.min(page(e)+1,total)));
            u.add(info,meter,-1,4);
        }
        u.add(box,info,0,-1); u.gap(box,8);
        if(model.history.size()==1 && wide) {
            TextView resume=u.text("继续阅读",14,BLUE,true);
            u.add(box,resume,-2,38); u.gap(box,7);
        }
        u.add(box,u.icon(ic_arrow,TEXT,0),19,19);
        return wrap;
    }
    private ImageView paper(PdfEntry e,int page) {
        ImageView paper=new ImageView(u.c);
        paper.setScaleType(ImageView.ScaleType.FIT_CENTER); paper.setBackgroundColor(PAPER);
        paper.setElevation(u.d(2)); previews.bind(paper,e,page); return paper;
    }
    private View tile(PdfEntry e) {
        LinearLayout card=grid?u.col():u.row(); u.pad(card,6,grid?0:6);
        u.tap(card,0,12,()->actions.open(e));
        card.setOnLongClickListener(v->{ u.showDialog(new android.app.AlertDialog.Builder(u.c).setTitle("文件位置")
                .setMessage(e.path).setPositiveButton("打开",(dialog,which)->actions.open(e))
                .setNegativeButton("关闭",null).create(),428); return true; });
        boolean selected=starred(e);
        ImageView star=u.button(selected?ic_favorite:ic_star,selected?"取消星标":"添加星标",()->{
            if(selected) model.stars.remove(e.id); else model.stars.add(e.id);
            prefs.edit().putBoolean("star:"+e.id,!selected).apply();
            int first=list.getFirstVisiblePosition(), offset=list.getChildAt(0)==null?0:list.getChildAt(0).getTop();
            refresh(); list.setSelectionFromTop(first,offset);
        });
        star.setColorFilter(selected?GOLD:SUB);
        if(grid) {
            FrameLayout frame=new FrameLayout(u.c); frame.setBackground(u.shape(tints[tone(e)],11,0));
            frame.addView(paper(e,0),new FrameLayout.LayoutParams(u.d(90),u.d(126),Gravity.CENTER));
            u.surface(star,0xf5ffffff,16,6); u.pad(star,12,12);
            FrameLayout.LayoutParams fp=new FrameLayout.LayoutParams(u.d(44),u.d(44),Gravity.TOP|Gravity.END);
            fp.setMargins(0,u.d(1),u.d(1),0); frame.addView(star,fp);
            u.add(card,frame,-1,154); u.gap(card,7);
        } else { u.add(card,paper(e,0),38,52); u.gap(card,13); }
        LinearLayout captions=u.col(); captions.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=u.text(e.title,14,TEXT,true); title.setMaxLines(grid?2:1);
        title.setGravity(Gravity.TOP); u.add(captions,title,-1,-2);
        String parent=e.path.contains("/")?e.path.substring(0,e.path.lastIndexOf('/')):"根目录";
        TextView location=u.text(parent+(last(e)>0?"   ·   第 "+(page(e)+1)+" 页":""),12,SUB,false);
        location.setEllipsize(TextUtils.TruncateAt.MIDDLE); u.add(captions,location,-1,23);
        u.add(card,captions,grid?-1:0,grid?-2:-1);
        if(!grid) u.add(card,star,44,44);
        return card;
    }
    private final class Rows extends BaseAdapter {
        final int n=grid?cols:1;
        public int getCount() { return (model.shown.size()+n-1)/n; }
        public Object getItem(int i) { return model.shown.get(i*n); }
        public long getItemId(int i) { return i; }
        public boolean isEnabled(int i) { return false; }
        public View getView(int index,View reused,ViewGroup parent) {
            LinearLayout row=u.row(); row.setGravity(Gravity.TOP);
            for(int j=0;j<n;j++) {
                int k=index*n+j;
                u.add(row,k<model.shown.size()?tile(model.shown.get(k)):new Space(u.c),0,grid?236:68);
            }
            return row;
        }
    }
    private static final class PaperArt extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        PaperArt(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            c.scale(getWidth()/286f,getHeight()/182f);
            paint.setColor(0xfff0f3ff); c.drawOval(8,21,276,175,paint);
            for(int i=-1;i<=1;i++) {
                c.save(); c.rotate(i*16,143,144); c.translate(i*27,Math.abs(i)*12);
                paint.setColor(i==-1?0xffaebeff:i==1?0xff91d4c3:BLUE);
                c.drawRoundRect(91,14,195,151,9,9,paint);
                paint.setColor(PAPER); c.drawRoundRect(100,18,191,147,6,6,paint);
                paint.setColor(0xffdce3f7);
                for(int j=0;j<6;j++) c.drawRoundRect(114,42+j*15,177,45+j*15,2,2,paint);
                c.restore();
            }
            c.save(); c.rotate(35,180,100); paint.setColor(0xff182440);
            c.drawRoundRect(175,47,186,134,5,5,paint); paint.setColor(0xffffbb52);
            c.drawRect(175,57,186,64,paint); c.restore();
        }
    }
}
