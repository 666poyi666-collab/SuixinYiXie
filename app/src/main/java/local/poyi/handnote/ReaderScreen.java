package local.poyi.handnote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.InputType;
import android.util.TypedValue;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.Objects;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.R.drawable.*;

final class ReaderScreen {
    interface Actions {
        void subjects(); void back(); void jump(int index); void undo(); void redo(); void save();
    }
    final LinearLayout root;
    private final LinearLayout top, tools, panel, palette, color, weight;
    private final ImageView back, undo, redo, pen, marker, eraser, panelToggle, saved, subjects,
            previous, next, fit, fullscreen, more;
    private final TextView page, title, widthText, notice;
    private final View inkDot, widthDot;
    private final ListView thumbnails;
    private final PdfInkView ink;
    private final Ui u;
    private final Actions actions;
    private final Previews previews;
    private final SharedPreferences prefs;
    private final Stage field;
    private final boolean narrow;
    private boolean compact, expanded;
    private PdfEntry book;
    private int current, total, lastWidth=-1;
    private String status="";
    private static final int[] INKS={0xff202635,0xff254fc9,0xffd73b49,0xff15816a,0xff8751c8};
    private static final int[] MARKERS={0xffffbf19,0xff50d89a,0xff4bc5ff,0xfff6719e,0xffb781ff};
    private static final String[] NAMES={"墨黑","靛蓝","朱红","松绿","紫色"};
    private static final String[] MARK_NAMES={"金黄","薄荷","天蓝","粉色","紫色"};

    ReaderScreen(Ui u, PdfInkView ink, SharedPreferences prefs, Previews previews, Actions actions) {
        this.u=u; this.ink=ink; this.actions=actions; this.previews=previews; this.prefs=prefs;
        narrow=u.width<1020;
        compact=prefs.getBoolean("compactToolbar",true);
        expanded=prefs.getBoolean("panel"+narrow,!narrow);
        root=u.col(); root.setBackgroundColor(PAPER);
        top=new LinearLayout(u.c) {
            @Override protected void onMeasure(int w,int h) {
                int available=MeasureSpec.getSize(w);
                if(available!=lastWidth) arrange(available);
                super.onMeasure(w,h);
            }
        };
        top.setGravity(Gravity.CENTER_VERTICAL);
        u.pad(top,6,0); u.add(root,top,-1,48);
        back=button(top,ic_back,"返回书库",actions::back);
        panelToggle=button(top,ic_panel,"缩略图",this::togglePanel);
        subjects=button(top,ic_subject,"本页学科",actions::subjects);
        title=u.text("",14,TEXT,true); u.pad(title,8,0);
        title.setOnClickListener(v->showTitle());
        u.add(top,title,0,-1);
        tools=u.row(); u.add(top,tools,-2,-1);
        undo=button(tools,ic_undo,"撤销",actions::undo);
        redo=button(tools,ic_redo,"重做",actions::redo);
        u.gap(tools,4); u.divider(tools,true); u.gap(tools,4);
        pen=button(tools,ic_pen,PenProfile.Kind.FOUNTAIN.name,()->select(PdfInkView.Mode.PEN));
        marker=button(tools,ic_marker,PenProfile.Kind.HIGHLIGHTER.name,()->select(PdfInkView.Mode.MARKER));
        eraser=button(tools,ic_erase,"整笔橡皮",()->select(PdfInkView.Mode.ERASER));
        palette=u.row(); u.add(tools,palette,-2,44);
        color=u.row(); color.setGravity(Gravity.CENTER);
        inkDot=new View(u.c); u.add(color,inkDot,18,18); u.gap(color,1);
        u.add(color,u.icon(ic_down,SUB,0),14,14);
        u.tap(color,0,9,this::chooseColor);
        u.add(tools,color,44,44);
        weight=u.row(); weight.setGravity(Gravity.CENTER);
        widthDot=new View(u.c); u.add(weight,widthDot,12,12); u.gap(weight,3);
        widthText=u.text("",12,TEXT,true); widthText.setGravity(Gravity.CENTER);
        u.add(weight,widthText,-2,-1); u.tap(weight,SOFT,9,this::chooseWidth);
        u.surface(weight,SOFT,9,4); u.add(tools,weight,56,44);
        u.add(top,new Space(u.c),0,1);
        previous=button(top,ic_left,"上一页",()->jumpBy(-1));
        page=u.text("",13,TEXT,true); page.setGravity(Gravity.CENTER);
        u.label(page,"跳转页码");
        page.setAutoSizeTextTypeUniformWithConfiguration(10,13,1,TypedValue.COMPLEX_UNIT_SP);
        u.tap(page,SOFT,9,this::jump); u.surface(page,SOFT,9,4);
        u.add(top,page,80,44);
        next=button(top,ic_right,"下一页",()->jumpBy(1));
        fit=button(top,ic_fit,"切换整页或适宽",ink::toggleFit);
        saved=button(top,ic_check,"保存",this::save);
        fullscreen=button(top,ic_focus,"专注阅读",this::toggleFocus);
        more=button(top,ic_more,"更多选项",this::options);
        notice=u.text("",13,ERROR,true); notice.setBackgroundColor(0xfffff3eb); u.pad(notice,14,0);
        notice.setOnClickListener(v->save()); notice.setVisibility(View.GONE);
        u.add(root,notice,-1,40); u.divider(root,false);

        LinearLayout work=u.row(); u.add(root,work,-1,0);
        panel=u.col(); panel.setBackgroundColor(SOFT);
        TextView label=u.text("原页预览",12,SUB,true); label.setGravity(Gravity.CENTER);
        label.setTooltipText("仅显示 PDF 原页，不含手写笔迹"); u.add(panel,label,-1,34);
        thumbnails=new ListView(u.c); thumbnails.setDivider(null);
        thumbnails.setVerticalScrollBarEnabled(false);
        thumbnails.setSelector(android.R.color.transparent);
        thumbnails.setOnItemClickListener((a,v,i,id)->{ if(!ink.writing()) actions.jump(i); });
        u.add(panel,thumbnails,-1,0);
        u.add(work,panel,narrow?108:128,-1);

        // MainActivity rebuilds its containers on rotation. Keep focus with the session's canvas.
        if(ink.getParent() instanceof Stage) {
            field=(Stage)ink.getParent();
            if(field.getParent() instanceof ViewGroup) ((ViewGroup)field.getParent()).removeView(field);
        } else {
            if(ink.getParent() instanceof ViewGroup) ((ViewGroup)ink.getParent()).removeView(ink);
            field=new Stage((Activity)u.c);
            field.addView(ink,new FrameLayout.LayoutParams(-1,-1));
        }
        u.add(work,field,0,-1);
        layout(); controls(); history(false,false);
    }

