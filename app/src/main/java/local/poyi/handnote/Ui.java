package local.poyi.handnote;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.content.res.ColorStateList;
import android.os.Build;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

final class Ui {
    static final int PAPER=0xffffffff, TEXT=0xff192339, SUB=0xff53637b, FAINT=0xff75839a,
            SOFT=0xfff3f5f9, LINE=0xffe1e6ef, BLUE=0xff3556d7, TINT=0xffe9efff,
            GREEN=0xff19775d, GOLD=0xffd28a18, ERROR=0xffb63b35;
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
    void surface(View v,int color,int radius,int inset) {
        Drawable ripple=new RippleDrawable(ColorStateList.valueOf(0x20405be5),
                shape(color,radius,0),shape(PAPER,radius,0));
        v.setBackground(inset==0?ripple:new InsetDrawable(ripple,d(inset)));
    }
    void tap(View v,int color,int radius,Runnable click) {
        surface(v,color,radius,0);
        v.setOnClickListener(x->click.run());
    }
    TextView text(String s,int size,int color,boolean bold) {
        TextView v=new TextView(c);
        v.setText(s); v.setTextSize(size); v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL); v.setIncludeFontPadding(false);
        v.setMaxLines(1); v.setEllipsize(TextUtils.TruncateAt.END);
        if(bold) v.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        return v;
    }
    ImageView icon(int res,int color,int pad) {
        ImageView v=new ImageView(c);
        v.setImageResource(res); v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if(color!=0) v.setColorFilter(color);
        pad(v,pad,pad); return v;
    }
    ImageView button(int res,String label,Runnable click) {
        ImageView v=icon(res,SUB,10); label(v,label);
        tap(v,0,10,click); return v;
    }
    void label(View v,String text) { v.setContentDescription(text); v.setTooltipText(text); }
    TextView center(String s,int size,int color,boolean bold) {
        TextView v=text(s,size,color,bold);v.setGravity(Gravity.CENTER);return v;
    }
    TextView primary(String s,Runnable click) {
        TextView b=text(s,15,PAPER,true);
        b.setGravity(Gravity.CENTER); tap(b,BLUE,12,click); return b;
    }
    /** Small anchored lists share one appearance and scroll when the IME limits the space. */
    final class Menu {
        final LinearLayout body=col();
        private final PopupWindow window=new PopupWindow(c);

        Menu() { pad(body,5,5); }

        void item(int icon,String title,Runnable action) { item(icon,title,false,action); }
        void item(int icon,String title,boolean selected,Runnable action) {
            LinearLayout row=row(); pad(row,10,0);
            if(icon!=0) {
                add(row,icon(icon,selected?BLUE:SUB,0),19,19);
                gap(row,10);
            }
            add(row,text(title,14,selected?BLUE:TEXT,selected),0,-1);
            if(selected) add(row,icon(R.drawable.ic_check,BLUE,0),17,17);
            row.setSelected(selected);
            tap(row,selected?TINT:0,8,()->{ dismiss(); action.run(); });
            add(body,row,-1,44);
        }

        void dismiss() { window.dismiss(); }

        void show(View anchor,int desiredWidth) {
            if(!anchor.isAttachedToWindow()) return;
            Rect visible=new Rect();
            anchor.getWindowVisibleDisplayFrame(visible);
            int margin=d(8);
            int w=Math.min(d(desiredWidth),Math.max(1,visible.width()-2*margin));
            ScrollView scroll=new ScrollView(c);
            scroll.addView(body,new ScrollView.LayoutParams(-1,-2));
            window.setContentView(scroll);
            window.setBackgroundDrawable(shape(PAPER,13,LINE));
            window.setElevation(d(7));
            window.setWidth(w);
            window.setFocusable(true);
            window.setOutsideTouchable(true);
            window.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
            body.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
            int available=window.getMaxAvailableHeight(anchor,0);
            window.setHeight(Math.min(body.getMeasuredHeight(),Math.max(d(44),available-margin)));
            int[] xy=new int[2]; anchor.getLocationOnScreen(xy);
            int left=Math.max(visible.left+margin,Math.min(visible.right-w-margin,xy[0]+(anchor.getWidth()-w)/2));
            View.OnAttachStateChangeListener cleanup=new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {}
                @Override public void onViewDetachedFromWindow(View v) { dismiss(); }
            };
            anchor.addOnAttachStateChangeListener(cleanup);
            window.setOnDismissListener(()->anchor.removeOnAttachStateChangeListener(cleanup));
            window.showAsDropDown(anchor,left-xy[0],d(3),Gravity.LEFT);
        }
    }

    void showDialog(AlertDialog dialog,int widthDp) {
        WindowInsets insets=Build.VERSION.SDK_INT>=30 && c instanceof android.app.Activity
                ? ((android.app.Activity)c).getWindow().getDecorView().getRootWindowInsets() : null;
        dialog.show();
        Window window=dialog.getWindow();
        if(window==null) return;
        window.setLayout(d(Math.min(widthDp,Math.max(1,width-24))),ViewGroup.LayoutParams.WRAP_CONTENT);
        if(Build.VERSION.SDK_INT>=30 && insets!=null && !insets.isVisible(WindowInsets.Type.statusBars())) {
            WindowInsetsController bars=window.getInsetsController();
            if(bars!=null) bars.hide(WindowInsets.Type.statusBars());
        }
    }

    @SuppressWarnings("deprecation")
    void inset(View root) {
        root.setOnApplyWindowInsetsListener((v,w)->{
            if(Build.VERSION.SDK_INT>=30) {
                android.graphics.Insets bars=w.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(bars.left,bars.top,bars.right,bars.bottom);
                return WindowInsets.CONSUMED;
            }
            v.setPadding(w.getSystemWindowInsetLeft(),w.getSystemWindowInsetTop(),
                    w.getSystemWindowInsetRight(),w.getSystemWindowInsetBottom());
            return w.consumeSystemWindowInsets();
        });
    }
}
