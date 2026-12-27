package local.poyi.handnote;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.*;
import org.json.*;
import java.util.EnumMap;
import java.util.UUID;

final class PdfInkView extends View {
    enum Mode {
        PEN(PenProfile.Kind.FOUNTAIN), MARKER(PenProfile.Kind.HIGHLIGHTER), ERASER(null),
        LINE(PenProfile.Kind.LINE), RECT(PenProfile.Kind.RECT), CIRCLE(PenProfile.Kind.CIRCLE),
        ELLIPSE(PenProfile.Kind.ELLIPSE), LASSO(null);
        final PenProfile.Kind kind;
        Mode(PenProfile.Kind kind){this.kind=kind;}
    }
    private final android.content.SharedPreferences settings;
    private final EnumMap<Mode,PenProfile> profiles=new EnumMap<>(Mode.class);
    private Mode drawingMode=Mode.PEN;
    private PenProfile active;
    private boolean holdPen,holdMarker,straightMarker,angleSnap;
    private InkContact contact;
    PenProfile profile(Mode tool){return profiles.get(tool);}
    int color(){return active.color;}
    float width(){return active.width;}
    float opacity(){return active.opacity;}
    void color(int value){setPreset(drawingMode,value,width(),opacity());}
    void width(float value){setPreset(drawingMode,color(),value,opacity());}
    void previewWidth(float value){
        if(writing())return;
        active=new PenProfile(drawingMode.kind,color(),value,1,opacity());
        profiles.put(drawingMode,active);
    }
    void storeWidth(){settings.edit().putFloat("width"+drawingMode,width()).apply();}
    void previewOpacity(float value){
        if(writing())return;
        active=new PenProfile(drawingMode.kind,color(),width(),1,value);
        profiles.put(drawingMode,active);
    }
    void storeOpacity(){settings.edit().putFloat("opacity"+drawingMode,opacity()).apply();}
    void opacity(float value){setPreset(drawingMode,color(),width(),value);}
    void setPreset(Mode tool,int color,float width,float opacity) {
        if(writing()||tool==null||tool.kind==null)return;
        PenProfile next=new PenProfile(tool.kind,color,width,1,opacity);
        profiles.put(tool,next);
        setMode(tool);
        settings.edit().putInt("color"+tool,next.color).putFloat("width"+tool,next.width)
                .putFloat("opacity"+tool,next.opacity).apply();
    }
    boolean holdStraight(){return holdStraight(mode);}
    void holdStraight(boolean value){holdStraight(mode,value);}
    boolean holdStraight(Mode tool){return tool==Mode.PEN?holdPen:tool==Mode.MARKER&&holdMarker;}
    void holdStraight(Mode tool,boolean value) {
        if(writing()||(tool!=Mode.PEN&&tool!=Mode.MARKER))return;
        if(tool==Mode.PEN)holdPen=value;else holdMarker=value;
        settings.edit().putBoolean("holdStraight"+tool,value).apply();
    }
    boolean straightMarker(){return straightMarker;}
    void straightMarker(boolean value) {
        if(writing())return;
        straightMarker=value;
        settings.edit().putBoolean("straightMarker",value).apply();
    }
    boolean angleSnap(){return angleSnap;}
    void angleSnap(boolean value) {
        if(writing())return;
        angleSnap=value;
        settings.edit().putBoolean("angleSnap",value).apply();
    }
    boolean markerSelected(){return active.kind==PenProfile.Kind.HIGHLIGHTER;}
    String penName(){return active.kind.name;}
    interface SelectionListener { void onSelectionChanged(int count); }
    interface Callback {
        void onStrokeCommitted(JSONObject stroke);
        void onPageReplaced(JSONArray strokes);
        default void onViewport(int center,int first,int last) {}
        default void onPenPage(int index) {}
        default void onSelectionChanged(int count) {}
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
    private boolean positionPending,aspectPending;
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
    private boolean fingerPanning, erasing, leftPaper, readOnly, fitWidth=true;
    private JSONArray currentPoints, beforeErase;
    private final Paint ring=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final InkEraser.Pressure pressureEraser=new InkEraser.Pressure();
    private final PressureGesture squeeze=new PressureGesture();
    private boolean squeezeEnabled,temporaryErase;
    private int squeezeLevel;
    private long squeezePosted;
    private final Runnable squeezeCheck=()->{
        squeezePosted=0;
        if(squeeze.due(SystemClock.uptimeMillis()))activateEraser();
        else schedulePressure();
    };
    boolean squeezeEnabled(){return squeezeEnabled;}
    int squeezeLevel(){return squeezeLevel;}
    void squeezeOptions(boolean enabled,int level){
        if(writing())return;
        squeezeEnabled=enabled;squeezeLevel=PressureGesture.level(level);
        settings.edit().putBoolean(PressureGesture.ENABLED,enabled)
                .putInt(PressureGesture.LEVEL,squeezeLevel).apply();
    }
    boolean temporaryEraser(){return temporaryErase;}
    private InkEraser.Kind eraseKind;
    private boolean usePressure,hasPreviousErase;
    private float eraseX,eraseY,eraseRadius;
    private int eraseSize;
    InkEraser.Kind eraseKind(){return eraseKind;}
    boolean usePressure(){return usePressure;}
    int eraseSize(){return eraseSize;}
    void previewEraserSize(int dp){if(!writing())eraseSize=Math.max(6,Math.min(64,dp));}
    void storeEraserSize(){settings.edit().putInt("eraseDiameter",eraseSize).apply();}
    void eraserOptions(InkEraser.Kind tool,boolean pressure,int size){
        if(writing())return;
        eraseKind=tool;usePressure=pressure;eraseSize=Math.max(6,Math.min(64,size));
        settings.edit().putString("eraserKind",tool.name()).putBoolean("erasePressure",pressure)
                .putInt("eraseDiameter",eraseSize).apply();
    }
    private long strokeStart;
    private int penId = -1;
    private final Path live = new Path();
    private float firstX, firstY;
    private final Path overlay=new Path();
    private final Paint guide=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final DashPathEffect dashed;
    private InkSelection selection,pendingSelection;
    private int selectionPage=-1;
    private SelectionListener selectionListener;
    private InkSelection.Drag drag;
    private InkSelection.Lasso lasso;
    private long lastSample;
    private boolean holdPosted;
    private final Runnable holdCheck=this::checkHold;

