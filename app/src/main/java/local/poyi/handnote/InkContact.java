package local.poyi.handnote;

import org.json.*;

/** Per-contact input boundary. Ignore stale deliveries and cancel without committing. */
final class InkContact {
    final int pointer;
    final long start;
    final PenProfile pen;
    final JSONArray samples=new JSONArray();
    private final Pressure pressureFilter;
    private double lastRaw;
    private boolean ended;
    InkContact(int pointer,long start,PenProfile frozen) {
        this.pointer=pointer;this.start=start;this.pen=frozen;
        pressureFilter=frozen.stabilize?new Pressure(frozen.pageHeightU):null;
    }
    boolean accept(int id,long when,double x,double y,double pressure,double tilt,double angle) {
        if(ended||id!=pointer||when<start||!Double.isFinite(x)||!Double.isFinite(y)||x<0||x>1||y<0||y>1) return false;
        long t=when-start;
        JSONArray last=samples.optJSONArray(samples.length()-1);
        double raw=Double.isFinite(pressure)?FountainV2.unit(pressure):.6;
        if(pressureFilter!=null && (!Double.isFinite(pressure)||pressure<0)) raw=last==null?.6:lastRaw;
        if(last!=null && (last.optLong(3)>t || (last.optDouble(0)==x&&last.optDouble(1)==y&&lastRaw==raw))) return false;
        double p=pressureFilter==null?raw:pressureFilter.apply(last,x,y,t,raw,false);
        try {
            samples.put(new JSONArray().put(x).put(y).put(p).put(t)
                    .put(Double.isFinite(tilt)?tilt:0).put(Double.isFinite(angle)?angle:0));
            lastRaw=raw;
            return true;
        } catch(JSONException e) { throw new IllegalStateException(e); }
    }
    JSONObject finish(boolean cancel,String id) throws JSONException {
        if(ended)return null;
        ended=true;
        return cancel||samples.length()==0?null:InkV3Adapter.encode(id,pen,samples);
    }

    /**
     * Only for known new captures, with the same page height used at DOWN. Playback
     * always consumes p[2] directly. v3 has no tag to infer the filter on old ink.
     */
    static float[] originalPressures(JSONArray samples,double pageHeightU) throws JSONException {
        Pressure filter=new Pressure(pageHeightU);
        float[] raw=new float[samples.length()];
        for(int i=0;i<raw.length;i++) {
            JSONArray p=samples.getJSONArray(i);
            raw[i]=(float)filter.apply(samples.optJSONArray(i-1),p.getDouble(0),p.getDouble(1),
                    p.getLong(3),p.getDouble(2),true);
        }
        return raw;
    }

    /** Causal, invertible input conditioning. No delayed samples or edits to the previous row. */
    private static final class Pressure {
        private static final FountainV2.Config PEN=FountainV2.Config.pen(1);
        // Preserve the first 1/8 of a pressure change and 3/8 of any excess.
        // Near zero, pass through instead of losing tiny positive float values
        // through subtraction from a much larger anchor.
        private static final double KNEE=.125, SLOPE=.375, NEAR_ZERO=1e-6;
        private final double height;
        private double stable, anchor=-1, factor=1;

        Pressure(double height) { this.height=height; }

        double apply(JSONArray last,double x,double y,long t,double value,boolean inverse) {
            if(last!=null && (x!=last.optDouble(0) || y!=last.optDouble(1))) {
                double h=height>0?height:1000;
                double d=Math.hypot(x*1000-last.optDouble(0)*1000,y*h-last.optDouble(1)*h);
                anchor=t-last.optLong(3)<=24 && d<=32 && stable>NEAR_ZERO ? stable : -1;
                factor=1;
                // The old slow-motion gain jumps from 1 to ~1.36 at 1 U. Introduce
                // that gain gradually between 1 and 2.5 U, only on new input.
                if(height>0 && d>PEN.I && d<PEN.I+1.5) {
                    double u=(d-PEN.I)/1.5, blend=u*u*(3-2*u);
                    double gain=FountainV2.slowGain(PEN,d);
                    factor=(1+(gain-1)*blend)/gain;
                }
            }
            // A stationary pressure series shares one monotone mapping, preserving
            // its peak and its source index, including for the first dot.
            double p=inverse?value/factor:value;
            double mapped=p;
            if(anchor>=0 && p>NEAR_ZERO) {
                double delta=p-anchor;
                if(Math.abs(delta)>KNEE) {
                    double edge=anchor+Math.copySign(KNEE,delta);
                    mapped=edge+(p-edge)*(inverse?1/SLOPE:SLOPE);
                }
            }
            double stored=inverse?value:mapped*factor;
            stable=stored/factor;
            return inverse?FountainV2.unit(mapped):stored;
        }
    }
}
