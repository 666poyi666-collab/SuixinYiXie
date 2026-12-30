package local.poyi.handnote;

import java.util.*;
import org.json.*;

/** An acknowledgement belongs to one file revision. A connected bridge alone never confirms a page. */
final class ReceiptBook {
    static final int MAX=8;
    interface LocalDigest {String read(String path)throws Exception;}
    static final class Stamp {
        final String path, revision;
        final int page;
        final long savedAt;
        long confirmedAt;
        boolean ready;
        String current;
        boolean aligned;
        boolean resolved(){return current==null?confirmed():aligned;}
        boolean matchesView(String version){return (aligned?current:revision).equals(version);}
        boolean matches(JSONObject row){
            return path.equals(row.optString("path"))&&revision.equals(row.optString("revision"))&&
                    page==row.optInt("page")&&savedAt==row.optLong("savedAt");
        }
        Stamp(String path,String revision,int page,long savedAt) {
            this.path=path; this.revision=revision; this.page=page; this.savedAt=savedAt;
        }
        boolean valid() {
            return path!=null && !path.startsWith("/") && !path.contains("../") && !path.contains("/./") && !path.contains("//") && !path.contains("\\") && !path.startsWith("./") &&
                    path.toLowerCase(Locale.ROOT).endsWith(".pdf") && path.length()<=1024 &&
                    page>0 && revision!=null && revision.matches("[0-9a-f]{32}") && savedAt>0;
        }
        boolean confirmed(){return confirmedAt>0;}
        String label(){
            if(current!=null)return aligned?"现版一致":"版本待核对";
            return confirmed()?"电脑已收到":"等电脑确认";
        }
        JSONObject json() throws JSONException {
            return new JSONObject().put("path",path).put("revision",revision).put("page",page).put("savedAt",savedAt);
        }
    }
    final LinkedHashMap<String,Stamp> records=new LinkedHashMap<>();
    void put(Stamp stamp) {
        if(!stamp.valid()) throw new IllegalArgumentException("无法识别笔迹版本");
        records.remove(stamp.path); records.put(stamp.path,stamp);
        while(records.size()>MAX)records.remove(records.keySet().iterator().next());
    }
    static ReceiptBook parse(String contents) throws JSONException {
        ReceiptBook book=new ReceiptBook();
        if(contents==null || contents.isEmpty())return book;
        JSONArray entries=new JSONObject(contents).getJSONArray("entries");
        for(int n=Math.max(0,entries.length()-MAX);n<entries.length();n++) {
            JSONObject e=entries.getJSONObject(n);
            book.put(new Stamp(e.getString("path"),e.getString("revision"),e.getInt("page"),e.getLong("savedAt")));
        }
        return book;
    }
    String payload() throws JSONException {
        JSONArray a=new JSONArray();
        for(Stamp s:records.values()) a.put(s.json());
        return new JSONObject().put("entries",a).toString();
    }
    String confirmations()throws JSONException {
        JSONArray a=new JSONArray();
        for(Stamp s:records.values())if(s.confirmed())a.put(s.json().put("confirmedAt",s.confirmedAt)
                .put("state",s.ready?"ready":"received"));
        return new JSONObject().put("entries",a).toString();
    }
    void accept(String receipts) throws JSONException {accept(receipts,null);}
    void accept(String receipts,LocalDigest digest) throws JSONException {
        if(receipts==null || receipts.isEmpty())return;
        JSONObject result=new JSONObject(receipts);
        JSONArray rows=result.getJSONArray("entries");
        for(int n=0;n<rows.length();n++) {
            JSONObject r=rows.optJSONObject(n);
            if(r==null)continue;
            Stamp s=records.get(r.optString("path"));
            if(s==null || !s.matches(r) || r.optLong("confirmedAt")<=0 || r.optLong("confirmedAt")<s.confirmedAt)continue;
            String status=r.optString("state");
            if(!status.equals("received")&&!status.equals("ready"))continue;
            s.confirmedAt=r.optLong("confirmedAt");s.ready=status.equals("ready");
            s.current=null;s.aligned=false;
        }
        // A newer/different file can be identical on both sides even when no
        // confirmation ever came back for the original save. Never cache this as a receipt.
        JSONArray current=result.optJSONArray("observations");
        if(current==null||digest==null)return;
        for(int i=0;i<Math.min(MAX,current.length());i++){
            JSONObject row=current.optJSONObject(i);
            if(row==null)continue;
            Stamp s=records.get(row.optString("path"));
            String revision=row.optString("current"),sha=row.optString("sha256");
            if(s==null||!s.matches(row)||s.revision.equals(revision)||
                    !revision.matches("[a-f0-9]{32}")||!sha.matches("[a-f0-9]{64}"))continue;
            s.current=revision;s.aligned=false;
            try{s.aligned=sha.equals(digest.read(s.path));}
            catch(Exception unreadable){/* An incomplete or missing file remains unverified. */}
        }
    }
    long latestSave(){
        long latest=0;
        for(Stamp stamp:records.values())latest=Math.max(latest,stamp.savedAt);
        return latest;
    }
    int aligned(){
        int n=0;for(Stamp s:records.values())if(s.aligned)n++;return n;
    }
    int different(){
        int n=0;for(Stamp s:records.values())if(s.current!=null&&!s.aligned)n++;return n;
    }
    int pending() {
        int total=0;
        for(Stamp r:records.values())if(!r.resolved())total++;
        return total;
    }
}
