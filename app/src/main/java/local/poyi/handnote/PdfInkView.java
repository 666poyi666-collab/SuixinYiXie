package local.poyi.handnote;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import org.json.*;
import java.util.ArrayList;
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
    interface Callback { void onStrokeCommitted(JSONObject stroke); void onPageReplaced(JSONArray strokes); }
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint inkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Callback callback;
    private final ScaleGestureDetector scaleDetector;
    private Bitmap bitmap; private JSONArray strokes = new JSONArray(); private Mode mode = Mode.PEN;
    private float baseScale = 1f, zoom = 1f, offsetX, offsetY, lastFingerX, lastFingerY;
    private boolean fingerPanning, erasing, fitWidth=true, alignTop=true;
    private JSONArray currentPoints, beforeErase;
    private long strokeStart;
    private int penId = -1;
    private final Path live = new Path();
    private float firstX, firstY;
    private final ArrayList<Path> paths = new ArrayList<>();
    boolean writing() { return penId != -1; }
    void rebaseErase(JSONArray original, JSONArray saved) throws Exception {
        if (erasing) {
            setStrokes(InkPage.merge(original, strokes, saved));
            beforeErase = saved;
        } else setStrokes(saved);
    }
    private double pendingY=-1;
    float[] viewport() {
        updateScale();
        return new float[]{fitWidth?1:0,zoom,offsetX/(bitmap.getWidth()*baseScale*zoom),offsetY/(bitmap.getHeight()*baseScale*zoom)};
    }
    void restore(float[] pos) {
        fitWidth=pos[0]>0; zoom=pos[1];alignTop=false;updateScale();
        offsetX=pos[2]*bitmap.getWidth()*baseScale*zoom;
        offsetY=pos[3]*bitmap.getHeight()*baseScale*zoom;
        clampOffset();invalidate();
    }
    void locate(double y) {
        fitWidth=true; alignTop=true;pendingY=y; invalidate();
    }
    void toggleFit() {
        if (bitmap == null || writing() || !isEnabled()) return;
        fitWidth = !fitWidth; zoom = 1; offsetX = 0; offsetY = 0;
        updateScale();
        if (fitWidth) offsetY = Math.max(0,(bitmap.getHeight()*baseScale-getHeight())/2f+dp(12));
        clampOffset(); invalidate();
    }
    PdfInkView(Context context, Callback callback) {
        super(context); this.callback = callback; setBackgroundColor(0xffe5e9f1);
        settings=context.getSharedPreferences("handnote",Context.MODE_PRIVATE);
        active=pen=new PenProfile(PenProfile.Kind.FOUNTAIN,settings.getInt("colorPEN",0xff254fc9),
                settings.getFloat("widthPEN",1.5f),1);
        marker=new PenProfile(PenProfile.Kind.HIGHLIGHTER,settings.getInt("colorMARKER",0xffffbf19),
                settings.getFloat("widthMARKER",14f),1);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                float previous=zoom;
                zoom=Math.max(0.6f,Math.min(5f,zoom*detector.getScaleFactor()));
                float x=detector.getFocusX()-getWidth()/2f, y=detector.getFocusY()-getHeight()/2f;
                offsetX=x-(x-offsetX)*zoom/previous; offsetY=y-(y-offsetY)*zoom/previous;
                clampOffset(); invalidate(); return true;
            }
        });
    }
    Mode getMode() { return mode; }
    void setMode(Mode mode) {
        if(writing()) return;
        this.mode=mode;
        if(mode!=Mode.ERASER)active=mode==Mode.PEN?pen:marker;
    }
    void setPage(Bitmap bitmap, JSONArray strokes, int pageNumber, int pageCount) {
        this.bitmap = bitmap; pendingY=-1; alignTop=true; paths.clear(); setStrokes(strokes);
        zoom = 1f; offsetX = offsetY = 0; requestLayout(); invalidate();
    }
    void setStrokes(JSONArray next) {
        if (strokes == next && paths.size()>0) return;
        strokes = next == null ? new JSONArray() : next;
        paths.clear();
        invalidate();
    }
    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) { super.onSizeChanged(width, height, oldWidth, oldHeight);
        if(bitmap != null && oldWidth>0 && oldHeight>0 && baseScale>0 && width>0) {
            float old=baseScale;
            updateScale();
            offsetX*=baseScale/old; offsetY*=baseScale/old;
        }
        clampOffset(); }

    private void updateScale() {
        if (bitmap == null || getWidth() == 0 || getHeight() == 0) return;
        float fitW = (getWidth() - dp(40)) / (float) bitmap.getWidth();
        float fitH = (getHeight() - dp(24)) / (float) bitmap.getHeight();
        baseScale = Math.max(0.01f, fitWidth ? fitW : Math.min(fitW, fitH));
        if (alignTop) {
            offsetY = fitWidth ? Math.max(0,(bitmap.getHeight()*baseScale-getHeight())/2f+dp(14)) : 0;
            alignTop=false;
            if(pendingY>=0 && pendingY<=1) {
                float h=bitmap.getHeight()*baseScale;
                float bound=Math.max(0,(h-getHeight())*.5f+dp(12));
                offsetY=Math.max(-bound,Math.min(bound,(float)((.5-pendingY)*h-getHeight()*.36)));
                pendingY=-1;
            }
        }
    }
    private void clampOffset() {
        updateScale(); if (bitmap == null) return;
        float scale = baseScale * zoom, contentW = bitmap.getWidth() * scale, contentH = bitmap.getHeight() * scale;
        float centerX = (getWidth() - contentW) / 2f, centerY = (getHeight() - contentH) / 2f;
        float minX = Math.min(centerX, getWidth() - contentW - dp(12)), maxX = Math.max(centerX, dp(12));
        float minY = Math.min(centerY, getHeight() - contentH - dp(12)), maxY = Math.max(centerY, dp(12));
        offsetX = Math.max(minX, Math.min(maxX, centerX + offsetX)) - centerX;
        offsetY = Math.max(minY, Math.min(maxY, centerY + offsetY)) - centerY;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bitmap == null) {
            Paint text = new Paint(Paint.ANTI_ALIAS_FLAG); text.setColor(Color.LTGRAY); text.setTextSize(dp(16));
            canvas.drawText("选择仓库目录，再打开一个 PDF", dp(24), dp(48), text); return;
        }
        updateScale(); float scale = baseScale * zoom;
        float contentW = bitmap.getWidth() * scale, contentH = bitmap.getHeight() * scale;
        float x = (getWidth() - contentW) / 2f + offsetX, y = (getHeight() - contentH) / 2f + offsetY;
        inkPaint.setStyle(Paint.Style.FILL);
        inkPaint.setColor(0x160f2342);
        canvas.drawRect(x-dp(1),y+dp(2),x+contentW+dp(1),y+contentH+dp(3),inkPaint);
        canvas.save(); canvas.translate(x, y); canvas.scale(scale, scale); canvas.drawBitmap(bitmap, 0, 0, bitmapPaint);
        drawStrokes(canvas);
        if (currentPoints != null && currentPoints.length() > 0) {
            inkPaint.setColor(contact.pen.color); inkPaint.setAlpha(contact.pen.fountain()?255:82);
            if(contact.pen.fountain()) {
                live.reset();
                InkV3Adapter.build(currentPoints,contact.pen.width,pageHeightU(),false)
                        .draw(new InkPainter(live,bitmap.getWidth()/1000.0));
                inkPaint.setStyle(Paint.Style.FILL);
                canvas.drawPath(live,inkPaint);
            } else {
            inkPaint.setStrokeWidth(Math.max(1.2f, bitmap.getWidth() * contact.pen.width / 1000f));
            inkPaint.setStrokeCap(Paint.Cap.ROUND); inkPaint.setStrokeJoin(Paint.Join.ROUND);
            inkPaint.setStyle(Paint.Style.STROKE);
            if (currentPoints.length() == 1) canvas.drawPoint(firstX, firstY, inkPaint);
            else canvas.drawPath(live, inkPaint);
            }
        }
        canvas.restore();
    }

    private double pageHeightU(){return 1000.0*bitmap.getHeight()/bitmap.getWidth();}
    private void drawStrokes(Canvas canvas) {
        for (int i = 0; i < strokes.length(); i++) {
            JSONObject stroke = strokes.optJSONObject(i); if (stroke == null) continue;
            JSONArray points = stroke.optJSONArray("p"); if (points == null || points.length() == 0) continue;
            try { inkPaint.setColor(Color.parseColor(stroke.optString("c", "#2457D6"))); }
            catch (Exception e) { inkPaint.setColor(Color.BLUE); }
            inkPaint.setAlpha("highlighter".equals(stroke.optString("t", "")) ? 82 : 235);
            float width = (float) stroke.optDouble("w", 2.0) * bitmap.getWidth() / 1000f;
            inkPaint.setStyle(Paint.Style.STROKE); inkPaint.setStrokeWidth(Math.max(1.2f, width));
            inkPaint.setStrokeCap(Paint.Cap.ROUND); inkPaint.setStrokeJoin(Paint.Join.ROUND);
            while (paths.size() <= i) paths.add(null);
            Path cached = paths.get(i);
            if(InkV3Adapter.fountain(stroke)) {
                if(cached==null) {
                    cached=new Path();
                    InkV3Adapter.build(points,stroke.optDouble("w",1.5),pageHeightU(),true)
                            .draw(new InkPainter(cached,bitmap.getWidth()/1000.0));
                    paths.set(i,cached);
                }
                inkPaint.setStyle(Paint.Style.FILL);inkPaint.setAlpha(255);
                canvas.drawPath(cached,inkPaint);
                continue;
            }
            if (cached == null) {
                cached = new Path();
                for (int p = 0; p < points.length(); p++) {
                    JSONArray point = points.optJSONArray(p);
                    if (point == null || point.length() < 2) continue;
                    float x = (float)point.optDouble(0) * bitmap.getWidth();
                    float y = (float)point.optDouble(1) * bitmap.getHeight();
                    if (p == 0) cached.moveTo(x,y); else cached.lineTo(x,y);
                }
                paths.set(i,cached);
            }
            if (points.length() == 1) {
                JSONArray point = points.optJSONArray(0);
                if (point != null) canvas.drawPoint((float)point.optDouble(0)*bitmap.getWidth(),
                        (float)point.optDouble(1)*bitmap.getHeight(), inkPaint);
            } else canvas.drawPath(cached,inkPaint);
        }
        inkPaint.setAlpha(255);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (bitmap == null || !isEnabled()) return true;
        int action = event.getActionMasked(), index = event.getActionIndex();
        int tool = event.getToolType(index);
        if (!writing() && (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN)
                && (tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER)) {
            penId = event.getPointerId(index); fingerPanning = false;
            getParent().requestDisallowInterceptTouchEvent(true);
            requestUnbufferedDispatch(event);
            strokeStart = event.getEventTime();
            erasing = mode == Mode.ERASER || tool == MotionEvent.TOOL_TYPE_ERASER;
            if (erasing) beforeErase = strokes;
            else {
                updateScale();
                contact=new InkContact(penId,strokeStart,active.capture(bitmap.getWidth()*baseScale*zoom/1000.0));
                live.reset(); currentPoints = contact.samples;
            }
        }
        if (writing()) {
            int pointIndex = event.findPointerIndex(penId);
            boolean finish = (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP)
                    && index == pointIndex;
            boolean cancel = action == MotionEvent.ACTION_CANCEL || pointIndex < 0 ||
                    (finish && (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0);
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
                    } catch (JSONException e) { android.widget.Toast.makeText(getContext(),"笔迹创建失败",1).show(); }
                }
                contact=null; currentPoints = null;
                getParent().requestDisallowInterceptTouchEvent(false);
            }
            invalidate(); return true;
        }
        scaleDetector.onTouchEvent(event);
        if (event.getPointerCount() > 1) fingerPanning = false;
        if (action == MotionEvent.ACTION_DOWN && event.getPointerCount() == 1) {
            lastFingerX = event.getX(); lastFingerY = event.getY(); fingerPanning = true; return true;
        }
        if (action == MotionEvent.ACTION_MOVE && fingerPanning && event.getPointerCount() == 1 && !scaleDetector.isInProgress()) {
            offsetX += event.getX() - lastFingerX; offsetY += event.getY() - lastFingerY;
            lastFingerX = event.getX(); lastFingerY = event.getY(); clampOffset(); invalidate(); return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            fingerPanning = false; getParent().requestDisallowInterceptTouchEvent(false); return true;
        }
        return true;
    }

    private void putPoint(float x, float y, float pressure, long time, float tx, float ty) {
        if(contact==null||!contact.accept(penId,time+strokeStart,x,y,pressure,tx,ty)) return;
        if(contact.pen.fountain()) return;
        float px=x*bitmap.getWidth(),py=y*bitmap.getHeight();
        if(currentPoints.length()==1){ firstX=px;firstY=py;live.moveTo(px,py); }
        else live.lineTo(px,py);
    }
    private float[] normalized(float x, float y) {
        updateScale(); float scale = baseScale * zoom;
        float contentW = bitmap == null ? 1 : bitmap.getWidth() * scale, contentH = bitmap == null ? 1 : bitmap.getHeight() * scale;
        float left = (getWidth() - contentW) / 2f + offsetX, top = (getHeight() - contentH) / 2f + offsetY;
        return new float[]{(x - left) / (bitmap.getWidth() * scale), (y - top) / (bitmap.getHeight() * scale)};
    }
    private void eraseAt(float x, float y) {
        if (bitmap == null || x < 0 || x > 1 || y < 0 || y > 1) return;
        float radius = 18f / bitmap.getWidth(); JSONArray kept = new JSONArray(); boolean removed = false;
        for (int i = 0; i < strokes.length(); i++) {
            JSONObject stroke = strokes.optJSONObject(i); boolean hit = false;
            JSONArray points = stroke == null ? null : stroke.optJSONArray("p");
            if (points != null) for (int p = 0; p < points.length(); p++) {
                JSONArray point = points.optJSONArray(p);
                if (point != null && Math.hypot(point.optDouble(0) - x, point.optDouble(1) - y) <= radius) { hit = true; break; }
            }
            if (!hit && stroke != null) kept.put(stroke); else removed = true;
        }
        if (removed) setStrokes(kept);
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
