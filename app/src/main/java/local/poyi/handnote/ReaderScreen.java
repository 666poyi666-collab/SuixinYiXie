package local.poyi.handnote;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.R.drawable.*;

final class ReaderScreen {
    interface Actions {
        void subjects(); void back(); void jump(int index); void undo(); void redo(); void save();
    }
    final LinearLayout root;
    private final LinearLayout top, tools, panel, palette;
    private final ImageView undo,redo,pen,marker,eraser,panelToggle,saved;
    private final TextView page,title,weight,notice;
    private final ListView thumbnails;
    private final PdfInkView ink;
    private final Ui u;
    private final Actions actions;
    private final Previews previews;
    private final SharedPreferences prefs;
    private final FrameLayout field;
    private final ImageView restore;
    private final boolean compact;
    private boolean focus,expanded;
    private PdfEntry book;
    private int current,total;
    private String status="";
    private static final int[] INKS={0xff202635,0xff254fc9,0xffd73b49,0xff15816a,0xff8751c8};
    private static final int[] MARKERS={0xffffbf19,0xff50d89a,0xff4bc5ff,0xfff6719e,0xffb781ff};
    private static final String[] NAMES={"墨黑","靛蓝","朱红","松绿","紫色"};
    private static final String[] MARK_NAMES={"金黄","薄荷","天蓝","粉色","紫色"};

