package local.poyi.handnote;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

final class Ui {
    static final int PAPER=0xffffffff, TEXT=0xff192138, SUB=0xff647189, FAINT=0xff8792a7,
            SOFT=0xfff4f6fa, LINE=0xffe6eaf1, BLUE=0xff405be5, TINT=0xffe6ebff,
            GREEN=0xff238566, GOLD=0xffed9c23, ERROR=0xffbe493e;
    final Context c;
    final float density;
    final int width;
    Ui(Context context) {
        c=context;
        density=c.getResources().getDisplayMetrics().density;
        width=c.getResources().getConfiguration().screenWidthDp;
    }
    int d(int n) { return n<0 ? n : Math.round(n*density); }
    LinearLayout box(boolean vertical) {
        LinearLayout v=new LinearLayout(c);
        v.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        v.setGravity(vertical ? Gravity.START : Gravity.CENTER_VERTICAL);
        return v;
    }
    LinearLayout row() { return box(false); }
    LinearLayout col() { return box(true); }
    void pad(View v,int h,int y) { v.setPadding(d(h),d(y),d(h),d(y)); }
    void add(LinearLayout v, View child, int width, int height) {
        v.addView(child,new LinearLayout.LayoutParams(d(width),d(height),width==0 || height==0 ? 1 : 0));
    }
    void gap(LinearLayout box,int size) {
        boolean vertical=box.getOrientation()==LinearLayout.VERTICAL;
        add(box,new Space(c),vertical ? 1 : size,vertical ? size : 1);
    }
    void divider(LinearLayout box,boolean vertical) {
        View line = new View(c); line.setBackgroundColor(LINE);
        box.addView(line,new LinearLayout.LayoutParams(vertical?1:-1,vertical?d(22):1));
    }
    GradientDrawable shape(int fill,int radius,int stroke) {
        GradientDrawable bg=new GradientDrawable(); bg.setCornerRadius(d(radius)); bg.setColor(fill);
        if(stroke!=0) bg.setStroke(Math.max(1,d(1)),stroke);
        return bg;
    }
    void tap(View v,int color,int radius,Runnable click) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x20405be5),
                shape(color,radius,0),shape(PAPER,radius,0)));
        v.setOnClickListener(x->click.run());
    }
    TextView text(String s,int size,int color,boolean bold) {
        TextView v=new TextView(c);
        v.setText(s); v.setTextSize(size); v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL); v.setIncludeFontPadding(false);
        v.setMaxLines(1); v.setEllipsize(TextUtils.TruncateAt.END);
        if(bold) v.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
        return v;
    }
    ImageView icon(int res,int color,int pad) {
        ImageView v=new ImageView(c);
        v.setImageResource(res); v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if(color!=0) v.setColorFilter(color);
        pad(v,pad,pad); return v;
    }
    ImageView button(int res,String label,Runnable click) {
        ImageView v=icon(res,TEXT,10); v.setContentDescription(label); v.setTooltipText(label);
        tap(v,0,11,click); return v;
    }
    TextView primary(String s,Runnable click) {
        TextView b=text(s,15,PAPER,true);
        b.setGravity(Gravity.CENTER); tap(b,BLUE,12,click); return b;
    }
    void inset(View root) {
        root.setOnApplyWindowInsetsListener((v,w)->{
            v.setPadding(w.getSystemWindowInsetLeft(),w.getSystemWindowInsetTop(),
                    w.getSystemWindowInsetRight(),w.getSystemWindowInsetBottom());
            return w.consumeSystemWindowInsets();
        });
    }
}
