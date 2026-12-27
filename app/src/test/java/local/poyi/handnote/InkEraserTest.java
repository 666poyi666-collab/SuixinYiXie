package local.poyi.handnote;

import org.json.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class InkEraserTest {
    JSONObject line(String t)throws Exception{
        JSONArray p=new JSONArray().put(new JSONArray().put(.1).put(.5).put(.25).put(100).put(.1).put(.5).put("first"))
            .put(new JSONArray().put(.9).put(.5).put(.75).put(300).put(.3).put(.7).put("last"));
        return new JSONObject().put("id","A").put("t",t).put("p",p).put("w",2)
            .put("future","keep").put("opacity",.85).put("penProfile","android");
    }
    InkEraser.Sweep down=new InkEraser.Sweep(.5,.5,.5,.5,1200,19);
    @Test public void pressureIsBoundedAndLiftDoesNotJump(){
        InkEraser.Pressure p=new InkEraser.Pressure();
        assertEquals(11,p.radius(22,true,0),.001);
        float light=p.radius(22,true,.1f),hard=p.radius(22,true,1);
        assertTrue(light<hard&&hard<19);
        assertEquals(hard,p.radius(22,true,0),0);
        assertEquals(hard,p.radius(22,true,Float.NaN),0);
        assertEquals(11,p.radius(22,false,.1f),0);
        p.reset();assertEquals(11,p.radius(22,true,.5f),.001);
    }
    @Test public void cutInMiddlePreservesPressureTimeAndFutureFields()throws Exception{
        JSONObject old=line("pen");String prior=old.toString();
        List<JSONObject> two=InkEraser.cut(old,InkEraser.Kind.SEGMENT,down);
        assertEquals(2,two.size());assertEquals(prior,old.toString());
        assertEquals("A",two.get(0).getString("id"));assertNotEquals("A",two.get(1).getString("id"));
        JSONArray l=two.get(0).getJSONArray("p").getJSONArray(1);
        JSONArray r=two.get(1).getJSONArray("p").getJSONArray(0);
        assertEquals(.48,l.getDouble(0),1e-6);assertEquals(.52,r.getDouble(0),1e-6);
        assertEquals(195,l.getInt(3));assertEquals(205,r.getInt(3));assertTrue(l.getDouble(2)<r.getDouble(2));
        assertEquals("first",l.getString(6));assertEquals("last",r.getString(6));
        assertEquals("keep",two.get(1).getString("future"));assertEquals(.85,two.get(1).getDouble("opacity"),.0001);
    }
    @Test public void fastSweepBetweenEvents()throws Exception{
        InkEraser.Sweep move=new InkEraser.Sweep(.48,.1,.52,.85,1450,10);
        assertTrue(InkEraser.cut(line("pen"),InkEraser.Kind.WHOLE,move).isEmpty());
        assertEquals(2,InkEraser.cut(line("pen"),InkEraser.Kind.SEGMENT,move).size());
        assertNull(InkEraser.cut(line("pen"),InkEraser.Kind.WHOLE,new InkEraser.Sweep(.01,.1,.01,.9,1200,10)));
    }
    @Test public void highlighterOnlyKeepsOtherInk()throws Exception{
        JSONObject pen=line("pen"),marker=line("highlighter").put("id","B");
        BitSet both=new BitSet();both.set(0,2);JSONArray strokes=new JSONArray().put(pen).put(marker);
        JSONArray result=InkEraser.apply(strokes,both,InkEraser.Kind.MARKER,down);
        assertEquals(1,result.length());assertSame(pen,result.getJSONObject(0));assertEquals(2,strokes.length());
        assertSame(result,InkEraser.apply(result,both,InkEraser.Kind.MARKER,down));
    }
    @Test public void unsupportedGeometryIsSafe()throws Exception{
        JSONObject box=line("shape");box.getJSONArray("p").put(new JSONArray().put(.1).put(.5));
        assertNull(InkEraser.cut(box,InkEraser.Kind.SEGMENT,down));
        assertNull(InkEraser.cut(line("extension"),InkEraser.Kind.SEGMENT,down));
        assertEquals(2,InkEraser.cut(line("shape"),InkEraser.Kind.SEGMENT,down).size());
        assertEquals(2,InkEraser.cut(line("highlighter").put("straight",true),InkEraser.Kind.SEGMENT,down).size());
    }
    @Test public void dotEndsAndMultipleCrossings()throws Exception{
        JSONObject dot=line("pen").put("p",new JSONArray().put(new JSONArray().put(.5).put(.5)));
        assertTrue(InkEraser.cut(dot,InkEraser.Kind.SEGMENT,down).isEmpty());
        List<JSONObject> end=InkEraser.cut(line("pen"),InkEraser.Kind.SEGMENT,new InkEraser.Sweep(.1,.5,.14,.5,1200,19));
        assertEquals(1,end.size());assertEquals(.16,end.get(0).getJSONArray("p").getJSONArray(0).getDouble(0),.00001);
        JSONObject looping=line("pen");
        looping.getJSONArray("p").put(new JSONArray().put(.1).put(.5)).put(new JSONArray().put(.9).put(.5));
        List<JSONObject> pieces=InkEraser.cut(looping,InkEraser.Kind.SEGMENT,down);
        assertEquals(4,pieces.size());
        Set<String> ids=new HashSet<>();
        for(JSONObject s:pieces)assertTrue(ids.add(s.getString("id")));
    }
    @Test public void splitMergesUnrelatedRemoteEditAndStopsSameIdConflict()throws Exception{
        JSONObject pen=line("pen");JSONArray base=new JSONArray().put(pen);
        BitSet set=new BitSet();set.set(0);
        JSONArray edited=InkEraser.apply(base,set,InkEraser.Kind.SEGMENT,down);
        JSONArray remote=new JSONArray().put(pen).put(line("pen").put("id","B"));
        assertEquals(3,InkPage.merge(base,edited,remote).length());
        assertThrows(java.io.IOException.class,()->InkPage.merge(base,edited,new JSONArray().put(line("pen").put("w",5))));
        assertEquals("A",base.getJSONObject(0).getString("id"));
    }
    @Test public void draftAndUnchangedPageKeepSplitBelowLaterInk()throws Exception{
        JSONArray before=new JSONArray().put(line("pen")).put(line("highlighter").put("id","top"));
        BitSet first=new BitSet();first.set(0);
        JSONArray cut=InkEraser.apply(before,first,InkEraser.Kind.SEGMENT,down);
        JSONArray saved=InkPage.merge(before,cut,new JSONArray(before.toString()));
        assertEquals("top",saved.getJSONObject(2).getString("id"));
        JSONObject draft=DraftCodec.encode(before,cut,true);
        assertEquals(cut.toString(),DraftCodec.recover(draft,before).toString());
        assertEquals(before.toString(),InkPage.merge(cut,before,cut).toString());
    }
    @Test public void widthRangeAndExactIncrements(){
        for(int[] range:new int[][]{{2,80},{10,400}}){
            int min=range[0],max=range[1],last=min;
            for(int x=0;x<=1000;x++){
                int n=WidthScale.value(x,min,max);
                assertTrue(n>=last&&n<=last+1);last=n;
            }
            assertEquals(max,last);
            for(int v=min;v<=max;v++)assertEquals(v,WidthScale.value(WidthScale.position(v,min,max),min,max));
        }
    }
}
