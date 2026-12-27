package local.poyi.handnote;

import java.util.ArrayList;
import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

import local.poyi.handnote.PageTiles.Cache;
import local.poyi.handnote.PageTiles.Entry;
import local.poyi.handnote.PageTiles.Job;
import local.poyi.handnote.PageTiles.Tile;

public class PageTilesTest {
    private static final long LIMIT=40L<<20;
    private static final int SIDE=PageTiles.SIDE;

    private static PageTiles<Object> page(Cache<Object> cache) {
        return new PageTiles<>(cache,1920,2715);
    }

    private static int bytes(Job j) {
        return 4*j.tile.width*j.tile.height;
    }

    private static Object land(PageTiles<Object> p,Job j,int prefix) {
        Object pixels=new Object();
        assertTrue(p.publish(j,pixels,bytes(j),prefix));
        p.finish(j);
        return pixels;
    }

    private static int fill(PageTiles<Object> p,int prefix) {
        int n=0;
        for(Job j;(j=p.begin(prefix))!=null;) {
            assertTrue("scheduler must converge",++n<=PageTiles.MAX_ENTRIES);
            land(p,j,prefix);
        }
        return n;
    }

    private static ArrayList<Entry<Object>> visible(PageTiles<Object> p,boolean exact) {
        ArrayList<Entry<Object>> entries=new ArrayList<>();
        for(int i=0;i<p.size();i++) {
            Entry<Object> e=p.drawable(i,exact);
            if(e!=null)entries.add(e);
        }
        return entries;
    }

    @Test public void visibleFirstThenPrefetchAndPanWithoutLosingOverlap() {
        PageTiles<Object> p=page(new Cache<>(LIMIT));
        p.move(0,0,2,2*SIDE,SIDE);
        for(int i=0;i<2;i++) {
            Job j=p.begin(30);
            assertTrue(j.tile.col<2);
            assertEquals(0,j.tile.row);
            land(p,j,30);
        }
        assertEquals(2,visible(p,true).size());
        int extra=fill(p,30);
        assertTrue(extra>0 && extra<=PageTiles.MAX_NEIGHBORS);
        ArrayList<Entry<Object>> before=visible(p,true);
        p.move(-98.75f,0,2,2*SIDE,SIDE);
        ArrayList<Entry<Object>> after=visible(p,true);
        assertEquals(3,after.size());
        assertTrue(after.containsAll(before));
        p.move(-SIDE,0,2,2*SIDE,SIDE);
        assertEquals(2,visible(p,true).size());
        assertTrue(after.containsAll(visible(p,true)));
    }

    @Test public void repeatedMotionKeepsUsefulWorkButAbandonsDistantJobs() {
        PageTiles<Object> p=page(new Cache<>(LIMIT));
        p.move(0,0,2,1100,750);
        Job useful=p.begin(5);
        for(int i=0;i<200;i++)p.move(-i,-i*.7f,2,1100,750);
        assertFalse(useful.cancelled);
        assertNull(p.begin(5));
        land(p,useful,5);
        Job obsolete=p.begin(5);
        p.move(-1700,-2300,2,1100,750);
        assertTrue(obsolete.cancelled);
        assertFalse(p.publish(obsolete,new Object(),bytes(obsolete),5));
        p.finish(obsolete);
        Job current=p.begin(5);
        assertTrue(current.tile.intersects(850,1150,1400,1525));
        land(p,current,5);
    }

