package local.poyi.handnote;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.BitSet;
import java.util.Iterator;
import java.util.UUID;

/** Selection indices belong to exactly one immutable page array. An edit replaces
 * that array once. Neither old strokes nor a snapshot pending save are modified. */
final class InkSelection {
    final JSONArray source;
    final BitSet indices;
    final double left,top,right,bottom;

    private InkSelection(JSONArray page,BitSet selected) {
        source=page;
        indices=(BitSet)selected.clone();
        double l=1,t=1,r=0,b=0;
        for(int i=indices.nextSetBit(0);i>=0;i=indices.nextSetBit(i+1)) {
            JSONArray points=page.optJSONObject(i).optJSONArray("p");
            for(int k=0;k<points.length();k++) {
                JSONArray row=points.optJSONArray(k);
                double x=row.optDouble(0),y=row.optDouble(1);
                l=Math.min(l,x);r=Math.max(r,x);
                t=Math.min(t,y);b=Math.max(b,y);
            }
        }
        left=l;right=r;top=t;bottom=b;
    }
    int count(){return indices.cardinality();}
    int first(){return indices.nextSetBit(0);}
    JSONObject line() {
        if(count()!=1)return null;
        JSONObject s=source.optJSONObject(first());
        return InkV3Adapter.line(s)?s:null;
    }
    static InkSelection line(JSONArray page,int index) {
        if(!InkV3Adapter.line(page.optJSONObject(index)))return null;
        BitSet bits=new BitSet();
        bits.set(index);
        return new InkSelection(page,bits);
    }

    /** Result is 2 * stroke index + endpoint. Nearest wins, topmost breaks ties. */
    static int endpoint(JSONArray page,BitSet candidates,double x,double y,double w,double h,double radius) {
        int best=-1;
        double d2=radius*radius;
        for(int i=candidates.nextSetBit(0);i>=0;i=candidates.nextSetBit(i+1)) {
            JSONObject s=page.optJSONObject(i);
            if(!InkV3Adapter.line(s))continue;
            JSONArray points=s.optJSONArray("p");
            for(int k=0;k<2;k++) {
                JSONArray p=points.optJSONArray(k);
                double dx=(p.optDouble(0)-x)*w,dy=(p.optDouble(1)-y)*h;
                double d=dx*dx+dy*dy;
                if(d<=d2){best=2*i+k;d2=d;}
            }
        }
        return best;
    }
    boolean contains(double x,double y,double rx,double ry) {
        return x>=left-rx&&x<=right+rx&&y>=top-ry&&y<=bottom+ry;
    }
    double dx(double requested){return Math.max(-left,Math.min(1-right,requested));}
    double dy(double requested){return Math.max(-top,Math.min(1-bottom,requested));}

    JSONArray delete() {
        JSONArray next=new JSONArray();
        for(int i=0;i<source.length();i++)if(!indices.get(i))next.put(source.opt(i));
        return next;
    }
    InkSelection move(double x,double y) throws JSONException {
        return translate(dx(x),dy(y),false);
    }
    InkSelection copy(double x,double y) throws JSONException {
        // A copy against a page edge should appear on the free side.
        double tx=dx(x),ty=dy(y);
        if(Math.abs(dx(-x))>Math.abs(tx))tx=dx(-x);
        if(Math.abs(dy(-y))>Math.abs(ty))ty=dy(-y);
        return translate(tx,ty,true);
    }
    private InkSelection translate(double x,double y,boolean copy) throws JSONException {
        if(!Double.isFinite(x)||!Double.isFinite(y)||(!copy&&x==0&&y==0))return this;
        JSONArray page=new JSONArray();
        if(copy)for(int i=0;i<source.length();i++)page.put(source.opt(i));
        for(int i=0;i<source.length();i++) {
            if(!indices.get(i)) {
                if(!copy)page.put(source.opt(i));
                continue;
            }
            JSONObject s=source.getJSONObject(i);
            JSONArray p=s.getJSONArray("p"),q=new JSONArray();
            for(int j=0;j<p.length();j++) {
                JSONArray row=p.getJSONArray(j);
                q.put(point(row,row.getDouble(0)+x,row.getDouble(1)+y));
            }
            page.put(replace(s,q,copy));
        }
        if(!copy)return new InkSelection(page,indices);
        BitSet bits=new BitSet();
        bits.set(source.length(),page.length());
        return new InkSelection(page,bits);
    }
    InkSelection dragEnd(int end,double x,double y) throws JSONException {
        JSONObject stroke=line();
        if(stroke==null||(end!=0&&end!=1)||!InkGeometry.inside(x,y))return this;
        JSONArray p=stroke.getJSONArray("p"),row=p.getJSONArray(end);
        if(row.getDouble(0)==x&&row.getDouble(1)==y)return this;
        JSONArray points=new JSONArray();
        for(int i=0;i<2;i++)points.put(i==end?point(row,x,y):p.get(i));
        JSONObject edited=replace(stroke,points,false);
        JSONArray page=new JSONArray();
        for(int i=0;i<source.length();i++)page.put(indices.get(i)?edited:source.opt(i));
        return new InkSelection(page,indices);
    }
    private static JSONArray point(JSONArray row,double x,double y) throws JSONException {
        JSONArray q=new JSONArray().put(InkGeometry.unit(x)).put(InkGeometry.unit(y));
        for(int i=2;i<row.length();i++)q.put(row.get(i));
        return q;
    }
    private static JSONObject replace(JSONObject stroke,JSONArray points,boolean copy) throws JSONException {
        JSONObject next=new JSONObject();
        for(Iterator<String> keys=stroke.keys();keys.hasNext();) {
            String key=keys.next();
            next.put(key,stroke.get(key));
        }
        if(copy||stroke.optString("id","").isEmpty())next.put("id",UUID.randomUUID().toString());
        return next.put("p",points);
    }

