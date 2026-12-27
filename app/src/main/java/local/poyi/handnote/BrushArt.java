package local.poyi.handnote;

import android.graphics.*;
import android.view.*;
import java.util.ArrayList;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.PdfInkView.Mode;

/** Small vector illustrations share the actual preset color. No bitmaps in the input path. */
final class BrushArt extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private final RectF bounds=new RectF();
    private final boolean preview;
    private PenBox.Preset pen;
    private int w,h;
    BrushArt(Ui u,PenBox.Preset preset,boolean preview) {
        super(u.c);pen=preset;this.preview=preview;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void apply(PenBox.Preset value){pen=value;w=0;invalidate();}
    private void fill(Canvas c,int color) {
        paint.setStyle(Paint.Style.FILL);paint.setColor(color);c.drawPath(path,paint);path.rewind();
    }
    private void stroke(Canvas c,int color,float width) {
        paint.setStyle(Paint.Style.STROKE);paint.setColor(color);paint.setStrokeWidth(width);
        paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(path,paint);path.rewind();
    }
    private void box(Canvas c,int color,float l,float t,float r,float b,float radius) {
        paint.setStyle(Paint.Style.FILL);paint.setColor(color);bounds.set(l,t,r,b);
        c.drawRoundRect(bounds,radius,radius,paint);
    }
    @Override protected void onDraw(Canvas canvas) {
        if(pen==null)return;
        if(preview) {sample(canvas);return;}
        float step=Math.min(getWidth()/40f,getHeight()/48f);
        canvas.save();canvas.translate(getWidth()*.5f-20*step,getHeight()-48*step);canvas.scale(step,step);
        int color=pen.color, shade=blend(color,0xff192348,.25f), light=blend(color,0xffffffff,.53f);
        int outline=blend(color,0xff202944,.47f);
        paint.setStyle(Paint.Style.FILL);
        if(pen.mode==Mode.MARKER){
            path.moveTo(12,14);path.lineTo(12,9);path.lineTo(27,4);path.lineTo(27,14);path.close();fill(canvas,color);
            box(canvas,outline,9,13,31,26,3);
            box(canvas,light,6,20,34,55,5);box(canvas,color,6,24,34,54,3);box(canvas,shade,28,24,34,55,2);
            box(canvas,light,10,25,13,48,1.5f);
        }else if(pen.mode==Mode.PEN){
            path.moveTo(13,26);path.lineTo(10.5f,16);path.lineTo(20,2);path.lineTo(29.5f,16);path.lineTo(27,26);
            path.close();
            paint.setStyle(Paint.Style.FILL);paint.setColor(0xffe6edf8);canvas.drawPath(path,paint);
            stroke(canvas,outline,1.75f);
            path.moveTo(20,3.5f);path.lineTo(20,18);stroke(canvas,outline,1.6f);
            paint.setStyle(Paint.Style.FILL);canvas.drawCircle(20,17,2.45f,paint);
            box(canvas,shade,10,24,30,53,3);box(canvas,color,10,26,27,54,2);
            box(canvas,light,13,27,15.8f,53,1.4f);box(canvas,outline,9,23,31,26,1.5f);
            box(canvas,0xffbdc9db,10,32,30,34,0);
        }else {
            path.moveTo(7,40);path.lineTo(32,8);stroke(canvas,color,3);
            paint.setStyle(Paint.Style.FILL);paint.setColor(color);canvas.drawCircle(7,40,4,paint);canvas.drawCircle(32,8,4,paint);
            paint.setColor(PAPER);canvas.drawCircle(7,40,2,paint);canvas.drawCircle(32,8,2,paint);
        }
        canvas.restore();
    }
    private void sample(Canvas c) {
        int width=getWidth(),height=getHeight();
        if(width==0||height==0)return;
        float scale=getResources().getDisplayMetrics().density;
        int grid=0x1a465e8b;
        paint.setStyle(Paint.Style.FILL);paint.setColor(grid);
        for(float x=width/2f-(int)(width/(26*scale))*13*scale;x<width;x+=13*scale)
            for(float y=height/2f% (13*scale);y<height;y+=13*scale)c.drawCircle(x,y,.8f*scale,paint);
        float n=Math.min(height*.64f,pen.width*scale*1.28f);
        float left=width*.115f, right=width*.885f;
        if(width!=w||height!=h) {
            w=width;h=height;path.rewind();
            if(pen.mode==Mode.PEN) {
                ArrayList<FountainV2.Sample> points=new ArrayList<>(128);
                for(int j=0;j<=120;j++){
                    double f=j/120.,a=f*4.9*Math.PI, t=f+Math.sin(a)*.048;
                    double x=left+t*(right-left);
                    double y=h*(.50+.26*Math.cos(a)*(.58+.42*Math.sin(f*Math.PI)));
                    points.add(new FountainV2.Sample(x,y,.63+.37*Math.sin(a),j*8L));
                }
                FountainV2.build(points,FountainV2.Config.pen(Math.max(.8,n*1.4)),true).draw(new InkPainter(path,1));
            }else if(pen.mode==Mode.RECT){
                path.addRoundRect(left,h*.22f,right,h*.78f,1,1,Path.Direction.CW);
            }else if(pen.mode==Mode.CIRCLE || pen.mode==Mode.ELLIPSE){
                float x=pen.mode==Mode.CIRCLE?h*.30f:w*.27f;
                path.addOval(w/2f-x,h*.2f,w/2f+x,h*.8f,Path.Direction.CW);
            }else {
                path.moveTo(left,height*.56f);path.lineTo(right,height*.44f);
            }
        }
        paint.setColor(pen.color);paint.setAlpha(Math.round(255*pen.opacity));
        paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStyle(pen.mode==Mode.PEN?Paint.Style.FILL:Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(.5f,n));c.drawPath(path,paint);
    }
}
