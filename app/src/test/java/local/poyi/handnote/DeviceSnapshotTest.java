package local.poyi.handnote;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;
public class DeviceSnapshotTest {
    static final long NOW=1798454933023L;
    private JSONObject device(String status,int pdf,int ink,int progress,int cache)throws JSONException{
        return new JSONObject().put("state",status).put("seen",NOW-1000)
                .put("queue",new JSONObject().put("pdf",pdf).put("ink",ink)
                .put("study",progress).put("other",21).put("cache",cache));
    }
    private JSONObject sample()throws JSONException{
        return new JSONObject().put("schema",1).put("at",NOW)
                .put("pc",device("online",0,0,0,0)).put("huawei",device("online",0,0,0,0))
                .put("lenovo",device("offline",1,2,1,5047));
    }
    @Test public void excludesCacheAndNeverTreatsOfflineAsConfirmed()throws Exception{
        JSONObject json=sample();
        DeviceSnapshot report=DeviceSnapshot.parse(json.toString());
        assertEquals(4,report.rows[2].outstanding());assertEquals("离线",report.rows[2].label(false));
        assertEquals("联想待收 4",report.hint(NOW));
        assertEquals("状态待刷新",report.hint(NOW+180001));
        assertEquals("状态待刷新",report.hint(NOW-31000));
        json.put("lenovo",device("offline",0,0,0,5047));
        assertEquals("联想离线",DeviceSnapshot.parse(json.toString()).hint(NOW));
        json.put("lenovo",device("online",0,0,0,5047));
        assertEquals("三端已对齐",DeviceSnapshot.parse(json.toString()).hint(NOW));
        json.getJSONObject("lenovo").put("queue",JSONObject.NULL);
        assertEquals("联想待核对",DeviceSnapshot.parse(json.toString()).hint(NOW));
    }
    @Test public void malformedOrPartialSnapshotsCannotTurnGreen()throws Exception{
        assertNull(DeviceSnapshot.parse(null));assertNull(DeviceSnapshot.parse("{"));
        assertNull(DeviceSnapshot.parse(sample().put("schema",2).toString()));
        assertNull(DeviceSnapshot.parse(sample().put("pc",JSONObject.NULL).toString()));
        assertNull(DeviceSnapshot.parse(sample().put("lenovo",device("online",0,-1,0,0)).toString()));
        assertNull(DeviceSnapshot.parse(sample().put("lenovo",device("strange",0,0,0,0)).toString()));
    }
    @Test public void exactSubmissionReportsStaySeparateFromGrades()throws Exception{
        String hash=String.format("%064x",33);
        JSONObject item=new JSONObject().put("digest",hash).put("huawei",true).put("lenovo",false);
        JSONObject json=sample().put("events",new JSONArray().put(item));
        DeviceSnapshot report=DeviceSnapshot.parse(json.toString());
        assertEquals("电脑、华为",report.arrivals(hash));
        assertEquals("",report.arrivals(String.format("%064x",34)));
        assertEquals(1,DeviceSnapshot.device("HONOR","HUAWEI"));
        assertEquals(2,DeviceSnapshot.device("Lenovo","Lenovo"));
        assertEquals(-1,DeviceSnapshot.device("Other","Other"));
    }
}