    ReaderScreen(Ui u, PdfInkView ink, SharedPreferences prefs, Previews previews, Actions actions) {
        this.u=u; this.ink=ink; this.actions=actions; this.previews=previews; this.prefs=prefs;
        compact=u.width<1020;
        expanded=prefs.getBoolean("panel"+compact,!compact);
        root=u.col(); root.setBackgroundColor(PAPER);
        top=u.row(); u.pad(top,10,0); u.add(root,top,-1,compact?53:66);
        u.add(top,u.button(ic_back,"返回书库",actions::back),44,44);
        panelToggle=u.button(ic_panel,"缩略图",()->{
            expanded=!expanded; prefs.edit().putBoolean("panel"+compact,expanded).apply(); layout();
        });
        u.add(top,panelToggle,42,42);
        u.add(top,u.button(ic_grid,"本页学科",actions::subjects),40,42); u.gap(top,4);
        title=u.text("",15,TEXT,true);
        title.setOnClickListener(v->{ if(book!=null) Toast.makeText(u.c,book.path,Toast.LENGTH_LONG).show(); });
        u.add(top,title,0,-1);
        tools=u.row(); tools.setGravity(Gravity.CENTER);
        undo=u.button(ic_undo,"撤销",actions::undo); redo=u.button(ic_redo,"重做",actions::redo);
        u.add(tools,undo,42,42); u.add(tools,redo,42,42);
        u.gap(tools,7); u.divider(tools,true); u.gap(tools,9);
        pen=u.button(ic_pen,PenProfile.Kind.FOUNTAIN.name,()->select(PdfInkView.Mode.PEN));
        marker=u.button(ic_marker,PenProfile.Kind.HIGHLIGHTER.name,()->select(PdfInkView.Mode.MARKER));
        eraser=u.button(ic_erase,"整笔橡皮",()->select(PdfInkView.Mode.ERASER));
        for(ImageView b:new ImageView[]{pen,marker,eraser}) u.add(tools,b,44,44);
        u.gap(tools,12); u.divider(tools,true); u.gap(tools,10);
        palette=u.row(); u.add(tools,palette,-2,44);
        weight=u.text("",13,TEXT,true); weight.setGravity(Gravity.CENTER);
        u.tap(weight,SOFT,10,this::chooseWidth); weight.setContentDescription("笔宽");
        u.gap(tools,6); u.add(tools,weight,54,36);
        if(compact) { u.add(root,tools,-1,54); }
        else { u.add(top,tools,-2,48); u.gap(top,15); }
        u.gap(top,6); u.divider(top,true); u.gap(top,6);
        u.add(top,u.button(ic_left,"上一页",()->actions.jump(current-1)),40,40);
        page=u.text("",14,TEXT,true); page.setGravity(Gravity.CENTER); page.setContentDescription("跳转页码");
        u.tap(page,SOFT,9,this::jump); u.add(top,page,84,36);
        u.add(top,u.button(ic_right,"下一页",()->actions.jump(current+1)),40,40);
        u.add(top,u.button(ic_fit,"切换整页或适宽",ink::toggleFit),42,42);
        u.add(top,u.button(ic_focus,"专注阅读",()->focus(true)),42,42);
        saved=u.button(ic_check,"保存",()->{
            if(!status.isEmpty()) Toast.makeText(u.c,status,Toast.LENGTH_SHORT).show();
            actions.save();
        });
        u.add(top,saved,42,42);
        notice=u.text("",13,ERROR,true); notice.setBackgroundColor(0xfffff3eb); u.pad(notice,16,0);
        notice.setOnClickListener(v->actions.save()); notice.setVisibility(View.GONE);
        u.add(root,notice,-1,38); u.divider(root,false);
        LinearLayout work=u.row(); u.add(root,work,-1,0);
        panel=u.col(); panel.setBackgroundColor(0xfff6f7fb);
        TextView label=u.text("页面",14,SUB,true); u.pad(label,20,0); u.add(panel,label,-1,46);
        thumbnails=new ListView(u.c); thumbnails.setDivider(null); thumbnails.setVerticalScrollBarEnabled(false);
        thumbnails.setSelector(android.R.color.transparent);
        thumbnails.setOnItemClickListener((a,v,i,id)->actions.jump(i));
        u.add(panel,thumbnails,-1,0);
        u.add(work,panel,compact?132:164,-1);
        field=new FrameLayout(u.c); u.add(work,field,0,-1);
        if(ink.getParent() instanceof ViewGroup) ((ViewGroup)ink.getParent()).removeView(ink);
        field.addView(ink,new FrameLayout.LayoutParams(-1,-1));
        restore=u.button(ic_focus,"退出专注阅读",()->focus(false));
        restore.setBackground(u.shape(0xeeffffff,22,LINE));
        FrameLayout.LayoutParams floating=new FrameLayout.LayoutParams(u.d(44),u.d(44),Gravity.END|Gravity.TOP);
        floating.setMargins(0,u.d(12),u.d(12),0); field.addView(restore,floating);
        layout(); controls(); history(false,false);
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
            item.setBackground(u.shape(active?TINT:0,12,0)); item.setSelected(active);
        }
        palette.removeAllViews();
        int[] colors=high?MARKERS:INKS;
        for(int i=0;i<colors.length;i++) {
            int color=colors[i];
            boolean active=!erase && color==ink.color();
            FrameLayout tap=new FrameLayout(u.c);
            tap.setContentDescription((high?MARK_NAMES:NAMES)[i]);
            View dot=new View(u.c);
            dot.setBackground(u.shape(color,14,0));
            tap.addView(dot,new FrameLayout.LayoutParams(u.d(20),u.d(20),Gravity.CENTER));
            if(active) {
                View ring=new View(u.c); ring.setBackground(u.shape(0,16,color));
                tap.addView(ring,new FrameLayout.LayoutParams(u.d(30),u.d(30),Gravity.CENTER));
            }
            tap.setOnClickListener(v->{ ink.color(color); controls(); });
            u.add(palette,tap,36,42);
        }
        weight.setText(ink.width()==(int)ink.width()?""+(int)ink.width():""+ink.width());
        weight.setTextColor(erase?FAINT:TEXT);
    }
    private void chooseWidth() {
        if(ink.writing()) return;
        boolean high=ink.markerSelected();
        float[] widths=high?new float[]{7,10,14,18,24}:new float[]{0.8f,1.2f,1.5f,2,2.5f,3.5f,5};
        PopupMenu p=new PopupMenu(u.c,weight);
        for(int i=0;i<widths.length;i++)
            p.getMenu().add(0,i,i,ink.penName()+"  "+widths[i]);
        p.setOnMenuItemClickListener(item->{ink.width(widths[item.getItemId()]); controls(); return true;});
        p.show();
    }
    private void jump() {
        EditText value=new EditText(u.c);
        value.setInputType(InputType.TYPE_CLASS_NUMBER); value.setText(""+(current+1));
        value.setGravity(Gravity.CENTER); value.setSelectAllOnFocus(true); value.setSingleLine();
        AlertDialog dialog=new AlertDialog.Builder(u.c).setTitle("跳转到第几页（1–"+total+"）")
                .setView(value).setPositiveButton("跳转",null).setNegativeButton("取消",null).create();
        dialog.setOnShowListener(ev->{
            View.OnClickListener submit=v->{
                try {
                    int n=Integer.parseInt(value.getText().toString());
                    if(n>=1 && n<=total) { dialog.dismiss(); actions.jump(n-1); return; }
                } catch(NumberFormatException ignored) {}
                value.setError("请输入有效页码");
            };
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(submit);
            value.setOnEditorActionListener((v,id,e)->{submit.onClick(v);return true;});
        });
        dialog.show();
    }
    boolean exitFocus() { if(!focus) return false; focus(false); return true; }
    private void focus(boolean value) { focus=value; layout(); }
    private void layout() {
        top.setVisibility(focus?View.GONE:View.VISIBLE);
        tools.setVisibility(focus?View.GONE:View.VISIBLE);
        panel.setVisibility(expanded&&!focus?View.VISIBLE:View.GONE);
        panelToggle.setColorFilter(expanded?BLUE:SUB);
        restore.setVisibility(focus?View.VISIBLE:View.GONE);
        if(expanded && !focus && book!=null) thumbnails.setSelectionFromTop(current,u.d(8));
    }
    void render(PdfEntry entry,int index,int count) {
        boolean reset=entry!=book; book=entry; current=index; total=count;
        title.setText(book.title);
        page.setTextSize(total>999 ? 11 : 14);
        page.setText((index+1)+" / "+total);
        if(reset) thumbnails.setAdapter(new Pages());
        else ((Pages)thumbnails.getAdapter()).notifyDataSetChanged();
        if(current<=thumbnails.getFirstVisiblePosition() || current>=thumbnails.getLastVisiblePosition())
            thumbnails.setSelectionFromTop(Math.max(0,current-1),0);
    }
    void history(boolean canUndo,boolean canRedo) {
        undo.setEnabled(canUndo); undo.setAlpha(canUndo?1f:.3f);
        redo.setEnabled(canRedo); redo.setAlpha(canRedo?1f:.3f);
    }
    void status(String s,boolean error) {
        status=s; saved.setContentDescription(s+"，点击保存");
        boolean waiting=s.startsWith("正在")||s.startsWith("保存中")||s.equals("本机草稿");
        saved.setImageResource(error?ic_alert:waiting?ic_clock:ic_check);
        saved.setColorFilter(error?ERROR:waiting?GOLD:GREEN);
        notice.setVisibility(error?View.VISIBLE:View.GONE); notice.setText(s);
    }

    private final class Pages extends BaseAdapter {
        public int getCount(){return total;}
        public Object getItem(int i){return i;}
        public long getItemId(int i){return i;}
        public View getView(int i,View recycled,ViewGroup parent) {
            LinearLayout item=u.col(); item.setGravity(Gravity.CENTER); u.pad(item,0,4);
            FrameLayout border=new FrameLayout(u.c); u.pad(border,4,4);
            border.setBackground(u.shape(i==current?TINT:PAPER,6,i==current?BLUE:LINE));
            ImageView preview=new ImageView(u.c); preview.setBackgroundColor(PAPER);
            preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            previews.bind(preview,book,i); border.addView(preview,new FrameLayout.LayoutParams(-1,-1));
            u.add(item,border,compact?94:112,compact?130:154);
            TextView number=u.text(""+(i+1),13,i==current?BLUE:SUB,i==current);
            number.setGravity(Gravity.CENTER); u.add(item,number,-1,30);
            return item;
        }
    }
}
