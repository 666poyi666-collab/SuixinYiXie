package local.poyi.handnote;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import org.json.*;
import java.util.UUID;

final class PdfInkView extends View {
    enum Mode { PEN, MARKER, ERASER }
    private final android.content.SharedPreferences settings;
    private PenProfile active, pen, marker;
    private InkContact contact;
    int color(){return active.color;}
    float width(){return active.width;}
    void color(int value) { change(value,active.width); }
    void width(float value) { change(active.color,value); }
    private void change(int value,float w) {
        if(writing()) return;
        active=new PenProfile(active.kind,value,w,1);
        if(active.fountain()) pen=active; else marker=active;
        mode=active.fountain()?Mode.PEN:Mode.MARKER;
        settings.edit().putInt("color"+mode,value).putFloat("width"+mode,w).apply();
    }
    boolean markerSelected(){return !active.fountain();}
    String penName(){return active.kind.name;}
    interface Callback {
        void onStrokeCommitted(JSONObject stroke);
        void onPageReplaced(JSONArray strokes);
        default void onViewport(int center,int first,int last) {}
        default void onPenPage(int index) {}
    }
    private static final class Frame {
        final Bitmap paper;
        final PageLayers layer;
        JSONArray strokes;
        Frame(Bitmap paper,JSONArray strokes,PageLayers layer) {
            this.paper=paper;this.strokes=strokes;this.layer=layer;
        }
    }
    private final android.util.SparseArray<Frame> pages=new android.util.SparseArray<>();
    private final android.util.SparseArray<String> failed=new android.util.SparseArray<>();
    private final android.widget.OverScroller fling;
    private final int maxVelocity;
    private VelocityTracker movement;
    private int previousX,previousY;
    private PageFlow flow;
    private int activePage=-1,visiblePage=-1,first=-1,last=-1;
    private double initialAnchor=-1;
    private boolean positionPending;
    private float pendingPosition;
    private final Paint paperPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private PageLayers layers;
    private float strokeX,strokeY,strokeScale;
    private final LiveFountain fountain=new LiveFountain();
    private final Paint inkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Callback callback;
    private final int touchSlop;
    private PageFlow.Pinch pinch;
    private float focusX,focusY;
    private boolean pinching;
    private Bitmap bitmap; private JSONArray strokes = new JSONArray(); private Mode mode = Mode.PEN;
    private float zoom=1f, offsetX, lastFingerX, lastFingerY;
    private boolean fingerPanning, erasing, leftPaper, fitWidth=true;
    private JSONArray currentPoints, beforeErase;
    private long strokeStart;
    private int penId = -1;
    private final Path live = new Path();
    private float firstX, firstY;