    private ImageView button(LinearLayout row,int res,String text,Runnable click) {
        ImageView b=u.button(res,text,click);
        u.surface(b,0,9,4); u.pad(b,11,11); u.add(row,b,44,44);
        return b;
    }

    // Use the measured, inset-adjusted width, including in split screen. All widths are
    // reserved in physical pixels so independent dp rounding cannot push the last icon off.
    private void arrange(int available) {
        lastWidth=available;
        boolean focus=field.focus;
        int unit=pen.getLayoutParams().width;
        int spare=available-2*u.d(6)-2*u.d(4)-1-5*unit; // pens, focus and overflow
        spare=slot(back,!focus,spare);
        spare=slot(undo,true,spare);
        spare=slot(redo,true,spare);
        spare=slot(color,true,spare);
        spare=slot(weight,true,spare);
        spare=slot(page,true,spare);
        spare=slot(saved,!focus,spare);
        spare=slot(subjects,!focus,spare);
        spare=slot(panelToggle,!focus,spare);
        spare=slot(fit,!focus,spare);
        boolean arrows=!focus && spare>=2*unit;
        spare=slot(previous,arrows,spare);
        spare=slot(next,arrows,spare);
        int paletteExtra=5*u.d(44)-unit;
        boolean swatches=spare>=paletteExtra;
        palette.setVisibility(swatches?View.VISIBLE:View.GONE);
        if(swatches) { color.setVisibility(View.GONE); spare-=paletteExtra; }
        title.setVisibility(!focus && spare>=u.d(140)?View.VISIBLE:View.INVISIBLE);
    }

    private int slot(View v,boolean allowed,int free) {
        int width=v.getLayoutParams().width;
        boolean show=allowed && free>=width;
        v.setVisibility(show?View.VISIBLE:View.GONE);
        return show?free-width:free;
    }

