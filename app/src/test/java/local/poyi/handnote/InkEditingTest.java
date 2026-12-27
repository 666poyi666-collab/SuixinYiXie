package local.poyi.handnote;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;

import static local.poyi.handnote.PenProfile.Kind.*;
import static org.junit.Assert.*;

public class InkEditingTest {
    private static JSONObject draw(PenProfile.Kind kind,String id,float opacity)throws Exception {
        PenProfile pen=new PenProfile(kind,0x1234ab,2.25f,1,opacity).capture(2.3,1400);
        InkContact c=new InkContact(1,0,pen,1,true,true,true);
        c.accept(1,0,.2,.3,.5,.2,.1);
        c.accept(1,20,.5,.3,.6,.1,.2);
        return c.finish(false,id);
    }
    private static JSONArray base()throws Exception {
        return new JSONArray().put(draw(FOUNTAIN,"p",1)).put(draw(LINE,"l",1))
                .put(draw(HIGHLIGHTER,"h",.32f));
    }
    @Test public void defaultProfilesRetainOriginalFieldsAndAlphaIsAbsolute() throws Exception {
        for(PenProfile.Kind k:new PenProfile.Kind[]{FOUNTAIN,HIGHLIGHTER,LINE,RECT,CIRCLE,ELLIPSE}) {
            PenProfile p=new PenProfile(k,0x00cafe01,2,1).capture(.75,700);
            assertEquals(0xffcafe01,p.color);
            assertEquals(k==HIGHLIGHTER?.32:1,p.opacity,1e-6);
            if(k==RECT||k==CIRCLE||k==ELLIPSE)continue;
            JSONObject defaultInk=draw(k,"sample",p.opacity);
            assertFalse(defaultInk.has("opacity"));
            assertEquals(k==HIGHLIGHTER?82:255,InkV3Adapter.alpha(defaultInk));
            assertEquals(2,defaultInk.getInt("engine"));
            assertEquals(2,defaultInk.getInt("input"));
            assertEquals(2.3,defaultInk.getDouble("zoom"),1e-7);
            assertEquals("android",defaultInk.getString("penProfile"));
            assertEquals(k==FOUNTAIN,defaultInk.getBoolean("pressure"));
            for(float a:new float[]{0,.01f,.25f,.5f,.8f,1}) {
                JSONObject s=new JSONObject(draw(k,"sample",a).toString());
                assertEquals(Math.round(255*a),InkV3Adapter.alpha(s));
                assertEquals("#1234AB",s.getString("c"));
            }
        }
        assertEquals(.32f,new PenProfile(HIGHLIGHTER,0,5,1,Float.NaN).opacity,0);
        JSONObject bad=draw(HIGHLIGHTER,"m",.5f).put("opacity",-1);
        assertEquals(82,InkV3Adapter.alpha(bad));
        assertEquals(235,InkV3Adapter.alpha(bad.put("t","ballpoint")));
    }

    @Test public void sameIdWithChangedOpacityOrStraightnessInvalidatesCachedDrawing() throws Exception {
        HistoryIndex<HistoryIndex.Mark> cache=new HistoryIndex<>((s,w,h)->new HistoryIndex.Mark(s));
        JSONArray a=base();
        cache.update(a,1000,1400);
        HistoryIndex.Mark pen=cache.mark(0),line=cache.mark(1),marker=cache.mark(2);
        JSONArray b=new JSONArray(a.toString());
        b.getJSONObject(1).put("opacity",.42);
        b.getJSONObject(2).remove("straight");
        cache.update(b,1000,1400);
        assertSame(pen,cache.mark(0));
        assertNotSame(line,cache.mark(1));
        assertNotSame(marker,cache.mark(2));
        marker=cache.mark(2);
        cache.update(new JSONArray(b.toString()),1000,1400);
        assertSame(marker,cache.mark(2));
    }

    @Test public void recycledHistoryGroupsTrackNewSelectionOffsetsAcrossDeletionAndUndo() throws Exception {
        HistoryIndex<HistoryIndex.Mark> index=new HistoryIndex<>((s,w,h)->new HistoryIndex.Mark(s));
        JSONArray page=new JSONArray();
        for(int i=0;i<100;i++)page.put(draw(LINE,"test"+i,1));
        index.update(page,1000,1400);
        HistoryIndex.Group<?> block=index.group(1);
        assertEquals(32,block.start);
        index.update(InkSelection.line(page,4).delete(),1000,1400);
        assertSame(block,index.group(1));
        assertEquals(31,block.start);
        assertSame(index.mark(31),block.marks.get(0));
        java.util.BitSet visible=new java.util.BitSet(),selected=new java.util.BitSet();
        selected.set(31);selected.set(98);
        index.includeSelected(selected,visible);
        assertEquals(2,visible.cardinality());
        assertTrue(visible.get(1));assertTrue(visible.get(3));
        index.update(page,1000,1400);
        assertEquals(32,block.start);
        assertSame(index.mark(32),block.marks.get(0));
    }

