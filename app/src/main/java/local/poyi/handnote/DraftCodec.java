package local.poyi.handnote;

import org.json.JSONArray;
import org.json.JSONObject;

/** Appended ink can be recovered without serializing the entire original page on each pen lift.
 *  When a stroke was removed or changed, keep the full three-way baseline. */
final class DraftCodec {
    static JSONObject encode(JSONArray base,JSONArray strokes,boolean existed)throws Exception {
        return encode(base,strokes,existed,null);
    }
    private static boolean prefix(JSONArray earlier,JSONArray later) {
        if(earlier.length()>later.length())return false;
        for(int i=0;i<earlier.length();i++)if(earlier.opt(i)!=later.opt(i))return false;
        return true;
    }
    static JSONObject encode(JSONArray base,JSONArray strokes,boolean existed,JSONArray inFlight)throws Exception {
        int n=base.length();
        JSONObject object=new JSONObject().put("existed",existed);
        // An undo during a write can make the page look "unchanged" relative to
        // base. Recovery must accept either pre-write state or that write's result.
        if(inFlight!=null&&(!prefix(base,inFlight)||!prefix(inFlight,strokes)))
            return object.put("base",base).put("local",strokes).put("writing",inFlight);
        if(!prefix(base,strokes))return object.put("base",base).put("local",strokes);
        JSONArray delta=new JSONArray();
        for(int i=n;i<strokes.length();i++)delta.put(strokes.get(i));
        return object.put("base",new JSONArray()).put("local",delta).put("appendOnly",true);
    }
    static JSONArray recover(JSONObject data,JSONArray remote)throws Exception{
        return InkPage.merge(data.getJSONArray("base"),data.getJSONArray("local"),remote,
                data.has("writing")?data.getJSONArray("writing"):null);
    }
}
