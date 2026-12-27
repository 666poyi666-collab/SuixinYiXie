package local.poyi.handnote;

import java.util.*;
import org.json.*;
import static local.poyi.handnote.PdfInkView.Mode;

/** Local conveniences only. A preset never overrides the profile captured by a pen already on paper. */
final class PenBox {
    static final int MAX=12;
    static final int[] INKS={0xff21283b,0xff254fc9,0xffda3f50,0xff0c886c,0xff8751c8,
            0xff697c96,0xff2889df,0xffee8242,0xff1ebca3,0xffdb568b};
    static final int[] MARKERS={0xffffbf19,0xff50d89a,0xff4bc5ff,0xfff6719e,0xffb781ff,
            0xffffee40,0xff9dd263,0xff6d9aff,0xffff8f51,0xfff07073};
    static final int[] NEUTRALS={0xff080c19,0xff5d5148,0xff8693a8,0xffcbd4e0,0xffffffff};
    static final float[] THIN={.8f,1.5f,2.5f}, BROAD={7f,14f,24f};
    static float[] widths(boolean high){return high?BROAD:THIN;}
    static String number(float value) {
        return value==(int)value?String.valueOf((int)value):String.format(Locale.ROOT,"%.1f",value);
    }
    static String hex(int color){return String.format(Locale.ROOT,"#%06X",0xffffff&color);}
    static boolean ink(Mode m){return m!=null && m!=Mode.ERASER && m!=Mode.LASSO;}
    static boolean free(Mode m){return m==Mode.PEN || m==Mode.MARKER;}
    static final class Preset {
        final Mode mode;
        final int color;
        final float width,opacity;
        final boolean straighten,bar;
        Preset(Mode m,int c,float w,float a,boolean straight){
            this(m,c,w,a,straight,false);
        }
        Preset(Mode m,int c,float w,float a,boolean straight,boolean bar){
            if(!ink(m)||!Float.isFinite(w)||w<.1f||w>1000||!Float.isFinite(a)||a<=0||a>1)
                throw new IllegalArgumentException("无效的画笔预设");
            mode=m;color=c|0xff000000;width=w;opacity=a;straighten=free(m)&&straight;this.bar=m==Mode.MARKER&&bar;
        }
        boolean same(Preset other){
            return other!=null && other.mode==mode && other.color==color && Math.abs(other.width-width)<.001f
                && Math.abs(other.opacity-opacity)<.001f && other.straighten==straighten && other.bar==bar;
        }
        JSONObject json() throws JSONException {
            return new JSONObject().put("tool",mode.name()).put("color",color).put("w",width)
                    .put("alpha",opacity).put("straight",straighten).put("bar",bar);
        }
    }
    final List<Preset> pens=new ArrayList<>();
    private final List<Integer> custom=new ArrayList<>();
    PenBox(String json) {
        boolean restore=false;
        if(json!=null)try{
            JSONObject saved=new JSONObject(json);
            JSONArray items=saved.getJSONArray("pens");
            restore=true;
            for(int i=0;i<items.length() && pens.size()<MAX;i++)try{
                JSONObject item=items.getJSONObject(i);
                save(-1,new Preset(Mode.valueOf(item.getString("tool")),item.getInt("color"),
                        (float)item.getDouble("w"),(float)item.getDouble("alpha"),item.optBoolean("straight",true),item.optBoolean("bar",false)));
            }catch(JSONException|IllegalArgumentException ignored){}
            JSONArray colors=saved.optJSONArray("colors");
            if(colors!=null)for(int i=0;i<Math.min(5,colors.length());i++) {
                int c=colors.getInt(i)|0xff000000;
                if(!custom.contains(c))custom.add(c);
            }
        }catch(JSONException ignored){}
        if(!restore){
            pens.add(new Preset(Mode.PEN,INKS[0],1.2f,1,true));
            pens.add(new Preset(Mode.PEN,INKS[1],1.5f,1,true));
            pens.add(new Preset(Mode.PEN,INKS[2],2,1,true));
            pens.add(new Preset(Mode.MARKER,MARKERS[0],14,.32f,true));
            pens.add(new Preset(Mode.LINE,INKS[1],1.5f,1,false));
        }
    }
    int index(Preset value) {
        for(int n=0;n<pens.size();n++)if(pens.get(n).same(value))return n;
        return -1;
    }
    boolean save(int replace,Preset value){
        int same=index(value);
        if(same>=0 && same!=replace)return false;
        if(replace>=0 && replace<pens.size())pens.set(replace,value);
        else if(replace==-1 && pens.size()<MAX)pens.add(value);
        else return false;
        return true;
    }
    boolean move(int from,int to){
        if(from<0 || from>=pens.size() || to<0 || to>=pens.size() || from==to)return false;
        pens.add(to,pens.remove(from));return true;
    }
    void remember(int value) {
        int rgb=value|0xff000000;
        custom.remove((Integer)rgb);custom.add(0,rgb);
        while(custom.size()>5)custom.remove(5);
    }
    int[] favorites(boolean high,int selected){
        int[] palette=high?MARKERS:INKS;
        int[] row=Arrays.copyOf(palette,5);
        for(int i=0;i<4;i++)if(row[i]==selected){selected=0;break;}
        if(selected!=0)row[4]=selected;
        else if(!custom.isEmpty())for(int color:custom) {
            if(color!=row[0]&&color!=row[1]&&color!=row[2]&&color!=row[3]){row[4]=color;break;}
        }
        return row;
    }
    int[] recent(){
        int[] row=NEUTRALS.clone();
        for(int i=0;i<custom.size();i++)row[i]=custom.get(i);
        return row;
    }
    String encode(){
        try{
            JSONArray items=new JSONArray();
            for(Preset p:pens)items.put(p.json());
            return new JSONObject().put("pens",items).put("colors",new JSONArray(custom)).toString();
        }catch(JSONException impossible){throw new IllegalStateException(impossible);}
    }
}