    @Test public void undoRedoRoundTripsAndInFlightSavesDoNotMutatePreviousPages()throws Exception {
        JSONArray page=base();
        String original=page.toString();
        ArrayDeque<JSONArray> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
        undo.push(page);
        InkSelection line=InkSelection.line(page,1).dragEnd(0,.05,.2);
        undo.push(line.source);
        InkSelection copied=line.copy(.02,.01);
        undo.push(copied.source);
        JSONArray latest=copied.delete();
        assertEquals(line.source.toString(),latest.toString());
        String expected=latest.toString();
        while(!undo.isEmpty()){redo.push(latest);latest=undo.pop();}
        assertEquals(original,latest.toString());
        while(!redo.isEmpty()){undo.push(latest);latest=redo.pop();}
        assertEquals(expected,latest.toString());
        JSONArray disk=new JSONArray(page.toString()).put(draw(FOUNTAIN,"incoming",1));
        JSONArray merged=InkPage.merge(page,latest,disk);
        assertEquals(4,merged.length());
        assertEquals("incoming",merged.getJSONObject(3).getString("id"));
        assertEquals("l",merged.getJSONObject(1).getString("id"));
        assertEquals(original,page.toString());
        JSONArray conflict=InkSelection.line(page,1).dragEnd(1,.6,.65).source;
        assertThrows(IOException.class,()->InkPage.merge(page,line.source,conflict));
        assertThrows(IOException.class,()->InkPage.merge(page,line.delete(),conflict));
        assertEquals(original,page.toString());
    }

    @Test public void draftKeepsAppendOptimizationAndRecoversUndoBeforeOrAfterSave()throws Exception {
        JSONArray base=base();
        InkSelection line=InkSelection.line(base,1);
        InkSelection copied=line.copy(.02,.01);
        JSONObject delta=DraftCodec.encode(base,copied.source,true);
        assertTrue(delta.getBoolean("appendOnly"));
        assertEquals(1,delta.getJSONArray("local").length());
        assertEquals(copied.source.toString(),DraftCodec.recover(delta,base).toString());
        JSONArray moved=line.move(.1,.02).source;
        JSONObject full=DraftCodec.encode(base,moved,true);
        assertFalse(full.optBoolean("appendOnly"));
        assertEquals(base.toString(),full.getJSONArray("base").toString());
        assertEquals(moved.toString(),DraftCodec.recover(full,base).toString());
        JSONObject undo=new JSONObject(DraftCodec.encode(base,base,true,moved).toString());
        for(JSONArray disk:new JSONArray[]{base,moved}) {
            JSONArray result=DraftCodec.recover(undo,new JSONArray(disk.toString()));
            assertEquals(base.toString(),result.toString());
        }
        JSONArray editedElsewhere=line.dragEnd(0,.15,.9).source;
        assertThrows(IOException.class,()->DraftCodec.recover(full,editedElsewhere));
    }

    @Test public void v3StreamRoundTripKeepsOtherPagesAndNewGeometryEditable()throws Exception {
        String doc="{\"version\":3,\"pages\":{\"1\":[],\"2\":[{\"id\":\"other\",\"p\":[[0,1]]}]},"
                +"\"scratch\":{\"a\":[1]},\"saved\":{\"ok\":true},\"extension\":[5,null]}";
        JSONArray page=base().put(draw(LINE,"custom",.23f));
        page.getJSONObject(3).put("extension",new JSONArray("[1,2,3]"));
        InkSelection moved=InkSelection.line(page,3).dragEnd(1,.62,.45);
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        InkPage.write(new ByteArrayInputStream(doc.getBytes(StandardCharsets.UTF_8)),1,moved.source,out);
        JSONObject next=new JSONObject(out.toString("UTF-8")),old=new JSONObject(doc);
        for(String field:new String[]{"saved","scratch","extension"})
            assertEquals(old.get(field).toString(),next.get(field).toString());
        assertEquals(old.getJSONObject("pages").get("2").toString(),next.getJSONObject("pages").get("2").toString());
        JSONArray loaded=InkPage.read(new ByteArrayInputStream(out.toByteArray()),1);
        InkSelection restored=InkSelection.line(loaded,3);
        assertNotNull(restored);
        assertEquals("custom",restored.line().getString("id"));
        assertEquals("[1,2,3]",restored.line().getJSONArray("extension").toString());
        assertEquals(59,InkV3Adapter.alpha(restored.line()));
        assertEquals(.62,restored.line().getJSONArray("p").getJSONArray(1).getDouble(0),1e-9);
    }
}
