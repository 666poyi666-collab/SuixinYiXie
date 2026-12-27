package local.poyi.handnote;

import android.app.Activity;
import android.os.*;
import android.view.*;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.util.Log;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Standalone benchmark flavor only. Inputs are local copies and never written back. */
public final class PerfActivity extends Activity implements Choreographer.FrameCallback, PdfInkView.Callback {
    static final String TAG="SXPerf";
    private final HandlerThread metricsThread=new HandlerThread("perf-frames");
    private final Handler main=new Handler(Looper.getMainLooper());
    private final String[] labels={"empty.pan","empty.zoom","original.pan","original.zoom","dense.pan","dense.zoom","original.pen","original.commit"};
    private final ConcurrentLinkedQueue<long[]> frames=new ConcurrentLinkedQueue<>();
    private final List<Long> cadence=new ArrayList<>();
    private final List<long[]> runs=new ArrayList<>();
    private final Window.OnFrameMetricsAvailableListener listener=(window,f,dropped)->frames.add(new long[]{
            f.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP), f.getMetric(FrameMetrics.TOTAL_DURATION),
            f.getMetric(FrameMetrics.DRAW_DURATION),Build.VERSION.SDK_INT>=31?f.getMetric(FrameMetrics.GPU_DURATION):-1,
            Build.VERSION.SDK_INT>=31?f.getMetric(FrameMetrics.DEADLINE):-1,dropped});
    private PdfInkView view;
    private Bitmap bitmap;
    private JSONArray original,dense,records;
    private long start,down,last,wall;
    private int phase=-1,step,cycles;
    private boolean running,stopped;
    private float hz;
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view=new PdfInkView(this,this);
        setContentView(view);
        metricsThread.start();
        getWindow().addOnFrameMetricsAvailableListener(listener,new Handler(metricsThread.getLooper()));
        main.postDelayed(this::finish,56000);
        new Thread(()->{
            try {
                File copy=new File(getCacheDir(),"paper.pdf");
                try(InputStream in=getAssets().open("sample.pdf"); OutputStream out=new FileOutputStream(copy)){
                    byte[] b=new byte[32768]; int len; while((len=in.read(b))>0)out.write(b,0,len);
                }
                try(PdfRenderer pdf=new PdfRenderer(ParcelFileDescriptor.open(copy,ParcelFileDescriptor.MODE_READ_ONLY));
                    PdfRenderer.Page page=pdf.openPage(0)){
                    int w=Math.min(2600,Math.max(1700,page.getWidth()*3));
                    bitmap=Bitmap.createBitmap(w,Math.round(w*(float)page.getHeight()/page.getWidth()),Bitmap.Config.ARGB_8888);
                    bitmap.eraseColor(Color.WHITE);page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                }
                try(BufferedReader r=new BufferedReader(new InputStreamReader(getAssets().open("strokes.json"),"UTF-8"))){
                    original=new JSONArray(r.readLine());
                }
                dense=new JSONArray();
                for(int i=0;i<5000;i++){
                    double x=.015+.012*(i%80),y=.02+(i/80)*.015;
                    JSONArray p=new JSONArray();
                    for(int j=0;j<12;j++)p.put(new JSONArray().put(x+j*.0008).put(y+.003*Math.sin(j*.7+i)));
                    dense.put(new JSONObject().put("t","pen").put("id","s"+i).put("w",1.5).put("c","#26384d").put("p",p));
                }
                main.postDelayed(this::next,600);
            } catch(Throwable e){Log.e(TAG,"setup failed",e);main.post(this::finish);}
        }).start();
    }
    private void next() {
        if(stopped)return;
        if(++phase==labels.length){main.postDelayed(this::report,500);return;}
        records=phase<2?new JSONArray():phase<4||phase>=6?original:dense;
        view.setPage(bitmap,records,1,1);
        view.restore(new float[]{1,1.45f,0,.04f});
        step=0; last=0;
        main.postDelayed(()->{if(stopped)return;
            hz=view.getDisplay().getRefreshRate();
            cycles=phase==7?48:phase==6?192:144;
            Choreographer.getInstance().postFrameCallback(this);
        },400);
    }
    @Override public void doFrame(long now) {
        if(stopped)return;
        if(step==0){start=now;wall=SystemClock.uptimeMillis();running=true;}
        if(last!=0 && step>=13)cadence.add(now-last);
        if(step==12){start=now;cadence.clear();}
        last=now;
        float v=(float)Math.sin(step*Math.PI/36);
        if(phase<6){
            if(phase%2==0)view.restore(new float[]{1,1.55f,v*.1f,.04f+v*.13f});
            else view.restore(new float[]{1,1.9f+.85f*v,0,.04f});
        } else if(phase==6) {
            for(int i=0;i<4;i++){
                int j=step*4+i;
                pen(j==0?0:2,.16f+j*.00084f,.5f+.11f*(float)Math.sin(j*.065));
            }
        } else {
            float y=.27f+(step%18)*.025f;
            pen(0,.33f,y);pen(2,.4f,y+.02f);pen(1,.43f,y);
        }
        step++;
        if(step<cycles&&SystemClock.uptimeMillis()-wall<4950){
            Choreographer.getInstance().postFrameCallback(this);return;
        }
        long[] gaps=new long[cadence.size()];int k=0;for(long t:cadence)gaps[k++]=t;
        long[] run=new long[]{phase,start,now,step,(long)(hz*1000),quant(gaps,.95),quant(gaps,.99),0};
        runs.add(run);
        if(phase==6)pen(1,.82f,.5f);
        if(phase>=6)run[7]=records.length()-original.length();
        running=false;
        main.postDelayed(this::next,180);
    }
    private void pen(int action,float x,float y){
        long time=SystemClock.uptimeMillis(); if(action==0)down=time;
        MotionEvent.PointerProperties prop=new MotionEvent.PointerProperties();prop.id=0;prop.toolType=MotionEvent.TOOL_TYPE_STYLUS;
        MotionEvent.PointerCoords point=new MotionEvent.PointerCoords(); point.x=x*view.getWidth();point.y=y*view.getHeight();point.pressure=.62f;
        MotionEvent ev=MotionEvent.obtain(down,time,action,1,new MotionEvent.PointerProperties[]{prop},new MotionEvent.PointerCoords[]{point},
                0,0,1,1,0,0,InputDevice.SOURCE_STYLUS,0);
        view.dispatchTouchEvent(ev);ev.recycle();
    }
    @Override public void onStrokeCommitted(JSONObject stroke){
        JSONArray updated=new JSONArray();for(int i=0;i<records.length();i++)updated.put(records.opt(i));
        updated.put(stroke); records=updated; view.setStrokes(updated);
    }
    @Override public void onPageReplaced(JSONArray s) {}
    private static long quant(long[] times,double q) {
        if(times.length==0)return -1;
        Arrays.sort(times);return times[(int)Math.ceil(times.length*q)-1];
    }
    private void report() {
        if(stopped)return;
        try(PrintWriter out=new PrintWriter(new File(getFilesDir(),"frames.csv"),"UTF-8")) {
            out.println("phase,hz,vsync_ns,total_ns,draw_ns,gpu_ns,deadline_ns,drops");
            for(long[] r:runs){
                int count=0;String label=labels[(int)r[0]];
                for(long[] f:frames)if(f[0]>=r[1]&&f[0]<r[2]&&f[1]>0){
                    count++;
                    out.println(label+","+r[4]/1000.0+","+f[0]+","+f[1]+","+f[2]+","+f[3]+","+f[4]+","+f[5]);
                }
                Log.i(TAG,label+" n="+count+" requested="+r[3]+" hz="+r[4]/1000.0+" cadenceP95="+r[5]/1e6+" cadenceP99="+r[6]/1e6+" committed="+r[7]);
            }
            Log.i(TAG,"DONE screen="+view.getWidth()+"x"+view.getHeight()+" bitmap="+bitmap.getWidth()+"x"+bitmap.getHeight()+" PSS_KB="+Debug.getPss());
        }catch(Exception e){Log.e(TAG,"report",e);}
        finish();
    }
    @Override protected void onPause(){
        super.onPause();
        if(!stopped){stopped=true;Choreographer.getInstance().removeFrameCallback(this);main.removeCallbacksAndMessages(null);finish();}
    }
    @Override protected void onDestroy(){
        getWindow().removeOnFrameMetricsAvailableListener(listener);metricsThread.quitSafely();super.onDestroy();
    }
}
