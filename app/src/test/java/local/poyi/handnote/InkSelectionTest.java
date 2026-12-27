package local.poyi.handnote;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.BitSet;

import static org.junit.Assert.*;

public class InkSelectionTest {
    private static final double EPS=1e-7;
    private static JSONObject ink(String id,String type,double... xy)throws Exception {
        JSONArray p=new JSONArray();
        for(int i=0;i<xy.length;i+=2)p.put(new JSONArray().put(xy[i]).put(xy[i+1])
                .put(i*.1).put(i*8).put(.2).put(-.4).put("extra"));
        return new JSONObject().put("id",id).put("t",type).put("p",p)
                .put("w",3.5).put("opacity",.46).put("c","#1279AB")
                .put("extra",new JSONObject().put("future",true));
    }
    private static BitSet bits(int... indices) {
        BitSet out=new BitSet();
        for(int i:indices)out.set(i);
        return out;
    }
    private static InkSelection.Lasso box(double a,double b,double x,double y) {
        InkSelection.Lasso polygon=new InkSelection.Lasso(1200,1600,2);
        polygon.add(a,b);polygon.add(x,b);polygon.add(x,y);polygon.add(a,y);polygon.add(a,b);
        return polygon;
    }
    private static JSONArray page() throws Exception {
        return new JSONArray().put(ink("a","pen",.25,.25,.32,.29,.65,.4))
                .put(ink("outside","pen",.7,.9)).put(ink("b","shape",.2,.3,.5,.4))
                .put(ink("c","ballpoint",.38,.35));
    }
    private static InkSelection selected(JSONArray page) {
        return box(.18,.18,.55,.55).select(page,bits(0,1,2,3));
    }
    private static JSONArray row(JSONArray page,int i,int j)throws Exception {
        return page.getJSONObject(i).getJSONArray("p").getJSONArray(j);
    }
    @Test public void majorityLassoRespectsGridCandidatesAndConcavities() throws Exception {
        JSONArray page=page();
        InkSelection all=selected(page);
        assertEquals(bits(0,2,3),all.indices);
        assertNull(all.line());
        assertTrue(all.contains(.64,.31,0,0));
        assertFalse(all.contains(.66,.31,0,0));
        assertEquals(.2,all.left,EPS);assertEquals(.65,all.right,EPS);
        assertEquals(bits(2),box(.18,.18,.55,.55).select(page,bits(1,2)).indices);
        InkSelection.Lasso l=new InkSelection.Lasso(1000,1400,1);
        l.add(.1,.1);l.add(.6,.1);l.add(.6,.3);l.add(.34,.3);l.add(.34,.6);l.add(.1,.6);
        assertEquals(bits(0,2),l.select(page,bits(0,1,2,3)).indices);
        assertNull(box(.91,.91,.99,.99).select(page,bits(0,1,2,3)));
        assertTrue(box(.2,.3,.5,.4).select(page,bits(2)).line()!=null);
    }
    @Test public void invalidRowsAndTinyOrUnboundedLassosAreSafe() throws Exception {
        JSONArray list=page();
        list.getJSONObject(0).getJSONArray("p").put(JSONObject.NULL);
        list.put(ink("bad","pen",2,.4)).put(JSONObject.NULL);
        assertEquals(bits(2,3),box(0,0,.6,.6).select(list,bits(0,1,2,3,4,5,6)).indices);
        InkSelection.Lasso l=new InkSelection.Lasso(1000,1400,1);
        l.add(0,0);l.add(.001,.002);l.add(Double.NaN,1);
        assertNull(l.select(list,bits(2,3)));
        l.add(.6,.6);
        assertNull(l.select(list,bits(0,1,2,3)));
        InkSelection.Lasso diagonal=new InkSelection.Lasso(1000,1400,1);
        diagonal.add(0,0);diagonal.add(.2,.3);diagonal.add(.4,.6);
        assertNull(diagonal.select(list,bits(2)));
        for(int i=0;i<100000;i++)l.add(.5+.4*Math.cos(.01*i),.5+.4*Math.sin(.01*i));
        assertTrue(l.size()<=384);
    }
    @Test public void moveClampsTheWholeSelectionRetainingIdentityAndEveryNonPositionSlot() throws Exception {
        JSONArray page=page();
        String before=page.toString();
        InkSelection sel=selected(page),moved=sel.move(.93,-.91);
        assertEquals(before,page.toString());
        assertSame(page.get(1),moved.source.get(1));
        assertEquals(sel.indices,moved.indices);
        assertEquals(1,moved.right,EPS);assertEquals(0,moved.top,EPS);
        assertSame(moved,moved.move(1,-.1));
        assertSame(moved,moved.move(Double.NaN,0));
        for(int i:new int[]{0,2,3}) {
            JSONObject old=page.getJSONObject(i),now=moved.source.getJSONObject(i);
            assertNotSame(old,now);
            for(String k:new String[]{"id","t","extra","c","w","opacity"})
                assertEquals(old.get(k),now.get(k));
            for(int k=0;k<old.getJSONArray("p").length();k++) {
                JSONArray oldRow=row(page,i,k),newRow=row(moved.source,i,k);
                assertNotSame(oldRow,newRow);
                assertEquals(.35,newRow.getDouble(0)-oldRow.getDouble(0),EPS);
                assertEquals(-.25,newRow.getDouble(1)-oldRow.getDouble(1),EPS);
                for(int n=2;n<oldRow.length();n++)assertEquals(oldRow.get(n),newRow.get(n));
            }
        }
    }
    @Test public void copyAppendsInOrderWithFreshIdsAndSelectsOnlyClones() throws Exception {
        JSONArray original=page();
        InkSelection sel=selected(original).move(1,1);
        String before=sel.source.toString();
        InkSelection copy=sel.copy(.02,.015);
        assertEquals(bits(4,5,6),copy.indices);
        assertEquals(before,sel.source.toString());
        assertEquals(7,copy.source.length());
        for(int i=0;i<4;i++)assertSame(sel.source.get(i),copy.source.get(i));
        assertEquals(.98,copy.right,EPS);
        assertEquals(.985,copy.bottom,EPS);
        int j=4;
        for(int i:new int[]{0,2,3}) {
            JSONObject a=sel.source.getJSONObject(i),b=copy.source.getJSONObject(j++);
            assertNotEquals(a.getString("id"),b.getString("id"));
            assertEquals(a.getString("t"),b.getString("t"));
            assertEquals(a.getDouble("opacity"),b.getDouble("opacity"),0);
        }
        InkPage.validatePage(copy.source);
        assertEquals(before,copy.delete().toString());
        JSONArray remaining=sel.delete();
        assertEquals(1,remaining.length());assertSame(original.get(1),remaining.get(0));
    }
    @Test public void endpointDragFromEitherEndKeepsTheOtherFixedAndIsOneImmutableReplacement() throws Exception {
        JSONArray page=page();
        InkSelection sel=InkSelection.line(page,2);
        assertNotNull(sel);
        for(int end=0;end<=1;end++) {
            JSONArray p=row(page,2,end);
            double x=p.getDouble(0)+.003,y=p.getDouble(1)+.004;
            InkSelection.Drag drag=new InkSelection.Drag(sel,end,x,y,2000,4000,4,false);
            drag.at(x+.001,y);
            assertSame(sel,drag.finish());
            for(int i=0;i<100;i++)drag.at(x+.001*i,y-.001*i);
            drag.at(x+.1,y-.1);
            InkSelection moved=drag.finish();
            assertSame(row(page,2,1-end),row(moved.source,2,1-end));
            assertEquals(p.getDouble(0)+.1,row(moved.source,2,end).getDouble(0),EPS);
            assertEquals(p.getDouble(1)-.1,row(moved.source,2,end).getDouble(1),EPS);
            assertEquals("extra",row(moved.source,2,end).getString(6));
            assertEquals("b",moved.line().getString("id"));
            assertSame(page.get(3),moved.source.get(3));
            drag.at(x,y);
            assertSame(sel,drag.finish());
        }
        InkSelection.Drag tiny=new InkSelection.Drag(sel,1,.5,.4,1000,1500,3,true);
        tiny.at(.201,.3);
        assertSame(sel,tiny.finish());
    }
    @Test public void endpointPickingUsesScreenDistanceAndPainterOrder() throws Exception {
        JSONArray page=page();
        page.put(ink("h","highlighter",.2,.3,.7,.8).put("straight",true));
        page.put(ink("p","pen",.2,.3,.7,.8));
        BitSet all=bits(0,1,2,3,4,5);
        assertEquals(8,InkSelection.endpoint(page,all,.2,.3,1000,2000,10));
        assertEquals(5,InkSelection.endpoint(page,all,.509,.4,1000,2000,10));
        assertEquals(-1,InkSelection.endpoint(page,all,.5,.409,1000,2000,10));
        assertEquals(5,InkSelection.endpoint(page,all,.5,.409,500,1000,10));
        assertNull(InkSelection.line(page,5));
        InkSelection marker=InkSelection.line(page,4).dragEnd(0,.1,.5);
        assertTrue(InkV3Adapter.straightMarker(marker.line()));
        assertSame(marker,marker.dragEnd(2,.7,.6));
        assertSame(marker,marker.dragEnd(1,.7,1.5));
    }
    @Test public void groupDragUsesTheOriginalSelectionAndIgnoresTapJitter() throws Exception {
        JSONArray base=page();
        InkSelection selected=selected(base);
        InkSelection.Drag drag=new InkSelection.Drag(selected,-1,.4,.4,1000,1500,3,true);
        drag.at(.401,.401);
        assertSame(selected,drag.finish());
        drag.at(.45,.42);
        InkSelection edited=drag.finish();
        assertEquals(.05,edited.left-selected.left,EPS);
        assertEquals(.02,edited.top-selected.top,EPS);
        assertSame(base,drag.selection.source);
        assertSame(base.get(1),edited.source.get(1));
        assertSame(edited,edited.dragEnd(0,.1,.1));
    }
}