    @Test public void zoomAndResizeUseCachedLevelsUntilNewCoverageIsComplete() {
        PageTiles<Object> p=page(new Cache<>(LIMIT));
        p.move(-40,-62,2,950,604);
        fill(p,10);
        ArrayList<Entry<Object>> old=visible(p,true);
        p.move(-60,-82,2.31f,950,604);
        assertTrue(visible(p,false).containsAll(old));
        assertTrue(visible(p,true).isEmpty());
        land(p,p.begin(10),10);
        assertFalse(visible(p,false).isEmpty());
        fill(p,10);
        assertTrue(visible(p,false).isEmpty());
        ArrayList<Entry<Object>> newLevel=visible(p,true);
        p.move(-60,-82,2.30f,920,604);
        assertTrue(visible(p,false).containsAll(newLevel));
        fill(p,10);
        for(Entry<Object> e:visible(p,true))assertEquals(2.30f,e.tile.scale,0);
        p.move(-40,-62,2,950,604);
        assertEquals(old,visible(p,true));
        p.move(0,0,.7f,950,604);
        assertFalse(p.active());
        assertNull(p.begin(10));
    }

    @Test public void fractionalPageEdgesAndGuttersShareOneRasterAndOneCorePerPoint() {
        int w=1001,h=729;
        PageTiles<Object> p=new PageTiles<>(new Cache<>(LIMIT),w,h);
        p.move(13.625f,18.125f,1.33f,1600,1200);
        fill(p,12);
        ArrayList<Entry<Object>> entries=visible(p,true);
        assertTrue(entries.size()>1);
        for(Entry<Object> e:entries) {
            Tile t=e.tile;
            assertEquals(PageTiles.PAD,t.left*t.scale+t.dx,.001);
            assertEquals(PageTiles.PAD,t.top*t.scale+t.dy,.001);
            assertTrue(t.right<=w && t.bottom<=h);
            assertTrue(t.width<=SIDE+2*PageTiles.PAD && t.height<=SIDE+2*PageTiles.PAD);
            assertTrue(t.right*t.scale+t.dx<=t.width-PageTiles.PAD+.001);
            assertTrue(t.bottom*t.scale+t.dy<=t.height-PageTiles.PAD+.001);
            for(Entry<Object> other:entries) {
                Tile n=other.tile;
                if(n.row==t.row && n.col==t.col+1) {
                    assertEquals(t.right,n.left,0);
                    assertEquals(SIDE,t.dx-n.dx);
                }
                if(n.col==t.col && n.row==t.row+1)assertEquals(t.bottom,n.top,0);
            }
        }
        for(int y=0;y<h;y+=7)for(int x=0;x<w;x+=5) {
            int hits=0;
            for(Entry<Object> e:entries) {
                Tile t=e.tile;
                if(t.left<=x && x<t.right && t.top<=y && y<t.bottom)hits++;
            }
            assertEquals(1,hits);
        }
    }

    @Test public void nonBucketScaleKeepsOneToOneSamplingAcrossANinetySixPixelPan() {
        int w=1920,h=1143;
        float s=(w-33)*3f/1800;
        float x=(w-1800*s)/2,y=(h-2400*s)/2;
        PageTiles<Object> p=new PageTiles<>(new Cache<>(LIMIT),1800,2400);
        p.move(x,y,s,w,h);
        fill(p,16);
        ArrayList<Entry<Object>> before=visible(p,true);
        assertFalse(before.isEmpty());
        p.move(x,y-96,s,w,h);
        ArrayList<Entry<Object>> after=visible(p,true);
        for(Entry<Object> e:before) {
            Tile t=e.tile;
            assertEquals(s,t.scale,0);
            assertEquals(Math.round(x)-t.dx,t.imageX(x,s),0);
            assertEquals(Math.round(y)-t.dy,t.imageY(y,s),0);
            assertEquals(t.imageY(y,s)-96,t.imageY(y-96,s),0);
            float delta=(.65f-96f/1725)*1725-.65f*1725;
            assertEquals(-96,t.imageY(-1231.5f+delta,s)-t.imageY(-1231.5f,s),0);
            if(t.intersects(-x/s,(96-y)/s,(w-x)/s,(h-y)/s))assertTrue(after.contains(e));
        }
        p.move(x,y,s,w,h);
        assertEquals(before,visible(p,true));
    }