    private void showTitle() {
        if(book!=null) Toast.makeText(u.c,book.path,Toast.LENGTH_LONG).show();
    }

    private void save() {
        if(!status.isEmpty()) Toast.makeText(u.c,status,Toast.LENGTH_SHORT).show();
        actions.save();
    }

    private void options() {
        if(ink.writing()) return;
        Ui.Menu menu=u.new Menu();
        if(title.getVisibility()!=View.VISIBLE && book!=null) menu.item(ic_page,book.title,this::showTitle);
        if(subjects.getVisibility()!=View.VISIBLE) menu.item(ic_subject,"学科中心",actions::subjects);
        if(panelToggle.getVisibility()!=View.VISIBLE && !field.focus)
            menu.item(ic_panel,expanded?"收起缩略图":"展开缩略图",this::togglePanel);
        if(undo.getVisibility()!=View.VISIBLE && undo.isEnabled()) menu.item(ic_undo,"撤销",actions::undo);
        if(redo.getVisibility()!=View.VISIBLE && redo.isEnabled()) menu.item(ic_redo,"重做",actions::redo);
        if(color.getVisibility()!=View.VISIBLE && palette.getVisibility()!=View.VISIBLE)
            menu.item(ic_colors,"选择颜色",this::chooseColor);
        if(weight.getVisibility()!=View.VISIBLE) menu.item(ic_width,"选择笔宽",this::chooseWidth);
        if(page.getVisibility()!=View.VISIBLE) menu.item(ic_page,"跳转页码",this::jump);
        if(previous.getVisibility()!=View.VISIBLE) {
            if(current>0) menu.item(ic_left,"上一页",()->jumpBy(-1));
            if(current+1<total) menu.item(ic_right,"下一页",()->jumpBy(1));
        }
        if(fit.getVisibility()!=View.VISIBLE) menu.item(ic_fit,"整页 / 适宽",ink::toggleFit);
        if(saved.getVisibility()!=View.VISIBLE) menu.item(ic_check,"保存",this::save);
        if(!field.focus) menu.item(ic_toolbar,"紧凑工具栏",compact,()->{
            compact=!compact;
            prefs.edit().putBoolean("compactToolbar",compact).apply();
            layout();
        });
        if(!field.focus && back.getVisibility()!=View.VISIBLE) menu.item(ic_back,"返回",actions::back);
        menu.show(more,198);
    }

    private void select(PdfInkView.Mode mode) {
        if(ink.writing()) return;
        if(ink.getMode()==mode && mode!=PdfInkView.Mode.ERASER) { chooseWidth(); return; }
        ink.setMode(mode); controls();
    }

    private void controls() {
        boolean high=ink.markerSelected();
        boolean erase=ink.getMode()==PdfInkView.Mode.ERASER;
        for(ImageView item:new ImageView[]{pen,marker,eraser}) {
            boolean active=item==(erase?eraser:high?marker:pen);
            item.setColorFilter(active?BLUE:SUB);
            int pad=field.focus || compact?11:12;
            u.surface(item,active?TINT:0,9,4); u.pad(item,pad,pad); item.setSelected(active);
        }
        palette.removeAllViews(); swatches(palette,null);
        inkDot.setBackground(u.shape(ink.color(),12,0));
        color.setAlpha(erase?.55f:1f);
        u.label(color,"选择颜色");
        widthDot.setBackground(u.shape(erase?FAINT:TEXT,8,0));
        int diameter=u.d(sampleSize(ink.width()));
        widthDot.setLayoutParams(new LinearLayout.LayoutParams(diameter,diameter));
        widthText.setText(number(ink.width())); widthText.setTextColor(erase?FAINT:TEXT);
        weight.setContentDescription("笔宽");
        weight.setTooltipText(ink.penName()+"笔宽 "+number(ink.width()));
    }

