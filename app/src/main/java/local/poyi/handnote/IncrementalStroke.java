package local.poyi.handnote;

import java.util.ArrayList;
import local.poyi.handnote.FountainV2.Config;
import local.poyi.handnote.FountainV2.Geometry;
import local.poyi.handnote.FountainV2.Sample;

/** One append-only contact. Append a batch, then update once before reading the geometry. */
final class IncrementalStroke {
    private final Config config;
    private final ArrayList<Sample> points = new ArrayList<>();
    private Geometry geometry = new Geometry(32);
    private int inputCount, base, stableCount, recomputed;
    private long time = -1;
    private boolean pendingJump, dirty, finished;

    IncrementalStroke(Config config) {
        this.config = config;
    }

    void append(Sample p) {
        int index = inputCount++;
        int n = points.size();
        // Only the very next raw sample can disqualify the provisional last point.
        // Keep its timestamp even on rollback, just as build() advances time before filtering.
        if (pendingJump) {
            pendingJump = false;
            if (FountainV2.returnsTo(points.get(n-2), points.get(n-1), p)) {
                points.remove(--n);
                dirty = true;
            }
        }
        if (!Double.isFinite(p.x) || !Double.isFinite(p.y) || p.ms < time) return;
        time = p.ms;
        if (n > 0) {
            Sample prev = points.get(n-1);
            double distance = FountainV2.dist(p, prev);
            if (distance < FountainV2.SAME_POINT) {
                if (p.p > prev.p) {
                    points.set(n-1, p);
                    geometry.source[n-1] = index;
                    dirty = true;
                }
                return;
            }
            pendingJump = FountainV2.jump(prev, p, distance);
        }
        if (n == geometry.x.length) geometry = new Geometry(geometry, n * 2);
        geometry.source[n] = index;
        points.add(p);
        dirty = true;
    }

    /** Returns false when both the stable paths and the previous tail can be reused. */
    boolean update(boolean finalStroke) {
        recomputed = 0;
        if (!dirty && finished == finalStroke) return false;
        FountainV2.compute(points, config, finalStroke, geometry, stableCount - base, base);
        recomputed = size() - stableCount;
        dirty = false;
        finished = finalStroke;

        // Confirmed length cannot shrink. Start taper reaches its cap at 28 confirmed
        // points. Until then even the first few widths can still change.
        int confirmed = size() - (pendingJump ? 1 : 0);
        if (FountainV2.taperSpan(confirmed) >= FountainV2.MAX_TAPER) {
            // A stronger same-position sample can replace the last confirmed point
            // (including its sub-epsilon coordinates). Keep its entire left radius,
            // plus enough points for a switch from preview to final taper.
            int radius = FountainV2.window(config.smooth) / 2;
            stableCount = confirmed - Math.max(radius + 1, FountainV2.MAX_TAPER);
        }
        return true;
    }

    int size() { return base + points.size(); }
    int stableCount() { return stableCount; }
    int recomputed() { return recomputed; }

    void draw(FountainV2.Sink out, int from, int to) {
        geometry.draw(out, from - base, to - base);
    }

    /** After caching [0, stableCount), keep only the smoothing context and incoming join.
     *  Indices exposed to the renderer stay absolute. Compact in batches to amortize copies. */
    void releaseRenderedPrefix() {
        int keep = Math.max(1, FountainV2.window(config.smooth) / 2);
        int discard = stableCount - base - keep;
        if (discard < 64) return;
        points.subList(0, discard).clear();
        geometry.retain(discard, points.size());
        base += discard;
    }

    /** Copy of retained geometry for comparison with replay. Never used for rendering. */
    Geometry snapshot() { return new Geometry(geometry, points.size()); }
}
