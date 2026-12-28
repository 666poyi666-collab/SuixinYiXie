package local.poyi.handnote;

import android.app.*;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.*;
import android.widget.*;
import java.util.function.BiConsumer;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.R.drawable.*;

/** One shelf entry. Opening a subject is always a non-mutating operation. */
final class PluginPicker {
    private static final class Entry {
        final String name,scope;
        final int icon,color;
        Entry(String name,String scope,int icon,int color){
            this.name=name;this.scope=scope;this.icon=icon;this.color=color;
        }
    }
    // The scope only selects the permitted dataset. There is no subject page.
    private static final Entry[] ENTRIES={
        new Entry("错题复习","数学",0,0xffbd420d),
        new Entry("数学笔记","数学",ic_math,0xff3066b4),
        new Entry("忆构词族","英语",ic_english,0xff167357),
        new Entry("语文背诵","语文",ic_cn,0xffa74437),
        new Entry("化学学习台","化学",ic_chem,0xffa65f12),
        new Entry("生物复习","生物",ic_bio,0xff108062),
        new Entry("物理讲义","物理",ic_physics,0xff226e98),
        new Entry("课程安排","生物",ic_clock,0xff555bb2),
        new Entry("教材书架","生物",ic_books,0xff39788c)
    };

    static Dialog show(Activity host,BiConsumer<String,String> open) {
        Ui u=new Ui(host);
        Dialog dialog=new Dialog(host);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel=u.col();panel.setBackground(u.shape(PAPER,22,0));u.pad(panel,20,18);
        LinearLayout bar=u.row();u.pad(bar,4,0);
        u.add(bar,u.text("插件",21,TEXT,true),0,-1);
        u.add(bar,u.button(ic_close,"关闭插件",dialog::dismiss),40,40);
        u.add(panel,bar,-1,42);u.gap(panel,10);
        int columns=u.width>=636?3:u.width>=435?2:1;
        ScrollView scroll=new ScrollView(host);
        LinearLayout grid=u.col();scroll.addView(grid);
        LinearLayout row=null;
        for(int i=0;i<ENTRIES.length;i++){
            Entry entry=ENTRIES[i];
            if(i%columns==0){row=u.row();u.add(grid,row,-1,72);}
            LinearLayout cell=u.col();u.pad(cell,4,4);
            LinearLayout tile=u.row();u.pad(tile,12,0);
            int tone=dark?blend(entry.color,0xffffffff,.5f):entry.color;
            View icon=entry.icon==0?u.center("错",18,0xffffffff,true):u.icon(entry.icon,tone,7);
            icon.setBackground(u.shape(entry.icon==0?entry.color:blend(PAPER,tone,dark?.18f:.11f),10,0));
            u.add(tile,icon,35,35);u.gap(tile,9);
            u.add(tile,u.text(entry.name,15,TEXT,true),0,-1);
            u.add(tile,u.icon(ic_right,FAINT,1),16,16);
            u.tap(tile,SOFT,13,()->{dialog.dismiss();open.accept(entry.scope,entry.name);});
            u.press(tile);u.label(tile,"打开"+entry.name);u.add(cell,tile,-1,-1);
            u.add(row,cell,0,-1);
            if(i==ENTRIES.length-1&&i%columns==0&&columns==2)u.add(row,new Space(host),0,-1);
        }
        u.add(panel,scroll,-1,-2);
        dialog.setContentView(panel);
        dialog.setCanceledOnTouchOutside(true);
        Window window=dialog.getWindow();
        if(window!=null){
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setDimAmount(.27f);
        }
        dialog.show();
        if(window!=null)window.setLayout(u.d(Math.min(columns==3?648:568,u.width-32)),ViewGroup.LayoutParams.WRAP_CONTENT);
        return dialog;
    }
}