    private void swatches(LinearLayout row,Ui.Menu menu) {
        boolean high=ink.markerSelected();
        int[] colors=high?MARKERS:INKS;
        for(int i=0;i<colors.length;i++) {
            int value=colors[i];
            boolean selected=ink.getMode()!=PdfInkView.Mode.ERASER && value==ink.color();
            FrameLayout choice=new FrameLayout(u.c);
            choice.setSelected(selected); u.label(choice,(high?MARK_NAMES:NAMES)[i]);
            View dot=new View(u.c);
            dot.setBackground(u.shape(value,12,0));
            choice.addView(dot,new FrameLayout.LayoutParams(u.d(18),u.d(18),Gravity.CENTER));
            if(selected) {
                View ring=new View(u.c); ring.setBackground(u.shape(0,14,value));
                choice.addView(ring,new FrameLayout.LayoutParams(u.d(26),u.d(26),Gravity.CENTER));
            }
            u.tap(choice,0,20,()->{
                if(menu!=null) menu.dismiss();
                if(!ink.writing()) { ink.color(value); controls(); }
            });
            u.add(row,choice,menu==null?44:0,44);
        }
    }

    private void chooseColor() {
        if(ink.writing()) return;
        Ui.Menu menu=u.new Menu();
        LinearLayout row=u.row();
        swatches(row,menu); u.add(menu.body,row,-1,44);
        menu.show(color.isShown()?color:more,240);
    }

    private static String number(float n) { return n==(int)n?String.valueOf((int)n):String.valueOf(n); }
    private int sampleSize(float n) {
        return Math.max(2,Math.round(ink.markerSelected()?n*.55f:n*2.4f));
    }

    private void chooseWidth() {
        if(ink.writing()) return;
        float[] widths=ink.markerSelected()?new float[]{7,10,14,18,24}:new float[]{.8f,1.2f,1.5f,2,2.5f,3.5f,5};
        Ui.Menu menu=u.new Menu();
        LinearLayout row=u.row();
        for(float w:widths) {
            boolean active=ink.width()==w;
            LinearLayout choice=u.col(); choice.setGravity(Gravity.CENTER);
            FrameLayout sample=new FrameLayout(u.c);
            View dot=new View(u.c); dot.setBackground(u.shape(ink.color(),8,0));
            int size=u.d(sampleSize(w));
            sample.addView(dot,new FrameLayout.LayoutParams(size,size,Gravity.CENTER));
            u.add(choice,sample,-1,24);
            TextView label=u.text(number(w),12,active?BLUE:SUB,active);
            label.setGravity(Gravity.CENTER); u.add(choice,label,-1,20);
            u.label(choice,ink.penName()+"笔宽 "+number(w)); choice.setSelected(active);
            u.tap(choice,active?TINT:0,9,()->{
                menu.dismiss();
                if(!ink.writing()) { ink.width(w); controls(); }
            });
            u.add(row,choice,0,52);
        }
        u.add(menu.body,row,-1,52);
        menu.show(weight.isShown()?weight:more,10+widths.length*46);
    }

    private void jumpBy(int delta) {
        int dest=current+delta;
        if(!ink.writing() && dest>=0 && dest<total) actions.jump(dest);
    }

    private void jump() {
        if(ink.writing() || total<=0) return;
        EditText value=new EditText(u.c);
        value.setInputType(InputType.TYPE_CLASS_NUMBER); value.setText(String.valueOf(current+1));
        value.setGravity(Gravity.CENTER); value.setSelectAllOnFocus(true); value.setSingleLine();
        value.setImeOptions(EditorInfo.IME_ACTION_GO);
        LinearLayout box=u.col(); u.pad(box,20,5); u.add(box,value,-1,52);
        AlertDialog dialog=new AlertDialog.Builder(u.c).setTitle("跳转页码 · 共 "+total+" 页")
                .setView(box).setPositiveButton("跳转",null).setNegativeButton("取消",null).create();
        dialog.setOnShowListener(ev->{
            View.OnClickListener submit=v->{
                try {
                    int n=Integer.parseInt(value.getText().toString());
                    if(n>=1 && n<=total) { dialog.dismiss(); actions.jump(n-1); return; }
                } catch(NumberFormatException ignored) {}
                value.setError("请输入 1 至 "+total+" 之间的页码");
            };
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(submit);
            value.setOnEditorActionListener((v,id,e)->{submit.onClick(v);return true;});
            value.requestFocus();
        });
        u.showDialog(dialog,336);
    }

    private void togglePanel() {
        if(ink.writing()) return;
        expanded=!expanded;
        prefs.edit().putBoolean("panel"+narrow,expanded).apply();
        layout();
    }

