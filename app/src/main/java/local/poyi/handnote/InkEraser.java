package local.poyi.handnote;

import org.json.*;
import java.util.*;

/** Distances are in page units (page width = 1000). Only the current stroke list is edited. */
final class InkEraser {
    enum Kind { WHOLE("整笔橡皮"), SEGMENT("局部橡皮"), MARKER("只擦荧光笔");
        final String title;
        Kind(String label){title=label;}
        static Kind parse(String name){for(Kind k:values())if(k.name().equals(name))return k;return WHOLE;}
    }

    static final class Pressure {
        private float value=-1;
        void reset(){value=-1;}
        float radius(float diameter,boolean enabled,float input){
            if(!enabled)return diameter*.5f;
            // A lift event reports zero on many pens. Keep the last radius on that event.
            if(Float.isFinite(input)&&input>0){
                float next=Math.min(1,input);
                value=value<0?next:value+.52f*(next-value);
            }
            return diameter*.5f*(value<0?1:.36f+1.28f*value);
        }
    }

    // The union of the two end circles and the finite strip between them is convex.
    // Intersect a stroke segment with this swept eraser, including long gaps between samples.
    static final class Sweep {
        final double x,y,ux,uy,length,height,radius;
        double start,end,lo,hi;
        Sweep(double a,double b,double c,double d,double h,double r){
            height=h;radius=r;x=a*1000;y=b*h;
            double dx=(c-a)*1000,dy=(d-b)*h;
            length=Math.hypot(dx,dy);ux=length==0?1:dx/length;uy=length==0?0:dy/length;
        }
        private void add(double a,double b){
            double left=Math.max(0,a),right=Math.min(1,b);
            if(left<=right){start=Math.min(start,left);end=Math.max(end,right);}
        }
        private void circle(double ax,double ay,double dx,double dy,double r){
            double dd=dx*dx+dy*dy;
            if(dd<1e-18){if(ax*ax+ay*ay<=r*r)add(0,1);return;}
            double u=-(ax*dx+ay*dy)/dd;
            double ex=ax+dx*u,ey=ay+dy*u,budget=r*r-ex*ex-ey*ey;
            if(budget<0)return;
            double t=Math.sqrt(budget/dd);
            add(u-t,u+t);
        }
        private boolean bound(double at,double d,double min,double max){
            if(Math.abs(d)<1e-12)return at>=min&&at<=max;
            double u=(min-at)/d,v=(max-at)/d;
            lo=Math.max(lo,Math.min(u,v));hi=Math.min(hi,Math.max(u,v));return lo<=hi;
        }
        boolean hit(JSONArray a,JSONArray b,double r){
            double ax=a.optDouble(0)*1000-x,ay=a.optDouble(1)*height-y;
            double dx=(b.optDouble(0)-a.optDouble(0))*1000,dy=(b.optDouble(1)-a.optDouble(1))*height;
            start=2;end=-1;
            circle(ax,ay,dx,dy,r);
            if(length>0){
                circle(ax-length*ux,ay-length*uy,dx,dy,r);
                lo=0;hi=1;
                if(bound(ax*ux+ay*uy,dx*ux+dy*uy,0,length)&&bound(ay*ux-ax*uy,dy*ux-dx*uy,-r,r))add(lo,hi);
            }
            return start<=end;
        }
    }
    private static JSONArray point(JSONArray a,JSONArray b,double t)throws JSONException{
        if(t<=0)return a;if(t>=1)return b;
        JSONArray out=new JSONArray(),source=t<.5?a:b;
        for(int i=0;i<source.length();i++){
            Object v=source.opt(i);
            if(i<6&&a.opt(i) instanceof Number&&b.opt(i) instanceof Number){
                double p=a.optDouble(i)+(b.optDouble(i)-a.optDouble(i))*t;
                if(i==3)v=Math.round(p);else v=p;
            }
            out.put(v);
        }
        return out;
    }
    private static void piece(List<JSONObject> out,JSONObject original,JSONArray points)throws JSONException{
        if(points.length()<2)return;
        out.add(InkSelection.replace(original,points,!out.isEmpty()));
    }
    // null = unchanged, empty list = removed. Leave unrecognized geometry intact.
    static List<JSONObject> cut(JSONObject stroke,Kind kind,Sweep sweep)throws JSONException{
        if(stroke==null)return null;
        String type=stroke.optString("t","");
        if(kind==Kind.MARKER&&!"highlighter".equals(type))return null;
        JSONArray points=stroke.optJSONArray("p");
        if(points==null||points.length()==0)return null;
        boolean line=InkV3Adapter.line(stroke);
        boolean straight=InkV3Adapter.straightMarker(stroke);
        boolean split=kind==Kind.SEGMENT;
        if(split&&!line&&!"pen".equals(type)&&!"highlighter".equals(type)&&
           !"pencil".equals(type)&&!"ballpoint".equals(type))return null;
        int n=points.length();
        double r=sweep.radius+.5*InkV3Adapter.penWidth(stroke.optDouble("w",2));
        JSONArray a=points.optJSONArray(0);
        if(!InkGeometry.valid(a))return null;
        if(n==1)return sweep.hit(a,a,r)?Collections.emptyList():null;
        ArrayList<JSONObject> pieces=null;
        JSONArray current=null;
        for(int i=1;i<n;i++){
            if(straight)i=n-1;
            JSONArray b=points.optJSONArray(i);
            if(!InkGeometry.valid(b))return null;
            if(sweep.hit(a,b,r)){
                if(!split)return Collections.emptyList();
                if(sweep.end-sweep.start>1e-8){
                    if(pieces==null){
                        pieces=new ArrayList<>();current=new JSONArray();
                        if(straight)current.put(a);
                        else for(int j=0;j<i;j++)current.put(points.opt(j));
                    }
                    if(sweep.start>1e-8)current.put(point(a,b,sweep.start));
                    piece(pieces,stroke,current);current=new JSONArray();
                    if(sweep.end<1-1e-8)current.put(point(a,b,sweep.end)).put(b);
                }else if(current!=null){if(current.length()==0)current.put(a);current.put(b);}
            }else if(current!=null){if(current.length()==0)current.put(a);current.put(b);}
            a=b;
        }
        if(pieces!=null)piece(pieces,stroke,current);
        return pieces;
    }

    static JSONArray apply(JSONArray strokes,BitSet hits,Kind mode,Sweep sweep)throws JSONException{
        JSONArray result=null;int copy=0;
        for(int i=hits.nextSetBit(0);i>=0&&i<strokes.length();i=hits.nextSetBit(i+1)){
            List<JSONObject> parts=cut(strokes.optJSONObject(i),mode,sweep);
            if(parts==null)continue;
            if(result==null)result=new JSONArray();
            for(;copy<i;copy++)result.put(strokes.opt(copy));
            for(JSONObject part:parts)result.put(part);
            copy=i+1;
        }
        if(result==null)return strokes;
        for(;copy<strokes.length();copy++)result.put(strokes.opt(copy));
        return result;
    }
}
