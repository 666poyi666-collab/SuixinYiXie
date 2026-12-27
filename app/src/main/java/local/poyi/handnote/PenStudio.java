package local.poyi.handnote;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.function.IntConsumer;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.R.drawable.*;
import static local.poyi.handnote.PdfInkView.Mode;
import static local.poyi.handnote.PenBox.Preset;

/** Everything here edits a tool. Only PdfInkView decides what is captured on DOWN. */
final class PenStudio {
    final Ui u;
    final PdfInkView ink;
    final PenBox box;
    private final SharedPreferences prefs;
    private final Runnable repaint;
    private final View anchor;
    private static final String KEY="penBox.1";
    PenStudio(Ui u,PdfInkView ink,SharedPreferences prefs,View anchor,Runnable repaint){
        this.u=u;this.ink=ink;this.prefs=prefs;this.anchor=anchor;this.repaint=repaint;
        box=new PenBox(prefs.getString(KEY,null));
    }
    static String name(Mode mode) {
        switch(mode) {
            case PEN:return "钢笔";
            case MARKER:return "荧光笔";
            case LINE:return "直线";
            case RECT:return "矩形";
            case CIRCLE:return "正圆";
            case ELLIPSE:return "椭圆";
            case LASSO:return "套索";
            default:return "整笔橡皮";
        }
    }
    static int icon(Mode mode) {
        switch(mode){
            case PEN:return ic_pen;
            case MARKER:return ic_marker;
            case LINE:return ic_line;
            case RECT:return ic_rect;
            case CIRCLE:return ic_circle;
            case ELLIPSE:return ic_oval;
            case LASSO:return ic_lasso;
            default:return ic_erase;
        }
    }
    Mode current(){return PenBox.ink(ink.getMode())?ink.getMode():ink.markerSelected()?Mode.MARKER:Mode.PEN;}
    Preset active(){
        Mode mode=current();
        PenProfile p=ink.profile(mode);
        return new Preset(mode,p.color,p.width,p.opacity,PenBox.free(mode)&&ink.holdStraight(mode),
                mode==Mode.MARKER&&ink.straightMarker());
    }
    private void activate(){
        if(!PenBox.ink(ink.getMode()))ink.setMode(current());
    }
    private void apply(Preset p){
        if(ink.writing())return;
        ink.setPreset(p.mode,p.color,p.width,p.opacity);
        if(PenBox.free(p.mode))ink.holdStraight(p.mode,p.straighten);
        if(p.mode==Mode.MARKER)ink.straightMarker(p.bar);
        repaint.run();
    }
    void color(int value){
        if(ink.writing())return;
        activate();ink.color(value);repaint.run();
    }
    void width(float value){
        if(ink.writing())return;
        activate();ink.width(value);repaint.run();
    }
    private void store(){prefs.edit().putString(KEY,box.encode()).apply();}
    private void toast(String text){Toast.makeText(u.c,text,Toast.LENGTH_SHORT).show();}
    private void custom(View from) {
        if(ink.writing())return;
        new InkColors(u,from,active().color,chosen->{
            box.remember(chosen);store();color(chosen);
        });
    }
    FrameLayout swatch(int rgb,boolean selected,int size,Runnable click) {
        FrameLayout key=new FrameLayout(u.c);
        View dot=new View(u.c);
        int rim=Color.luminance(rgb)>.85||dark&&Color.luminance(rgb)<.05?blend(TEXT,rgb,.26f):0;
        dot.setBackground(u.shape(rgb,20,rim));key.setSelected(selected);
        key.addView(dot,new FrameLayout.LayoutParams(u.d(size),u.d(size),Gravity.CENTER));
        if(selected){
            View ring=new View(u.c);
            ring.setBackground(u.shape(0,22,rim==0?rgb:SUB));
            key.addView(ring,new FrameLayout.LayoutParams(u.d(size+7),u.d(size+7),Gravity.CENTER));
        }
        u.label(key,"颜色 "+PenBox.hex(rgb));u.tap(key,0,20,click);return key;
    }
    FrameLayout rainbow(Runnable click) {
        FrameLayout slot=new FrameLayout(u.c);
        View hue=new View(u.c);GradientDrawable wheel=new GradientDrawable();
        wheel.setShape(GradientDrawable.OVAL);wheel.setGradientType(GradientDrawable.SWEEP_GRADIENT);
        wheel.setColors(new int[]{0xffef423c,0xffffc052,0xff5bd09b,0xff3bb5f6,0xff8553e7,0xffe643a6,0xffef423c});
        hue.setBackground(wheel);slot.addView(hue,new FrameLayout.LayoutParams(u.d(20),u.d(20),Gravity.CENTER));
        View center=new View(u.c);center.setBackground(u.shape(PAPER,10,0));
        slot.addView(center,new FrameLayout.LayoutParams(u.d(11),u.d(11),Gravity.CENTER));
        u.tap(slot,0,16,click);u.label(slot,"全部颜色与自定义");return slot;
    }
    FrameLayout weight(float value,boolean high,boolean selected,Runnable click){
        FrameLayout key=new FrameLayout(u.c);
        int size=Math.round(high?value*.49f:value*4.2f);
        int diameter=u.d(Math.min(16,Math.max(3,size)));
        View dot=new View(u.c);dot.setBackground(u.shape(selected?BLUE:SUB,8,0));
        key.addView(dot,new FrameLayout.LayoutParams(diameter,diameter,Gravity.CENTER));
        u.tap(key,0,9,click);u.surface(key,selected?TINT:0,9,3);
        u.label(key,"笔宽 "+PenBox.number(value));key.setSelected(selected);return key;
    }
    private LinearLayout sheet(Ui.Menu popup,String title){
        LinearLayout panel=u.col();u.pad(panel,10,5);
        LinearLayout top=u.row();
        u.add(top,u.text(title,16,TEXT,true),0,-1);
        u.add(top,u.button(ic_close,"关闭",popup::dismiss),38,38);
        u.add(panel,top,-1,40);u.add(popup.body,panel,-1,-2);return panel;
    }
    void colors(View from){
        if(ink.writing())return;
        Ui.Menu menu=u.new Menu();
        LinearLayout panel=sheet(menu,"墨水颜色");
        int[] first=ink.markerSelected()?PenBox.MARKERS:PenBox.INKS;
        int[] second=ink.markerSelected()?PenBox.INKS:PenBox.MARKERS;
        for(int[] colors:new int[][]{first,second,box.recent()}) {
            for(int n=0;n<colors.length;n+=5) {
                LinearLayout row=u.row();
                for(int j=n;j<n+5;j++){
                    int value=colors[j];
                    FrameLayout key=swatch(value,active().color==value,24,()->{menu.dismiss();color(value);});
                    u.add(row,key,0,42);
                }
                u.add(panel,row,-1,42);
            }
        }
        u.gap(panel,6);u.divider(panel,false);
        LinearLayout custom=u.row();
        Runnable pick=()->{menu.dismiss();custom(from);};
        u.add(custom,rainbow(pick),38,42);
        u.add(custom,u.text("自定义颜色",14,TEXT,true),0,-1);
        u.add(custom,u.text(PenBox.hex(active().color),12,SUB,false),-2,-1);
        u.add(custom,u.icon(ic_right,SUB,2),20,20);
        u.tap(custom,0,10,pick);u.add(panel,custom,-1,44);
        menu.show(from,282);
    }
    void geometry(View from) {
        if(ink.writing())return;
        Ui.Menu menu=u.new Menu();
        for(Mode m:new Mode[]{Mode.LINE,Mode.RECT,Mode.CIRCLE,Mode.ELLIPSE}) {
            menu.item(icon(m),name(m),ink.getMode()==m,()->{
                if(ink.getMode()==m)properties(from,-1);
                else{ink.setMode(m);repaint.run();}
            });
        }
        u.divider(menu.body,false);
        menu.item(ic_fit,"角度吸附",ink.angleSnap(),()->ink.angleSnap(!ink.angleSnap()));
        menu.show(from,185);
    }
    void presets(View from){
        if(ink.writing())return;
        Ui.Menu menu=u.new Menu();
        LinearLayout panel=sheet(menu,"常用笔盒");
        Preset now=active();int current=box.index(now);
        if(!box.pens.isEmpty()){
            int columns=box.pens.size()==5?5:box.pens.size()==6?3:4;
            for(int start=0;start<box.pens.size();start+=columns){
                LinearLayout row=u.row();
                for(int i=start;i<start+columns;i++){
                    if(i>=box.pens.size()){u.add(row,new Space(u.c),0,94);continue;}
                    final int index=i;
                    Preset p=box.pens.get(index);
                    LinearLayout wrapper=u.col();u.pad(wrapper,3,4);
                    LinearLayout slot=u.col();slot.setGravity(Gravity.CENTER);
                    int accent=i==current?BLUE:SUB;
                    if(p.mode==Mode.PEN || p.mode==Mode.MARKER)u.add(slot,new BrushArt(u,p,false),41,43);
                    else u.add(slot,u.icon(icon(p.mode),p.color,7),43,43);
                    u.add(slot,u.center(name(p.mode),12,i==current?BLUE:TEXT,true),-1,20);
                    u.add(slot,u.center(PenBox.number(p.width)+"  ·  "+Math.round(p.opacity*100)+"%",10,accent,false),-1,18);
                    u.tap(slot,i==current?TINT:SOFT,12,()->{menu.dismiss();apply(p);});
                    u.label(slot,name(p.mode)+" "+PenBox.hex(p.color)+" 笔宽 "+PenBox.number(p.width));
                    slot.setSelected(i==current);
                    slot.setOnLongClickListener(v->{menu.dismiss();editPreset(from,index);return true;});
                    u.press(slot);u.add(wrapper,slot,-1,-1);u.add(row,wrapper,0,96);
                }
                u.add(panel,row,-1,96);
            }
            u.add(panel,u.center("轻点换笔，长按编辑或排序",12,FAINT,false),-1,30);
        } else u.add(panel,u.center("把经常使用的笔放在这里",13,SUB,false),-1,56);
        u.gap(panel,6);LinearLayout bar=u.row();
        TextView style=u.center("画笔设置",13,BLUE,true);
        u.tap(style,TINT,12,()->{menu.dismiss();properties(from,-1);});
        u.add(bar,style,0,41);u.gap(bar,8);
        TextView add=u.primary(current>=0?"编辑当前笔":box.pens.size()>=PenBox.MAX?"笔盒已满":"＋  添加当前笔",()->{
            if(current>=0){menu.dismiss();properties(from,current);return;}
            if(box.save(-1,now)){store();menu.dismiss();presets(from);}
        });
        if(current<0&&box.pens.size()>=PenBox.MAX){add.setEnabled(false);add.setAlpha(.45f);}
        u.add(bar,add,0,41);u.add(panel,bar,-1,42);u.gap(panel,3);
        menu.show(from,box.pens.size()==5?404:342);
    }
    private void editPreset(View from,int index){
        Ui.Menu menu=u.new Menu();
        menu.item(ic_pencil,"编辑这支笔",()->{apply(box.pens.get(index));properties(from,index);});
        if(index>0)menu.item(ic_left,"往前移一格",()->{box.move(index,index-1);store();presets(from);});
        if(index<box.pens.size()-1)menu.item(ic_right,"往后移一格",()->{box.move(index,index+1);store();presets(from);});
        if(index>1)menu.item(ic_up,"移到最前",()->{box.move(index,0);store();presets(from);});
        menu.item(ic_trash,"从笔盒移除",()->{box.pens.remove(index);store();presets(from);});
        menu.show(from,202);
    }
    void eraser(View from){
        if(ink.writing())return;
        Ui.Menu menu=u.new Menu();
        LinearLayout panel=sheet(menu,"橡皮擦");
        LinearLayout modes=u.row();modes.setBackground(u.shape(SOFT,12,0));
        final InkEraser.Kind[] kinds=InkEraser.Kind.values();
        String[] titles={"整笔","局部","只擦荧光笔"};
        TextView detail=u.text("",12,SUB,false);
        detail.setSingleLine(false);detail.setMaxLines(3);
        Runnable update=()->{
            for(int i=0;i<kinds.length;i++){
                TextView button=(TextView)modes.getChildAt(i);
                boolean on=ink.eraseKind()==kinds[i];button.setSelected(on);
                button.setTextColor(on?BLUE:SUB);u.surface(button,on?TINT:0,10,2);
            }
            detail.setText(ink.eraseKind()==InkEraser.Kind.SEGMENT?"只擦经过的部分，支持手写、直线和荧光笔。封闭图形请用整笔。":
                    ink.eraseKind()==InkEraser.Kind.MARKER?"整条擦除荧光笔，保留下方手写和讲义。":"碰到笔迹就移除整笔，一次拖动可以一次撤销。");
        };
        for(int i=0;i<kinds.length;i++){
            InkEraser.Kind kind=kinds[i];TextView b=u.center(titles[i],13,SUB,true);
            u.tap(b,0,10,()->{
                ink.eraserOptions(kind,ink.usePressure(),ink.eraseSize());update.run();repaint.run();
            });
            u.add(modes,b,0,42);
        }
        update.run();u.add(panel,modes,-1,44);u.gap(panel,5);u.add(panel,detail,-1,48);
        slider(panel,"大小",58,ink.eraseSize()-6,BLUE,
            n->ink.previewEraserSize(n+6),n->(n+6)+" dp",ink::storeEraserSize);
        toggle(panel,"擦除范围随压力变化",ink.usePressure(),
            v->ink.eraserOptions(ink.eraseKind(),v,ink.eraseSize()));
        u.gap(panel,5);u.divider(panel,false);u.gap(panel,4);
        LinearLayout strength=u.row();strength.setBackground(u.shape(SOFT,12,0));
        toggle(panel,"压感橡皮 · 书写时重压切换",ink.squeezeEnabled(),on->{
            ink.squeezeOptions(on,ink.squeezeLevel());
            strength.setVisibility(on?View.VISIBLE:View.GONE);
        });
        TextView hint=u.text("用钢笔或荧光笔时，笔尖停稳再加力。看到橙圈即可擦，抬笔继续写。",12,SUB,false);
        hint.setMaxLines(3);hint.setLineSpacing(u.d(3),1);u.add(panel,hint,-1,-2);u.gap(panel,8);
        String[] levels={"轻压","标准","重压"};
        Runnable refresh=()->{
            for(int i=0;i<strength.getChildCount();i++){
                TextView button=(TextView)strength.getChildAt(i);
                boolean on=i==ink.squeezeLevel();button.setSelected(on);
                button.setTextColor(on?BLUE:SUB);u.surface(button,on?PAPER:0,9,3);
            }
        };
        for(int i=0;i<levels.length;i++){
            int level=i;
            TextView option=u.center(levels[i],13,SUB,true);
            u.tap(option,0,9,()->{ink.squeezeOptions(true,level);refresh.run();});
            u.add(strength,option,0,-1);
        }
        refresh.run();u.add(panel,strength,-1,39);
        strength.setVisibility(ink.squeezeEnabled()?View.VISIBLE:View.GONE);
        u.gap(panel,8);u.add(panel,u.primary("完成",menu::dismiss),-1,42);u.gap(panel,5);
        menu.show(from,359);
    }

