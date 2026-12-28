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
}
