package local.poyi.handnote;

/** Give the fine pen range more horizontal travel, retaining exact 0.1 steps. */
final class WidthScale {
    static int value(int progress,int low,int high){
        double t=Math.max(0,Math.min(1000,progress))*.001;
        return low+(int)Math.round((high-low)*t*(.30+.70*t));
    }
    static int position(int value,int low,int high){
        double f=(double)(Math.max(low,Math.min(high,value))-low)/(high-low);
        return (int)Math.round(1000*(Math.sqrt(.09+2.8*f)-.30)/1.4);
    }
}
