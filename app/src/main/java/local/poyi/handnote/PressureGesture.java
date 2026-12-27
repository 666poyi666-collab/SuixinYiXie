package local.poyi.handnote;

/** Detect a deliberate rise at a nearly stationary tip, independently of brush width. */
final class PressureGesture {
    static final String ENABLED="squeezeEraser", LEVEL="squeezeLevel";
    private static final float[] THRESHOLDS={.60f,.78f,.92f};
    private float anchorX,anchorY,minimum,limit,threshold,downX,downY;
    private long due,latest;
    private boolean active,anchored,travelled;
    float x,y,pressure;
    static int level(int value){return Math.max(0,Math.min(2,value));}

    void begin(float x,float y,float density,int level){
        clear();active=true;travelled=false;
        threshold=THRESHOLDS[level(level)];
        downX=x;downY=y;limit=3*density;
    }
    void clear(){active=false;anchored=false;latest=-1;due=0;}
    boolean travelled(){return travelled;}
    long deadline(){return due;}
    boolean due(long time){return active&&due>0&&time>=due;}
    boolean sample(float px,float py,float raw,long time){
        if(!active||time<latest)return false;
        latest=time;
        float dx=px-downX,dy=py-downY;
        if(dx*dx+dy*dy>limit*limit)travelled=true;
        x=px;y=py;
        if(!Float.isFinite(raw)||raw<=0){anchored=false;due=0;return false;}
        pressure=Math.min(raw,1f);
        dx=px-anchorX;dy=py-anchorY;
        if(!anchored||dx*dx+dy*dy>limit*limit){
            anchored=true;anchorX=px;anchorY=py;minimum=pressure;due=0;
            return false;
        }
        minimum=Math.min(minimum,pressure);
        // Many styluses without pressure support report a constant 1.0.
        if(pressure<threshold||pressure-minimum<.12f){due=0;return false;}
        long end=time+(pressure>=threshold+.10f?65:105);
        if(due==0||end<due)due=end;
        return due(time);
    }
}
