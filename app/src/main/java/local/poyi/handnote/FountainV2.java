package local.poyi.handnote;

import java.util.*;

/** Deterministic page geometry, in 1/1000 page-width units. No platform or persistence code. */
final class FountainV2 {
    static final class Config {
        final double w,min,sP,sV,a,I,L,U,smooth,start,end;
        Config(double width,double min,double sP,double sV,double amp,double ignore,double low,double high,
               double smoothing,double start,double end) {
            if(!(width>0 && min>0 && min<=width && ignore>=0 && low>=ignore && high>=0)
                    || !Double.isFinite(width+min+low+high)) throw new IllegalArgumentException("invalid pen range");
            w=width; this.min=min; this.sP=unit(sP); this.sV=unit(sV); a=unit(amp);
            I=ignore; L=low; U=high; smooth=unit(smoothing); this.start=unit(start); this.end=unit(end);
        }
        static Config pen(double width) {
            return new Config(width,width*.2,.5,.5,.4,1,11,3,.2,.12,.22);
        }
    }
    static double unit(double n){return Double.isFinite(n)?Math.max(0,Math.min(1,n)):0;}
    static int window(double smoothing){return Math.max(1,Math.min(50,(int)(unit(smoothing)*50)));}
    static double slowGain(Config c,double d) {
        return c.L>0&&d>c.I&&d<=c.L?1+c.a*(1-d/c.L):1;
    }
    static double localWidth(Config c,double pressure,double d) {
        if(!Double.isFinite(d)||d<0) d=0;
        double p=Double.isFinite(pressure)?unit(pressure):.6;
        double base=Math.max(c.min,c.w*(c.sP==0?1:Math.pow(p,2*c.sP)));
        double high=1-.6*c.sV*Math.atan(.06*Math.max(0,d-c.U));
        double low=slowGain(c,d);
        return Math.max(c.min,Math.min((1+c.a)*c.w,base*high*low));
    }
    static final class Sample {
        final double x,y,p; final long ms;
        Sample(double x,double y,double p,long ms) {
            this.x=x;this.y=y;this.p=Double.isFinite(p)?unit(p):.6;this.ms=ms;
        }
    }
    interface Sink {
        void circle(double x,double y,double r);
        void quad(double x1,double y1,double x2,double y2,double x3,double y3,double x4,double y4);
    }
    static final class Geometry {
        final double[] x,y,pressure,local,width;
        final int[] source;
        Geometry(int n) {
            x=new double[n]; y=new double[n]; pressure=new double[n]; local=new double[n]; width=new double[n]; source=new int[n];
        }
        Geometry(Geometry g,int n) {
            x=Arrays.copyOf(g.x,n); y=Arrays.copyOf(g.y,n); pressure=Arrays.copyOf(g.pressure,n);
            local=Arrays.copyOf(g.local,n); width=Arrays.copyOf(g.width,n); source=Arrays.copyOf(g.source,n);
        }
        void retain(int from,int count) {
            System.arraycopy(x,from,x,0,count);
            System.arraycopy(y,from,y,0,count);
            System.arraycopy(width,from,width,0,count);
            System.arraycopy(local,from,local,0,count);
            System.arraycopy(pressure,from,pressure,0,count);
            System.arraycopy(source,from,source,0,count);
        }
        void draw(Sink out) {
            draw(out,0,x.length);
        }
        // A point owns its circle and the incoming quad, including at a chunk boundary.
        void draw(Sink out,int from,int to) {
            for(int i=from;i<to;i++) {
                double r=width[i]/2; out.circle(x[i],y[i],r);
                if(i==0) continue;
                double dx=x[i]-x[i-1], dy=y[i]-y[i-1], len=Math.hypot(dx,dy);
                if(len<1e-9)continue;
                double a=dy/len,b=-dx/len,q=width[i-1]/2;
                out.quad(x[i-1]+a*q,y[i-1]+b*q,x[i]+a*r,y[i]+b*r,
                        x[i]-a*r,y[i]-b*r,x[i-1]-a*q,y[i-1]-b*q);
            }
        }
    }
    static double dist(Sample a,Sample b){return Math.hypot(a.x-b.x,a.y-b.y);}
    static final double SAME_POINT=1e-8;
    static final int MAX_TAPER=8;
    static double taperSpan(int n){return Math.min((double)MAX_TAPER,(n-1)*.3);}
    static boolean jump(Sample prev,Sample p,double distance){
        return distance>220 && p.ms-prev.ms<=16;
    }
    static boolean returnsTo(Sample prev,Sample p,Sample next){
        return next.ms>=p.ms && next.ms-p.ms<=16 && dist(next,prev)<24;
    }
    private static double fade(double t) { t=unit(t);return 1-t*t*(3-2*t); }

    // Local policy: preserve raw records in the adapter. Only drop a clearly isolated excursion from geometry.
    static Geometry build(List<Sample> input,Config c,boolean finalStroke) {
        List<Sample> points=new ArrayList<>(input.size());
        int[] indices=new int[input.size()];
        long time=-1;
        for(int j=0;j<input.size();j++) {
            Sample p=input.get(j);
            if(!Double.isFinite(p.x)||!Double.isFinite(p.y)||p.ms<time) continue;
            time=p.ms;
            if(!points.isEmpty()) {
                Sample prev=points.get(points.size()-1);
                double distance=dist(p,prev);
                if(j+1<input.size() && jump(prev,p,distance) && returnsTo(prev,p,input.get(j+1))) continue;
                if(distance<SAME_POINT) {
                    if(p.p>prev.p) {points.set(points.size()-1,p);indices[points.size()-1]=j;}
                    continue;
                }
            }
            indices[points.size()]=j;points.add(p);
        }
        int n=points.size();
        Geometry g=new Geometry(n);
        System.arraycopy(indices,0,g.source,0,n);
        compute(points,c,finalStroke,g,0,0);
        return g;
    }

    // Input has already been filtered. Both replay and preview use exactly the same arithmetic.
    static void compute(List<Sample> points,Config c,boolean finalStroke,Geometry g,int from,int base) {
        int n=points.size(), window=window(c.smooth);
        for(int i=from;i<n;i++) {
            Sample p=points.get(i), prev=points.get(Math.max(0,i-1));
            g.pressure[i]=p.p; g.x[i]=p.x; g.y[i]=p.y;
            g.local[i]=localWidth(c,p.p,dist(p,prev));
            double w=g.local[i];
            if(base+n>=5) {
                double span=taperSpan(base+n);
                w*=1-c.start*fade((base+i)/span);
                if(finalStroke)w*=1-c.end*fade((n-1-i)/span);
            }
            g.width[i]=Math.max(c.min,w);
            if(i==0||i==n-1||window<=1) continue;
            Sample next=points.get(i+1);
            double dx=p.x-prev.x,dy=p.y-prev.y,hx=next.x-p.x,hy=next.y-p.y;
            double cosine=(dx*hx+dy*hy)/(dist(p,prev)*dist(next,p));
            if(cosine<.3) continue; // preserve corners
            int span=Math.min(Math.min(i,n-1-i),window/2);
            double x=0,y=0,sum=0;
            for(int j=-span;j<=span;j++) {
                if(j==-span && 2*span==window) continue;
                double weight=span+1-Math.abs(j);
                Sample s=points.get(i+j);
                x+=s.x*weight;y+=s.y*weight;sum+=weight;
            }
            double ax=x/sum-p.x,ay=y/sum-p.y;
            double f=Math.min(.75,1.25/Math.max(1e-9,Math.hypot(ax,ay)));
            g.x[i]+=f*ax;g.y[i]+=f*ay;
        }
    }
}
