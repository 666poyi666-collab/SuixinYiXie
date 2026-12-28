package local.poyi.handnote;

import android.app.*;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.*;
import android.widget.*;
import java.util.HashSet;
import java.util.function.Consumer;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.R.drawable.*;

/** One shelf entry. Opening a subject is always a non-mutating operation. */
final class PluginPicker {
    static Dialog show(Activity host,SubjectCatalog catalog,Consumer<String> open) {
        Ui u=new Ui(host);
        Dialog dialog=new Dialog(host);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel=u.col();panel.setBackground(u.shape(PAPER,22,0));u.pad(panel,20,18);
        LinearLayout bar=u.row();u.pad(bar,4,0);
        u.add(bar,u.text("插件",21,TEXT,true),0,-1);
        u.add(bar,u.button(ic_close,"关闭插件",dialog::dismiss),40,40);
        u.add(panel,bar,-1,42);u.gap(panel,10);
        int columns=u.width>=660?3:2;
        ScrollView scroll=new ScrollView(host);
        LinearLayout grid=u.col();scroll.addView(grid);
        LinearLayout row=null;
        for(int i=0;i<SubjectCatalog.SUBJECTS.length;i++){
            String name=SubjectCatalog.SUBJECTS[i];
            if(i%columns==0){row=u.row();u.add(grid,row,-1,128);}
            LinearLayout cell=u.col();u.pad(cell,5,5);
            LinearLayout tile=u.col();u.pad(tile,15,11);
            int tone=Subjects.color(i);
            LinearLayout icons=u.row();
            ImageView mark=u.icon(Subjects.GLYPHS[i],tone,6);
            mark.setBackground(u.shape(PAPER,10,0));u.add(icons,mark,34,34);
            u.add(icons,new Space(host),0,1);
            u.add(icons,u.icon(ic_right,tone,1),16,16);
            u.add(tile,icons,-1,35);u.gap(tile,7);
            u.add(tile,u.text(name,17,TEXT,true),-1,25);
            int due=0;long now=catalog.clock.millis();
            HashSet<String> seen=new HashSet<>();
            for(SubjectCatalog.Item item:catalog.groups.get(name))
                if(item.data.status.due<=now&&item.data.issue.isEmpty()&&seen.add(item.data.key()))due++;
            String hint=due>0?due+" 项待复习":Subjects.HINTS[i];
            u.add(tile,u.text(hint,12,due>0?tone:SUB,false),-1,21);
            u.tap(tile,Subjects.tint(i),15,()->{dialog.dismiss();open.accept(name);});
            u.press(tile);u.label(tile,"打开"+name+"插件");u.add(cell,tile,-1,-1);
            u.add(row,cell,0,-1);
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
        if(window!=null)window.setLayout(u.d(Math.min(704,u.width-36)),ViewGroup.LayoutParams.WRAP_CONTENT);
        return dialog;
    }
}
