package local.poyi.handnote;

import android.app.Dialog;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import static local.poyi.handnote.Ui.*;

/** A read-only image viewer. Its only mutable state is the viewport. */
final class ZoomPicture extends View {
    private final Bitmap image;
    private final ScaleGestureDetector pinch;
    private final GestureDetector pan;
    private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF rect=new RectF();
    private float zoom=1,x,y;
    static void show(Ui u,Bitmap page,String title) {
        Dialog dialog=new Dialog(u.c,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        LinearLayout box=u.col();box.setBackgroundColor(PAPER);
        LinearLayout top=u.row();u.pad(top,12,0);
        u.add(top,u.button(R.drawable.ic_close,"关闭图片",dialog::dismiss),44,44);
        u.add(top,u.text(title,16,TEXT,true),0,-1);
        u.add(top,u.text("双指缩放  ·  双击还原",13,SUB,false),-2,-1);u.add(box,top,-1,52);
        u.add(box,new ZoomPicture(u,page),-1,0);dialog.setContentView(box);dialog.show();
    }
    private ZoomPicture(Ui u,Bitmap image) {
        super(u.c);this.image=image;setBackgroundColor(RAIL);
        pinch=new ScaleGestureDetector(u.c,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            @Override public boolean onScale(ScaleGestureDetector detector){
                float next=Math.min(8f,Math.max(1,zoom*detector.getScaleFactor()));
                float dx=detector.getFocusX()-getWidth()/2f,dy=detector.getFocusY()-getHeight()/2f;
                x=dx-(dx-x)*next/zoom;y=dy-(dy-y)*next/zoom;zoom=next;invalidate();return true;
            }
        });
        pan=new GestureDetector(u.c,new GestureDetector.SimpleOnGestureListener(){
            @Override public boolean onDown(MotionEvent e){return true;}
            @Override public boolean onDoubleTap(MotionEvent e){zoom=1;x=y=0;invalidate();return true;}
            @Override public boolean onScroll(MotionEvent a,MotionEvent b,float dx,float dy){
                if(!pinch.isInProgress()){x-=dx;y-=dy;invalidate();}return true;
            }
        });
    }
    @Override public boolean onTouchEvent(MotionEvent e){pinch.onTouchEvent(e);pan.onTouchEvent(e);return true;}
    @Override protected void onDraw(Canvas c){
        float scale=zoom*Math.min((float)getWidth()/image.getWidth(),(float)getHeight()/image.getHeight());
        float w=scale*image.getWidth(),h=scale*image.getHeight();
        float dx=Math.max(0,(w-getWidth())*.5f),dy=Math.max(0,(h-getHeight())*.5f);
        x=Math.max(-dx,Math.min(dx,x));y=Math.max(-dy,Math.min(dy,y));
        float left=(getWidth()-w)*.5f+x,top=(getHeight()-h)*.5f+y;
        rect.set(left,top,left+w,top+h);c.drawBitmap(image,null,rect,paint);
    }
}
