package local.poyi.handnote;

import android.app.Activity;
import android.graphics.Color;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import static local.poyi.handnote.StudyFixtureProvider.*;

/** Replays single strokes, panning, pinch gestures and repeated saves against a private SAF fixture. */
public final class StudyRunActivity extends Activity implements ReaderSession.Host {
    final Handler handler=new Handler(Looper.getMainLooper());
    private final HandlerThread metrics=new HandlerThread("soak-stats");
    private final ConcurrentLinkedQueue<String> frames=new ConcurrentLinkedQueue<>();
    private volatile String phase="startup";
    private final Window.OnFrameMetricsAvailableListener monitor=(w,f,lost)->{
        if(f.getMetric(FrameMetrics.TOTAL_DURATION)>0)
            frames.add(phase+","+f.getMetric(FrameMetrics.TOTAL_DURATION)+","+f.getMetric(FrameMetrics.DRAW_DURATION)+","+
                    f.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)+","+lost+","+
                    (Build.VERSION.SDK_INT>=31?f.getMetric(FrameMetrics.DEADLINE):-1)+","+
                    (Build.VERSION.SDK_INT>=31?f.getMetric(FrameMetrics.GPU_DURATION):-1)+","+
                    f.getMetric(FrameMetrics.SYNC_DURATION)+","+f.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION)+","+
                    f.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION));
    };
    ReaderSession session;
    PdfInkView canvas;
    Previews previews;
    int current;
    long down;
    boolean done,paused,handwriting,proof,scrollProof;
    int rounds;
    private volatile long peakDraft;
    private volatile boolean stopSampling;
    private Handler probe;
    private final Runnable sampleDraft=new Runnable(){
        public void run(){
            if(stopSampling)return;
            File[] dirs=getNoBackupFilesDir().listFiles();
            if(dirs!=null)for(File dir:dirs){
                File[] drafts=dir.listFiles(f->f.getName().startsWith("draft-"));
                if(drafts!=null)for(File f:drafts)peakDraft=Math.max(peakDraft,f.length());
            }
            if(!stopSampling)probe.postDelayed(this,100);
        }
    };
    String failure="";
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        metrics.start();getWindow().addOnFrameMetricsAvailableListener(monitor,new Handler(metrics.getLooper()));
        Ui u=new Ui(this);
        previews=new Previews(this);
        session=new ReaderSession(this,getSharedPreferences("study",MODE_PRIVATE),this);
        ReaderScreen screen=session.attach(u,previews);
        setContentView(screen.root);
        canvas=locate(screen.root);
        probe=new Handler(metrics.getLooper());probe.post(sampleDraft);
        new File(getFilesDir(),"study.csv").delete();
        if(getIntent().getBooleanExtra("pressureProof",false)) {
            handler.postDelayed(()->error("pressure watchdog"),15000);
            new PressureProof(this).start();
            return;
        }
        if(getIntent().getBooleanExtra("coverProof",false)) {
            handler.postDelayed(()->error("shelf watchdog"),70000);
            new CoverProof(this).start();
            return;
        }
        proof=getIntent().getBooleanExtra("proof",false);
        scrollProof=getIntent().getBooleanExtra("scrollProof",false);
        handwriting=getIntent().getBooleanExtra("handwriting",false);
        rounds=Math.min(10,Math.max(1,getIntent().getIntExtra("rounds",3)));
        handler.postDelayed(()->error("watchdog"),60000L+rounds*55000L);
        new Thread(()->{
            try {
                if(scrollProof)ScrollProof.setup(getCacheDir());
                else if(proof)InkProof.setup(getCacheDir());
                else {fixture("book.pdf",PDF);fixture("book.json",INK);}
                handler.post(()->{
                    if(paused)return;
                    session.open(new PdfEntry(PDF,"fixture","root",DocumentsContract.buildDocumentUriUsingTree(TREE,PDF),PDF,0),TREE);
                });
            }catch(Exception e){handler.post(()->error(e.toString()));}
        }).start();
    }
    // Scripted events go directly to the reader. Never mix accidental physical
    // touches with the generated trace. System back/home still dismiss the test.
    @Override public boolean dispatchTouchEvent(MotionEvent event){return true;}
    private void fixture(String name,String file)throws Exception{
        try(InputStream input=getAssets().open(name); OutputStream out=new FileOutputStream(new File(getCacheDir(),file))){
            byte[] b=new byte[65536];int n;while((n=input.read(b))!=-1)out.write(b,0,n);
        }
    }
    private PdfInkView locate(View v) {
        if(v instanceof PdfInkView)return (PdfInkView)v;
        if(v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++){PdfInkView found=locate(g.getChildAt(i));if(found!=null)return found;}
        }
        return null;
    }
    public void subjects(){}
    public void library(){}
    public void error(String reason){failure=reason;report();}
    public void opened(){
        if(scrollProof)handler.postDelayed(()->new ScrollProof(this).start(),620);
        else if(proof)handler.postDelayed(()->new InkProof(this).start(),620);
        else handler.postDelayed(()->go(3,0),600);
    }
    void go(int page,int round){
        session.jump(page);
        waitLoaded(page,round,0);
    }
    void waitLoaded(int page,int round,int ticks){
        if(ticks>=100){error("page failed "+page);return;}
        if(!canvas.ready(page)){handler.postDelayed(()->waitLoaded(page,round,ticks+1),110);return;}
        phase="settle";
        handler.postDelayed(()->{
            phase="ink"+round; current=0;
            drawNext(round);
        },480);
    }
    void drawNext(int round) {
        if(paused||done)return;
        int sub=current%6;
        int stroke=current/6;
        float x=.18f+(stroke%10)*.06f, y=.21f+(stroke/10)*.06f;
        if(Math.abs(canvas.viewport()[1]-1)>.002f){error("scale drift round "+round+" zoom "+canvas.viewport()[1]);return;}
        if(handwriting) {
            int start=sub==0?0:sub==5?33:1+(sub-1)*8;
            int count=sub==0||sub==5?1:8;
            if(start==0)down=SystemClock.uptimeMillis()-136;
            MotionEvent e=null;
            for(int j=start;j<start+count;j++){
                MotionEvent.PointerProperties props=new MotionEvent.PointerProperties();
                props.id=0;props.toolType=MotionEvent.TOOL_TYPE_STYLUS;
                MotionEvent.PointerCoords c=new MotionEvent.PointerCoords();
                c.x=(x+.00095f*j)*canvas.getWidth();
                c.y=(y+.012f*(float)Math.sin(.24*j+.3*stroke))*canvas.getHeight();
                c.pressure=.21f+.68f*(float)Math.sin(Math.PI*j/34);
                if(e==null)e=MotionEvent.obtain(down,down+4*j,sub==0?0:sub==5?1:2,1,new MotionEvent.PointerProperties[]{props},
                        new MotionEvent.PointerCoords[]{c},0,0,1,1,0,0,InputDevice.SOURCE_STYLUS,0);
                else e.addBatch(down+4*j,new MotionEvent.PointerCoords[]{c},0);
            }
            if(e.getHistorySize()+1!=count){error("invalid input batch "+current);e.recycle();return;}
            canvas.dispatchTouchEvent(e);e.recycle();
        } else event(sub==0?0:sub==5?1:2,true,x+sub*.006f,y+.022f*(float)Math.sin(sub*1.3),.28f+sub*.12f,0);
        if(canvas.writing()!=(sub!=5)||hostPage(round)!=session.physicalPage()){
            error("contact or page changed at "+round+" step "+current);return;
        }
        current++;
        if(current<600)canvas.postOnAnimation(()->drawNext(round));
        else {
            session.save();
            current=0;phase="pinch"+round;canvas.postOnAnimation(()->pinch(round));
        }
    }
    private int hostPage(int round){return 4+(round%2);}
    void pinch(int round){
        if(paused||done)return;
        if(current==0) {
            event(0,false,.40f,.55f,.5f,0);
            event(5|256,false,.40f,.55f,.5f,.60f);
        }
        float f=.5f-.5f*(float)Math.cos(2*Math.PI*current/72);
        event(2,false,.4f-f*.23f,.55f,.5f,.6f+f*.23f);
        if(++current<=72)canvas.postOnAnimation(()->pinch(round));
        else{
            event(6|256,false,.4f,.55f,.5f,.6f);event(1,false,.4f,.55f,.5f,0);
            if(Math.abs(canvas.viewport()[1]-1)>.002f){error("pinch drift round "+round+" zoom "+canvas.viewport()[1]);return;}
            phase="fling"+round;current=0;
            canvas.postOnAnimation(()->scroll(round));
        }
    }
    void scroll(int round){
        if(paused||done)return;
        int i=current%22;
        event(i==0?0:i==21?1:2,false,.45f,.83f-i*.031f,.5f,0);
        if(++current<88)canvas.postOnAnimation(()->scroll(round));
        else handler.postDelayed(()->{
            if(round+1<rounds)go(3+(round+1)%2,round+1);
            else {session.save(); phase="finish";handler.postDelayed(()->awaitSaved(0),800);}
        },860);
    }
    void awaitSaved(int attempt){
        if(done)return;
        if(!session.hasChanges()){report();return;}
        if(attempt>150){error("save incomplete");return;}
        handler.postDelayed(()->awaitSaved(attempt+1),200);
    }
    void event(int action,boolean stylus,float x,float y,float pressure,float x2){
        long time=SystemClock.uptimeMillis();
        if(action==0)down=time;
        int count=x2>0?2:1;
        MotionEvent.PointerProperties[] pp=new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] pc=new MotionEvent.PointerCoords[count];
        for(int k=0;k<count;k++){
            pp[k]=new MotionEvent.PointerProperties();pp[k].id=k;
            pp[k].toolType=stylus?MotionEvent.TOOL_TYPE_STYLUS:MotionEvent.TOOL_TYPE_FINGER;
            pc[k]=new MotionEvent.PointerCoords();
            pc[k].x=(k==0?x:x2)*canvas.getWidth();pc[k].y=y*canvas.getHeight();pc[k].pressure=pressure;
        }
        MotionEvent e=MotionEvent.obtain(down,time,action,count,pp,pc,0,0,1,1,0,0,
                stylus?InputDevice.SOURCE_STYLUS:InputDevice.SOURCE_TOUCHSCREEN,0);
        canvas.dispatchTouchEvent(e);e.recycle();
    }
    void report(){
        if(done)return;done=true;stopSampling=true;
        try(PrintWriter out=new PrintWriter(new File(getFilesDir(),"study.csv"),"UTF-8")){
            out.println("phase,total,draw,vsync,drops,deadline,gpu,sync,issue,unknown");
            for(String line:frames)out.println(line);
            out.println("status,"+(failure.isEmpty()?"finished":failure)+","+Debug.getPss()+","+canvas.getDisplay().getRefreshRate()+","+peakDraft);
        }catch(Exception e){android.util.Log.e("StudyBench","report",e);}
        finish();
    }
    @Override protected void onPause(){super.onPause();paused=true;handler.removeCallbacksAndMessages(null);if(!done)error("paused");}
    @Override protected void onDestroy(){
        getWindow().removeOnFrameMetricsAvailableListener(monitor);metrics.quitSafely();
        previews.close();session.close();super.onDestroy();
    }
}
