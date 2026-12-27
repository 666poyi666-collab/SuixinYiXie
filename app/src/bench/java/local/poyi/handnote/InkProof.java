package local.poyi.handnote;

import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import android.view.MotionEvent;
import android.view.PixelCopy;
import java.io.*;
import static local.poyi.handnote.StudyFixtureProvider.*;

/** Compares real screen pixels at stylus lift, patch upload and final viewport rebuild.
 * Only an empty, privately generated PDF and synthetic coordinates are used. */
final class InkProof {
    private final StudyRunActivity host;
    private final PdfInkView view;
    private float lastX,lastY,p;
    private int index;
    InkProof(StudyRunActivity host){this.host=host;view=host.canvas;}
    static void setup(File cache)throws IOException {
        PdfDocument document=new PdfDocument();
        try(OutputStream file=new FileOutputStream(new File(cache,PDF))){
            for(int i=0;i<2;i++){
                PdfDocument.Page page=document.startPage(new PdfDocument.PageInfo.Builder(595,842,i+1).create());
                page.getCanvas().drawColor(Color.WHITE);
                document.finishPage(page);
            }
            document.writeTo(file);
        } finally {document.close();}
        try(PrintWriter out=new PrintWriter(new File(cache,INK),"UTF-8")){
            out.print("{\"version\":3,\"pages\":{},\"saved\":{}}");
        }
    }

    // Hand-designed centre lines. The last stroke crosses several sealed live blocks.
    private static final float[][] strokes={
        {5,1,5,8.72f}, {1,3,1,9,5,8.7f,9,8.5f}, {9,3,9,9.5f},
        {15,1,15,5,14.7f,7,14.1f,8.5f,13.3f,9.5f},{18.1f,1.6f,18,8.5f},{21.4f,.8f,21.5f,9.5f},
        {27,1,27,9.5f},{27,1.4f,33.7f,1,33.6f,9.5f},{27,5.3f,33.6f,5},{27,9.1f,33.7f,8.9f},
        {40,1,40,5,39.7f,7,39.1f,8.5f,38.2f,9.5f},{40,1.3f,46.5f,.9f,46.3f,9.3f,44.5f,8.5f},
        {40,3.9f,46,3.6f},{40,6.6f,46,6.3f},
        {3,15,4.1f,16.3f,5,18.7f},{8,14.5f,4.2f,20.5f,3.5f,21.2f,3,21.4f,2.4f,21},
        {11,16,16,16},{11,18.2f,16,18.2f},
        {20,15,24.5f,19.4f},{24.5f,14.9f,20,19.7f},
        {26,13.1f,26.4f,12.5f,27,12.2f,27.7f,12.3f,28.1f,12.8f,28,13.5f,26.2f,15.4f,28.5f,15.1f},
        {31,17,37,17},{34,14,34,20},{41,15.7f,43,14,42.8f,20}
    };
    void start(){
        host.session.jump(0);
        view.restore(new float[]{1,1.65f,0,0});
        view.width(2);
        host.handler.postDelayed(this::drawStroke,550);
    }
    void drawStroke(){
        if(host.done||host.paused)return;
        float[] line=strokes[index];
        int n=index==strokes.length-1?160:40;
        float unit=Math.min(view.getWidth()/52f,view.getHeight()/26f);
        for(int j=0;j<=n;j++){
            float t=(float)j/n;
            float k=t*(line.length/2-1);
            int segment=Math.min((int)k,line.length/2-2);
            float f=k-segment;
            int a=segment*2;
            lastX=.5f+((line[a]*(1-f)+line[a+2]*f)-24)*unit/view.getWidth();
            lastY=.5f+((line[a+1]*(1-f)+line[a+3]*f)-11)*unit/view.getHeight();
            p=.32f+.48f*(float)Math.sin(t*Math.PI);
            host.event(j==0?0:2,true,lastX,lastY,p,0);
        }
        if(++index==strokes.length){
            host.handler.postDelayed(()->copy("live",this::lift),240);
        }else{
            host.event(1,true,lastX,lastY,p,0);
            view.postOnAnimation(this::drawStroke);
        }
    }
    void lift(){
        host.event(1,true,lastX,lastY,p,0);
        view.postOnAnimation(()->view.postOnAnimation(()->copy("up",()->{
            host.handler.postDelayed(()->copy("patch",()->{
                host.handler.postDelayed(()->copy("settled",this::race),1500);
            }),160);
        })));
    }
    void race(){
        host.event(MotionEvent.ACTION_DOWN,true,.18f,.38f,.6f,0);
        host.event(MotionEvent.ACTION_CANCEL,true,.23f,.42f,.7f,0);
        view.setMode(PdfInkView.Mode.ERASER);
        host.event(0,true,lastX,lastY,p,0);host.event(1,true,lastX,lastY,p,0);
        host.session.save();
        host.session.undo();host.session.redo();host.session.undo();host.session.save();
        host.handler.postDelayed(()->host.awaitSaved(0),600);
    }
    private void copy(String name,Runnable after){
        if(host.done||host.paused)return;
        int[] loc=new int[2];view.getLocationInWindow(loc);
        int width=view.getWidth(),height=view.getHeight();
        Rect region=new Rect(loc[0],loc[1],loc[0]+width,loc[1]+height);
        Bitmap buffer=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        PixelCopy.request(host.getWindow(),region,buffer,result->{
            if(result!=PixelCopy.SUCCESS){host.error("PixelCopy "+result);return;}
            new Thread(()->{
                try(FileOutputStream out=new FileOutputStream(new File(host.getFilesDir(),name+".png"))){
                    if(!buffer.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("PNG");
                }catch(Exception e){host.handler.post(()->host.error(e.toString()));return;}
                finally{buffer.recycle();}
                host.handler.post(after);
            }).start();
        },host.handler);
    }
}
