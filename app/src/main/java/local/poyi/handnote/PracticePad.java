package local.poyi.handnote;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.PdfInkView.Mode;
import static local.poyi.handnote.R.drawable.*;

/** A private sheet for an independent attempt. It never has a PDF entry or an InkStore. */
final class PracticePad implements PdfInkView.Callback {
    final LinearLayout view;
    final PdfInkView ink;
    private final Ui u;
    private final LessonRun run;
    private final ImageView pen,marker,eraser,undo,redo,line,box;
    private final TextView state;
    private final PenStudio studio;
    private final LinearLayout palette;
    private boolean disposed;

    PracticePad(Ui u,LessonRun lesson) {
        this.u=u;run=lesson;
        view=u.col();view.setBackground(u.shape(PAPER,18,LINE));u.pad(view,2,2);
        view.setClipToOutline(true);
        ink=new PdfInkView(u.c,this);
        LinearLayout bar=u.row();bar.setGravity(Gravity.CENTER);
        undo=tool(bar,ic_undo,"撤销",()->{if(!ink.writing())run.history(false);});
        redo=tool(bar,ic_redo,"重做",()->{if(!ink.writing())run.history(true);});
        u.divider(bar,true);u.gap(bar,4);
        pen=tool(bar,ic_pen,"钢笔",()->choose(Mode.PEN));
        marker=tool(bar,ic_marker,"荧光笔",()->choose(Mode.MARKER));
        line=tool(bar,ic_line,"直线",()->choose(Mode.LINE));
        eraser=tool(bar,ic_erase,"整笔橡皮",()->choose(Mode.ERASER));
        u.gap(bar,4);u.divider(bar,true);u.gap(bar,4);
        palette=u.row();u.add(bar,palette,108,40);
        box=tool(bar,ic_pinbox,"常用笔盒",this::presets);
        studio=new PenStudio(u,ink,u.c.getSharedPreferences("handnote",Context.MODE_PRIVATE),box,this::controls);
        box.setOnLongClickListener(v->{studio.properties(box,-1);return true;});
        eraser.setOnLongClickListener(v->{if(!ink.writing())studio.eraser(v);return true;});
        HorizontalScrollView tools=new HorizontalScrollView(u.c);tools.setHorizontalScrollBarEnabled(false);
        tools.setFillViewport(true);tools.addView(bar,new FrameLayout.LayoutParams(-2,-1));
        if(!run.reviewInk)u.add(view,tools,-1,43);
        else u.add(view,u.center("上一次提交的笔迹 · 只读",14,SUB,true),-1,43);
        u.divider(view,false);
        ink.setBackgroundColor(RAIL);
        ink.setPage(paper(),run.reviewInk?run.previous:run.strokes,1,1);
        ink.setReadOnly(run.reviewInk);
        u.add(view,ink,-1,0);
        LinearLayout status=u.row();u.pad(status,12,0);
        u.add(status,u.icon(ic_tablet,FAINT,1),17,17);u.gap(status,5);
        state=u.text("",12,SUB,false);state.setOnClickListener(v->run.persist());
        u.add(status,state,0,-1);
        ImageView fit=tool(status,ic_fit,"整页或适宽",ink::toggleFit);
        u.pad(fit,10,10);u.add(view,status,-1,36);
        controls();refresh();
    }
    private Bitmap paper(){
        Bitmap page=Bitmap.createBitmap(1000,1414,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(page);canvas.drawColor(Color.WHITE);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);paint.setColor(0xffdce6f5);
        for(int y=24;y<1414;y+=32)for(int x=20;x<1000;x+=32)canvas.drawCircle(x,y,1.25f,paint);
        return page;
    }
    private void presets(){studio.presets(box);}
    private void choose(Mode mode){
        if(ink.writing())return;
        if(ink.getMode()==mode&&mode==Mode.ERASER){studio.eraser(eraser);return;}
        if(ink.getMode()==mode){
            studio.properties(mode==Mode.MARKER?marker:mode==Mode.LINE?line:pen,-1);return;
        }
        ink.setMode(mode);controls();
    }
    private void controls(){
        for(ImageView key:new ImageView[]{pen,marker,line,eraser}){
            boolean on=key==pen?ink.getMode()==Mode.PEN:key==marker?ink.getMode()==Mode.MARKER:
                    key==line?ink.getMode()==Mode.LINE:ink.getMode()==Mode.ERASER;
            key.setSelected(on);key.setColorFilter(on?BLUE:SUB);u.surface(key,on?TINT:0,9,3);u.pad(key,9,9);
        }
        palette.removeAllViews();PenBox.Preset p=studio.active();
        int[] colors=studio.box.favorites(ink.markerSelected(),p.color);
        for(int i=0;i<3;i++){
            int value=colors[i];
            FrameLayout choice=studio.swatch(value,p.color==value,17,()->studio.color(value));
            choice.setOnLongClickListener(v->{studio.colors(palette);return true;});u.add(palette,choice,0,40);
        }
    }
    private ImageView tool(LinearLayout row,int icon,String label,Runnable click){
        ImageView button=u.button(icon,label,click);u.add(row,button,39,39);return button;
    }
    void refresh(){
        if(disposed)return;
        if(!run.reviewInk)ink.setStrokes(run.strokes);
        undo.setEnabled(!run.undo.isEmpty());undo.setAlpha(undo.isEnabled()?1f:.33f);
        redo.setEnabled(!run.redo.isEmpty());redo.setAlpha(redo.isEnabled()?1f:.33f);
        state.setTextColor(!run.draftError.isEmpty()?ERROR:SUB);
        state.setText(run.reviewInk?"已提交的练习记录":!run.draftError.isEmpty()?"草稿保存失败 · 轻点重试":
            run.dirty()?"正在保存练习草稿":run.strokes.length()==0?"独立练习纸 · 原讲义保持不变":run.strokes.length()+" 笔  ·  草稿已存本机");
    }
    void dispose(){
        if(disposed)return;
        disposed=true;ink.releasePage();
    }
    @Override public void onStrokeCommitted(JSONObject stroke){run.append(stroke);}
    @Override public void onPageReplaced(JSONArray page){run.changed(page,true);}
}