    boolean writing() { return penId != -1; }
    void rebaseErase(JSONArray original, JSONArray saved) throws Exception {
        if (erasing) {
            setStrokes(InkPage.merge(original, strokes, saved));
            beforeErase = saved;
        } else setStrokes(saved);
    }
    float[] viewport() {
        if(flow==null||flow.width()<=0)return new float[]{1,1,0,0};
        return new float[]{fitWidth?1:0,zoom,(float)(offsetX/flow.width()),(float)(.5-flow.position(activePage))};
    }
    void restore(float[] pos) {
        if(flow==null)return;
        fitWidth=pos[0]>0;zoom=pos[1];initialAnchor=-1;
        float w=desiredWidth();
        if(w<=0)return;
        flow.layout(w,getHeight());flow.jump(activePage,.5-pos[3],getHeight()/2f);
        offsetX=pos[2]*w;clampX();moved();
    }
    void locate(double y) {
        if(flow==null)return;
        stopMotion();fitWidth=true;zoom=1;offsetX=0;initialAnchor=y;
        positionPending=true;pendingPosition=0;reflow();
    }
    void toggleFit() {
        if(flow==null||writing()||!isEnabled())return;
        stopMotion();fitWidth=!fitWidth;zoom=1;offsetX=0;
        positionPending=true;initialAnchor=-1;pendingPosition=0;reflow();
    }
    private float desiredWidth() {
        if(flow==null||getWidth()<1||getHeight()<1)return 0;
        double w=Math.max(1,getWidth()-dp(22));
        if(!fitWidth)w=Math.min(w,Math.max(1,getHeight()-dp(16))/flow.ratio(Math.max(0,activePage)));
        return (float)(w*zoom);
    }
    private void reflow() {
        if(flow==null||getWidth()<1||getHeight()<1)return;
        float w=desiredWidth();
        if(flow.width()>0)offsetX*=w/flow.width();
        flow.layout(w,getHeight());
        if(positionPending) {
            positionPending=false;
            if(initialAnchor>=0&&initialAnchor<=1) flow.jump(activePage,initialAnchor,getHeight()*.17);
            else if(!fitWidth)flow.jump(activePage,.5,getHeight()*.5);
            else flow.jump(activePage,pendingPosition,dp(9));
            initialAnchor=-1;
        }
        clampX();moved();
    }
    private void clampX(){
        float limit=(float)Math.max(0,(flow.width()-getWidth())*.5+dp(10));
        offsetX=Math.max(-limit,Math.min(limit,offsetX));
    }
    private float left() {return (float)((getWidth()-flow.width())*.5+offsetX);}
    private void moved(){moved(false);}
    private void moved(boolean keepTouched) {
        if(flow==null || flow.width()<=0)return;
        int a=flow.first(),b=flow.last();
        int i=keepTouched&&activePage>=a&&activePage<=b ? activePage : flow.center();
        if(first!=a||last!=b||visiblePage!=i) {
            first=a;last=b;visiblePage=i;
            if(!writing()) {
                activePage=i;select(i);
                callback.onViewport(i,a,b);
            }
        }
        postInvalidateOnAnimation();
    }
    private void select(int index) {
        Frame f=pages.get(index);
        bitmap=f==null?null:f.paper;layers=f==null?null:f.layer;
        strokes=f==null?null:f.strokes;
    }
    void stopMotion() {
        fling.forceFinished(true);
        fingerPanning=false;pinch=null;
        if(movement!=null){movement.recycle();movement=null;}
    }
    void cancelInteraction(){
        stopMotion();
        if(penId>=0) {
            if(erasing && beforeErase!=null)setStrokes(beforeErase);
            penId=-1;beforeErase=currentPoints=null;contact=null;erasing=false;
            fountain.reset();live.rewind();
            if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
            invalidate();
        }
    }
    @Override protected void onDetachedFromWindow() {
        cancelInteraction();super.onDetachedFromWindow();
    }
    @Override public void computeScroll() {
        if(flow==null||writing()||!fling.computeScrollOffset())return;
        int x=fling.getCurrX(),y=fling.getCurrY();
        float prev=offsetX;offsetX+=x-previousX;clampX();
        boolean changed=flow.move(y-previousY);
        if(!changed && y!=previousY && prev==offsetX)fling.forceFinished(true);
        previousX=x;previousY=y;moved();
    }

