package local.poyi.handnote;

import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import android.view.MotionEvent;
import java.io.*;
import java.util.Locale;
import static local.poyi.handnote.StudyFixtureProvider.*;

/** Isolated regression: render exactly the first frame after a pan, before queued
 * refinements can run. Compare the same 96px-shifted crop, including baked ink.
 * This measures the drawing path, not panel latency or HWUI frame delivery. */
final class ScrollProof {
    private final StudyRunActivity host;
    private final PdfInkView view;
    private Bitmap resting;
    private double coarse;
    ScrollProof(StudyRunActivity host){this.host=host;view=host.canvas;}

    static void setup(File cache)throws IOException {
        PdfDocument doc=new PdfDocument();
        try(OutputStream out=new FileOutputStream(new File(cache,PDF))){
            PdfDocument.Page page=doc.startPage(new PdfDocument.PageInfo.Builder(600,800,1).create());
            Canvas c=page.getCanvas();c.drawColor(Color.WHITE);
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStrokeWidth(.2f);p.setColor(0xff182331);
            for(int n=0;n<450;n++)c.drawLine(60+n,185,108+n,615,p);
            p.setColor(0xfff5f7fa);c.drawRect(60,384,540,416,p);
            p.setColor(Color.BLACK);p.setTextSize(5);
            for(int y=390;y<416;y+=8)c.drawText("0123456789   ABCDEFGHIJKLMNOPQRSTUVWXYZ     fine strokes and zoom    1/8   9.35 mm",215,y,p);
            doc.finishPage(page);doc.writeTo(out);
        } finally {doc.close();}
        try(PrintWriter out=new PrintWriter(new File(cache,INK),"UTF-8")){
            out.print("{\"version\":3,\"pages\":{},\"saved\":{}}");
        }
    }

    void start() {
        view.restore(new float[]{1,3.0f,0,0});
        Bitmap first=draw();
        coarse=edges(first,96);first.recycle();
        // The last strokes are still vectors. Earlier ones have time to be baked.
        for(int i=0;i<16;i++){
            view.setMode(i%4==0?PdfInkView.Mode.MARKER:PdfInkView.Mode.PEN);
            float y=.28f+.027f*i;
            host.event(0,true,.15f,y,.65f,0);
            for(int j=1;j<13;j++)host.event(2,true,.15f+.052f*j,y+.006f*(j%2),.65f,0);
            host.event(1,true,.8f,y,.65f,0);
        }
        host.handler.postDelayed(this::compare,2200);
    }
    private Bitmap draw(){
        Bitmap bmp=Bitmap.createBitmap(view.getWidth(),view.getHeight(),Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bmp));return bmp;
    }
    private static double edges(Bitmap img,int offset){
        int n=0,w=img.getWidth(),h=img.getHeight();
        int[] row=new int[w];double total=0;
        for(int y=15;y<Math.max(23,h/9);y+=2){
            img.getPixels(row,0,w,0,y+offset,w,1);
            for(int x=12;x<w-12;x++){int d=(row[x]&255)-(row[x-1]&255);total+=d*d;n++;}
        }
        return Math.sqrt(total/n);
    }
    private static double diff(Bitmap before,Bitmap after,int dy){
        int w=before.getWidth(),h=before.getHeight();
        int[] a=new int[w],b=new int[w];double sum=0;long n=0;
        for(int y=16;y<h-dy-16;y++){
            before.getPixels(a,0,w,0,y+dy,w,1);
            after.getPixels(b,0,w,0,y,w,1);
            for(int x=16;x<w-16;x++){
                for(int k=0;k<24;k+=8)sum+=Math.abs(((a[x]>>k)&255)-((b[x]>>k)&255));
                n+=3;
            }
        }
        return sum/n;
    }
    void compare(){
        if(host.paused||host.done)return;
        resting=draw();
        int dy=96;
        host.event(MotionEvent.ACTION_DOWN,false,.5f,.65f,1,0);
        host.event(MotionEvent.ACTION_MOVE,false,.5f,.65f-dy/(float)view.getHeight(),1,0);
        Bitmap moved=draw();
        double before=edges(resting,dy),after=edges(moved,0),error=diff(resting,moved,dy);
        moved.recycle();
        host.event(MotionEvent.ACTION_MOVE,false,.5f,.65f,1,0);
        Bitmap back=draw();double returned=diff(resting,back,0);
        back.recycle();resting.recycle();
        host.event(MotionEvent.ACTION_CANCEL,false,.5f,.65f,1,0);
        try(PrintWriter out=new PrintWriter(new File(host.getFilesDir(),"scroll.csv"),"UTF-8")){
            out.println("preview,resting,immediate,shiftMeanAbs,returnMeanAbs");
            out.printf(Locale.US,"%.4f,%.4f,%.4f,%.4f,%.4f%n",coarse,before,after,error,returned);
        }catch(IOException e){host.error(e.toString());return;}
        if(before<=coarse*1.08||after<before*.95||error>1.5||returned>1.5){
            host.error("scroll quality");return;
        }
        host.awaitSaved(0);
    }
}
