package local.poyi.handnote;

import org.json.*;
import java.util.*;

final class InkV3Adapter {
    static JSONObject encode(String id,PenProfile pen,JSONArray samples) throws JSONException {
        return encode(id,pen,pen.kind,samples);
    }
    static JSONObject figure(String id,PenProfile pen,InkGeometry figure) throws JSONException {
        // The desktop plug-in distinguishes straight highlighting from outlined shapes.
        boolean highlight=pen.kind==PenProfile.Kind.HIGHLIGHTER;
        JSONObject stroke=encode(id,pen,highlight?pen.kind:figure.kind,figure.points());
        if(highlight)stroke.put("straight",true);
        return stroke;
    }
    private static JSONObject encode(String id,PenProfile pen,PenProfile.Kind kind,JSONArray samples) throws JSONException {
        JSONObject stroke=new JSONObject().put("id",id).put("t",kind.wire)
            .put("c",String.format(Locale.ROOT,"#%06X",pen.color&0xffffff)).put("w",pen.width)
            .put("p",samples).put("engine",2).put("input",2).put("pressure",kind==PenProfile.Kind.FOUNTAIN)
            .put("zoom",pen.captureScale).put("penProfile","android");
        if(pen.opacity!=kind.defaultOpacity())stroke.put("opacity",(double)pen.opacity);
        return stroke;
    }
    static boolean straightMarker(JSONObject s) {
        return "highlighter".equals(s.optString("t")) && s.optBoolean("straight");
    }
    static boolean line(JSONObject s) {
        if(s==null||!("shape".equals(s.optString("t"))||straightMarker(s)))return false;
        JSONArray p=s.optJSONArray("p");
        return p!=null && p.length()==2 && InkGeometry.valid(p.optJSONArray(0)) && InkGeometry.valid(p.optJSONArray(1));
    }
    static int alpha(JSONObject s) {
        double a=s.optDouble("opacity",Double.NaN);
        if(Double.isFinite(a)&&a>=0&&a<=1)return Math.round((float)a*255);
        if("highlighter".equals(s.optString("t")))return 82;
        if(fountain(s)||"shape".equals(s.optString("t")))return 255;
        return 235; // Keep the existing legacy pen/ballpoint appearance.
    }
    static boolean fountain(JSONObject stroke) {
        return stroke.optInt("engine")==2 && stroke.optInt("input")==2 && "android".equals(stroke.optString("penProfile"))
                && PenProfile.Kind.FOUNTAIN.wire.equals(stroke.optString("t"));
    }
    static double penWidth(double width) {
        return Double.isFinite(width)&&width>0&&width<=1000?width:1.5;
    }
    static FountainV2.Sample sample(JSONArray samples,int i,double pageHeight) {
        JSONArray p=samples.optJSONArray(i);
        return p==null?null:new FountainV2.Sample(p.optDouble(0)*1000,p.optDouble(1)*pageHeight,
                p.optDouble(2,.6),p.optLong(3,i*8L));
    }
    static FountainV2.Geometry build(JSONArray samples,double width,double pageHeight,boolean finished) {
        ArrayList<FountainV2.Sample> input=new ArrayList<>(samples.length());
        for(int i=0;i<samples.length();i++) {
            FountainV2.Sample point=sample(samples,i,pageHeight);
            if(point!=null)input.add(point);
        }
        return FountainV2.build(input,FountainV2.Config.pen(penWidth(width)),finished);
    }
}
