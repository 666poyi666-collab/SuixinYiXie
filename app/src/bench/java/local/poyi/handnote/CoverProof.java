package local.poyi.handnote;

import android.net.Uri;
import android.provider.DocumentsContract;
import android.widget.ImageView;
import java.io.*;
import static local.poyi.handnote.StudyFixtureProvider.*;

/** Exercise the production thumbnail worker against a counting, private content provider.
 * DISTANT distinct URIs share a tiny synthetic fixture. No dependency on a user's tree. */
final class CoverProof {
    private static final int DISTANT=84;
    private final StudyRunActivity host;
    private final ImageView[] row=new ImageView[7];
    private Previews shelf;
    private int fresh,hot,afterRestart,changed;
    private final long revision=System.currentTimeMillis();

    CoverProof(StudyRunActivity activity){host=activity;}
    void start(){
        for(int i=0;i<row.length;i++)row[i]=new ImageView(host);
        new Thread(()->{
            try {
                InkProof.setup(host.getCacheDir());
                host.handler.post(()->{
                    shelf=new Previews(host);
                    pdfOpens.set(0);
                    bind(0,false,this::returnToFirst);
                });
            } catch(IOException error) {host.handler.post(()->host.error(error.toString()));}
        }).start();
    }
    private PdfEntry entry(int i,boolean change) {
        Uri uri=DocumentsContract.buildDocumentUriUsingTree(TREE,PDF).buildUpon()
                .appendQueryParameter("item",String.valueOf(i)).build();
        return new PdfEntry(PDF,"cover"+i,"root",uri,PDF,revision+(change?1:0),900);
    }
    private void bind(int first,boolean change,Runnable next) {
        if(first>=DISTANT){next.run();return;}
        for(int i=0;i<row.length;i++){
            shelf.bind(row[i],entry(first+i,change&&first+i==3),0);
        }
        waitForImages(first,change,next,0);
    }
    private void waitForImages(int first,boolean change,Runnable next,int ticks) {
        if(host.done||host.paused){shelf.close();return;}
        for(ImageView view:row)if(!(view.getDrawable() instanceof android.graphics.drawable.BitmapDrawable)
                ||((android.graphics.drawable.BitmapDrawable)view.getDrawable()).getBitmap()==null){
            if(ticks>240){shelf.close();host.error("missing preview "+first);return;}
            host.handler.postDelayed(()->waitForImages(first,change,next,ticks+1),16);
            return;
        }
        bind(first+row.length,change,next);
    }
    private void returnToFirst(){
        fresh=pdfOpens.getAndSet(0);
        bind(0,false,()->{
            hot=pdfOpens.getAndSet(0);
            shelf.close();
            shelf=new Previews(host);
            bind(0,false,()->{
                afterRestart=pdfOpens.getAndSet(0);
                bind(0,true,this::result);
            });
        });
    }
    private void result(){
        changed=pdfOpens.getAndSet(0);
        shelf.close();
        try(PrintWriter out=new PrintWriter(new File(host.getFilesDir(),"covers.csv"),"UTF-8")){
            out.println("items,coldOpens,repeatOpens,newInstanceOpens,oneChangedOpens");
            out.println(DISTANT+","+fresh+","+hot+","+afterRestart+","+changed);
        }catch(IOException e){host.error(e.toString());return;}
        if(fresh!=DISTANT||hot!=0||afterRestart!=0||changed!=1){host.error("cache miss");return;}
        host.report();
    }
}
