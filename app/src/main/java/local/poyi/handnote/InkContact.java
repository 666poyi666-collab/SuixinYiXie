package local.poyi.handnote;

import org.json.*;

/** Per-contact input boundary. Ignore stale deliveries and cancel without committing. */
final class InkContact {
    final int pointer;
    final long start;
    final PenProfile pen;
    final JSONArray samples=new JSONArray();
    private boolean ended;
    InkContact(int pointer,long start,PenProfile frozen) {
        this.pointer=pointer;this.start=start;this.pen=frozen;
    }
    boolean accept(int id,long when,double x,double y,double pressure,double tilt,double angle) {
        if(ended||id!=pointer||when<start||!Double.isFinite(x)||!Double.isFinite(y)||x<0||x>1||y<0||y>1) return false;
        long t=when-start;
        double p=Double.isFinite(pressure)?FountainV2.unit(pressure):.6;
        JSONArray last=samples.optJSONArray(samples.length()-1);
        if(last!=null && (last.optLong(3)>t || (last.optDouble(0)==x&&last.optDouble(1)==y&&last.optDouble(2)==p))) return false;
        try {
            samples.put(new JSONArray().put(x).put(y).put(p).put(t)
                    .put(Double.isFinite(tilt)?tilt:0).put(Double.isFinite(angle)?angle:0));
            return true;
        } catch(JSONException e) { throw new IllegalStateException(e); }
    }
    JSONObject finish(boolean cancel,String id) throws JSONException {
        if(ended)return null;
        ended=true;
        return cancel||samples.length()==0?null:InkV3Adapter.encode(id,pen,samples);
    }
}