    @Test public void largeTabletFitsWholeRowsEvenBetweenTileBoundaries() {
        for(int mib:new int[]{24,32,40}) {
            long limit=(long)mib<<20;
            Cache<Object> cache=new Cache<>(limit);
            PageTiles<Object> p=page(cache);
            float s=2.623f;
            int w=2880,h=1920;
            for(int step=0;step<20;step++) {
                float x=-51.3f*step,y=-96.25f*step;
                p.move(x,y,s,w,h);
                fill(p,30);
                double area=0;
                for(Entry<Object> e:visible(p,true)) {
                    Tile t=e.tile;
                    if(mib>=32)assertEquals(s,t.scale,0);
                    else assertTrue(t.scale>1 && t.scale<=s);
                    double dx=Math.min(w,x+s*t.right)-Math.max(0,x+s*t.left);
                    double dy=Math.min(h,y+s*t.bottom)-Math.max(0,y+s*t.top);
                    area+=dx*dy;
                }
                assertEquals((double)w*h,area,3);
                assertTrue(cache.allocatedBound()<=limit);
            }
        }
    }

    @Test public void appendPromotesUnaffectedCoresAndReplaysOnlyTheGap() {
        PageTiles<Object> p=page(new Cache<>(LIMIT));
        p.move(0,0,2,3*SIDE,SIDE);
        fill(p,20);
        ArrayList<Entry<Object>> original=visible(p,true);
        // The mark reaches across a core edge via the sampling gutter.
        float edge=SIDE/2f;
        p.advance(20,32,edge-5,20,edge-.25f,32);
        for(Entry<Object> e:original)assertEquals(e.tile.col==2?32:20,e.prefix);
        Job refresh=p.begin(32);
        assertTrue(refresh.tile.col<2);
        p.advance(32,44,10,10,20,20);
        land(p,refresh,44);
        // The in-flight bitmap is still at 32, the adjacent one at 20 and the
        // unaffected one at 44. Advancing the wrong prefix loses or doubles ink.
        for(Entry<Object> e:visible(p,true))
            assertEquals(e.tile.col==2?44:e.tile.col==refresh.tile.col?32:20,e.prefix);
        assertEquals(2,fill(p,44));
        for(Entry<Object> e:visible(p,true)) {
            assertEquals(44,e.prefix);
            assertEquals(e.tile.col==2,original.contains(e));
        }
        p.advance(44,144,10,10,20,20);
        assertEquals(2,visible(p,true).size());
        for(Entry<Object> e:visible(p,true))assertEquals(144,e.prefix);
        assertEquals(1,fill(p,144));
    }

    @Test public void replacementRejectsEvenAnEqualLengthOldResultAndKeepsOtherPages() {
        Cache<Object> cache=new Cache<>(LIMIT);
        PageTiles<Object> a=page(cache),b=page(cache);
        for(PageTiles<Object> p:java.util.Arrays.asList(a,b)) {
            p.move(0,0,2,2*SIDE,SIDE);
            land(p,p.begin(7),7);
        }
        Job stale=a.begin(7);
        a.clear();
        assertTrue(stale.cancelled);
        assertFalse(a.publish(stale,new Object(),bytes(stale),7));
        a.finish(stale);
        assertTrue(visible(a,true).isEmpty());
        assertEquals(1,visible(b,true).size());
        Job fresh=a.begin(7);
        a.finish(stale);
        assertTrue(a.busy());
        land(a,fresh,7);
        b.clear();a.clear();
        assertEquals(0,cache.allocatedBound());
    }

    @Test public void suspensionAndCancellationRetainReservationsUntilWorkerAcknowledges() {
        Cache<Object> cache=new Cache<>(LIMIT);
        PageTiles<Object> a=page(cache),b=page(cache),c=page(cache);
        for(PageTiles<Object> p:java.util.Arrays.asList(a,b,c))p.move(0,0,2,900,900);
        Job first=a.begin(12),second=b.begin(12);
        a.suspend();b.clear();
        assertTrue(first.cancelled && second.cancelled);
        assertEquals(2*PageTiles.MAX_TILE_BYTES,cache.allocatedBound());
        assertTrue(c.full());
        assertNull(c.begin(12));
        a.finish(first);
        assertNull(a.begin(12));
        Job third=c.begin(12);
        assertNotNull(third);
        b.finish(second);
        assertFalse(c.publish(third,new Object(),Integer.MAX_VALUE,12));
        c.finish(third);
        assertEquals(0,cache.allocatedBound());
    }

