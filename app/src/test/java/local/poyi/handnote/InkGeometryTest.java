package local.poyi.handnote;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.Random;

import static local.poyi.handnote.PenProfile.Kind.*;
import static org.junit.Assert.*;

public class InkGeometryTest {
    private static final double EPS=1e-8;

    private static InkContact begin(PenProfile.Kind kind,boolean hold,boolean snap,boolean marker) {
        PenProfile p=new PenProfile(kind,0xff2abc09,2.5f,1,.45f);
        return new InkContact(3,100,p.capture(2,1500),2,hold,snap,marker);
    }
    private static void sample(InkContact c,long t,double x,double y) {
        assertTrue(c.accept(3,t,x,y,.6,0,0));
    }
    private static InkContact freeLine(PenProfile.Kind kind,boolean hold) {
        InkContact c=begin(kind,hold,true,false);
        for(int i=0;i<=10;i++)sample(c,100+i*10,.1+i*.02,.3+i*.0002);
        return c;
    }

    @Test public void holdAfterLastMotionNotDownOrPressureJitter() throws Exception {
        InkContact c=freeLine(FOUNTAIN,true);
        assertEquals(550,c.holdDeadline());
        assertFalse(c.tryHold(549));
        assertTrue(c.accept(3,549,.3003,.3021,.94,0,0));
        assertTrue(c.tryHold(550));
        assertEquals(0,c.holdDeadline());
        assertEquals(.3,c.figure.by,EPS);
        assertFalse(c.accept(3,551,.3004,.3021,.8,0,0));
        sample(c,560,.31,.44);
        assertEquals(.31,c.figure.bx,EPS);
        assertEquals(.44,c.figure.by,EPS);
        assertFalse(c.accept(3,559,.5,.7,.3,0,0));
        assertFalse(c.accept(5,600,.5,.7,.3,0,0));
        JSONObject s=c.finish(false,"held");
        assertEquals("shape",s.getString("t"));
        assertEquals("#2ABC09",s.getString("c"));
        assertEquals(2.5,s.getDouble("w"),EPS);
        assertEquals(.45,s.getDouble("opacity"),1e-6);
        assertFalse(s.has("straight"));
        assertFalse(s.getBoolean("pressure"));
        assertFalse(InkV3Adapter.fountain(s));
        assertEquals(2,s.getJSONArray("p").length());
        assertEquals(.44,s.getJSONArray("p").getJSONArray(1).getDouble(1),EPS);
        assertNull(c.finish(false,"again"));
        assertFalse(c.tryHold(999));
    }

    @Test public void cancellationMovingDeadlineAndQuickLiftDoNotConvertWriting() throws Exception {
        InkContact c=freeLine(FOUNTAIN,true);
        sample(c,540,.36,.303);
        assertFalse(c.tryHold(550));
        assertFalse(c.tryHold(889));
        assertTrue(c.tryHold(890));
        assertNull(c.finish(true,"cancel"));
        assertNull(c.finish(false,"stale"));
        for(PenProfile.Kind kind:new PenProfile.Kind[]{FOUNTAIN,HIGHLIGHTER}) {
            InkContact off=freeLine(kind,false);
            assertFalse(off.tryHold(99999));
            assertEquals(kind.wire,off.finish(false,"free").getString("t"));
            InkContact quick=freeLine(kind,true);
            assertFalse(quick.tryHold(520));
            JSONObject free=quick.finish(false,"free");
            assertFalse(free.has("straight"));
            assertEquals(11,free.getJSONArray("p").length());
            assertFalse(quick.tryHold(1000));
        }
    }

    @Test public void independentMarkerUsesStraightWireAndNeverForcesPenOrOtherShapes() throws Exception {
        InkContact held=freeLine(HIGHLIGHTER,true);
        assertTrue(held.tryHold(550));
        InkContact direct=begin(HIGHLIGHTER,false,true,true);
        sample(direct,100,.1,.3);
        assertNotNull(direct.figure);
        for(int i=1;i<=2000;i++)sample(direct,100+i,.1+i*.0001,.3+.000001*i);
        assertEquals(0,direct.samples.length());
        for(InkContact c:new InkContact[]{direct,held}) {
            JSONObject s=c.finish(false,"test");
            assertEquals("highlighter",s.getString("t"));
            assertTrue(s.getBoolean("straight"));
            assertTrue(InkV3Adapter.line(s));
            assertEquals(2,s.getJSONArray("p").length());
            assertEquals(.3,s.getJSONArray("p").getJSONArray(1).getDouble(1),EPS);
            assertEquals(115,InkV3Adapter.alpha(s));
        }
        InkContact normal=begin(FOUNTAIN,false,true,true);
        sample(normal,100,.2,.6);
        assertNull(normal.figure);
        assertTrue(InkV3Adapter.fountain(normal.finish(false,"pen")));
        InkContact shape=begin(RECT,true,true,true);
        sample(shape,100,.2,.6);sample(shape,110,.4,.7);
        assertEquals(5,shape.finish(false,"rect").getJSONArray("p").length());
    }

