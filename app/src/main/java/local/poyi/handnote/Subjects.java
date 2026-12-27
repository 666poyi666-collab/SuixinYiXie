package local.poyi.handnote;

import android.view.Gravity;
import android.widget.*;
import static local.poyi.handnote.R.drawable.*;
import static local.poyi.handnote.Ui.*;

/** Common visual vocabulary for the bookshelf and the in-document study drawer. */
final class Subjects {
    static final int[] GLYPHS={ic_cn,ic_math,ic_english,ic_physics,ic_chem,ic_bio};
    private static final int[] INKS={0xffcf5447,0xff3161e4,0xff9952cb,0xff147c95,0xffcc701b,0xff16835e};
    static final String[] HINTS={"篇目背诵","题卡与错题","词族与阅读","讲义与笔记","学习与练习","知识与复习"};
    static int index(String subject) {
        for(int n=0;n<SubjectCatalog.SUBJECTS.length;n++) if(SubjectCatalog.SUBJECTS[n].equals(subject))return n;
        return -1;
    }
    static int color(int n) {
        if(n<0)return BLUE;
        return dark?blend(INKS[n],0xffffffff,.45f):INKS[n];
    }
    static int tint(int n){return blend(PAPER,color(n),dark?.16f:.09f);}
    static LinearLayout shortcut(Ui u,int n,int span,Runnable click) {
        String name=SubjectCatalog.SUBJECTS[n];
        LinearLayout wrap=u.row(); u.pad(wrap,span>=118?5:3,2);
        boolean small=span<102;
        LinearLayout b=small?u.col():u.row();b.setGravity(Gravity.CENTER);
        u.tap(b,0,13,click);u.press(b);
        FrameLayout glyph=new FrameLayout(u.c);glyph.setBackground(u.shape(tint(n),small?12:14,0));
        int size=small?34:span<120?35:41;
        glyph.addView(u.icon(GLYPHS[n],color(n),small?7:8),new FrameLayout.LayoutParams(-1,-1));
        u.add(b,glyph,size,size);u.gap(b,small?3:span<120?7:10);
        LinearLayout labels=u.col();labels.setGravity(Gravity.CENTER_VERTICAL);
        u.add(labels,u.text(name,small?13:15,TEXT,true),-2,small?20:23);
        if(span>=134) u.add(labels,u.text(HINTS[n],11,FAINT,false),-2,18);
        u.add(b,labels,-2,-2);
        u.label(b,name+" · "+HINTS[n]); u.add(wrap,b,-1,-1);return wrap;
    }
}