    private void widthControl(LinearLayout panel,Preset initial,BrushArt preview,boolean high){
        int lo=high?10:2,hi=high?400:80;
        LinearLayout head=u.row();
        u.add(head,u.text("笔触粗细",13,TEXT,true),0,-1);
        TextView value=u.center(PenBox.number(initial.width),16,BLUE,true);
        TextView minus=u.center("−",21,BLUE,true),plus=u.center("+",20,BLUE,true);
        u.label(minus,"减小笔宽 0.1");u.label(plus,"增加笔宽 0.1");
        u.add(head,minus,42,40);u.add(head,value,61,40);u.add(head,plus,42,40);
        u.add(panel,head,-1,42);
        SeekBar bar=new SeekBar(u.c);
        bar.setContentDescription("笔触粗细");bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(BLUE));bar.setThumbTintList(ColorStateList.valueOf(BLUE));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));bar.setSplitTrack(false);
        u.pad(bar,14,0);u.add(panel,bar,-1,44);
        int[] tenth={Math.max(lo,Math.min(hi,Math.round(initial.width*10)))};
        Runnable thumb=()->bar.setProgress(WidthScale.position(tenth[0],lo,hi));
        thumb.run();
        IntConsumer set=n->{
            n=Math.max(lo,Math.min(hi,n));if(n==tenth[0])return;
            tenth[0]=n;ink.previewWidth(n/10f);
            value.setText(PenBox.number(n/10f));preview.apply(active());
        };
        IntConsumer step=by->{set.accept(tenth[0]+by);thumb.run();ink.storeWidth();repaint.run();};
        u.tap(minus,SOFT,10,()->step.accept(-1));u.tap(plus,SOFT,10,()->step.accept(1));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            boolean tracking;
            public void onProgressChanged(SeekBar v,int progress,boolean user){
                if(!user)return;
                set.accept(WidthScale.value(progress,lo,hi));
                if(!tracking){ink.storeWidth();repaint.run();}
            }
            public void onStartTrackingTouch(SeekBar v){
                tracking=true;v.getParent().requestDisallowInterceptTouchEvent(true);
            }
            public void onStopTrackingTouch(SeekBar v){
                tracking=false;v.getParent().requestDisallowInterceptTouchEvent(false);
                ink.storeWidth();repaint.run();
            }
        });
    }

    private void slider(LinearLayout parent,String title,int max,int initial,int color,IntConsumer update,java.util.function.IntFunction<String> format,Runnable commit){
        LinearLayout line=u.row();
        u.add(line,u.text(title,13,TEXT,true),51,-1);
        SeekBar bar=new SeekBar(u.c);bar.setContentDescription(title);
        bar.setMax(max);bar.setProgress(Math.max(0,Math.min(initial,max)));
        bar.setProgressTintList(ColorStateList.valueOf(color));bar.setThumbTintList(ColorStateList.valueOf(color));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));bar.setSplitTrack(false);
        u.pad(bar,10,0);
        u.add(line,bar,0,40);
        TextView number=u.text(format.apply(initial),13,BLUE,true);
        number.setGravity(Gravity.CENTER_VERTICAL|Gravity.END);
        u.add(line,number,48,-1);u.add(parent,line,-1,40);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            boolean tracking;
            public void onProgressChanged(SeekBar b,int progress,boolean user){
                if(user){number.setText(format.apply(progress));update.accept(progress);if(!tracking)commit.run();}
            }
            public void onStartTrackingTouch(SeekBar b){tracking=true;b.getParent().requestDisallowInterceptTouchEvent(true);}
            public void onStopTrackingTouch(SeekBar b){tracking=false;commit.run();b.getParent().requestDisallowInterceptTouchEvent(false);repaint.run();}
        });
    }
    private Switch toggle(LinearLayout parent,String title,boolean value,java.util.function.Consumer<Boolean> change){
        Switch sw=new Switch(u.c);sw.setText(title);sw.setTextSize(13);sw.setTextColor(TEXT);sw.setChecked(value);
        sw.setShowText(false);
        int[][] states={{android.R.attr.state_checked},{}};
        sw.setTrackTintList(new ColorStateList(states,new int[]{blend(PAPER,BLUE,.40f),LINE}));
        sw.setThumbTintList(new ColorStateList(states,new int[]{BLUE,FAINT}));
        sw.setOnCheckedChangeListener((v,checked)->change.accept(checked));
        u.add(parent,sw,-1,39);return sw;
    }
    void properties(View from,int edit) {
        if(ink.writing())return;
        activate();repaint.run();
        if(!from.isShown())from=anchor;
        final View target=from;
        Ui.Menu menu=u.new Menu();
        Preset current=active();Mode mode=current.mode;
        boolean high=mode==Mode.MARKER;
        LinearLayout panel=sheet(menu,(edit>=0?"编辑常用笔 · ":"")+name(mode));
        BrushArt sample=new BrushArt(u,current,true);
        sample.setBackground(u.shape(0xfff8faff,12,0));
        u.add(panel,sample,-1,64);u.gap(panel,5);
        LinearLayout strip=u.row();
        u.add(strip,u.text("颜色",13,TEXT,true),50,-1);
        Runnable refresh=()->{sample.apply(active());repaint.run();};
        for(int rgb:box.favorites(high,current.color)){
            FrameLayout slot=swatch(rgb,rgb==current.color,19,()->{
                color(rgb);menu.dismiss();properties(target,edit);
            });
            u.add(strip,slot,0,42);
        }
        u.add(strip,rainbow(()->{
            menu.dismiss();
            new InkColors(u,target,active().color,rgb->{
                box.remember(rgb);store();color(rgb);properties(target,edit);
            });
        }),0,42);
        u.add(panel,strip,-1,42);
        widthControl(panel,current,sample,high);
        slider(panel,"不透明度",95,Math.round(current.opacity*100)-5,BLUE,n->{
            ink.previewOpacity((n+5)/100f);sample.apply(active());
        },n->(n+5)+"%",ink::storeOpacity);
        u.gap(panel,4);u.divider(panel,false);u.gap(panel,4);
        if(PenBox.free(mode)){
            Switch straight=toggle(panel,"停笔拉直",ink.holdStraight(),ink::holdStraight);
            if(high){
                straight.setEnabled(!current.bar);straight.setAlpha(current.bar?.43f:1);
                toggle(panel,"始终画直线",current.bar,on->{
                    ink.straightMarker(on);straight.setEnabled(!on);straight.setAlpha(on?.43f:1);
                });
            }
        }
        if(PenBox.free(mode)||mode==Mode.LINE)toggle(panel,"吸附常用角度",ink.angleSnap(),ink::angleSnap);
        u.gap(panel,8);
        LinearLayout buttons=u.row();
        TextView favorite=u.center(edit>=0?"更新预设":"加入笔盒",13,BLUE,true);
        u.tap(favorite,TINT,12,()->{
            Preset style=active();
            if(!box.save(edit,style)){toast(box.index(style)>=0?"这一支已在笔盒":"笔盒已满，请先移除一支笔");return;}
            store();refresh.run();menu.dismiss();presets(target);
        });
        u.add(buttons,favorite,0,41);u.gap(buttons,8);
        u.add(buttons,u.primary(edit>=0?"仅本次使用":"完成",()->{menu.dismiss();refresh.run();}),0,41);
        u.add(panel,buttons,-1,41);u.gap(panel,4);
        menu.show(target,360);
    }
}