    @Test public void tightSharedBudgetProtectsVisibleCoresFromSpeculation() {
        long limit=4*PageTiles.MAX_TILE_BYTES;
        Cache<Object> cache=new Cache<>(limit);
        PageTiles<Object> a=page(cache),b=page(cache);
        a.move(0,0,2,SIDE,SIDE);b.move(0,0,2,SIDE,SIDE);
        fill(a,0); // One visible and one speculative.
        assertEquals(2,a.size());
        fill(b,0);
        assertEquals(1,visible(a,true).size());
        assertEquals(1,visible(b,true).size());
        assertNull(a.begin(0));
        assertNull(b.begin(0));
        a.suspend();
        b.move(0,0,2,2*SIDE,SIDE);
        fill(b,0);
        assertEquals(2,visible(b,true).size());
        assertTrue(cache.allocatedBound()<=limit);
    }

    @Test public void thousandsOfRandomMovesStayBoundedAcrossPagesAndLevels() {
        Random r=new Random(912);
        long limit=11L<<20;
        Cache<Object> cache=new Cache<>(limit);
        PageTiles<Object> a=page(cache),b=page(cache);
        for(int i=0;i<4000;i++) {
            PageTiles<Object> p=r.nextBoolean()?a:b;
            float scale=1+r.nextFloat()*6;
            p.move(-r.nextFloat()*1200*scale,-r.nextFloat()*2000*scale,scale,
                    400+r.nextInt(1200),300+r.nextInt(1150));
            Job j=p.begin(0);
            assertTrue(cache.allocatedBound()<=limit);
            if(j!=null) {
                assertTrue(j.tile.width>0 && j.tile.height>0);
                if(i%9==0){p.clear();p.finish(j);}
                else land(p,j,0);
            }
            assertTrue(cache.allocatedBound()<=limit);
            assertTrue(p.size()<=PageTiles.MAX_ENTRIES);
        }
        a.clear();b.clear();
        assertEquals(0,cache.allocatedBound());
    }

    @Test public void tinyColdPagesAlsoRespectEntryCountAndDoNotCrossBooks() {
        Cache<Object> cache=new Cache<>(LIMIT);
        for(int i=0;i<PageTiles.MAX_ENTRIES+30;i++) {
            PageTiles<Object> p=new PageTiles<>(cache,32,32);
            p.move(0,0,2,128,128);
            assertTrue(visible(p,true).isEmpty());
            assertEquals(1,fill(p,0));
            p.suspend();
            assertEquals(Math.min(i+1,PageTiles.MAX_ENTRIES),p.size());
        }
        assertEquals(0,page(new Cache<>(LIMIT)).size());
    }

    @Test public void invalidViewsAndExhaustedBudgetsFallBackWithoutUnboundedGrids() {
        PageTiles<Object> p=page(new Cache<>(LIMIT));
        for(float s:new float[]{-1,0,Float.NaN,Float.POSITIVE_INFINITY,Float.MAX_VALUE}) {
            p.move(0,0,s,900,700);
            assertNull(p.begin(0));
        }
        p.move(0,0,2,Integer.MAX_VALUE,Integer.MAX_VALUE);
        assertNull(p.begin(0));
        p.move(0,0,2,0,300);
        assertNull(p.begin(0));
        p.move(-50000,0,2,1000,500);
        assertNull(p.begin(0));
        PageTiles<Object> tiny=page(new Cache<>(1000));
        tiny.move(0,0,3,512,512);
        assertNull(tiny.begin(0));
    }
}