    boolean exitFocus() {
        if(!field.focus) return false;
        if(!ink.writing()) toggleFocus();
        return true;
    }

    private void toggleFocus() {
        if(ink.writing()) return;
        field.toggle();
        layout();
    }

    private void layout() {
        boolean focus=field.focus;
        lastWidth=-1;
        int side=focus || compact?44:48;
        int px=u.d(side);
        if(pen.getLayoutParams().width!=px) {
            for(ImageView b:new ImageView[]{back,panelToggle,subjects,undo,redo,pen,marker,eraser,
                    previous,next,fit,saved,fullscreen,more}) {
                b.setLayoutParams(new LinearLayout.LayoutParams(px,px));
                int pad=side==44?11:12;
                u.pad(b,pad,pad);
            }
            color.setLayoutParams(new LinearLayout.LayoutParams(px,px));
            weight.setLayoutParams(new LinearLayout.LayoutParams(u.d(56),px));
            page.setLayoutParams(new LinearLayout.LayoutParams(u.d(80),px));
        }
        ViewGroup.LayoutParams params=top.getLayoutParams();
        params.height=u.d(focus?44:compact?48:56);
        top.setLayoutParams(params);
        fullscreen.setImageResource(focus?ic_exit_focus:ic_focus);
        fullscreen.setColorFilter(focus?BLUE:SUB);
        u.label(fullscreen,focus?"退出专注阅读":"专注阅读");
        panelToggle.setColorFilter(expanded?BLUE:SUB);
        panelToggle.setSelected(expanded);
        panelToggle.setTooltipText(expanded?"收起缩略图":"展开缩略图");
        boolean show=expanded && !focus;
        if(show!=(panel.getVisibility()==View.VISIBLE)) {
            panel.setVisibility(show?View.VISIBLE:View.GONE);
            thumbnails.removeCallbacks(followPage);
            if(show && book!=null) alignPage();
        }
    }

    // Scope status bar changes to this visible reader. Leave navigation and cutouts alone.
    private static final class Stage extends FrameLayout {
        private final Window window;
        private boolean focus, applied, hadFullscreen, restoreStatus=true;
        private int previousBehavior;

        Stage(Activity activity) { super(activity); window=activity.getWindow(); }

        void toggle() {
            if(!focus && Build.VERSION.SDK_INT>=30) {
                WindowInsets insets=window.getDecorView().getRootWindowInsets();
                restoreStatus=insets==null || insets.isVisible(WindowInsets.Type.statusBars());
            }
            focus=!focus;
            applyBars(focus);
        }

        @Override public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            applyBars(visible && focus);
        }

        @Override protected void onDetachedFromWindow() {
            applyBars(false);
            super.onDetachedFromWindow();
        }

