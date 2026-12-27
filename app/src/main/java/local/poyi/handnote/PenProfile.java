package local.poyi.handnote;

/** Immutable tool selection captured at DOWN. Erasing is separate. */
final class PenProfile {
    enum Kind {
        FOUNTAIN("钢笔","pen"), HIGHLIGHTER("荧光笔","highlighter");
        final String name,wire;
        Kind(String label,String type){name=label;wire=type;}
    }
    final Kind kind;
    final int color;
    final float width;
    final double captureScale;
    PenProfile(Kind kind,int color,float width,double captureScale) {
        this.kind=kind; this.color=color;
        this.width=Float.isFinite(width)&&width>0?width:1.5f;
        this.captureScale=Double.isFinite(captureScale)&&captureScale>0?captureScale:1;
    }
    boolean fountain(){return kind==Kind.FOUNTAIN;}
    PenProfile capture(double scale){return new PenProfile(kind,color,width,scale);}
}