    /** A pointer controls either an endpoint or the group. Preserve the initial
     * grab offset and ignore tap jitter, including a tap on an unsnapped line. */
    static final class Drag {
        final InkSelection selection;
        final InkGeometry line;
        final int end;
        private final double x0,y0,w,h,slop;
        private double endX,endY;
        double dx,dy;
        boolean moving;
        Drag(InkSelection selection,int end,double x,double y,double w,double h,double slop,boolean snap) {
            this.selection=selection;
            this.end=end;
            this.w=w;this.h=h;this.slop=slop;
            x0=x;y0=y;
            if(end<0){line=null;return;}
            JSONArray points=selection.line().optJSONArray("p");
            JSONArray fixed=points.optJSONArray(1-end),point=points.optJSONArray(end);
            endX=point.optDouble(0);endY=point.optDouble(1);
            line=new InkGeometry(PenProfile.Kind.LINE,fixed.optDouble(0),fixed.optDouble(1),h*1000/w,snap);
            line.bx=endX;line.by=endY;
        }
        void at(double x,double y) {
            if(!Double.isFinite(x)||!Double.isFinite(y))return;
            double u=x-x0,v=y-y0;
            moving=Math.hypot(u*w,v*h)>=slop;
            if(line==null) {
                dx=moving?selection.dx(u):0;dy=moving?selection.dy(v):0;
                moving=dx!=0||dy!=0;
            } else if(moving)line.end(endX+u,endY+v);
            else {line.bx=endX;line.by=endY;}
        }
        InkSelection finish() throws JSONException {
            if(!moving)return selection;
            if(line==null)return selection.move(dx,dy);
            return line.sized(slop*1000/w)?selection.dragEnd(end,line.bx,line.by):selection;
        }
    }

    /** Bounded freehand polygon. Sample in screen space, test in page space.
     * The history grid supplies the small candidate set on pen lift. */
    static final class Lasso {
        private final double[] xs=new double[384],ys=new double[384];
        private final double width,height;
        private double spacing;
        private int size;
        double left=1,top=1,right,bottom;
        Lasso(double width,double height,double spacing) {
            this.width=width;this.height=height;this.spacing=spacing;
        }
        int size(){return size;}
        double x(int i){return xs[i];}
        double y(int i){return ys[i];}
        void add(double x,double y) {
            if(!InkGeometry.inside(x,y))return;
            if(size>0&&Math.hypot((x-xs[size-1])*width,(y-ys[size-1])*height)<spacing)return;
            if(size==xs.length) {
                size/=2;
                for(int i=1;i<size;i++){xs[i]=xs[2*i];ys[i]=ys[2*i];}
                spacing*=2;
            }
            xs[size]=x;ys[size++]=y;
            left=Math.min(left,x);top=Math.min(top,y);
            right=Math.max(right,x);bottom=Math.max(bottom,y);
        }
        private boolean inside(double x,double y) {
            if(x<left||x>right||y<top||y>bottom)return false;
            boolean odd=false;
            for(int i=0,j=size-1;i<size;j=i++) {
                double dx=xs[j]-xs[i],dy=ys[j]-ys[i];
                double u=x-xs[i],v=y-ys[i];
                if(Math.abs(u*dy-v*dx)<1e-12 && u*(x-xs[j])+v*(y-ys[j])<=0)return true;
                if((ys[i]>y)!=(ys[j]>y)&&u<v*dx/dy)odd=!odd;
            }
            return odd;
        }
        private boolean pick(JSONArray p) {
            if(p==null||p.length()==0)return false;
            // Match desktop's majority rule. Never partially transform a bad row.
            int hit=0,total=0,step=Math.max(1,p.length()/40);
            for(int i=0;i<p.length();i++) {
                JSONArray row=p.optJSONArray(i);
                if(!InkGeometry.valid(row))return false;
                if(i%step!=0&&i!=p.length()-1)continue;
                total++;
                if(inside(row.optDouble(0),row.optDouble(1)))hit++;
            }
            return 2*hit>=total;
        }
        InkSelection select(JSONArray page,BitSet candidates) {
            if(size<3||left>=right||top>=bottom)return null;
            // A tap or a straight diagonal swipe does not enclose an area.
            double area=0;
            for(int i=1;i<size-1;i++) {
                area+=Math.abs((xs[i]-xs[0])*(ys[i+1]-ys[0])-(ys[i]-ys[0])*(xs[i+1]-xs[0]));
            }
            if(area*width*height<2*spacing*spacing)return null;
            BitSet bits=new BitSet();
            for(int i=candidates.nextSetBit(0);i>=0;i=candidates.nextSetBit(i+1)) {
                JSONObject s=page.optJSONObject(i);
                if(s!=null&&pick(s.optJSONArray("p")))bits.set(i);
            }
            return bits.isEmpty()?null:new InkSelection(page,bits);
        }
    }
}