    @Test public void onlyStraightContinuousLinesQualifyAtDifferentScales() throws Exception {
        for(double scale:new double[]{.5,1,2,4,8}) {
            double dpU=1/scale;
            for(double height:new double[]{700,1414,2200}) {
                JSONArray smooth=new JSONArray(),arc=new JSONArray(),hook=new JSONArray();
                JSONArray retrace=new JSONArray(),small=new JSONArray(),jump=new JSONArray();
                for(int i=0;i<=50;i++) {
                    double f=i/50.,x=.2+.2*f,y=.3+100*f/height;
                    smooth.put(point(x,y+.42*dpU*Math.sin(2*i)/height));
                    arc.put(point(x,y+25*Math.sin(Math.PI*f)/height));
                    hook.put(point(x,y+(i==2?18:0)/height));
                    retrace.put(point(i==18?x-.04:x,i==18?y-20/height:y));
                    small.put(point(.2+f*.006,.1));
                    jump.put(point(i<=25?.1:.45,.3));
                }
                assertTrue(InkGeometry.nearLine(smooth,height,dpU));
                for(JSONArray bad:new JSONArray[]{arc,hook,retrace,small,jump})
                    assertFalse(InkGeometry.nearLine(bad,height,dpU));
            }
        }
        InkContact c=begin(FOUNTAIN,true,true,false);
        for(int i=0;i<=32;i++)sample(c,100+8*i,.5+.1*Math.cos(i*Math.PI/16),.4+.08*Math.sin(i*Math.PI/16));
        assertFalse(c.tryHold(1000));
        assertEquals(0,c.holdDeadline());
        assertEquals(33,c.finish(false,"curve").getJSONArray("p").length());
    }
    private static JSONArray point(double x,double y) throws Exception {
        return new JSONArray().put(x).put(y).put(.5);
    }

    @Test public void snapUsesPhysicalAnglesOnTallAndWidePaperInAllDirections() {
        for(double h:new double[]{650,1400,3000})for(int deg:new int[]{0,30,45,60,90,120,135,150,180,210,225,240,270,300,315,330}) {
            double angle=Math.toRadians(deg),input=angle+Math.toRadians(3);
            double x=.5+.2*Math.cos(input),y=.5+200*Math.sin(input)/h;
            InkGeometry g=new InkGeometry(LINE,.5,.5,h,true);
            g.end(x,y);
            double dx=(g.bx-.5)*1000,dy=(g.by-.5)*h;
            assertEquals(0,dx*Math.sin(angle)-dy*Math.cos(angle),EPS);
            assertTrue(dx*Math.cos(angle)+dy*Math.sin(angle)>198);
            InkGeometry raw=new InkGeometry(LINE,.5,.5,h,false);
            raw.end(x,y);
            assertEquals(x,raw.bx,0);assertEquals(y,raw.by,0);
        }
        InkGeometry edge=new InkGeometry(LINE,.88,.6,2000,true);
        edge.end(1,.665);
        assertEquals(1,edge.bx,EPS);assertEquals(.66,edge.by,EPS);
        edge.end(.98,.61); // about 11 degrees
        assertEquals(.98,edge.bx,0);assertEquals(.61,edge.by,0);
    }

    @Test public void figuresCloseExactlyStayOnPaperAndUseDesktopRows() throws Exception {
        Random random=new Random(700);
        for(PenProfile.Kind kind:new PenProfile.Kind[]{LINE,RECT,CIRCLE,ELLIPSE}) {
            int count=kind==LINE?2:kind==RECT?5:65;
            for(int i=0;i<65;i++) {
                double h=300+random.nextDouble()*2700;
                InkGeometry g=new InkGeometry(kind,random.nextDouble(),random.nextDouble(),h,true);
                g.end(random.nextDouble()*2-.5,random.nextDouble()*2-.5);
                JSONArray p=g.points();
                assertEquals(count,p.length());
                if(kind!=LINE)assertEquals(p.getJSONArray(0).toString(),p.getJSONArray(count-1).toString());
                for(int j=0;j<count;j++) {
                    JSONArray row=p.getJSONArray(j);
                    assertEquals(3,row.length());
                    assertEquals(.5,row.getDouble(2),0);
                    assertTrue(InkGeometry.valid(row));
                    if(kind==CIRCLE) {
                        double x=(row.getDouble(0)-(g.ax+g.bx)/2)*1000;
                        double y=(row.getDouble(1)-(g.ay+g.by)/2)*h;
                        assertEquals(Math.abs(g.ax-g.bx)*500,Math.hypot(x,y),EPS);
                    }
                }
            }
            InkContact tap=begin(kind,true,true,false);
            sample(tap,100,.1,.1);sample(tap,101,.101,.1);
            assertNull(tap.finish(false,"tiny"));
        }
    }

    @Test public void eraserSeesEdgesAndSegmentsIncludingLegacyStraightMarkers() throws Exception {
        InkGeometry g=new InkGeometry(RECT,.1,.2,2000,false);
        g.end(.9,.8);
        JSONObject s=InkV3Adapter.figure("s",new PenProfile(RECT,0,4,1),g);
        assertTrue(InkGeometry.touches(s,.5,.201,2000,1));
        assertFalse(InkGeometry.touches(s,.5,.202,2000,1));
        assertFalse(InkGeometry.touches(s,.5,.5,2000,10));
        JSONArray p=new JSONArray().put(point(.1,.2)).put(point(.5,.8)).put(point(.9,.2));
        JSONObject m=InkV3Adapter.encode("m",new PenProfile(HIGHLIGHTER,0,12,1),p).put("straight",true);
        assertTrue(InkGeometry.touches(m,.5,.2,2000,1));
        assertFalse(InkGeometry.touches(m,.5,.8,2000,1));
        assertFalse(InkV3Adapter.line(m));
        m.remove("straight");
        assertTrue(InkGeometry.touches(m,.5,.8,2000,1));
        assertFalse(InkGeometry.touches(m,.5,.2,2000,1));
    }
}