    PdfInkView(Context context, Callback callback) {
        super(context); this.callback = callback; setBackgroundColor(0xffe5e9f1);
        fling=new android.widget.OverScroller(context);
        maxVelocity=ViewConfiguration.get(context).getScaledMaximumFlingVelocity();
        labelPaint.setColor(0xff748198);labelPaint.setTextSize(dp(14));labelPaint.setTextAlign(Paint.Align.CENTER);
        settings=context.getSharedPreferences("handnote",Context.MODE_PRIVATE);
        active=pen=new PenProfile(PenProfile.Kind.FOUNTAIN,settings.getInt("colorPEN",0xff254fc9),
                settings.getFloat("widthPEN",1.5f),1);
        marker=new PenProfile(PenProfile.Kind.HIGHLIGHTER,settings.getInt("colorMARKER",0xffffbf19),
                settings.getFloat("widthMARKER",14f),1);
        // HWUI is enabled by the app. Do not allocate a second full-screen hardware layer on each invalidation.
        touchSlop=ViewConfiguration.get(context).getScaledTouchSlop();
    }
    private void beginPinch(MotionEvent e) {
        pinch=new PageFlow.Pinch(e.getX(0),e.getY(0),e.getX(1),e.getY(1),zoom);
        focusX=pinch.x;focusY=pinch.y;pinching=false;
    }
    private void movePinch(MotionEvent e){
        // Keep both endpoints of the gesture, including spans below Android's
        // built-in minimum. A series of one-finger flicks can never zoom.
        if(pinch==null||pinch.span<touchSlop){
            beginPinch(e);return;
        }
        double span=Math.hypot(e.getX(0)-e.getX(1),e.getY(0)-e.getY(1));
        float x=(e.getX(0)+e.getX(1))*.5f,y=(e.getY(0)+e.getY(1))*.5f;
        if(!pinching && Math.abs(span-pinch.span)<touchSlop*.5
                && Math.hypot(x-focusX,y-focusY)<touchSlop*.5)return;
        pinching=true;
        float previous=zoom;
        zoom=pinch.at(span);
        offsetX=x-getWidth()*.5f-(focusX-getWidth()*.5f-offsetX)*zoom/previous;
        flow.zoom(flow.width()*zoom/previous,focusY,y);
        focusX=x;focusY=y;
        clampX();moved();
    }
    Mode getMode() { return mode; }
    void setMode(Mode mode) {
        if(writing()) return;
        this.mode=mode;
        if(mode!=Mode.ERASER)active=mode==Mode.PEN?pen:marker;
    }
    void setPage(Bitmap bitmap, JSONArray strokes, int pageNumber, int pageCount) {
        JSONArray page=strokes==null?new JSONArray():strokes;
        if(bitmap==null){releasePage();return;}
        bind(bitmap,page,new PageLayers(this,bitmap,page,null,null,0),0,1);
    }
    void bind(Bitmap next,JSONArray page,PageLayers prepared,int index,int count) {
        releasePage();
        flow=new PageFlow(count,index,(double)next.getHeight()/next.getWidth(),dp(9));
        activePage=index;zoom=1;offsetX=0;positionPending=true;pendingPosition=0;initialAnchor=-1;
        pages.put(index,new Frame(next,page,prepared)); select(index);
        reflow();requestLayout();invalidate();
    }
    void showPage(int index,double anchor) {
        stopMotion();activePage=index;select(index);visiblePage=-1;
        positionPending=true;initialAnchor=anchor;pendingPosition=0;
        reflow();
    }
    boolean ready(int index){return pages.get(index)!=null;}
    void supply(int index,Bitmap paper,JSONArray strokes,PageLayers prepared) {
        if(flow==null||index<0||index>=flow.count()||ready(index)) {prepared.dispose();return;}
        failed.remove(index);
        pages.put(index,new Frame(paper,strokes,prepared));
        if(!writing())flow.aspect(index,(double)paper.getHeight()/paper.getWidth());
        if(index==activePage)select(index);
        moved(true);
    }
    void loadError(int index,String message) {failed.put(index,message);invalidate();}
    void keep(int low,int high) {
        for(int k=pages.size()-1;k>=0;k--) {
            int id=pages.keyAt(k);
            if((id<low||id>high)&&id!=activePage) {
                pages.valueAt(k).layer.dispose();pages.removeAt(k);
            } else if(id<first||id>last)pages.valueAt(k).layer.suspend();
        }
    }
    void releasePage() {
        cancelInteraction();
        for(int i=0;i<pages.size();i++)pages.valueAt(i).layer.dispose();
        pages.clear();failed.clear();flow=null;
        activePage=first=last=visiblePage=-1;
        layers=null;bitmap=null;strokes=null;
    }
    void setStrokes(JSONArray next){setStrokes(activePage,next);}
    void setStrokes(int id,JSONArray next) {
        Frame page=pages.get(id);
        if(page==null||page.strokes==next)return;
        page.strokes=next==null?new JSONArray():next;
        if(id==activePage)strokes=page.strokes;
        page.layer.update(page.strokes);
        invalidate();
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
        super.onSizeChanged(w,h,oldW,oldH);
        if(writing())cancelInteraction();
        reflow();
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if(flow==null||flow.width()<=0)return;
        float left=left(),width=(float)flow.width();
        for(int i=flow.first(),end=flow.last();i<=end;i++) {
            float top=(float)flow.top(i),bottom=(float)(flow.top(i)+flow.pageHeight(i));
            Frame frame=pages.get(i);
            paperPaint.setColor(0x140f2342);
            canvas.drawRect(left-dp(1),top+dp(1),left+width+dp(1),bottom+dp(2),paperPaint);
            if(frame==null) {
                paperPaint.setColor(0xfffbfcfe);canvas.drawRect(left,top,left+width,bottom,paperPaint);
                String hint=failed.get(i);
                float center=(Math.max(0,top)+Math.min(getHeight(),bottom))*.5f;
                canvas.drawText(hint==null?"正在载入第 "+(i+1)+" 页":"第 "+(i+1)+" 页 · "+hint,
                        getWidth()/2f,center,labelPaint);
                continue;
            }
            int save=canvas.save();
            if(canvas.clipRect(left,top,left+width,bottom)) {
                frame.layer.draw(canvas,left,top,width/frame.paper.getWidth());
            }
            canvas.restoreToCount(save);
        }
        float x=strokeX,y=strokeY,scale=strokeScale;
        if(currentPoints==null || currentPoints.length()==0 || contact==null)return;
        int old=canvas.save();
        canvas.translate(x,y);canvas.scale(scale,scale);
        canvas.clipRect(0,0,bitmap.getWidth(),bitmap.getHeight());
        inkPaint.setColor(contact.pen.color);
        if(contact.pen.fountain()) {
            inkPaint.setAlpha(255);
            inkPaint.setStyle(Paint.Style.FILL);
            fountain.draw(canvas,inkPaint,currentPoints,contact.pen.width,bitmap.getWidth(),bitmap.getHeight(),scale);
        } else {
            inkPaint.setAlpha(82);
            inkPaint.setStrokeWidth(Math.max(1.2f,bitmap.getWidth()*contact.pen.width/1000f));
            inkPaint.setStrokeCap(Paint.Cap.ROUND);inkPaint.setStrokeJoin(Paint.Join.ROUND);
            inkPaint.setStyle(Paint.Style.STROKE);
            if(currentPoints.length()==1)canvas.drawPoint(firstX,firstY,inkPaint);
            else canvas.drawPath(live,inkPaint);
        }
        canvas.restoreToCount(old);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if(flow==null||flow.width()<=0||!isEnabled())return true;
        int action=event.getActionMasked(), index=event.getActionIndex();
        if(action==MotionEvent.ACTION_CANCEL){cancelInteraction();return true;}
        if(action==MotionEvent.ACTION_DOWN) {
            if(writing())cancelInteraction(); else stopMotion();
        }
        int tool=event.getToolType(index);
        if(!writing()&&(action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_POINTER_DOWN)&&
                (tool==MotionEvent.TOOL_TYPE_STYLUS||tool==MotionEvent.TOOL_TYPE_ERASER)) {
            stopMotion();
            int hit=flow.hit(event.getY(index));
            if(hit<0||event.getX(index)<left()||event.getX(index)>left()+flow.width())return true;
            if(!ready(hit)) {
                android.widget.Toast.makeText(getContext(),"本页正在载入，请稍候落笔",android.widget.Toast.LENGTH_SHORT).show();
                activePage=visiblePage=hit;select(hit);
                callback.onViewport(hit,flow.first(),flow.last());
                return true;
            }
            activePage=visiblePage=hit;select(hit);callback.onPenPage(hit);
            strokeX=left();strokeY=(float)flow.top(activePage);
            strokeScale=(float)flow.width()/bitmap.getWidth();
            penId = event.getPointerId(index); fingerPanning = false;
            getParent().requestDisallowInterceptTouchEvent(true);
            requestUnbufferedDispatch(event);
            strokeStart = event.getEventTime();leftPaper=false;
            erasing = mode == Mode.ERASER || tool == MotionEvent.TOOL_TYPE_ERASER;
            if (erasing) beforeErase = strokes;
            else {
                contact=new InkContact(penId,strokeStart,active.capture(flow.width()/1000.0,
                        bitmap.getHeight()*1000.0/bitmap.getWidth()));
                fountain.reset(); live.rewind(); currentPoints = contact.samples;
            }
        }
        if (writing()) {
            int pointIndex = event.findPointerIndex(penId);
            boolean finish = (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP)
                    && index == pointIndex;
            boolean cancel = action == MotionEvent.ACTION_CANCEL || pointIndex < 0 ||
                    (finish && android.os.Build.VERSION.SDK_INT>=33 && (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0);
            if (!cancel && (action == MotionEvent.ACTION_MOVE || finish || event.getPointerId(index) == penId)) {
                for (int h = 0; h < event.getHistorySize(); h++) {
                    float[] pt = normalized(event.getHistoricalX(pointIndex,h),event.getHistoricalY(pointIndex,h));
                    if (erasing) eraseAt(pt[0],pt[1]);
                    else putPoint(pt[0],pt[1],event.getHistoricalPressure(pointIndex,h),
                            event.getHistoricalEventTime(h)-strokeStart,0,0);
                }
                float[] pt = normalized(event.getX(pointIndex),event.getY(pointIndex));
                if (erasing) eraseAt(pt[0],pt[1]);
                else putPoint(pt[0],pt[1],event.getPressure(pointIndex),event.getEventTime()-strokeStart,
                        event.getAxisValue(MotionEvent.AXIS_TILT,pointIndex),event.getOrientation(pointIndex));
            }
            if (cancel || finish) {
                penId = -1;
                if (erasing) {
                    if (cancel) setStrokes(beforeErase);
                    else if (beforeErase != strokes) callback.onPageReplaced(strokes);
                    beforeErase = null;
                } else if (contact!=null) {
                    try {
                        JSONObject stroke=contact.finish(cancel,UUID.randomUUID().toString());
                        if(stroke!=null) callback.onStrokeCommitted(stroke);
                    } catch (JSONException e) { android.widget.Toast.makeText(getContext(),"笔迹创建失败",android.widget.Toast.LENGTH_LONG).show(); }
                }
                fountain.reset(); contact=null; currentPoints = null;erasing=false;
                for(int i=0;i<pages.size();i++) {
                    Bitmap b=pages.valueAt(i).paper;
                    flow.aspect(pages.keyAt(i),(double)b.getHeight()/b.getWidth());
                }
                moved(true);
                if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
            }
            invalidate(); return true;
        }
        if(event.getPointerCount()==2) {
            if(action==MotionEvent.ACTION_POINTER_DOWN)beginPinch(event);
            if(action==MotionEvent.ACTION_MOVE)movePinch(event);
        }
        if(event.getPointerCount()>2 || action==MotionEvent.ACTION_POINTER_UP || action==MotionEvent.ACTION_UP)
            pinch=null;
        if(event.getPointerCount()>1) {
            fingerPanning=false;
            if(movement!=null)movement.clear();
        }
        if(action==MotionEvent.ACTION_POINTER_UP && event.getPointerCount()==2) {
            int remaining=1-index;
            lastFingerX=event.getX(remaining);lastFingerY=event.getY(remaining);
            fingerPanning=true;return true;
        }
        if(action==MotionEvent.ACTION_DOWN&&event.getPointerCount()==1) {
            movement=VelocityTracker.obtain();
            lastFingerX=event.getX(); lastFingerY=event.getY();
            fingerPanning=true;
        }
        if(movement!=null && event.getPointerCount()==1)movement.addMovement(event);
        if(action==MotionEvent.ACTION_MOVE && fingerPanning && event.getPointerCount()==1) {
            offsetX+=event.getX()-lastFingerX; clampX();
            flow.move(event.getY()-lastFingerY);
            lastFingerX=event.getX();lastFingerY=event.getY();
            moved();
        }
        if(action==MotionEvent.ACTION_UP) {
            if(fingerPanning && movement!=null) {
                movement.computeCurrentVelocity(1000,maxVelocity);
                float density=getResources().getDisplayMetrics().density;
                int vx=(int)PageFlow.releaseSpeed(movement.getXVelocity(),maxVelocity,density);
                int vy=(int)PageFlow.releaseSpeed(movement.getYVelocity(),maxVelocity,density);
                if(Math.abs(vx)<Math.abs(vy)*.28f)vx=0;
                if(Math.abs(vy)<Math.abs(vx)*.28f)vy=0;
                if(vx!=0||vy!=0) {
                    previousX=previousY=0;
                    int range=Math.max(getHeight()*6,4096);
                    fling.fling(0,0,vx,vy,-range,range,-range,range);
                    postInvalidateOnAnimation();
                }
            }
            if(movement!=null){movement.recycle();movement=null;}
            fingerPanning=false;
            if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
        }
        return true;
    }

    private void putPoint(float x, float y, float pressure, long time, float tx, float ty) {
        // A stroke leaving its bound page must not bridge the gutter on re-entry.
        if(leftPaper)return;
        if(x<0||x>1||y<0||y>1){leftPaper=true;return;}
        if(contact==null||!contact.accept(penId,time+strokeStart,x,y,pressure,tx,ty)) return;
        if(contact.pen.fountain()) return;
        float px=x*bitmap.getWidth(),py=y*bitmap.getHeight();
        if(currentPoints.length()==1){ firstX=px;firstY=py;live.moveTo(px,py); }
        else live.lineTo(px,py);
    }
    private float[] normalized(float x, float y) {
        return new float[]{(x-strokeX)/(bitmap.getWidth()*strokeScale),(y-strokeY)/(bitmap.getHeight()*strokeScale)};
    }
    private final java.util.BitSet hits=new java.util.BitSet();
    private void eraseAt(float x,float y) {
        if(bitmap==null||x<0||x>1||y<0||y>1)return;
        float radius=18f/bitmap.getWidth();
        layers.candidates(x,y,radius,hits);
        if(hits.isEmpty())return;
        for(int i=hits.nextSetBit(0);i>=0;i=hits.nextSetBit(i+1)) {
            JSONObject stroke=strokes.optJSONObject(i);
            JSONArray points=stroke==null?null:stroke.optJSONArray("p");
            boolean hit=false;
            if(points!=null)for(int p=0;p<points.length();p++) {
                JSONArray pt=points.optJSONArray(p);
                if(pt!=null && Math.hypot(pt.optDouble(0)-x,pt.optDouble(1)-y)<=radius){hit=true;break;}
            }
            if(!hit)hits.clear(i);
        }
        if(hits.isEmpty())return;
        JSONArray kept=new JSONArray();
        for(int i=0;i<strokes.length();i++)if(!hits.get(i))kept.put(strokes.opt(i));
        setStrokes(kept);
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