    void setSelectionListener(SelectionListener listener) {
        selectionListener=listener;
        if(listener!=null)listener.onSelectionChanged(selectionCount());
    }
    int selectionCount(){return hasSelection()?selection.count():0;}
    boolean hasSelection(){return selection!=null&&selectionPage==activePage&&selection.source==strokes;}
    /** View-local pixels. Read the current transform, including a live drag,
     * instead of caching screen coordinates when the selection was created. */
    float selectionCenterY() {
        if(!hasSelection()||flow==null||flow.width()<=0)return -1f;
        double y=(selection.top+selection.bottom)*.5;
        if(drag!=null)y=drag.line==null?y+drag.dy:(drag.line.ay+drag.line.by)*.5;
        return (float)(flow.top(selectionPage)+y*flow.pageHeight(selectionPage));
    }
    void clearSelection(){if(!writing())selectInk(null);}
    /** Review surfaces still need scrolling, pinch and fit-to-page. */
    void setReadOnly(boolean value) {
        if(readOnly==value)return;
        readOnly=value;
        if(value){cancelInteraction();selectInk(null);}
    }
    private void selectInk(InkSelection next) {
        if(selection==next)return;
        selection=next;selectionPage=next==null?-1:activePage;
        int count=selectionCount();
        callback.onSelectionChanged(count);
        if(selectionListener!=null)selectionListener.onSelectionChanged(count);
        invalidate();
    }
    private boolean canEdit() {
        return !readOnly&&!writing()&&isEnabled()&&hasSelection()&&flow!=null&&flow.width()>0;
    }
    boolean copySelection() {
        if(!canEdit())return false;
        try {
            InkSelection copy=selection.copy(dp(12)/flow.width(),dp(12)/flow.pageHeight(activePage));
            return commitEdit(copy.source,copy);
        } catch(JSONException e){inkError();return false;}
    }
    boolean deleteSelection() {
        return canEdit()&&commitEdit(selection.delete(),null);
    }
    private boolean commitEdit(JSONArray next,InkSelection keep) {
        if(!canEdit()||next==strokes)return false;
        int id=activePage;
        InkSelection previous=selection;
        stopMotion();
        callback.onPenPage(id);
        if(!canEdit()||selection!=previous||activePage!=id)return false;
        // ReaderSession owns undo and save. Reattach the selection only if its
        // exact replacement comes back synchronously from that same session.
        pendingSelection=keep;
        try { callback.onPageReplaced(next); }
        finally { pendingSelection=null; }
        return id==activePage&&strokes==next;
    }
    private void inkError() {
        android.widget.Toast.makeText(getContext(),"笔迹编辑失败，已保留原笔迹",android.widget.Toast.LENGTH_LONG).show();
    }

