package local.poyi.handnote;

import org.json.*;
import java.util.*;

final class InkV3Adapter {
    static JSONObject encode(String id,PenProfile pen,JSONArray samples) throws JSONException {
        return new JSONObject().put("id",id).put("t",pen.kind.wire)
            .put("c",String.format(Locale.ROOT,"#%06X",pen.color&0xffffff)).put("w",pen.width)
            .put("p",samples).put("engine",2).put("input",2).put("pressure",pen.fountain())
            .put("zoom",pen.captureScale).put("penProfile","android");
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
