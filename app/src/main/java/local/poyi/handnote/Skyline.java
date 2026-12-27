package local.poyi.handnote;

import android.graphics.*;
import android.view.View;
import static local.poyi.handnote.Ui.*;

/** A landscape drawn at the actual card size. The left side stays clear for the book title. */
final class Skyline extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip=new Path(), line=new Path();
    private final Ui ui;
    private Shader wash, depth, light;
    private final boolean dusk,sepia,preview;
    private final DashPathEffect pathEffect=new DashPathEffect(new float[]{4,5},1);
    private float sx,sy;
    Skyline(Ui ui) { this(ui,-1); }
    Skyline(Ui ui,int choice) {
        super(ui.c); this.ui=ui;
        preview=choice>=0;
        dusk=preview?choice==2:dark;
        sepia=preview?choice==1:warm;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
        if(w==0 || h==0) return;
        clip.rewind();
        clip.addRoundRect(0,0,w,h,ui.d(preview?10:19),ui.d(preview?10:19),Path.Direction.CW);
        int sky=dusk?0xff263254:sepia?0xffefe3cd:0xffe8f0ff;
        wash=new LinearGradient(w*.38f,0,w,h*.5f,new int[]{sky,dusk?0xff314775:sepia?0xfff3dfc4:0xffc8dcff,
                dusk?0xff384d89:sepia?0xffebc293:0xff95bcfc},new float[]{0,.68f,1},Shader.TileMode.CLAMP);
        sy=h/168f; sx=Math.min(sy,w/(preview?500f:740f));
        depth=new LinearGradient(0,65,0,178,dusk?0xff586fc1:sepia?0xffc59156:0xff628eff,
                dusk?0xff1f3269:sepia?0xff8d552c:0xff284ee2,Shader.TileMode.CLAMP);
        light=new LinearGradient(315,20,315,105,0xffffd68e,0xffffa466,Shader.TileMode.CLAMP);
    }
    private void area(Canvas c,int fill) {
        paint.setStyle(Paint.Style.FILL); paint.setColor(fill); c.drawPath(line,paint); line.rewind();
    }
    private void mountain(Canvas c,int fill,float... coords) {
        line.moveTo(coords[0],168);
        for(int n=0;n<coords.length;n+=2) line.lineTo(coords[n],coords[n+1]);
        line.lineTo(435,168); line.close();area(c,fill);
    }
    private void star(Canvas c,float x,float y,float r,int color) {
        line.moveTo(x,y-r); line.quadTo(x+.15f*r,y-.1f*r,x+.82f*r,y);
        line.quadTo(x+.15f*r,y+.1f*r,x,y+r);line.quadTo(x-.15f*r,y+.1f*r,x-.82f*r,y);
        line.quadTo(x-.15f*r,y-.1f*r,x,y-r);area(c,color);
    }
    @Override protected void onDraw(Canvas c) {
        if(sx<=0) return;
        c.save(); c.clipPath(clip); paint.setStyle(Paint.Style.FILL);
        paint.setShader(wash); paint.setColor(Color.WHITE); c.drawPaint(paint); paint.setShader(null);
        c.translate(getWidth()-434*sx,0); c.scale(sx,sy);
        paint.setColor(dusk?0x11ffffff:0x30ffffff);paint.setStrokeWidth(.6f);
        for(int n=0;n<16;n++) c.drawLine(62+n*26,0,62+n*26,168,paint);
        for(int n=0;n<7;n++) c.drawLine(62,12+26*n,435,12+26*n,paint);
        paint.setColor(dusk?0xffffe7a8:0xffffffff);
        if(!dusk) paint.setShader(light);
        c.drawCircle(356,56,31,paint); paint.setShader(null);
        if(dusk) {paint.setColor(0xff34487d); c.drawCircle(346,48,26,paint);}
        line.moveTo(237,76);line.quadTo(250,67,272,69);line.quadTo(284,50,309,64);
        line.quadTo(319,59,328,68);line.quadTo(351,67,367,76);line.close();area(c,dusk?0x2dffffff:0x9cffffff);
        line.moveTo(50,100);line.quadTo(75,91,85,93);line.quadTo(98,82,107,91);
        line.quadTo(126,90,138,100);line.close();area(c,dusk?0x21ffffff:0x89ffffff);
        // Scalloped folded paper with sharply cut light faces.
        mountain(c,dusk?0xff455d94:sepia?0xffdfb786:0xff9ab9f6,-54,168,48,137,110,145,185,102,227,120,288,90,368,125,435,80);
        mountain(c,dusk?0xff5673b4:sepia?0xffd2a164:0xff749bfa,92,168,235,103,270,120,347,71,371,86,409,56,435,69);
        mountain(c,dusk?0xff647ec0:sepia?0xfff5c980:0xffb9d6ff,211,168,301,113,347,71,330,113,371,86,409,56,383,125,435,88);
        mountain(c,dusk?0xff394d83:sepia?0xffbd8a50:0xff567df4,151,168,239,145,305,119,345,132,435,77);
        paint.setShader(depth);
        line.moveTo(-25,168);line.cubicTo(125,169,160,101,242,131);line.cubicTo(308,157,389,70,435,102);
        line.lineTo(435,168);line.close();area(c,0xffffffff);paint.setShader(null);
        line.moveTo(198,168);line.cubicTo(297,146,336,167,432,119);
        line.lineTo(435,117);line.lineTo(435,168);line.close();area(c,dusk?0xff1b284d:sepia?0xff724431:0xff284ac2);
        // Trail is continuous across a hand-drawn loop.
        line.moveTo(-39,133);line.cubicTo(3,93,121,133,108,78);
        line.cubicTo(98,44,57,73,78,94);line.cubicTo(111,126,155,70,184,69);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.55f);paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(dusk?0xb9d6e5ff:sepia?0xc4895f43:0xb5436be0);
        paint.setPathEffect(pathEffect);c.drawPath(line,paint);
        paint.setPathEffect(null); line.rewind();
        // Origami glider, slightly pitched up.
        c.save();c.translate(223,56);c.scale(1,Math.min(1,sx/sy+.1f));
        line.moveTo(-51,2);line.lineTo(45,-33);line.lineTo(10,38);line.lineTo(-10,18);
        line.lineTo(-22,31);line.lineTo(-27,10);line.close();area(c,0x1c163a90);
        line.moveTo(-55,-5);line.lineTo(44,-36);line.lineTo(-27,6);line.close();area(c,0xfffdfefe);
        line.moveTo(-27,6);line.lineTo(44,-36);line.lineTo(-22,28);line.close();area(c,0xff5e81ed);
        line.moveTo(-22,28);line.lineTo(-17,10);line.lineTo(3,15);line.close();area(c,0xff224195);
        line.moveTo(-17,10);line.lineTo(44,-36);line.lineTo(14,31);line.close();area(c,0xfff4f8ff);
        line.moveTo(-17,10);line.lineTo(44,-36);line.lineTo(-7,14);line.close();area(c,0xffd1dfff);
        c.restore();
        star(c,131,35,6,0xffffffff);star(c,294,25,4,0xffffffff);star(c,247,97,5,0xefffffff);
        star(c,33,73,4,dusk?0xffa2beff:0xff769df8);
        paint.setColor(dusk?0xffb0d6ff:0xffffffff);c.drawCircle(403,25,1.7f,paint); c.drawCircle(162,20,1.4f,paint);
        c.restore();
    }
}
