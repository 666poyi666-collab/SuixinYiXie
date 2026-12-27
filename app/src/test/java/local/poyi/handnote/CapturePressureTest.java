package local.poyi.handnote;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.Random;
import static org.junit.Assert.*;

public class CapturePressureTest {
    private static final PenProfile PEN = new PenProfile(PenProfile.Kind.FOUNTAIN, 0xff234567, 2, 1);
    private static final double HEIGHT = 1400;

    private static InkContact capture() {
        return new InkContact(1, 0, PEN.capture(2, HEIGHT));
    }

    private static void add(InkContact c, int i, double x, double y, double pressure) {
        assertTrue(c.accept(1, 8L*i, x, y, pressure, .25, -.125));
    }

    private static double p(InkContact c, int i) throws Exception {
        return c.samples.getJSONArray(i).getDouble(2);
    }

    @Test public void pressureSpikeIsReducedButSustainedPressureAndZeroSurvive() throws Exception {
        InkContact c = capture();
        double[] pressure = {.62,.68,.62,.91,.62,.62,.22,.22,.22,.22,.91,.91,.91,.91,0,0};
        for (int i = 0; i < pressure.length; i++) add(c,i,.1+i*.004,.3,pressure[i]);
        assertEquals(.62,p(c,0),0);
        assertEquals(.68,p(c,1),0);
        assertTrue(p(c,3) > .62 && p(c,3) < .81);
        assertTrue(Math.abs(p(c,4)-.62) < .04);
        assertEquals(.22,p(c,9),1e-9);
        assertEquals(.91,p(c,13),1e-9);
        assertEquals(0,p(c,14),0);
        assertEquals(0,p(c,15),0);
    }

    @Test public void stationaryPeakAndItsIndexSurviveDuplicateDelivery() throws Exception {
        InkContact c = capture();
        add(c,0,.2,.4,.12);
        add(c,1,.2,.4,.75);
        add(c,2,.2,.4,.92);
        assertFalse(c.accept(1,17,.2,.4,.92,0,0));
        add(c,3,.2,.4,.65);
        add(c,4,.2011,.4,.21);
        add(c,5,.2011,.4,.91);
        add(c,6,.2011,.4,.4);
        assertFalse(c.accept(1,50,.2011,.4,.4,0,0));
        FountainV2.Geometry g = InkV3Adapter.build(c.samples,2,HEIGHT,true);
        assertArrayEquals(new int[]{2,5},g.source);
        assertEquals(.92,g.pressure[0],0);
        assertTrue(p(c,5) > p(c,4) && p(c,5) > p(c,6));
        assertEquals(7,c.samples.length());
    }

    @Test public void shortStepsCrossTheOneUnitThresholdWithoutWidthJump() {
        for (boolean vertical : new boolean[]{false,true}) {
            InkContact c = capture(), old = new InkContact(1,0,PEN);
            double d = 0;
            for (int i = 0; i < 25; i++) {
                if (i != 0) d += i%2 == 0 ? .99 : 1.01;
                double x = .2 + (vertical ? 0 : d/1000);
                double y = .3 + (vertical ? d/HEIGHT : 0);
                add(c,i,x,y,.62);
                add(old,i,x,y,.62);
            }
            double[] now = InkV3Adapter.build(c.samples,2,HEIGHT,true).local;
            double[] before = InkV3Adapter.build(old.samples,2,HEIGHT,true).local;
            assertTrue(before[1] / before[2] > 1.35);
            for (int i = 1; i < now.length; i++) assertEquals(now[0],now[i],.001);
        }
    }

