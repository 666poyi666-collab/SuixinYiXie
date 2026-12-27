package local.poyi.handnote;

import org.junit.Test;
import static org.junit.Assert.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

public class FountainTest {
    static JSONObject fixture(String name) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(Paths.get("../docs/ink-v2",name+".json")),"UTF-8"));
    }
    @Test public void widths() throws Exception {
        JSONObject data=fixture("width-examples");
        JSONArray rows=data.getJSONArray("vectors");
        for(int i=0;i<rows.length();i++) {
            JSONArray row=rows.getJSONArray(i);
            assertEquals(row.getDouble(2),FountainV2.localWidth(FountainV2.Config.pen(2),
                    row.getDouble(0),row.getDouble(1)),1e-6);
        }
        JSONArray windows=data.getJSONArray("smoothing");
        for(int i=0;i<windows.length();i++) {
            JSONArray w=windows.getJSONArray(i); assertEquals(w.getInt(1),FountainV2.window(w.getDouble(0)));
        }
        for(double p:new double[]{Double.NaN,Double.POSITIVE_INFINITY,-1,0,1,500}) {
            double w=FountainV2.localWidth(FountainV2.Config.pen(2),p,5);
            assertTrue(w>=.4&&w<=2.8);
        }
    }
    @Test public void legacyAndSelection() throws Exception {
        PenProfile fountain=new PenProfile(PenProfile.Kind.FOUNTAIN,0xff000000,2,1);
        PenProfile marker=new PenProfile(PenProfile.Kind.HIGHLIGHTER,0xffff0000,10,1);
        InkContact contact=new InkContact(1,0,fountain);
        assertFalse(contact.accept(2,3,.2,.3,.6,0,0));
        assertTrue(contact.accept(1,3,.2,.3,.6,0,0));
        assertFalse(contact.accept(1,1,.1,.1,.2,0,0));
        JSONObject stroke=contact.finish(false,"one");
        assertEquals("pen",stroke.getString("t"));assertTrue(InkV3Adapter.fountain(stroke));
        assertNull(contact.finish(false,"two"));
        assertFalse(InkV3Adapter.fountain(stroke.put("t","ballpoint")));
        assertFalse(InkV3Adapter.fountain(stroke.put("t","pen").put("penProfile","desktop")));
        assertEquals("highlighter",InkV3Adapter.encode("three",marker,contact.samples).getString("t"));
    }
    private static JSONArray replay(JSONObject test) throws Exception {
        JSONArray events=test.getJSONArray("events"), fingers=test.optJSONArray("fingerIds"), out=new JSONArray();
        PenProfile selected=new PenProfile(PenProfile.Kind.FOUNTAIN,0xff000000,2,1);
        InkContact current=null;
        for(int i=0;i<events.length();i++){
            if(test.has("actionBeforeIndex") && test.getJSONObject("actionBeforeIndex").has(""+i))
                selected=new PenProfile(PenProfile.Kind.HIGHLIGHTER,0xff000000,10,1);
            JSONArray e=events.getJSONArray(i);
            String action=e.getString(0); int id=e.getInt(1); long ms=e.getLong(2);
            if(fingers!=null&&fingers.optInt(0)==id)continue;
            if(action.equals("DOWN")) current=new InkContact(id,ms,selected);
            if(current==null||current.pointer!=id)continue;
            current.accept(id,ms,e.getDouble(3),e.getDouble(4),e.getDouble(5),0,0);
            if(action.equals("CANCEL")||action.equals("UP")){
                JSONObject stroke=current.finish(action.equals("CANCEL"),"fixture-"+i);
                if(stroke!=null)out.put(stroke);
                current=null;
            }
        }
        return out;
    }
    static JSONObject export(JSONObject stroke,double height)throws Exception {
        FountainV2.Geometry g=InkV3Adapter.build(stroke.getJSONArray("p"),stroke.getDouble("w"),height,true);
        List<double[]> shapes=new ArrayList<>();
        g.draw(new FountainV2.Sink(){
            public void circle(double x,double y,double r){shapes.add(new double[]{x,y,r});}
            public void quad(double a,double b,double c,double d,double e,double f,double h,double i){
                shapes.add(new double[]{a,b,c,d,e,f,h,i});
            }
        });
        return new JSONObject().put("stroke",stroke).put("height",height).put("x",new JSONArray(g.x))
             .put("y",new JSONArray(g.y)).put("width",new JSONArray(g.width)).put("outline",new JSONArray(shapes));
    }
    @Test public void replayAndExport() throws Exception {
        JSONArray cases=fixture("input-cases").getJSONArray("cases"), results=new JSONArray();
        double[] straight=null;
        for(int i=0;i<cases.length();i++){
            JSONObject t=cases.getJSONObject(i); String name=t.getString("id"); JSONArray strokes=replay(t);
            assertEquals(name,t.getJSONObject("expect").getInt("strokes"),strokes.length());
            for(int k=0;k<strokes.length();k++){
                JSONObject stroke=strokes.getJSONObject(k);
                assertEquals(name,"pen",stroke.getString("t"));
                assertEquals(2,stroke.getDouble("w"),1e-9);
                JSONArray samples=stroke.getJSONArray("p");
                FountainV2.Geometry g=InkV3Adapter.build(samples,2,1400,true);
                for(int n=0;n<g.x.length;n++){
                    assertTrue(name,Double.isFinite(g.x[n]+g.y[n])&&g.width[n]>=.4&&g.width[n]<=2.8);
                    if(name.equals("straight"))assertEquals(420,g.y[n],.05);
                    if(name.equals("circle"))assertEquals(150,Math.hypot(g.x[n]-500,g.y[n]-600),2);
                    if(name.equals("zero-pressure")) {
                        assertEquals(0,g.pressure[n],0);
                        assertEquals(n==0?.4:.4*(1-.3*Math.atan(.12))*(1+.4*6/11),g.local[n],1e-8);
                    }
                    if(name.equals("outlier-return"))assertTrue(g.x[n]<=125);
                }
                switch(name){
                    case "straight": straight=g.local; for(int m=2;m<g.local.length;m++) assertEquals(g.local[1],g.local[m],1e-6); break;
                    case "no-time-division": assertArrayEquals(straight,g.local,1e-8);break;
                    case "outlier-return":assertEquals(5,samples.length());assertEquals(4,g.x.length);break;
                    case "circle":assertTrue(Math.hypot(g.x[0]-g.x[128],g.y[0]-g.y[128])<=.1);break;
                    case "fast-cursive":
                        int turns=0;
                        for(int m=1;m<g.y.length-1;m++)if((g.y[m]-g.y[m-1])*(g.y[m+1]-g.y[m])<0)turns++;
                        assertEquals(14,turns);break;
                    case "slow-jitter":
                        double sum=0;
                        for(int m=12;m<109;m++)sum+=Math.pow(g.y[m]-420,2);
                        assertTrue(Math.sqrt(sum/97)<.8*.24);break;
                    case "return": assertTrue(Arrays.stream(g.x).max().getAsDouble()>=258);break;
                    case "pressure-ramp":
                        for(int m=1;m<g.local.length;m++)assertTrue(m<=60?g.local[m]>=g.local[m-1]:g.local[m]<=g.local[m-1]);
                        assertEquals(2*(1-.3*Math.atan(.18))*(1+.4*5/11),g.local[60],1e-6);break;
                    case "same-position-pressure":assertEquals(.92,g.pressure[0],1e-9);break;
                    case "out-of-order":assertEquals(3,g.x.length);break;
                    case "cancel-resume":assertEquals(600,g.x[0],1e-6);break;
                    case "single-dot":assertEquals(1,g.x.length);break;
                    case "held-finger":assertEquals(3,g.x.length);break;
                    case "dpi-replay":
                        for(int dpi:new int[]{160,240,320,400,480})for(double z:new double[]{.75,1,2,4}) {
                            double scale=dpi/160.0*z;
                            for(int m=0;m<g.x.length;m++) assertEquals(g.x[m],(float)(g.x[m]*scale)/scale,.001);
                        } break;
                }
                results.put(export(stroke,1400));
            }
        }
        String dir=System.getenv("HANDNOTE_TEST_DIR");
        if(dir!=null) {
            for(String tag:new String[]{"math","chem"}) {
                Path file=Paths.get(dir,tag+"-tablet.json");
                if(!Files.exists(file))continue;
                JSONObject doc=new JSONObject(new String(Files.readAllBytes(file),"UTF-8"));
                JSONArray strokes=doc.getJSONObject("pages").getJSONArray(tag.equals("math")?"258":"1");
                JSONObject pen=strokes.getJSONObject(strokes.length()-1);
                assertTrue(InkV3Adapter.fountain(pen)); results.put(export(pen,1400));
            }
        }
        if(dir!=null && Files.exists(Paths.get(dir,"sx-tablet.json"))) {
            JSONObject doc=new JSONObject(new String(Files.readAllBytes(Paths.get(dir,"sx-tablet.json")),"UTF-8"));
            for(String page:new String[]{"5","6"}) {
                JSONArray shots=doc.getJSONObject("pages").getJSONArray(page);
                JSONObject ink=shots.getJSONObject(shots.length()-1);
                assertTrue(InkV3Adapter.fountain(ink)); results.put(export(ink,1400));
            }
        }
        // Capture using the actual pressure filter rather than only replaying old v3 rows.
        PenProfile pen=new PenProfile(PenProfile.Kind.FOUNTAIN,0xff254fc9,1.5f,1);
        for(int n:new int[]{1,22,48,96,215,513}) {
            double h=1414.1;
            InkContact contact=new InkContact(3,100,pen.capture(2.4,h));
            for(int i=0;i<n;i++){
                double x=.1+i*.00105, y=.2+.0021*Math.sin(i*.33);
                assertTrue(contact.accept(3,100+4L*i,x,y,i%17==2?.16:.63+.22*Math.cos(i*.22),.25,0));
            }
            results.put(export(new JSONObject(contact.finish(false,"conditioned-"+n).toString()),h));
        }
        Path output=Paths.get("../build/ink-parity/input.json");
        Files.createDirectories(output.getParent());Files.write(output,results.toString().getBytes("UTF-8"));
    }
}