    boolean writing() { return penId != -1; }
    void rebaseErase(JSONArray original, JSONArray saved) throws Exception {
        if(!erasing){setStrokes(saved);return;}
        // The stroke at DOWN can be newer than the save request. Rebase only
        // this contact's deletions. A conflict must disarm the eventual UP.
        JSONArray base=beforeErase==null?original:beforeErase;
        beforeErase=saved;
        try {
            displayStrokes(activePage,strokes==base?saved:InkPage.merge(base,strokes,saved));
        } catch(Exception conflict) {
            cancelInteraction();
            throw conflict;
        }
    }
    float[] viewport() {
        if(flow==null||flow.width()<=0)return new float[]{1,1,0,0};
        return new float[]{fitWidth?1:0,zoom,(float)(offsetX/flow.width()),(float)(.5-flow.position(activePage))};
    }
    void restore(float[] pos) {
        if(flow==null||writing())return;
        fitWidth=pos[0]>0;zoom=pos[1];initialAnchor=-1;
        float w=desiredWidth();
        if(w<=0)return;
        flow.layout(w,getHeight());flow.jump(activePage,.5-pos[3],getHeight()/2f);
        offsetX=pos[2]*w;clampX();moved();
    }
    void locate(double y) {
        if(flow==null||writing())return;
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
        if(!hasSelection())selectInk(null);
    }
    void stopMotion() {
        fling.forceFinished(true);
        fingerPanning=false;pinch=null;
        if(movement!=null){movement.recycle();movement=null;}
    }
    void cancelInteraction(){
        stopMotion();
        stopHold();stopPressure();
        if(penId>=0) {
            if(erasing && beforeErase!=null)displayStrokes(activePage,beforeErase);
            penId=-1;beforeErase=currentPoints=null;contact=null;erasing=false;
            lasso=null;drag=null;
            fountain.reset();live.rewind();
            if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
            if(aspectPending)settlePages();
            invalidate();
        }
    }
    @Override protected void onDetachedFromWindow() {
        cancelInteraction();
        for(int i=0;i<pages.size();i++)pages.valueAt(i).layer.suspend();
        super.onDetachedFromWindow();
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
        super(context); this.callback = callback; setBackgroundColor(0xffe9eae8);
        dashed=new DashPathEffect(new float[]{dp(5),dp(4)},0);
        fling=new android.widget.OverScroller(context);
        maxVelocity=ViewConfiguration.get(context).getScaledMaximumFlingVelocity();
        labelPaint.setColor(0xff748198);labelPaint.setTextSize(dp(14));labelPaint.setTextAlign(Paint.Align.CENTER);
        settings=context.getSharedPreferences("handnote",Context.MODE_PRIVATE);
        eraseKind=InkEraser.Kind.parse(settings.getString("eraserKind","WHOLE"));
        usePressure=settings.getBoolean("erasePressure",true);
        eraseSize=Math.max(6,Math.min(64,settings.getInt("eraseDiameter",22)));
        for(Mode tool:Mode.values())if(tool.kind!=null) {
            boolean marker=tool==Mode.MARKER;
            profiles.put(tool,new PenProfile(tool.kind,settings.getInt("color"+tool,marker?0xffffbf19:0xff254fc9),
                    settings.getFloat("width"+tool,marker?14f:1.5f),1,
                    settings.getFloat("opacity"+tool,tool.kind.defaultOpacity())));
        }
        active=profiles.get(Mode.PEN);
        readPenPreferences();
        // HWUI is enabled by the app. Do not allocate a second full-screen hardware layer on each invalidation.
        touchSlop=ViewConfiguration.get(context).getScaledTouchSlop();
    }
    // Called before opening a book. Practice sheets keep their own initial fit.
    void applyReadingPreferences() {
        readPenPreferences();
        fitWidth=settings.getBoolean("fitWidth",true);
    }
    private void readPenPreferences() {
        squeezeEnabled=settings.getBoolean(PressureGesture.ENABLED,true);
        squeezeLevel=PressureGesture.level(settings.getInt(PressureGesture.LEVEL,1));
        holdPen=settings.getBoolean("holdStraightPEN",true);
        holdMarker=settings.getBoolean("holdStraightMARKER",true);
        straightMarker=settings.getBoolean("straightMarker",false);
        angleSnap=settings.getBoolean("angleSnap",true);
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
        if(writing()||mode==null)return;
        boolean changed=this.mode!=mode;
        this.mode=mode;
        if(mode.kind!=null) {
            drawingMode=mode;
            active=profiles.get(mode);
        }
        if(changed)selectInk(null);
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
        if(flow==null||index<0||index>=flow.count())return;
        if(writing())cancelInteraction();
        stopMotion();activePage=index;select(index);visiblePage=-1;
        positionPending=true;initialAnchor=anchor;pendingPosition=0;
        reflow();
    }
    boolean ready(int index){return pages.get(index)!=null;}
    void supply(int index,Bitmap paper,JSONArray strokes,PageLayers prepared) {
        if(flow==null||index<0||index>=flow.count()||ready(index)) {prepared.dispose();return;}
        failed.remove(index);
        pages.put(index,new Frame(paper,strokes,prepared));
        if(writing())aspectPending=true;
        else flow.aspect(index,(double)paper.getHeight()/paper.getWidth());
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
        aspectPending=false;
        cancelInteraction();
        selectInk(null);pendingSelection=null;
        for(int i=0;i<pages.size();i++)pages.valueAt(i).layer.dispose();
        pages.clear();failed.clear();flow=null;
        activePage=first=last=visiblePage=-1;
        layers=null;bitmap=null;strokes=null;
        invalidate();
    }
    void setStrokes(JSONArray next){setStrokes(activePage,next);}
    void setStrokes(int id,JSONArray next) {
        if(id==activePage&&(drag!=null||lasso!=null||erasing)&&strokes!=next) {
            beforeErase=null;
            cancelInteraction();
        }
        displayStrokes(id,next);
    }
    private void displayStrokes(int id,JSONArray next) {
        Frame page=pages.get(id);
        if(page==null||page.strokes==next)return;
        page.strokes=next==null?new JSONArray():next;
        if(id==activePage)strokes=page.strokes;
        page.layer.update(page.strokes);
        if(id==activePage)selectInk(pendingSelection!=null&&pendingSelection.source==strokes?pendingSelection:null);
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
                float scale=width/frame.paper.getWidth();
                if(i==activePage&&drag!=null&&drag.moving)
                    frame.layer.drawEditing(canvas,left,top,scale,drag.selection,drag.dx,drag.dy,drag.line);
                else frame.layer.draw(canvas,left,top,scale);
                if(i==activePage&&(lasso!=null||hasSelection()))
                    drawGuide(canvas,left,top,width,bottom-top);
            }
            canvas.restoreToCount(save);
        }
        if(erasing&&hasPreviousErase&&!leftPaper){
            float cx=strokeX+eraseX*bitmap.getWidth()*strokeScale;
            float cy=strokeY+eraseY*bitmap.getHeight()*strokeScale;
            ring.setStyle(Paint.Style.FILL);ring.setColor(temporaryErase?0x30ed8d27:0x1f2466df);
            canvas.drawCircle(cx,cy,eraseRadius,ring);
            ring.setStyle(Paint.Style.STROKE);ring.setStrokeWidth(dp(1));ring.setColor(temporaryErase?0xffcd651d:0xe02962bf);
            canvas.drawCircle(cx,cy,eraseRadius,ring);
        }
        float x=strokeX,y=strokeY,scale=strokeScale;
        if(contact==null||(contact.figure==null&&currentPoints.length()==0))return;
        int old=canvas.save();
        canvas.translate(x,y);canvas.scale(scale,scale);
        canvas.clipRect(0,0,bitmap.getWidth(),bitmap.getHeight());
        inkPaint.setColor(contact.pen.color);
        inkPaint.setAlpha(Math.round(contact.pen.opacity*255));
        if(contact.pen.fountain()&&contact.figure==null) {
            inkPaint.setStyle(Paint.Style.FILL);
            fountain.draw(canvas,inkPaint,currentPoints,contact.pen.width,bitmap.getWidth(),bitmap.getHeight(),scale);
        } else {
            inkPaint.setStrokeWidth(InkPainter.width(contact.pen.width,bitmap.getWidth()));
            inkPaint.setStrokeCap(Paint.Cap.ROUND);inkPaint.setStrokeJoin(Paint.Join.ROUND);
            inkPaint.setStyle(Paint.Style.STROKE);
            if(contact.figure!=null) {
                InkPainter.figure(live,contact.figure,bitmap.getWidth(),bitmap.getHeight());
                canvas.drawPath(live,inkPaint);
            } else if(currentPoints.length()==1)canvas.drawPoint(firstX,firstY,inkPaint);
            else canvas.drawPath(live,inkPaint);
        }
        canvas.restoreToCount(old);
    }

    private void drawGuide(Canvas canvas,float left,float top,float width,float height) {
        guide.setStrokeWidth(dp(2));
        guide.setColor(0xff2466cc);guide.setStyle(Paint.Style.STROKE);
        if(lasso!=null) {
            if(lasso.size()<2)return;
            overlay.rewind();
            overlay.moveTo(left+(float)lasso.x(0)*width,top+(float)lasso.y(0)*height);
            for(int i=1;i<lasso.size();i++)
                overlay.lineTo(left+(float)lasso.x(i)*width,top+(float)lasso.y(i)*height);
            if(lasso.size()>2)overlay.close();
            guide.setPathEffect(dashed);
            canvas.drawPath(overlay,guide);
            guide.setPathEffect(null);
            return;
        }
        float x=left+(drag==null?0:(float)drag.dx*width);
        float y=top+(drag==null?0:(float)drag.dy*height);
        JSONObject line=selection.line();
        if(mode==Mode.LASSO||line==null) {
            int pad=dp(6);
            guide.setPathEffect(dashed);
            canvas.drawRect(x+(float)selection.left*width-pad,y+(float)selection.top*height-pad,
                    x+(float)selection.right*width+pad,y+(float)selection.bottom*height+pad,guide);
            guide.setPathEffect(null);
        }
        if(line==null)return;
        InkGeometry preview=drag==null?null:drag.line;
        JSONArray points=line.optJSONArray("p");
        for(int i=0;i<2;i++) {
            JSONArray row=points.optJSONArray(i);
            float cx=x+width*(float)(preview==null?row.optDouble(0):preview.x(i));
            float cy=y+height*(float)(preview==null?row.optDouble(1):preview.y(i));
            guide.setColor(Color.WHITE);guide.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx,cy,dp(5),guide);
            guide.setColor(0xff2466cc);guide.setStyle(Paint.Style.STROKE);
            canvas.drawCircle(cx,cy,dp(5),guide);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if(flow==null||flow.width()<=0||!isEnabled()){
            if(writing())cancelInteraction();
            return true;
        }
        int action=event.getActionMasked(), index=event.getActionIndex();
        if(action==MotionEvent.ACTION_CANCEL){cancelInteraction();return true;}
        if(action==MotionEvent.ACTION_DOWN) {
            if(writing())cancelInteraction(); else stopMotion();
        }
        int tool=event.getToolType(index);
        if(!readOnly&&!writing()&&(action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_POINTER_DOWN)&&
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
            if(flow==null||bitmap==null||activePage!=hit)return true;
            strokeX=left();strokeY=(float)flow.top(activePage);
            strokeScale=(float)flow.width()/bitmap.getWidth();
            penId=event.getPointerId(index);fingerPanning=false;
            if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(true);
            requestUnbufferedDispatch(event);
            lastSample=strokeStart=event.getEventTime();leftPaper=false;
            startPen(tool,event.getX(index),event.getY(index));
        }
        if(writing()) {
            int pointIndex=event.findPointerIndex(penId);
            boolean finish=(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_POINTER_UP)
                    &&index==pointIndex;
            boolean cancel=pointIndex<0||(finish&&android.os.Build.VERSION.SDK_INT>=33
                    &&(event.getFlags()&MotionEvent.FLAG_CANCELED)!=0);
            if(!cancel&&(action==MotionEvent.ACTION_MOVE||finish||event.getPointerId(index)==penId)) {
                for(int h=0;h<event.getHistorySize();h++) {
                    sample(event.getHistoricalX(pointIndex,h),event.getHistoricalY(pointIndex,h),
                            event.getHistoricalPressure(pointIndex,h),event.getHistoricalEventTime(h),0,0,false);
                }
                sample(event.getX(pointIndex),event.getY(pointIndex),event.getPressure(pointIndex),
                        event.getEventTime(),event.getAxisValue(MotionEvent.AXIS_TILT,pointIndex),
                        event.getOrientation(pointIndex),finish);
            }
            if(cancel)cancelInteraction();
            else if(finish)finishPen(event.getEventTime());
            else {schedulePressure();scheduleHold();}
            invalidate();return true;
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

    private final java.util.BitSet hits=new java.util.BitSet();

    private void startPen(int tool,float px,float py) {
        erasing=mode==Mode.ERASER||tool==MotionEvent.TOOL_TYPE_ERASER;
        if(erasing) {
            selectInk(null);
            beforeErase=strokes;hasPreviousErase=false;pressureEraser.reset();
            return;
        }
        double w=bitmap.getWidth()*strokeScale,h=bitmap.getHeight()*strokeScale;
        double x=InkGeometry.unit((px-strokeX)/w),y=InkGeometry.unit((py-strokeY)/h);
        // Only the independent line tool reopens unselected lines. Ordinary
        // handwriting must not scan the page or grab arbitrary nearby endpoints.
        int endpoint=-1;
        if(hasSelection()&&selection.line()!=null)
            endpoint=InkSelection.endpoint(strokes,selection.indices,x,y,w,h,dp(13));
        if(endpoint<0&&mode==Mode.LINE) {
            int r=dp(10);
            layers.candidates(x,y,r/w,r/h,hits);
            endpoint=InkSelection.endpoint(strokes,hits,x,y,w,h,r);
        }
        if(endpoint>=0) {
            if(!hasSelection()||selection.count()!=1||selection.first()!=endpoint/2)
                selectInk(InkSelection.line(strokes,endpoint/2));
            drag=new InkSelection.Drag(selection,endpoint%2,x,y,w,h,dp(3),angleSnap);
            return;
        }
        if(mode==Mode.LASSO) {
            if(hasSelection()&&selection.contains(x,y,dp(8)/w,dp(8)/h))
                drag=new InkSelection.Drag(selection,-1,x,y,w,h,dp(3),false);
            else {
                selectInk(null);
                lasso=new InkSelection.Lasso(w,h,dp(2));
            }
            return;
        }
        selectInk(null);
        if(tool==MotionEvent.TOOL_TYPE_STYLUS&&squeezeEnabled&&
                (mode==Mode.PEN||mode==Mode.MARKER&&!straightMarker))
            squeeze.begin(px,py,getResources().getDisplayMetrics().density,squeezeLevel);
        contact=new InkContact(penId,strokeStart,active.capture(flow.width()/1000,
                bitmap.getHeight()*1000.0/bitmap.getWidth()),getResources().getDisplayMetrics().density,
                holdStraight(),angleSnap,straightMarker);
        fountain.reset();live.rewind();currentPoints=contact.samples;
    }

    private void schedulePressure(){
        long due=squeeze.deadline();
        if(due==squeezePosted)return;
        if(squeezePosted!=0)removeCallbacks(squeezeCheck);
        squeezePosted=0;
        if(due>0&&postDelayed(squeezeCheck,Math.max(0,due-SystemClock.uptimeMillis())))squeezePosted=due;
    }
    private void stopPressure(){
        if(squeezePosted!=0)removeCallbacks(squeezeCheck);
        squeezePosted=0;squeeze.clear();temporaryErase=false;
    }
    private void activateEraser(){
        if(!writing()||contact==null||contact.figure!=null||leftPaper||readOnly||!isEnabled())return;
        boolean preserve=squeeze.travelled();
        float x=(squeeze.x-strokeX)/(bitmap.getWidth()*strokeScale);
        float y=(squeeze.y-strokeY)/(bitmap.getHeight()*strokeScale);
        stopHold();stopPressure();
        // Keep a real lead-in as a separate preview. A stationary squeeze leaves no dot.
        if(!preserve){contact=null;currentPoints=null;live.rewind();fountain.reset();}
        erasing=temporaryErase=true;
        beforeErase=strokes;hasPreviousErase=false;pressureEraser.reset();
        eraseAt(x,y,squeeze.pressure);
        invalidate();
    }

    private void sample(float px,float py,float pressure,long when,float tilt,float orientation,boolean up) {
        // The DOWN transform stays frozen even if another page finishes loading.
        // Once outside this sheet, never bridge a gutter on re-entry.
        if(leftPaper||when<lastSample||!Float.isFinite(px)||!Float.isFinite(py))return;
        lastSample=when;
        float x=(px-strokeX)/(bitmap.getWidth()*strokeScale);
        float y=(py-strokeY)/(bitmap.getHeight()*strokeScale);
        if(!InkGeometry.inside(x,y)) {
            leftPaper=true;
            stopHold();stopPressure();
            if(drag==null&&(contact==null||contact.figure==null))return;
            x=(float)InkGeometry.unit(x);y=(float)InkGeometry.unit(y);
        }
        if(drag!=null){drag.at(x,y);return;}
        if(lasso!=null){lasso.add(x,y);return;}
        if(!up&&!erasing&&contact!=null&&contact.figure==null){
            // A historical point can arrive before its queued timeout on a busy UI.
            if(squeeze.due(when)){activateEraser();if(!writing())return;}
            else if(squeeze.sample(px,py,pressure,when)){activateEraser();return;}
        }
        if(erasing){eraseAt(x,y,pressure);return;}
        if(contact==null||!contact.accept(penId,when,x,y,pressure,tilt,orientation))return;
        if(contact.figure!=null||contact.pen.fountain())return;
        float u=x*bitmap.getWidth(),v=y*bitmap.getHeight();
        if(currentPoints.length()==1){firstX=u;firstY=v;live.moveTo(u,v);}
        else live.lineTo(u,v);
    }

    // Just one outstanding message. Movement updates a deadline in InkContact,
    // without removing/reposting to the main queue for each sampled point.
    private void scheduleHold() {
        if(holdPosted||leftPaper||contact==null||erasing||squeeze.deadline()>0)return;
        long due=contact.holdDeadline();
        if(due>0)holdPosted=postDelayed(holdCheck,Math.max(0,due-SystemClock.uptimeMillis()));
    }
    private void checkHold() {
        holdPosted=false;
        if(!writing()||contact==null||leftPaper||!isEnabled()||erasing||squeeze.deadline()>0)return;
        if(contact.tryHold(SystemClock.uptimeMillis())){stopPressure();invalidate();}
        else scheduleHold();
    }
    private void stopHold() {
        if(holdPosted)removeCallbacks(holdCheck);
        holdPosted=false;
    }

    private void finishPen(long when) {
        stopHold();stopPressure();
        penId=-1;
        InkSelection.Drag finishedDrag=drag;
        InkSelection.Lasso finishedLasso=lasso;
        InkContact finished=contact;
        JSONArray previous=beforeErase;
        int page=activePage;
        contact=null;drag=null;lasso=null;currentPoints=beforeErase=null;erasing=false;
        fountain.reset();live.rewind();
        if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
        try {
            if(previous!=null) {
                JSONArray result=strokes;
                if(finished!=null){
                    JSONObject prefix=finished.finish(false,UUID.randomUUID().toString());
                    if(prefix!=null){
                        result=new JSONArray();
                        for(int i=0;i<strokes.length();i++)result.put(strokes.opt(i));
                        result.put(prefix);
                    }
                }
                if(previous!=result)callback.onPageReplaced(result);
            } else if(finishedDrag!=null&&finishedDrag.selection==selection&&hasSelection()) {
                InkSelection next=finishedDrag.finish();
                if(next!=selection)commitEdit(next.source,next);
            } else if(finishedLasso!=null&&!leftPaper&&finishedLasso.size()>=3) {
                double rx=(finishedLasso.right-finishedLasso.left)*.5;
                double ry=(finishedLasso.bottom-finishedLasso.top)*.5;
                layers.candidates(finishedLasso.left+rx,finishedLasso.top+ry,rx,ry,hits);
                selectInk(finishedLasso.select(strokes,hits));
            } else if(finished!=null) {
                // A busy UI may deliver UP before the queued dwell callback.
                if(!leftPaper)finished.tryHold(when);
                JSONObject stroke=finished.finish(false,UUID.randomUUID().toString());
                if(stroke!=null) {
                    callback.onStrokeCommitted(stroke);
                    if(strokes!=null&&page==activePage&&InkV3Adapter.line(stroke)
                            &&strokes.optJSONObject(strokes.length()-1)==stroke)
                        selectInk(InkSelection.line(strokes,strokes.length()-1));
                }
            }
        } catch(JSONException e){inkError();}
        settlePages();
    }

    private void settlePages() {
        if(flow==null)return;
        if(aspectPending) {
            aspectPending=false;
            for(int i=0;i<pages.size();i++) {
                Bitmap b=pages.valueAt(i).paper;
                flow.aspect(pages.keyAt(i),(double)b.getHeight()/b.getWidth());
            }
        }
        moved(true);
    }

    private void eraseAt(float x,float y,float pressure) {
        if(!erasing)return;
        float width=bitmap.getWidth()*strokeScale,height=bitmap.getHeight()*strokeScale;
        float radius=pressureEraser.radius(dp(eraseSize),usePressure,pressure);
        float a=hasPreviousErase?eraseX:x,b=hasPreviousErase?eraseY:y;
        eraseX=x;eraseY=y;eraseRadius=radius;hasPreviousErase=true;
        layers.candidates((a+x)*.5,(b+y)*.5,Math.abs(x-a)*.5+radius/width,
                Math.abs(y-b)*.5+radius/height,hits);
        if(hits.isEmpty())return;
        InkEraser.Sweep sweep=new InkEraser.Sweep(a,b,x,y,1000.0*height/width,1000.0*radius/width);
        try{
            JSONArray kept=InkEraser.apply(strokes,hits,eraseKind,sweep);
            if(kept!=strokes)displayStrokes(activePage,kept);
        }catch(JSONException invalid){
            cancelInteraction();inkError();
        }
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
