package local.poyi.handnote;

import android.graphics.*;
import android.view.View;
import static local.poyi.handnote.Ui.*;

/** Subject dividers. Only the right edge carries an illustration, leaving the title readable. */
final class LessonBanner extends View {
    private final int index,accent;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private final RectF area=new RectF();
    private Shader wash;
    LessonBanner(Ui ui,int index){
        super(ui.c);this.index=index;accent=Subjects.color(index);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    @Override protected void onSizeChanged(int w,int h,int ow,int oh){
        if(w>0)wash=new LinearGradient(0,0,w,h,Subjects.tint(index),blend(PAPER,accent,dark?.29f:.17f),Shader.TileMode.CLAMP);
    }
    private void line(Canvas c,float x,float y,float dx,float dy){c.drawLine(x,y,dx,dy,paint);}
    private void dot(Canvas c,float x,float y,float size){
        paint.setStyle(Paint.Style.FILL);c.drawCircle(x,y,size,paint);paint.setStyle(Paint.Style.STROKE);
    }
    @Override protected void onDraw(Canvas c){
        int w=getWidth(),h=getHeight();paint.setAlpha(255);paint.setStyle(Paint.Style.FILL);paint.setShader(wash);
        c.drawRect(0,0,w,h,paint);paint.setShader(null);
        float k=Math.min(h/112f,w/365f);
        c.save();c.translate(w-154*k,h*.5f-56*k);c.scale(k,k);
        paint.setColor(accent);paint.setAlpha(42);
        for(int x=4;x<160;x+=12)for(int y=9;y<130;y+=12)dot(c,x,y,.79f);
        paint.setAlpha(146);paint.setStrokeWidth(1.65f);paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
        c.rotate(-12,84,55);
        switch(index){
            case 0:
                path.rewind();path.moveTo(79,37);path.quadTo(62,22,35,30);path.lineTo(35,80);
                path.quadTo(60,72,79,87);path.quadTo(99,72,123,80);path.lineTo(123,30);
                path.quadTo(99,22,79,37);path.close();c.drawPath(path,paint);line(c,79,37,79,87);
                for(int n=0;n<3;n++){
                    path.rewind();path.moveTo(45,41+n*10);path.quadTo(60,38+n*10,69,45+n*10);c.drawPath(path,paint);
                }
                line(c,95,30,95,59);line(c,95,59,102,51);line(c,102,51,109,56);line(c,109,56,109,28);break;
            case 1:
                float[] points={80,14,120,36,120,82,80,103,40,82,40,36,80,14};
                for(int n=0;n<12;n+=2){
                    line(c,points[n],points[n+1],points[n+2],points[n+3]);dot(c,points[n],points[n+1],2.5f);
                }
                line(c,40,36,80,58);line(c,120,36,80,58);line(c,80,58,80,103);
                dot(c,80,58,3);paint.setAlpha(82);line(c,40,82,120,36);line(c,80,14,80,58);
                c.drawCircle(80,58,45,paint);break;
            case 2:
                paint.setStyle(Paint.Style.FILL);paint.setTypeface(Typeface.create("serif",Typeface.ITALIC));
                paint.setTextSize(68);c.drawText("Aa",36,80,paint);
                paint.setAlpha(90);line(c,30,86,130,86);break;
            case 3:
                area.set(25,39,135,77);for(int n=0;n<3;n++){
                    c.drawOval(area,paint);dot(c,135,58,4);c.rotate(60,80,58);
                }
                dot(c,80,58,6);break;
            case 4:
                path.rewind();path.moveTo(62,20);path.lineTo(91,20);path.moveTo(66,20);path.lineTo(66,45);
                path.lineTo(42,85);path.quadTo(38,94,49,94);path.lineTo(106,94);path.quadTo(114,94,110,85);
                path.lineTo(87,45);path.lineTo(87,20);c.drawPath(path,paint);
                path.rewind();path.moveTo(56,63);path.cubicTo(66,49,84,76,98,64);c.drawPath(path,paint);
                c.drawCircle(70,74,4,paint);c.drawCircle(88,82,3,paint);dot(c,77,51,2.5f);
                c.drawCircle(106,33,4,paint);c.drawCircle(115,22,3,paint);break;
            default:
                c.rotate(35,80,56);
                path.rewind();path.moveTo(57,5);path.cubicTo(58,45,102,65,103,105);
                path.moveTo(103,5);path.cubicTo(102,45,58,65,57,105);c.drawPath(path,paint);
                for(int j=0;j<=10;j++){
                    float x=Math.min(22,Math.abs((j-5)*5.8f));
                    line(c,80-x,j*9+10,80+x,j*9+10);
                }
        }
        c.restore();
    }
}
