package local.poyi.handnote;

import org.json.*;
import java.util.UUID;

/** A round trip through Syncthing and desktop Obsidian, independent of any particular PDF. */
final class LinkCheck {
    static final long TIMEOUT=90_000L;
    final String request;
    final long sentAt,confirmedAt,seenAt;
    final boolean ready;
    private LinkCheck(String request,long sentAt,long confirmedAt,long seenAt,boolean ready){
        this.request=request;this.sentAt=sentAt;this.confirmedAt=confirmedAt;this.seenAt=seenAt;this.ready=ready;
    }
    static LinkCheck start(long time){
        return new LinkCheck(UUID.randomUUID().toString().replace("-",""),time,0,0,false);
    }
    boolean replied(){return confirmedAt>0&&seenAt>0;}
    boolean waiting(long now){return !replied()&&now>=sentAt&&now-sentAt<TIMEOUT;}
    String request() throws JSONException {
        return new JSONObject().put("schema",1).put("request",request).put("sentAt",sentAt).toString();
    }
    String encode()throws JSONException{
        return new JSONObject(request()).put("confirmedAt",confirmedAt).put("seenAt",seenAt).put("ready",ready).toString();
    }
    static LinkCheck restore(String raw) {
        if(raw!=null)try {
            JSONObject o=new JSONObject(raw);
            if(o.optInt("schema")==1 && o.optString("request").matches("[a-f0-9]{32}") && o.optLong("sentAt")>0)
                return new LinkCheck(o.optString("request"),o.optLong("sentAt"),o.optLong("confirmedAt"),o.optLong("seenAt"),o.optBoolean("ready"));
        }catch(JSONException ignored){}
        return null;
    }
    LinkCheck accept(String raw,long now) {
        if(raw!=null&&!replied())try {
            JSONObject o=new JSONObject(raw);
            long confirmed=o.optLong("confirmedAt");
            String state=o.optString("state");
            if(o.optInt("schema")==1 && request.equals(o.optString("request")) && sentAt==o.optLong("sentAt")
                    && confirmed>0 && Math.abs((double)confirmed-sentAt)<=600000 && (state.equals("ready")||state.equals("received")))
                return new LinkCheck(request,sentAt,confirmed,now,state.equals("ready"));
        }catch(JSONException ignored){}
        return this;
    }
}
