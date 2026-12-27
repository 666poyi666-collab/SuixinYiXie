package local.poyi.handnote;

import android.graphics.Path;

/** One winding fill per stroke, to keep overlaps opaque only once. */
final class InkPainter implements FountainV2.Sink {
    final Path path;
    private final double scale;
    InkPainter(Path path,double scale) {this.path=path; this.scale=scale;}
    private float p(double v){return (float)(v*scale);}
    public void circle(double x,double y,double r){path.addCircle(p(x),p(y),p(r),Path.Direction.CW);}
    public void quad(double x,double y,double a,double b,double c,double d,double e,double f) {
        path.moveTo(p(x),p(y)); path.lineTo(p(a),p(b)); path.lineTo(p(c),p(d)); path.lineTo(p(e),p(f)); path.close();
    }
}
