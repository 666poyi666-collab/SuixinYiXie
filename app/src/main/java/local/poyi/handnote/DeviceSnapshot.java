package local.poyi.handnote;

import java.util.*;
import org.json.*;

/** The PC can only describe its last observation, even for a tablet that is now offline. */
final class DeviceSnapshot {
    static final long FRESH=180_000L;
    static final String[] KEYS={"pc","huawei","lenovo"}, NAMES={"电脑","华为","联想"};
    final long at;
    final Device[] rows=new Device[3];
    private final Map<String,Integer> events=new HashMap<>();
    private DeviceSnapshot(long at){this.at=at;}
    boolean stale(long now){return at>now+30_000||now-at>FRESH;}
    boolean predates(long savedAt){return at<savedAt;}
    static int device(String brand,String manufacturer){
        String name=(brand+" "+manufacturer).toLowerCase(Locale.ROOT);
        if(name.contains("huawei"))return 1;
        if(name.contains("lenovo"))return 2;
        return -1;
    }
    static final class Device {
        final String state;
        final int pdf,ink,study,other,cache;
        final long seen;
        Device(JSONObject json) throws JSONException {
            state=json.getString("state");
            if(!Arrays.asList("online","offline","paused","error","unknown","busy").contains(state))
                throw new JSONException("unknown device state");
            seen=json.getLong("seen");
            if(seen<0)throw new JSONException("invalid time");
            JSONObject q=json.optJSONObject("queue");
            pdf=value(q,"pdf");ink=value(q,"ink");study=value(q,"study");
            other=value(q,"other");cache=value(q,"cache");
        }
        private static int value(JSONObject data,String key)throws JSONException{
            if(data==null)return -1;
            Object value=data.get(key);
            if(!(value instanceof Integer)||((Integer)value)<0||((Integer)value)>20000)
                throw new JSONException("invalid queue");
            return (Integer)value;
        }
        int outstanding(){return ink<0?-1:pdf+ink+study;}
        String label(boolean stale){
            if(stale)return "待刷新";
            switch(state){
                case "error":return "需检查";
                case "paused":return "已暂停";
                case "offline":return "离线";
                case "unknown":return "未确认";
                case "busy":return "核对中";
                default:return outstanding()<0?"待核对":outstanding()>0?"待接收":"无待收";
            }
        }
        String detail(){
            if(outstanding()<0)return "暂时没有文件清单";
            if(outstanding()==0)return "讲义、笔迹和学习进度无待收项";
            List<String> parts=new ArrayList<>();
            if(pdf>0)parts.add("讲义 "+pdf);
            if(ink>0)parts.add("笔迹 "+ink);
            if(study>0)parts.add("学习进度 "+study);
            return "待收  "+String.join("  ·  ",parts);
        }
    }
    static DeviceSnapshot parse(String raw){
        if(raw==null||raw.length()>16384)return null;
        try{
            JSONObject json=new JSONObject(raw);
            if(json.getInt("schema")!=1||json.getLong("at")<=0)return null;
            DeviceSnapshot result=new DeviceSnapshot(json.getLong("at"));
            for(int i=0;i<KEYS.length;i++)result.rows[i]=new Device(json.getJSONObject(KEYS[i]));
            JSONArray events=json.optJSONArray("events");
            if(events!=null)for(int j=0;j<Math.min(events.length(),8);j++){
                JSONObject e=events.getJSONObject(j);
                String id=e.getString("digest");
                if(!id.matches("[a-f0-9]{64}")||result.events.containsKey(id))return null;
                int mask=1;
                for(int k=1;k<3;k++)if(Boolean.TRUE.equals(e.opt(KEYS[k])))mask|=1<<k;
                result.events.put(id,mask);
            }
            return result;
        }catch(JSONException|RuntimeException e){return null;}
    }
    String arrivals(String digest){
        int value=events.getOrDefault(digest,0);
        ArrayList<String> known=new ArrayList<>();
        for(int i=0;i<3;i++)if((value&(1<<i))!=0)known.add(NAMES[i]);
        return known.isEmpty()?"":String.join("、",known);
    }
    String hint(long now,long savedAt){
        if(!stale(now)&&predates(savedAt))return "等新报告";
        return hint(now);
    }
    String hint(long now){
        if(stale(now))return "状态待刷新";
        for(int i=0;i<3;i++)if(rows[i].outstanding()>0)
            return NAMES[i]+"待收 "+rows[i].outstanding();
        for(int i=0;i<3;i++)if(!rows[i].state.equals("online")||rows[i].outstanding()<0)
            return NAMES[i]+rows[i].label(false);
        return "报告无待收";
    }
}
