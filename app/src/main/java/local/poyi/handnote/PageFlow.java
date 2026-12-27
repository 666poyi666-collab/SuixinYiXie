package local.poyi.handnote;

import java.util.Arrays;

/** Page-local vertical strip. The anchor stays near the viewport, even in a 1000-page PDF. */
final class PageFlow {
    private final double[] ratios;
    private final double gap;
    private double top, width, height;
    private int center;
    PageFlow(int count,int index,double aspect,double gap) {
        if(count<1||index<0||index>=count||!(aspect>0)||!Double.isFinite(aspect)||gap<0)
            throw new IllegalArgumentException("invalid page strip");
        ratios=new double[count];Arrays.fill(ratios,aspect);
        center=index;this.gap=gap;
    }
    int count(){return ratios.length;}
    int center(){return center;}
    double ratio(int page){return ratios[page];}
    double pageHeight(int page){return width*ratios[page];}
    double width(){return width;}
    double top(int i) {
        double v=top;
        for(int n=center;n<i;n++)v+=pageHeight(n)+gap;
        for(int n=center;n>i;n--)v-=pageHeight(n-1)+gap;
        return v;
    }
    double position(int page) {return (height*.5-top(page))/pageHeight(page);}
    void aspect(int page,double ratio) {
        if(!Double.isFinite(ratio)||ratio<=0||ratio==ratios[page])return;
        double position=width>0?position(center):0;
        ratios[page]=ratio;
        if(page==center&&width>0)top=height*.5-position*pageHeight(center);
        clamp();
    }
    void layout(double width,double height) {
        if(!(width>0 && height>0))return;
        double fraction=this.width>0?position(center):0;
        this.width=width;this.height=height;
        top=height*.5-fraction*pageHeight(center);
        clamp();
    }
    void zoom(double size,double fromY,double toY) {
        if(!(size>0&&width>0))return;
        // The fixed gap between pages must not grow with zoom.
        int hit=hit(fromY);
        if(hit>=0&&hit!=center){top=top(hit);center=hit;}
        double fraction=(fromY-top)/pageHeight(center);
        width=size;top=toY-pageHeight(center)*fraction;
        clamp();
    }
    void jump(int page,double fraction,double atY){
        if(page<0||page>=count())return;
        center=page;top=atY-pageHeight(page)*fraction;
        clamp();
    }
    boolean move(double dy){
        if(!Double.isFinite(dy)||width<=0)return false;
        int initial=center;double before=top;
        top+=dy;clamp();
        return center!=initial||Math.abs(before-top)>.01;
    }
    private void centerNearViewport(){
        while(center>0 && top-gap*.5>height*.5) {
            center--;top-=pageHeight(center)+gap;
        }
        while(center<count()-1 && top+pageHeight(center)+gap*.5<height*.5) {
            top+=pageHeight(center)+gap;center++;
        }
    }
    private void clamp() {
        if(width<=0||height<=0)return;
        centerNearViewport();
        int start=first(),end=last();
        double a=top(start),b=top(end)+pageHeight(end);
        if(start==0&&end==count()-1&&b-a+2*gap<=height)top+=height*.5-(a+b)*.5;
        else if(start==0&&a>gap)top+=gap-a;
        else if(end==count()-1&&b<height-gap)top+=height-gap-b;
        centerNearViewport();
    }
    int first(){
        int p=center;double y=top;
        while(p>0 && y>gap){--p;y-=pageHeight(p)+gap;}
        return p;
    }
    int last(){
        int p=center;double y=top+pageHeight(center);
        while(p<count()-1 && y+gap<height){++p;y+=pageHeight(p)+gap;}
        return p;
    }
    int hit(double y) {
        int first=first(),end=last();double current=top(first);
        for(int i=first;i<=end;i++) {
            if(y>=current&&y<current+pageHeight(i))return i;
            current+=pageHeight(i)+gap;
        }
        return -1;
    }
    // Android starts delivering scale factors only after crossing its touch
    // threshold. Absolute span from POINTER_DOWN also accounts for that distance.
    static final class Pinch {
        final float x,y,zoom;
        final double span;
        Pinch(float x0,float y0,float x1,float y1,float zoom) {
            x=(x0+x1)*.5f;y=(y0+y1)*.5f;
            span=Math.hypot(x1-x0,y1-y0);this.zoom=zoom;
        }
        float at(double current) {
            if(span<1 || !Double.isFinite(current) || current<=0)return zoom;
            return (float)Math.max(.55,Math.min(5,zoom*current/span));
        }
    }
    static float releaseSpeed(float input,float max,float density) {
        if(!Float.isFinite(input)||max<=0||density<=0)return 0;
        double v=Math.abs(input);
        if(v<65*density)return 0;
        double factor=1+Math.min(.37,v/(5400*density));
        return (float)Math.copySign(Math.min(max,factor*v),input);
    }
}