        @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
            super.onWindowFocusChanged(hasWindowFocus);
            if(hasWindowFocus && isShown() && focus) applyBars(true);
        }

        @SuppressWarnings("deprecation")
        void applyBars(boolean hide) {
            if(!hide && !applied) return;
            if(Build.VERSION.SDK_INT>=30) {
                WindowInsetsController bars=window.getInsetsController();
                if(bars==null) return;
                if(hide) {
                    if(!applied) previousBehavior=bars.getSystemBarsBehavior();
                    bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    bars.hide(WindowInsets.Type.statusBars());
                } else {
                    bars.setSystemBarsBehavior(previousBehavior);
                    if(restoreStatus) bars.show(WindowInsets.Type.statusBars());
                }
            } else {
                int flag=WindowManager.LayoutParams.FLAG_FULLSCREEN;
                if(hide) {
                    if(!applied) hadFullscreen=(window.getAttributes().flags & flag)!=0;
                    window.addFlags(flag);
                } else if(!hadFullscreen) window.clearFlags(flag);
            }
            applied=hide;
            window.getDecorView().requestApplyInsets();
        }
    }

    void render(PdfEntry entry,int index,int count) {
        boolean reset=book==null || count!=total || entry.modified!=book.modified
                || !Objects.equals(entry.id,book.id) || !Objects.equals(entry.uri,book.uri);
        if(!reset && current==index) return;
        int old=current;
        current=index; total=count;
        if(reset) {
            book=entry;
            title.setText(book.title);
            title.setTooltipText(book.path);
        }
        page.setText((current+1)+" / "+total);
        if(Build.VERSION.SDK_INT>=30) page.setStateDescription(page.getText());
        enable(previous,current>0); enable(next,current+1<total);
        if(reset) {
            thumbnails.removeCallbacks(followPage);
            thumbnails.setAdapter(new Pages());
            if(panel.getVisibility()==View.VISIBLE) alignPage();
            return;
        }
        // Hidden lists also retain their children. Refresh just the two existing labels.
        markThumbnail(old,false);
        markThumbnail(current,true);
        thumbnails.removeCallbacks(followPage);
        if(panel.getVisibility()==View.VISIBLE && (!currentInView() || thumbnails.isLayoutRequested()))
            thumbnails.postDelayed(followPage,70);
    }

    private void markThumbnail(int i,boolean selected) {
        View child=thumbnails.getChildAt(i-thumbnails.getFirstVisiblePosition());
        if(child instanceof Thumbnail && ((Thumbnail)child).position==i)
            ((Thumbnail)child).highlight(selected);
    }

    private boolean currentInView() {
        View child=thumbnails.getChildAt(current-thumbnails.getFirstVisiblePosition());
        return child instanceof Thumbnail && ((Thumbnail)child).position==current
                && child.getTop()>=0 && child.getBottom()<=thumbnails.getHeight();
    }

    private final Runnable followPage=this::alignPage;
    private void alignPage() {
        if(total==0 || panel.getVisibility()!=View.VISIBLE || currentInView()) return;
        int row=u.d(narrow?146:162);
        int offset=Math.max(0,(thumbnails.getHeight()-row)/2);
        thumbnails.setSelectionFromTop(current,offset);
    }

    private static void enable(View button,boolean enabled) {
        button.setEnabled(enabled); button.setAlpha(enabled?1f:.32f);
    }
    void history(boolean canUndo,boolean canRedo) { enable(undo,canUndo); enable(redo,canRedo); }

    void status(String s,boolean error) {
        status=s;
        u.label(saved,s+"，点击保存");
        boolean waiting=s.startsWith("正在")||s.startsWith("保存中")||s.equals("本机草稿");
        saved.setImageResource(error?ic_alert:waiting?ic_clock:ic_check);
        saved.setColorFilter(error?ERROR:waiting?GOLD:GREEN);
        notice.setVisibility(error?View.VISIBLE:View.GONE);
        if(error) { notice.setText(s); notice.setTooltipText(s); }
    }

    private final class Thumbnail extends LinearLayout {
        final FrameLayout border;
        final ImageView preview;
        final TextView number;
        int position=-1;
        PdfEntry source;
        Thumbnail() {
            super(u.c); setOrientation(VERTICAL); setGravity(Gravity.CENTER); u.pad(this,0,4);
            border=new FrameLayout(u.c); u.pad(border,3,3);
            preview=new ImageView(u.c); preview.setBackgroundColor(PAPER);
            preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            border.addView(preview,new FrameLayout.LayoutParams(-1,-1));
            u.add(this,border,narrow?82:94,narrow?114:130);
            number=u.text("",12,SUB,true); number.setGravity(Gravity.CENTER);
            u.add(this,number,-1,24);
        }
        void bind(int i) {
            if(source!=book || position!=i || preview.getDrawable()==null) {
                previews.bind(preview,book,i);
                source=book;
            }
            position=i;
            number.setText(String.valueOf(i+1));
            highlight(i==current);
        }
        void highlight(boolean active) {
            border.setBackground(u.shape(active?TINT:PAPER,6,active?BLUE:LINE));
            number.setTextColor(active?BLUE:SUB);
            setActivated(active);
            setContentDescription("第 "+(position+1)+" 页"+(active?"，当前页":""));
        }
    }

    private final class Pages extends BaseAdapter {
        public int getCount(){return total;}
        public Object getItem(int i){return i;}
        public long getItemId(int i){return i;}
        public boolean hasStableIds(){return true;}
        public View getView(int i,View recycled,ViewGroup parent) {
            Thumbnail thumb=recycled instanceof Thumbnail?(Thumbnail)recycled:new Thumbnail();
            thumb.bind(i);
            return thumb;
        }
    }
}
