package local.poyi.handnote;

import android.graphics.*;
import org.json.*;
import java.io.*;
import static local.poyi.handnote.PdfInkView.Mode;

/** Direct stylus events against a synthetic blank sheet in the measurement-only APK. */
final class PressureProof implements PdfInkView.Callback {
    private final StudyRunActivity host;
    private final PdfInkView view;
    private JSONArray page=new JSONArray();
    private int edits;
    private String original;
    private final StringBuilder log=new StringBuilder();
    PressureProof(StudyRunActivity activity){
        host=activity;
        host.canvas=view=new PdfInkView(host,this);
        host.setContentView(view);
    }
    public void onStrokeCommitted(JSONObject stroke){
        JSONArray next=new JSONArray();
        for(int i=0;i<page.length();i++)next.put(page.opt(i));
        onPageReplaced(next.put(stroke));
    }
    public void onPageReplaced(JSONArray next){edits++;page=next;view.setStrokes(page);}
    private void require(boolean ok,String label){
        if(!ok)throw new IllegalStateException(label);
        log.append(label).append("\n");
    }
    private void later(int ms,Runnable step){
        host.handler.postDelayed(()->{
            if(host.paused||host.done)return;
            try{step.run();}catch(Exception e){host.error(e.getClass().getSimpleName()+" "+e.getMessage());}
        },ms);
    }
    private void point(int action,float x,float y,float p){host.event(action,true,x,y,p,0);}
    private void squeeze(){
        point(0,.5f,.4f,.18f);
        point(2,.5f,.4f,.96f);
    }
    void start(){later(480,()->{
        Bitmap paper=Bitmap.createBitmap(1000,1400,Bitmap.Config.ARGB_8888);
        paper.eraseColor(Color.WHITE);view.setPage(paper,page,1,1);
        view.squeezeOptions(true,1);view.holdStraight(Mode.PEN,true);
        view.eraserOptions(InkEraser.Kind.WHOLE,false,18);
        point(0,.25f,.4f,.20f);
        point(2,.42f,.4f,.99f);
        point(2,.50f,.4f,.98f);
        point(2,.65f,.4f,.96f);
        point(1,.75f,.4f,0);
        original=page.toString();
        require(page.length()==1&&edits==1,"pressure while moving still writes");
        squeeze();
        later(155,this::cancel);
    });}
    private void cancel(){
        require(view.temporaryEraser()&&edits==1,"squeeze switches without committing");
        point(3,.5f,.4f,0);
        require(!view.temporaryEraser()&&page.toString().equals(original)&&edits==1,"cancel restores page");
        squeeze();later(155,this::erase);
    }
    private void erase(){
        require(view.temporaryEraser(),"second squeeze");
        point(2,.61f,.4f,.14f);
        point(1,.63f,.4f,0);
        require(view.getMode()==Mode.PEN&&!view.temporaryEraser()&&page.length()==0&&edits==2,"one edit no dot original pen");
        view.setMode(Mode.MARKER);view.straightMarker(false);
        point(0,.3f,.4f,.4f);point(2,.6f,.4f,.55f);point(1,.7f,.4f,0);
        require(page.length()==1&&edits==3,"marker writes");
        view.eraserOptions(InkEraser.Kind.SEGMENT,true,16);
        squeeze();later(165,this::split);
    }
    private void split(){
        point(1,.5f,.4f,0);
        require(page.length()==2&&edits==4&&view.getMode()==Mode.MARKER,"marker segment split one edit");
        view.setMode(Mode.PEN);
        point(0,.25f,.6f,.20f);point(2,.40f,.6f,.23f);point(2,.42f,.6f,.25f);
        point(2,.42f,.6f,.98f);
        later(155,()->{
            require(view.temporaryEraser(),"squeeze after writing");
            point(1,.42f,.6f,0);
            require(page.length()==3&&edits==5,"lead-in kept");
            view.squeezeOptions(false,1);squeeze();later(155,()->{
                require(!view.temporaryEraser(),"switch off");
                point(3,.5f,.4f,0);view.squeezeOptions(true,1);
                point(0,.2f,.7f,.19f);
                for(int i=1;i<=18;i++)point(2,.2f+i*.03f,.7f,.65f);
                later(460,()->{
                    point(1,.74f,.7f,0);
                    require(view.hasSelection()&&edits==6,"hold line intact");
                    view.setReadOnly(true);squeeze();
                    later(130,()->{
                        require(!view.temporaryEraser()&&edits==6,"read only");
                        try(PrintWriter out=new PrintWriter(new File(host.getFilesDir(),"pressure.txt"),"UTF-8")){
                            out.print(log);
                        }catch(IOException e){throw new IllegalStateException(e);}
                        host.report();
                    });
                });
            });
        });
    }
}