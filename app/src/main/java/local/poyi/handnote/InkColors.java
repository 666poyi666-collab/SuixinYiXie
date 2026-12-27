package local.poyi.handnote;

import android.content.res.ColorStateList;
import android.graphics.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.function.IntConsumer;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.R.drawable.*;

/** Direct-manipulation HSV editor. Edits remain local until the user applies the swatch. */
final class InkColors {
    private final Ui u;
    private final float[] hsv=new float[3];
    private final EditText hex;
    private final TextView apply;
    private final View sample;
    private final Picker plane,hue;
    private boolean internal;
    InkColors(Ui ui,View anchor,int initial,IntConsumer choose) {
        u=ui;
        Color.colorToHSV(initial,hsv);
        Ui.Menu popup=u.new Menu();
        LinearLayout panel=u.col();u.pad(panel,12,7);
        LinearLayout top=u.row();u.add(top,u.text("自定义颜色",16,TEXT,true),0,-1);
        u.add(top,u.button(ic_close,"取消",popup::dismiss),39,39);
        u.add(panel,top,-1,41);u.gap(panel,4);
        plane=new Picker(false);u.add(panel,plane,-1,143);u.gap(panel,6);
        hue=new Picker(true);u.add(panel,hue,-1,35);u.gap(panel,8);
        LinearLayout values=u.row();sample=new View(u.c);u.add(values,sample,35,35);u.gap(values,8);
        hex=new EditText(u.c);hex.setTextSize(14);hex.setTypeface(Typeface.MONOSPACE);
        hex.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        hex.setSingleLine(true);hex.setSelectAllOnFocus(true);hex.setHint("#RRGGBB");hex.setHintTextColor(FAINT);
        hex.setContentDescription("十六进制颜色");
        hex.setTextColor(TEXT);hex.setBackground(u.shape(SOFT,11,0));u.pad(hex,10,0);
        hex.setImeOptions(EditorInfo.IME_ACTION_DONE);u.add(values,hex,0,40);u.gap(values,10);
        apply=u.primary("使用颜色",()->{popup.dismiss();choose.accept(Color.HSVToColor(hsv));});
        u.add(values,apply,94,40);u.add(panel,values,-1,42);u.gap(panel,5);
        hex.setOnEditorActionListener((v,i,e)->{if(apply.isEnabled())apply.performClick();return true;});
        hex.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(Editable s){
                if(internal)return;
                String value=s.toString().trim().replaceFirst("^#","");
                boolean ok=value.matches("[0-9a-fA-F]{6}");apply.setEnabled(ok);apply.setAlpha(ok?1:.4f);
                if(ok){
                    Color.colorToHSV(Color.parseColor("#"+value),hsv);
                    refresh(false);
                }
            }
        });
        refresh(true);
        u.add(popup.body,panel,-1,-2);popup.show(anchor,320);
    }
    private void refresh(boolean format) {
        int c=Color.HSVToColor(hsv);
        sample.setBackground(u.shape(c,18,LINE));
        if(format){
            internal=true;hex.setText(PenBox.hex(c));hex.setSelection(hex.length());internal=false;
            apply.setEnabled(true);apply.setAlpha(1);
        }
        plane.invalidate();hue.invalidate();
    }
    private final class Picker extends View {
        final boolean rainbow;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect=new RectF();
        private Shader gradient;
        private float tone=-1;
        Picker(boolean rainbow){
            super(u.c);this.rainbow=rainbow;
            setContentDescription(rainbow?"色相":"饱和度和亮度");
            setClickable(true);
        }
        @Override protected void onSizeChanged(int w,int h,int ow,int oh) {
            int pad=u.d(6);
            rect.set(pad,rainbow?(h-u.d(15))*.5f:pad,w-pad,rainbow?(h+u.d(15))*.5f:h-pad);
            gradient=null;
        }
        @Override protected void onDraw(Canvas c){
            if(rect.isEmpty())return;
            if(gradient==null || (!rainbow&&tone!=hsv[0])) {
                tone=hsv[0];
                if(rainbow)gradient=new LinearGradient(rect.left,0,rect.right,0,
                        new int[]{0xffff0000,0xffffff00,0xff00ff00,0xff00ffff,0xff0000ff,0xffff00ff,0xffff0000},
                        null,Shader.TileMode.CLAMP);
                else gradient=new ComposeShader(
                        new LinearGradient(rect.left,0,rect.right,0,Color.WHITE,Color.HSVToColor(new float[]{tone,1,1}),Shader.TileMode.CLAMP),
                        new LinearGradient(0,rect.top,0,rect.bottom,0x00000000,0xff000000,Shader.TileMode.CLAMP),
                        PorterDuff.Mode.SRC_OVER);
            }
            paint.setShader(gradient);paint.setStyle(Paint.Style.FILL);paint.setAlpha(255);c.drawRoundRect(rect,u.d(9),u.d(9),paint);
            paint.setShader(null);
            float x=rect.left+rect.width()*(rainbow?hsv[0]/360:hsv[1]);
            float y=rainbow?rect.centerY():rect.top+rect.height()*(1-hsv[2]);
            paint.setColor(0x66000000);c.drawCircle(x,y,u.d(9),paint);
            paint.setColor(0xffffffff);c.drawCircle(x,y,u.d(8),paint);
            paint.setColor(rainbow?Color.HSVToColor(new float[]{hsv[0],1,1}):Color.HSVToColor(hsv));
            c.drawCircle(x,y,u.d(5),paint);
        }
        @Override public boolean performClick(){super.performClick();return true;}
        @Override public boolean onTouchEvent(MotionEvent e) {
            int action=e.getActionMasked();
            if(action==MotionEvent.ACTION_CANCEL||rect.isEmpty())return true;
            if(action==MotionEvent.ACTION_DOWN)getParent().requestDisallowInterceptTouchEvent(true);
            float x=Math.max(0,Math.min(1,(e.getX()-rect.left)/rect.width()));
            if(rainbow)hsv[0]=359.999f*x;
            else {hsv[1]=x;hsv[2]=1-Math.max(0,Math.min(1,(e.getY()-rect.top)/rect.height()));}
            refresh(true);if(action==MotionEvent.ACTION_UP)performClick();return true;
        }
    }
}
