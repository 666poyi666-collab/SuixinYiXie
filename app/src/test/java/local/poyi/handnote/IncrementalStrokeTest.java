package local.poyi.handnote;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import local.poyi.handnote.FountainV2.Config;
import local.poyi.handnote.FountainV2.Geometry;
import local.poyi.handnote.FountainV2.Sample;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class IncrementalStrokeTest {
    private static final Config PEN = Config.pen(2);

    private static void exact(double[] expected, double[] actual) {
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(Double.doubleToRawLongBits(expected[i]), Double.doubleToRawLongBits(actual[i]));
        }
    }

    private static void exact(Geometry expected, Geometry actual) {
        assertArrayEquals(expected.source, actual.source);
        exact(expected.pressure, actual.pressure);
        exact(expected.local, actual.local);
        exact(expected.width, actual.width);
        exact(expected.x, actual.x);
        exact(expected.y, actual.y);
    }

    private static final class Replay {
        final List<Sample> raw = new ArrayList<>();
        final Config config;
        final IncrementalStroke ink;

        Replay(Config config) {
            this.config = config;
            ink = new IncrementalStroke(config);
        }

        void append(Sample p) {
            raw.add(p);
            ink.append(p);
        }

        void check() {
            int frozen = ink.stableCount();
            ink.update(false);
            assertTrue(ink.stableCount() >= frozen);
            exact(FountainV2.build(raw, config, false), ink.snapshot());
            assertFalse(ink.update(false));
            assertEquals(0, ink.recomputed());
            ink.update(true);
            exact(FountainV2.build(raw, config, true), ink.snapshot());
            ink.update(false);
            exact(FountainV2.build(raw, config, false), ink.snapshot());
        }
    }

    @Test public void startTaperAndProvisionalPointAtThreshold() {
        Replay r = new Replay(PEN);
        for (int n = 1; n <= 100; n++) {
            r.append(new Sample(100 + 3*n, 300, .6, 8L*n));
            r.check();
            if (n < 28) assertEquals(0, r.ink.stableCount());
            if (n == 27) {
                assertEquals(1.459719496, r.ink.snapshot().width[4], 1e-9);
                r.append(new Sample(800, 300, .6, 217));
                r.check();
                assertEquals(28, r.ink.size());
                assertEquals(0, r.ink.stableCount());
                r.append(new Sample(181, 300, .5, 218));
                r.check();
                assertEquals(27, r.ink.size());
            }
            if (n == 28) {
                assertEquals(1.456145455, r.ink.snapshot().width[4], 1e-9);
                assertTrue(r.ink.stableCount() > 0);
            }
        }
    }

    @Test public void jumpRollbackCoalescesWithPreviousPeakAndHonorsRawLookahead() {
        Replay r = new Replay(PEN);
        Sample[] samples = {
                new Sample(Double.NaN, 0, .5, 1000), new Sample(100, 0, .1, 0),
                new Sample(900, 0, .2, 16), new Sample(100, 0, .92, 32),
                new Sample(100, 0, .3, 32), new Sample(108, 0, .7, 31),
                new Sample(900, 0, .2, 40), new Sample(100, Double.NaN, .2, 41),
                new Sample(100, 0, .8, 48), new Sample(101, 0, .6, 56)
        };
        for (Sample sample : samples) {
            r.append(sample);
            r.check();
        }
        Geometry g = r.ink.snapshot();
        assertArrayEquals(new int[]{3, 6, 8, 9}, g.source);
        assertEquals(.92, g.pressure[0], 0);
        assertEquals(900, g.x[1], 0);
    }

    @Test public void everyFixturePrefixLiveAndFinal() throws Exception {
        JSONArray cases = FountainTest.fixture("input-cases").getJSONArray("cases");
        assertEquals(18, cases.length());
        for (int k = 0; k < cases.length(); k++) {
            JSONObject fixture = cases.getJSONObject(k);
            JSONArray events = fixture.getJSONArray("events"), fingers = fixture.optJSONArray("fingerIds");
            Replay r = null;
            int pointer = -1;
            for (int i = 0; i < events.length(); i++) {
                JSONArray e = events.getJSONArray(i);
                int id = e.getInt(1);
                if (fingers != null && fingers.optInt(0) == id) continue;
                String action = e.getString(0);
                if ("DOWN".equals(action)) {
                    r = new Replay(PEN);
                    pointer = id;
                }
                if (r == null || id != pointer) continue;
                r.append(new Sample(e.getDouble(3)*1000, e.getDouble(4)*1400, e.getDouble(5), e.getLong(2)));
                r.check();
                if ("UP".equals(action) || "CANCEL".equals(action)) r = null;
            }
        }
    }

    @Test public void variedWindowsAndNearDuplicatesAcrossFrozenBoundary() {
        for (double smooth : new double[]{0, .04, .1, .2, .98, 1}) {
            Replay r = new Replay(new Config(2, .4, .5, .5, .4, 1, 11, 3, smooth, .8, .9));
            Random random = new Random(20261227);
            for (int i = 0; i < 200; i++) {
                double y = 100 + random.nextDouble();
                long t = 8L*i;
                r.append(new Sample(i, y, .1, t));
                r.check();
                if (i % 5 == 0) {
                    r.append(new Sample(i+350, y, 1, t+1));
                    r.check();
                }
                r.append(new Sample(i+1e-9, y, .9, t+2));
                r.check();
            }
        }
    }

    private static final class Commands implements FountainV2.Sink {
        final List<double[]> shapes = new ArrayList<>();
        public void circle(double x, double y, double r) { shapes.add(new double[]{x,y,r}); }
        public void quad(double a, double b, double c, double d, double e, double f, double g, double h) {
            shapes.add(new double[]{a,b,c,d,e,f,g,h});
        }
    }

    @Test public void randomBatchesAndChunkJoinsEmitEveryShapeExactlyOnce() {
        Replay r = new Replay(PEN);
        Commands frozen = new Commands();
        Random random = new Random(20261227);
        int emitted = 0;
        for (int batch = 0; batch < 40; batch++) {
            int count = batch == 0 ? 300 : random.nextInt(32);
            for (int i = 0; i < count; i++) {
                int t = r.raw.size();
                r.append(new Sample(t % 17 == 0 ? 900 : 100 + t%150, 100 + Math.sin(t*.1),
                        random.nextDouble(), t*8L));
            }
            r.ink.update(false);
            while (emitted < r.ink.stableCount()) {
                int end = Math.min(r.ink.stableCount(), emitted + 128 - emitted%128);
                r.ink.draw(frozen, emitted, end);
                emitted = end;
            }
            Commands actual = new Commands(), expected = new Commands();
            actual.shapes.addAll(frozen.shapes);
            r.ink.draw(actual, emitted, r.ink.size());
            FountainV2.build(r.raw, PEN, false).draw(expected);
            assertEquals(expected.shapes.size(), actual.shapes.size());
            for (int i = 0; i < expected.shapes.size(); i++) exact(expected.shapes.get(i), actual.shapes.get(i));
            r.ink.releaseRenderedPrefix();
        }
        assertTrue(r.ink.snapshot().x.length < 80);
    }

    @Test public void releasedPrefixKeepsEnoughContextForEveryWindowAndFinalTaper() {
        for (double smooth : new double[]{0, .04, .1, .2, .98, 1}) {
            Replay r = new Replay(new Config(2, .4, .5, .5, .4, 1, 11, 3, smooth, .8, .9));
            for (int i = 0; i < 260; i++) {
                double x = i % 13 == 0 ? 850 : i;
                r.append(new Sample(x, 200 + Math.sin(i*.2), .2, i*8L));
                if (i % 3 == 0) r.append(new Sample(x+1e-9, 200 + Math.sin(i*.2), .9, i*8L));
                for (boolean finished : new boolean[]{false, true}) {
                    r.ink.update(finished);
                    Geometry g = FountainV2.build(r.raw, r.config, finished);
                    assertEquals(g.x.length, r.ink.size());
                    int start = r.ink.stableCount();
                    Commands expected = new Commands(), actual = new Commands();
                    g.draw(expected, start, g.x.length);
                    r.ink.draw(actual, start, r.ink.size());
                    assertEquals(expected.shapes.size(), actual.shapes.size());
                    for (int j = 0; j < expected.shapes.size(); j++) exact(expected.shapes.get(j), actual.shapes.get(j));
                    r.ink.releaseRenderedPrefix();
                }
            }
            assertTrue(r.ink.snapshot().x.length <= 25 + 27 + 63);
        }
    }

    @Test public void longStrokeHasBoundedRecomputation() {
        Replay r = new Replay(PEN);
        for (int i = 0; i < 8192; i++) {
            r.append(new Sample(i, Math.sin(i*.03), .6, i*8L));
            assertTrue(r.ink.update(false));
            if (i >= 28) assertTrue(r.ink.recomputed() <= 9);
            if (i == 127 || i == 1023 || i == 8191) r.check();
        }
    }
}
