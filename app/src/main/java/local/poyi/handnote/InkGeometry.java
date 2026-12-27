package local.poyi.handnote;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** A live figure has two controls, never a growing JSON path. All public coordinates
 * are page fractions. Distances and angles use an isotropic page of width 1000. */
final class InkGeometry {
    static final long HOLD_MS=350;
    private static final int SIDES=64;
    private static final double[] COS=new double[SIDES], SIN=new double[SIDES];
    static {
        for(int i=0;i<SIDES;i++) {
            COS[i]=(1+Math.cos(2*Math.PI*i/SIDES))*.5;
            SIN[i]=(1+Math.sin(2*Math.PI*i/SIDES))*.5;
        }
    }
    final PenProfile.Kind kind;
    final double ax,ay;
    double bx,by;
    private final double height;
    private final boolean snap;

    InkGeometry(PenProfile.Kind kind,double x,double y,double heightU,boolean snap) {
        if(!kind.shape()||!inside(x,y)||!(heightU>0)||!Double.isFinite(heightU))
            throw new IllegalArgumentException("invalid figure");
        this.kind=kind;
        this.snap=snap;
        height=heightU;
        ax=bx=x;
        ay=by=y;
    }

    static double unit(double x) {return Math.max(0,Math.min(1,x));}
    static boolean inside(double x,double y) {return x>=0&&x<=1&&y>=0&&y<=1;}
    static boolean valid(JSONArray p) {
        return p!=null && p.opt(0) instanceof Number && p.opt(1) instanceof Number
                && inside(p.optDouble(0),p.optDouble(1));
    }

    void end(double x,double y) {
        if(!Double.isFinite(x)||!Double.isFinite(y))return;
        bx=unit(x);by=unit(y);
        double dx=(bx-ax)*1000,dy=(by-ay)*height;
        if(kind==PenProfile.Kind.CIRCLE) {
            double sx=dx<0||(dx==0&&ax>.5)?-1:1, sy=dy<0||(dy==0&&ay>.5)?-1:1;
            double side=Math.min(Math.max(Math.abs(dx),Math.abs(dy)),
                    Math.min((sx<0?ax:1-ax)*1000,(sy<0?ay:1-ay)*height));
            bx=unit(ax+sx*side/1000);
            by=unit(ay+sy*side/height);
        } else if(kind==PenProfile.Kind.LINE&&snap&&(dx!=0||dy!=0)) {
            // Common drafting angles only. Project onto the nearest ray, then
            // shorten both coordinates by one factor at the paper edge.
            double angle=Math.atan2(dy,dx);
            double a30=Math.rint(angle/(Math.PI/6))*(Math.PI/6);
            double a45=Math.rint(angle/(Math.PI/4))*(Math.PI/4);
            double a=Math.abs(angle-a30)<Math.abs(angle-a45)?a30:a45;
            if(Math.abs(angle-a)>Math.toRadians(4))return;
            double c=Math.cos(a),s=Math.sin(a);
            if(Math.abs(c)<1e-10){bx=ax;return;}
            if(Math.abs(s)<1e-10){by=ay;return;}
            double length=Math.min(dx*c+dy*s,Math.min(
                    (c<0?-ax:1-ax)*1000/c,(s<0?-ay:1-ay)*height/s));
            bx=unit(ax+length*c/1000);
            by=unit(ay+length*s/height);
        }
    }

    boolean sized(double minU) {
        double dx=Math.abs(bx-ax)*1000,dy=Math.abs(by-ay)*height;
        return (kind==PenProfile.Kind.LINE?Math.hypot(dx,dy):Math.min(dx,dy))>=minU;
    }
    int count() {
        return kind==PenProfile.Kind.LINE?2:kind==PenProfile.Kind.RECT?5:SIDES+1;
    }
    double x(int i) {
        if(kind==PenProfile.Kind.LINE)return i==0?ax:bx;
        if(kind==PenProfile.Kind.RECT)return i==1||i==2?bx:ax;
        return unit(ax+(bx-ax)*COS[i%SIDES]);
    }
    double y(int i) {
        if(kind==PenProfile.Kind.LINE)return i==0?ay:by;
        if(kind==PenProfile.Kind.RECT)return i==2||i==3?by:ay;
        return unit(ay+(by-ay)*SIN[i%SIDES]);
    }
    JSONArray points() throws JSONException {
        JSONArray result=new JSONArray();
        for(int i=0;i<count();i++)result.put(new JSONArray().put(x(i)).put(y(i)).put(.5));
        return result;
    }

    /** Only evaluated after a dwell, never for every MOVE. Check the entire
     * stroke so a long straight tail cannot replace a character or a check mark. */
    static boolean nearLine(JSONArray points,double heightU,double dpU) {
        int n=points.length();
        if(n<4||!(heightU>0&&dpU>0))return false;
        JSONArray a=points.optJSONArray(0), b=points.optJSONArray(n-1);
        if(!valid(a)||!valid(b))return false;
        double ax=a.optDouble(0),ay=a.optDouble(1);
        double dx=(b.optDouble(0)-ax)*1000,dy=(b.optDouble(1)-ay)*heightU;
        double length=Math.hypot(dx,dy);
        if(length<Math.max(10,24*dpU))return false;
        double maxError=Math.max(1.6*dpU,Math.min(5*dpU,.043*length));
        double forward=0,error2=0,travel=0,lastX=0,lastY=0;
        boolean middle=false;
        for(int i=1;i<n;i++) {
            JSONArray p=points.optJSONArray(i);
            if(!valid(p))return false;
            double x=(p.optDouble(0)-ax)*1000,y=(p.optDouble(1)-ay)*heightU;
            double along=(x*dx+y*dy)/length,off=(x*dy-y*dx)/length;
            if(Math.abs(off)>maxError || along<forward-maxError || along>length+maxError)return false;
            if(along>.15*length&&along<.85*length)middle=true;
            forward=Math.max(forward,along);
            error2+=off*off;
            double step=Math.hypot(x-lastX,y-lastY);
            if(step>=1.5*dpU||i==n-1) {
                travel+=step;lastX=x;lastY=y;
                if(travel>1.15*length)return false;
            }
        }
        return middle&&error2<=n*.4*maxError*maxError;
    }

    /** Whole-stroke erasing must also hit the middle of a two-point line. */
    static boolean touches(JSONObject stroke,double x,double y,double heightU,double radiusU) {
        if(stroke==null)return false;
        JSONArray p=stroke.optJSONArray("p");
        if(p==null||p.length()==0)return false;
        boolean straight=InkV3Adapter.straightMarker(stroke);
        double r=radiusU+InkV3Adapter.penWidth(stroke.optDouble("w",2))*.5;
        double ax=0,ay=0;
        boolean have=false;
        for(int i=0;i<p.length();i++) {
            if(straight&&i>0)i=p.length()-1;
            JSONArray row=p.optJSONArray(i);
            if(row==null){have=false;continue;}
            double bx=(row.optDouble(0)-x)*1000,by=(row.optDouble(1)-y)*heightU;
            if(!Double.isFinite(bx)||!Double.isFinite(by)){have=false;continue;}
            double dx=bx-ax,dy=by-ay,len2=dx*dx+dy*dy;
            double t=have&&len2>0?unit(-(ax*dx+ay*dy)/len2):1;
            double px=ax+t*dx,py=ay+t*dy;
            if(px*px+py*py<=r*r)return true;
            ax=bx;ay=by;have=true;
        }
        return false;
    }
}
