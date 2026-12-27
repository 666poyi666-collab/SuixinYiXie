package local.poyi.handnote;

import android.graphics.Path;

/** One winding fill per stroke, to keep overlaps opaque only once. */
final class InkPainter implements FountainV2.Sink {
    final Path path;
    private final double scale;
    InkPainter(Path path,double scale) {this.path=path; this.scale=scale;}
    static void figure(Path path,InkGeometry figure,float w,float h) {
        path.rewind();
        path.moveTo((float)figure.x(0)*w,(float)figure.y(0)*h);
        for(int i=1;i<figure.count();i++)path.lineTo((float)figure.x(i)*w,(float)figure.y(i)*h);
    }
    static float width(double width,int pageWidth) {
        return (float)InkV3Adapter.penWidth(width)*pageWidth/1000f;
    }
    private float p(double v){return (float)(v*scale);}
    public void circle(double x,double y,double r){path.addCircle(p(x),p(y),p(r),Path.Direction.CW);}
    public void quad(double x,double y,double a,double b,double c,double d,double e,double f) {
        path.moveTo(p(x),p(y)); path.lineTo(p(a),p(b)); path.lineTo(p(c),p(d)); path.lineTo(p(e),p(f)); path.close();
    }
}
