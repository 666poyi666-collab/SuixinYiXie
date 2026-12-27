package local.poyi.handnote;

/** Immutable tool selection captured at DOWN. Erasing is separate. */
final class PenProfile {
    enum Kind {
        FOUNTAIN("钢笔","pen"), HIGHLIGHTER("荧光笔","highlighter"),
        LINE("直线","shape"), RECT("矩形","shape"), CIRCLE("正圆","shape"), ELLIPSE("椭圆","shape");
        final String name,wire;
        Kind(String label,String type){name=label;wire=type;}
        boolean shape(){return "shape".equals(wire);}
        float defaultOpacity(){return this==HIGHLIGHTER?.32f:1f;}
    }
    final Kind kind;
    final int color;
    final float width, opacity;
    final double captureScale;
    // Capture-only context. Never change the v3 identity or reinterpret stored samples.
    final boolean stabilize;
    final double pageHeightU;
    PenProfile(Kind kind,int color,float width,double captureScale) {
        this(kind,color,width,captureScale,kind.defaultOpacity());
    }
    PenProfile(Kind kind,int color,float width,double captureScale,float opacity) {
        this(kind,color,width,captureScale,opacity,false,0);
    }
    private PenProfile(Kind kind,int color,float width,double captureScale,float opacity,boolean capture,double heightU) {
        this.kind=kind; this.color=color|0xff000000;
        this.width=Float.isFinite(width)&&width>0&&width<=1000?width:1.5f;
        this.opacity=Float.isFinite(opacity)?Math.max(0,Math.min(1,opacity)):kind.defaultOpacity();
        this.captureScale=Double.isFinite(captureScale)&&captureScale>0?captureScale:1;
        stabilize=capture && kind==Kind.FOUNTAIN;
        pageHeightU=Double.isFinite(heightU)&&heightU>0?heightU:0;
    }
    boolean fountain(){return kind==Kind.FOUNTAIN;}
    PenProfile capture(double scale){return capture(scale,0);}
    PenProfile capture(double scale,double heightU){return new PenProfile(kind,color,width,scale,opacity,true,heightU);}
}
