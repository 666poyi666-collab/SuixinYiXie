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
import static local.poyi.handnote.PdfInkView.Mode;

/** One row, measured in physical pixels. Changing tools never relays out the paper. */
final class ReaderScreen {
    interface Actions {
        void retryInk(); default void sync(){} void subjects(); void back(); void jump(int index); void undo(); void redo(); void save();
    }
    final LinearLayout root;
    private final LinearLayout top, panel, palette, weights, selection, tools;
    private final ImageView back, undo, redo, pen, marker, eraser, line, shape, lasso, box, panelToggle, saved,
            subjects, previous, next, fit, fullscreen, more, cloud;
    private final TextView page, title, notice, selected;
    private final FrameLayout rainbow;
    private final ListView thumbnails;
    private final PdfInkView ink;
    private final Ui u;
    private final Actions actions;
    private final Previews previews;
    private final SharedPreferences prefs;
    private final Stage field;
    FrameLayout paper(){return field;}
    private final PenStudio studio;
    private final boolean narrow;
    private boolean compact, expanded;
    private PdfEntry book;
    private int current, total, lastWidth=-1;
    private String status="";

    ReaderScreen(Ui u,PdfInkView ink,SharedPreferences prefs,Previews previews,Actions actions) {
        this.u=u; this.ink=ink; this.actions=actions; this.previews=previews; this.prefs=prefs;
        narrow=u.width<900;
        compact=prefs.getBoolean("compactToolbar",true);
        expanded=prefs.getBoolean("panel"+narrow,false);
        root=u.col();root.setBackgroundColor(PAPER);
        top=new LinearLayout(u.c) {
            @Override protected void onMeasure(int w,int h) {
                int available=MeasureSpec.getSize(w);
                if(available!=lastWidth)arrange(available);
                super.onMeasure(w,h);
            }
        };
        top.setGravity(Gravity.CENTER_VERTICAL);
        u.pad(top,5,0);u.add(root,top,-1,42);
        back=button(top,ic_back,"返回书库",actions::back);
        panelToggle=button(top,ic_panel,"缩略图",this::togglePanel);
        subjects=button(top,ic_subject,"快速跳题",actions::subjects);
        title=u.text("",13,TEXT,true);u.pad(title,7,0);title.setOnClickListener(v->showTitle());
        u.add(top,title,0,-1);
        undo=button(top,ic_undo,"撤销",actions::undo);
        redo=button(top,ic_redo,"重做",actions::redo);
        u.gap(top,4);u.divider(top,true);u.gap(top,4);
        tools=u.row();u.add(top,tools,-2,-1);
        pen=button(tools,ic_pen,"钢笔",()->select(Mode.PEN));
        marker=button(tools,ic_marker,"荧光笔",()->select(Mode.MARKER));
        eraser=button(tools,ic_erase,"整笔橡皮",()->select(Mode.ERASER));
        lasso=button(tools,ic_lasso,"套索",()->select(Mode.LASSO));
        line=button(tools,ic_line,"直线",()->select(Mode.LINE));
        shape=button(tools,ic_shape,"图形",this::geometry);
        box=button(tools,ic_pinbox,"常用笔盒",this::presets);
        studio=new PenStudio(u,ink,prefs,box,this::controls);
        for(ImageView t:new ImageView[]{pen,marker,line})t.setOnLongClickListener(v->{
            if(ink.writing())return true;
            ink.setMode(v==pen?Mode.PEN:v==marker?Mode.MARKER:Mode.LINE);
            studio.properties(v,-1);return true;
        });
        eraser.setOnLongClickListener(v->{
            if(!ink.writing())studio.eraser(v);
            return true;
        });
        shape.setOnLongClickListener(v->{studio.properties(v,-1);return true;});
        box.setOnLongClickListener(v->{studio.properties(v,-1);return true;});
        u.gap(top,4);u.divider(top,true);u.gap(top,4);
        palette=u.row();u.add(top,palette,175,40);
        rainbow=studio.rainbow(this::chooseColor);u.add(top,rainbow,36,40);
        weights=u.row();weights.setBackground(u.shape(SOFT,12,0));
        u.add(top,weights,102,34);
        u.add(top,new Space(u.c),0,1);
        previous=button(top,ic_left,"上一页",()->jumpBy(-1));
        page=u.center("",13,TEXT,true);u.label(page,"跳转页码");
        page.setAutoSizeTextTypeUniformWithConfiguration(10,13,1,TypedValue.COMPLEX_UNIT_SP);
        u.tap(page,SOFT,9,this::jump);u.surface(page,SOFT,10,4);
        u.add(top,page,76,40);
        next=button(top,ic_right,"下一页",()->jumpBy(1));
        fit=button(top,ic_fit,"切换整页或适宽",ink::toggleFit);
        saved=button(top,ic_check,"保存",this::save);
        saved.setOnLongClickListener(v->{actions.sync();return true;});
        cloud=button(top,ic_cloud,"同步中心",actions::sync);
        fullscreen=button(top,ic_focus,"专注阅读",this::toggleFocus);
        more=button(top,ic_more,"更多选项",this::options);
        notice=u.text("",13,ERROR,true);notice.setBackgroundColor(blend(PAPER,ERROR,.08f));u.pad(notice,14,0);
        notice.setOnClickListener(v->save());notice.setVisibility(View.GONE);
        u.add(root,notice,-1,38);u.divider(root,false);
        LinearLayout work=u.row();u.add(root,work,-1,0);
        panel=u.col();panel.setBackgroundColor(RAIL);
        TextView label=u.center("原页预览",12,SUB,true);
        label.setTooltipText("仅显示 PDF 原页，不含手写笔迹");u.add(panel,label,-1,32);
        thumbnails=new ListView(u.c); thumbnails.setDivider(null);
        thumbnails.setVerticalScrollBarEnabled(false);thumbnails.setSelector(android.R.color.transparent);
        thumbnails.setOnItemClickListener((a,v,i,id)->{if(!ink.writing())actions.jump(i);});
        u.add(panel,thumbnails,-1,0);u.add(work,panel,narrow?100:112,-1);
        if(ink.getParent() instanceof Stage) {
            field=(Stage)ink.getParent();
            if(field.getParent() instanceof ViewGroup)((ViewGroup)field.getParent()).removeView(field);
            while(field.getChildCount()>1)field.removeViewAt(1);
        } else {
            if(ink.getParent() instanceof ViewGroup)((ViewGroup)ink.getParent()).removeView(ink);
            field=new Stage((Activity)u.c);
            field.addView(ink,new FrameLayout.LayoutParams(-1,-1));
        }
        ink.setBackgroundColor(dark?0xff10141c:warm?0xffe7dfce:0xffebeff5);
        u.add(work,field,0,-1);
        selection=u.row();u.pad(selection,8,3);selection.setElevation(u.d(8));
        selection.setBackground(u.shape(PAPER,22,LINE));selection.setClickable(true);
        selected=u.center("",13,BLUE,true);u.pad(selected,10,0);u.add(selection,selected,-2,40);
        u.divider(selection,true);u.gap(selection,3);
        button(selection,ic_copy,"复制选中笔迹",ink::copySelection);
        ImageView remove=button(selection,ic_trash,"删除选中笔迹",ink::deleteSelection);remove.setColorFilter(ERROR);
        button(selection,ic_check,"完成调整",ink::clearSelection).setColorFilter(BLUE);
        FrameLayout.LayoutParams floating=new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER_HORIZONTAL|Gravity.BOTTOM);
        floating.bottomMargin=u.d(15);
        field.addView(selection,floating);
        ink.setSelectionListener(count->{
            selection.setVisibility(count>0?View.VISIBLE:View.GONE);
            if(count>0){
                selected.setText("已选 "+count+" 笔");
                boolean above=ink.selectionCenterY()>ink.getHeight()*.56f;
                floating.gravity=Gravity.CENTER_HORIZONTAL|(above?Gravity.TOP:Gravity.BOTTOM);
                floating.topMargin=above?u.d(13):0;
                floating.bottomMargin=above?0:u.d(13);selection.setLayoutParams(floating);
            }
        });
        layout();controls();history(false,false);
    }

    private ImageView button(LinearLayout row,int res,String text,Runnable click){
        ImageView b=u.button(res,text,click);
        u.surface(b,0,10,3);u.pad(b,10,10);u.add(row,b,40,40);
        return b;
    }
    private int slot(View v,boolean requested,int space) {
        int width=v.getLayoutParams().width;
        boolean show=requested&&space>=width;
        v.setVisibility(show?View.VISIBLE:View.GONE);
        return show?space-width:space;
    }
    private void arrange(int available) {
        lastWidth=available;
        boolean focus=field.focus;
        int unit=pen.getLayoutParams().width;
        // Keep direct tools on the toolbar. Secondary actions have an overflow equivalent.
        int free=available-top.getPaddingLeft()-top.getPaddingRight()-u.d(4)*4-2-4*unit;
        free=slot(back,!focus,free);
        free=slot(undo,true,free);
        free=slot(box,true,free);
        free=slot(line,true,free);
        free=slot(rainbow,true,free);
        free=slot(fullscreen,true,free);
        free=slot(subjects,!focus,free);
        free=slot(redo,true,free);
        free=slot(lasso,true,free);
        free=slot(page,true,free);
        free=slot(cloud,!focus,free);
        free=slot(shape,true,free);
        int count=free>=u.d(3*35)?3:0;
        if(count>0)free-=u.d(3*35);
        free=slot(weights,true,free);
        free=slot(panelToggle,!focus,free);
        if(count==3 && free>=u.d(5*35)-u.d(3*35)) {
            count=5;free-=u.d(5*35)-u.d(3*35);
        }
        palette.getLayoutParams().width=u.d(35*count);
        palette.setVisibility(count==0?View.GONE:View.VISIBLE);
        for(int n=0;n<palette.getChildCount();n++)palette.getChildAt(n).setVisibility(n<count?View.VISIBLE:View.GONE);
        free=slot(saved,!focus,free);
        free=slot(fit,!focus,free);
        boolean arrows=!focus && free>=2*unit;
        free=slot(previous,arrows,free);free=slot(next,arrows,free);
        title.setVisibility(!focus&&free>=u.d(154)?View.VISIBLE:View.INVISIBLE);
    }
    private void showTitle(){
        if(book!=null)Toast.makeText(u.c,book.path,Toast.LENGTH_LONG).show();
    }
    private void save(){
        if(retrying()){
            actions.retryInk();
            Toast.makeText(u.c,"正在重新读取笔迹",Toast.LENGTH_SHORT).show();return;
        }
        if(!status.isEmpty())Toast.makeText(u.c,status,Toast.LENGTH_SHORT).show();
        actions.save();
    }
    private View at(View intended){return intended.isShown()?intended:more;}
    private void geometry(){studio.geometry(at(shape));}
    private void presets(){studio.presets(at(box));}
    private void chooseColor(){studio.colors(at(rainbow));}
    private void options(){
        if(ink.writing())return;
        Ui.Menu menu=u.new Menu();
        if(title.getVisibility()!=View.VISIBLE&&book!=null)menu.item(ic_page,book.title,this::showTitle);
        if(!subjects.isShown())menu.item(ic_subject,"快速跳题",actions::subjects);
        if(!cloud.isShown())menu.item(ic_cloud,"同步中心",actions::sync);
        if(!panelToggle.isShown()&&!field.focus)
            menu.item(ic_panel,expanded?"收起缩略图":"展开缩略图",this::togglePanel);
        if(!undo.isShown()&&undo.isEnabled())menu.item(ic_undo,"撤销",actions::undo);
        if(!redo.isShown()&&redo.isEnabled())menu.item(ic_redo,"重做",actions::redo);
        if(!box.isShown())menu.item(ic_pinbox,"常用笔盒",this::presets);
        if(!shape.isShown()||!line.isShown())menu.item(ic_shape,"直线与图形",this::geometry);
        if(!lasso.isShown())menu.item(ic_lasso,"套索",()->select(Mode.LASSO));
        if(!rainbow.isShown())menu.item(ic_colors,"选择颜色",this::chooseColor);
        menu.item(ic_width,"画笔设置",()->studio.properties(more,-1));
        if(!page.isShown())menu.item(ic_page,"跳转页码",this::jump);
        if(!previous.isShown()){
            if(current>0)menu.item(ic_left,"上一页",()->jumpBy(-1));
            if(current+1<total)menu.item(ic_right,"下一页",()->jumpBy(1));
        }
        if(!fit.isShown())menu.item(ic_fit,"整页 / 适宽",ink::toggleFit);
        if(!saved.isShown())menu.item(ic_check,"保存",this::save);
        if(!field.focus)menu.item(ic_toolbar,"紧凑工具栏",compact,()->{
            compact=!compact;prefs.edit().putBoolean("compactToolbar",compact).apply();layout();controls();
        });
        if(!fullscreen.isShown())menu.item(ic_focus,field.focus?"退出专注":"专注阅读",this::toggleFocus);
        if(!back.isShown())menu.item(ic_back,"返回",actions::back);
        menu.show(more,204);
    }
    private void select(Mode mode) {
        if(ink.writing())return;
        if(ink.getMode()==mode && PenBox.ink(mode)){
            studio.properties(at(mode==Mode.PEN?pen:mode==Mode.MARKER?marker:line),-1);return;
        }
        if(mode==ink.getMode()&&mode==Mode.ERASER){studio.eraser(at(eraser));return;}
        if(mode==ink.getMode()&&mode==Mode.LASSO)mode=Mode.PEN;
        ink.setMode(mode);controls();
    }
    private void controls(){
        Mode mode=ink.getMode();
        boolean high=ink.markerSelected();
        ImageView active=mode==Mode.ERASER?eraser:mode==Mode.LASSO?lasso:mode==Mode.LINE?line:
                mode==Mode.MARKER?marker:mode==Mode.PEN?pen:shape;
        shape.setImageResource(active==shape?PenStudio.icon(mode):ic_shape);
        for(ImageView item:new ImageView[]{pen,marker,eraser,lasso,line,shape}){
            boolean on=item==active;
            item.setColorFilter(on?BLUE:SUB);item.setSelected(on);
            u.surface(item,on?TINT:0,10,3);
            int pad=field.focus||compact?9:11;u.pad(item,pad,pad);
        }
        u.label(eraser,ink.eraseKind().title+" · 再点调整");
        eraser.setTooltipText(ink.eraseKind().title+" · 长按设置压感橡皮、大小和擦除方式");
        palette.removeAllViews();weights.removeAllViews();
        PenBox.Preset style=studio.active();
        for(int value:studio.box.favorites(high,style.color)){
            FrameLayout choice=studio.swatch(value,value==style.color&&PenBox.ink(mode),17,()->studio.color(value));
            choice.setOnLongClickListener(v->{chooseColor();return true;});
            u.add(palette,choice,0,-1);
        }
        for(float width:PenBox.widths(high)){
            boolean on=PenBox.ink(mode)&&Math.abs(style.width-width)<.01f;
            FrameLayout key=studio.weight(width,high,on,()->{
                if(on)studio.properties(weights,-1);else studio.width(width);
            });
            key.setOnLongClickListener(v->{studio.properties(weights,-1);return true;});
            u.add(weights,key,0,-1);
        }
        palette.setAlpha(PenBox.ink(mode)?1:.62f);weights.setAlpha(palette.getAlpha());
        lastWidth=-1;top.requestLayout();
    }
    void receipt(ReceiptBook.Stamp stamp,String issue){
        int tint=stamp==null?SUB:stamp.resolved()?GREEN:GOLD;
        cloud.setImageResource(stamp!=null&&stamp.resolved()?ic_cloud_check:ic_cloud);
        cloud.setColorFilter(!issue.isEmpty()?GOLD:tint);
        u.label(cloud,"同步中心"+(stamp==null?"":" · "+stamp.label()));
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
        layout();controls();
    }

    private void layout() {
        boolean focus=field.focus;
        lastWidth=-1;
        int side=focus||compact?40:46;
        int px=u.d(side);
        for(ImageView b:new ImageView[]{back,panelToggle,subjects,undo,redo,pen,marker,eraser,lasso,
                line,shape,box,previous,next,fit,saved,cloud,fullscreen,more}){
            if(b.getLayoutParams().width!=px)b.setLayoutParams(new LinearLayout.LayoutParams(px,px));
            int pad=side==40?10:12;
            u.pad(b,pad,pad);
        }
        ViewGroup.LayoutParams params=top.getLayoutParams();
        params.height=u.d(focus?40:compact?42:50);
        top.setLayoutParams(params);
        fullscreen.setImageResource(focus?ic_exit_focus:ic_focus);
        fullscreen.setColorFilter(focus?BLUE:SUB);
        u.label(fullscreen,focus?"退出专注阅读":"专注阅读");
        panelToggle.setColorFilter(expanded?BLUE:SUB);
        panelToggle.setSelected(expanded);
        panelToggle.setTooltipText(expanded?"收起缩略图":"展开缩略图");
        boolean show=expanded&&!focus;
        if(show!=(panel.getVisibility()==View.VISIBLE)){
            panel.setVisibility(show?View.VISIBLE:View.GONE);
            thumbnails.removeCallbacks(followPage);
            if(show&&book!=null)alignPage();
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

    private boolean retrying(){return status.startsWith("笔迹刷新失败")||status.startsWith("正在重试");}
    void status(String s,boolean error) {
        status=s;
        boolean legacy=s.startsWith("旧版笔迹");
        u.label(saved,legacy?s:s+(retrying()?"，点击重试":"，点击保存"));
        boolean waiting=s.startsWith("正在")||s.startsWith("保存中")||s.equals("本机草稿");
        saved.setImageResource(error?ic_alert:waiting?ic_clock:ic_check);
        saved.setColorFilter(error?ERROR:waiting?GOLD:GREEN);
        notice.setVisibility(error||legacy?View.VISIBLE:View.GONE);
        if(error||legacy){
            notice.setTextColor(legacy?SUB:ERROR);
            notice.setBackgroundColor(blend(PAPER,legacy?SUB:ERROR,.08f));
            notice.setText(s);notice.setTooltipText(s);
        }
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