    @Test public void v3RoundTripRestoresMobileFloatPressuresWithoutExtraSlots() throws Exception {
        Random random = new Random(20261227);
        InkContact c = capture();
        float[] raw = new float[4096];
        float[] boundaries = {0,Float.MIN_VALUE,1e-7f,1e-6f,1.001e-6f,.22f,.62f,.91f,1};
        for (int i = 0; i < raw.length; i++) {
            raw[i] = i%5 == 0 ? boundaries[i%boundaries.length] : random.nextFloat();
            add(c,i,(float)(.1+(i%160)*.0012),(float)(.2+(i%160)*.0003),raw[i]);
        }
        JSONObject stroke = new JSONObject(c.finish(false,"capture").toString());
        assertEquals(10,stroke.length());
        assertTrue(InkV3Adapter.fountain(stroke));
        JSONArray rows = stroke.getJSONArray("p");
        assertEquals(raw.length,rows.length());
        float[] decoded = InkContact.originalPressures(rows,HEIGHT);
        for (int i = 0; i < raw.length; i++) {
            JSONArray row = rows.getJSONArray(i);
            assertEquals(6,row.length());
            assertEquals((float)(.1+(i%160)*.0012),row.getDouble(0),0);
            assertEquals((float)(.2+(i%160)*.0003),row.getDouble(1),0);
            assertEquals(8L*i,row.getLong(3));
            assertEquals(.25,row.getDouble(4),0);
            assertEquals(-.125,row.getDouble(5),0);
            assertEquals(Float.floatToIntBits(raw[i]),Float.floatToIntBits(decoded[i]));
        }
    }

    @Test public void invalidInputsDoNotPolluteNextStrokeOrChangeMarker() throws Exception {
        InkContact c = capture();
        add(c,0,.1,.2,.31);
        assertFalse(c.accept(2,1,.1,.2,.92,0,0));
        assertFalse(c.accept(1,4,Double.NaN,.2,.92,0,0));
        add(c,1,.105,.2,Double.NaN);
        add(c,2,.110,.2,-1);
        assertFalse(c.accept(1,10,.113,.2,.92,0,0));
        assertEquals(.31,p(c,1),0);
        assertEquals(.31,p(c,2),0);
        assertTrue(c.accept(1,80,.115,.2,.91,0,0));
        assertEquals(.91,p(c,3),0);
        assertNull(c.finish(true,"cancel"));
        assertNull(c.finish(false,"retry"));
        InkContact next = capture();
        add(next,0,.1,.2,.22);
        assertEquals(.22,p(next,0),0);
        PenProfile marker = new PenProfile(PenProfile.Kind.HIGHLIGHTER,0xff009999,8,1);
        InkContact h = new InkContact(1,0,marker.capture(2,HEIGHT));
        add(h,0,.1,.2,.22);
        add(h,1,.1011,.2,.91);
        assertEquals(.91,p(h,1),0);
        assertFalse(InkV3Adapter.fountain(h.finish(false,"marker")));
    }

    @Test public void previewMatchesCommittedGeometryAcrossBlockAndReleaseBoundaries() {
        InkContact c = capture();
        IncrementalStroke preview = new IncrementalStroke(FountainV2.Config.pen(2));
        for (int i = 0; i < 350; i++) {
            double x = i%58 == 40 ? .95 : .1+i*.0011;
            add(c,i,x,.2+.002*Math.sin(.45*i),i%12 == 6 ? .91 : .48);
            preview.append(InkV3Adapter.sample(c.samples,i,HEIGHT));
            preview.update(true);
            FountainV2.Geometry expected = InkV3Adapter.build(c.samples,2,HEIGHT,true);
            FountainV2.Geometry retained = preview.snapshot();
            assertEquals(expected.x.length,preview.size());
            int base = preview.size()-retained.x.length;
            for (int j = 0; j < retained.x.length; j++) {
                assertEquals(expected.source[base+j],retained.source[j]);
                assertEquals(expected.x[base+j],retained.x[j],0);
                assertEquals(expected.y[base+j],retained.y[j],0);
                assertEquals(expected.width[base+j],retained.width[j],0);
            }
            preview.releaseRenderedPrefix();
        }
    }
}
