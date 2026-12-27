package local.poyi.handnote;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** One fixed repository. Release data may identify an asset, never an arbitrary fetch URL. */
final class GitHubReleases {
    static final String REPO="666poyi666-collab/SuixinYiXie";
    static final String WEB="https://github.com/"+REPO+"/releases";
    static final String API="https://api.github.com/repos/"+REPO+"/releases";
    private static final String TRIPLET="[0-9]{1,4}\\.[0-9]{1,4}\\.[0-9]{1,4}";
    private static final Set<String> CDN=new HashSet<>(Arrays.asList(
        "release-assets.githubusercontent.com","objects.githubusercontent.com",
        "github-releases.githubusercontent.com","github-production-release-asset-2e65be.s3.amazonaws.com"));
    static final class Problem extends IOException {Problem(String text){super(text);}}
    static final class Offer {
        final UpdateRecord record;
        final long id;
        Offer(UpdateRecord r,long id){this.record=r;this.id=id;}
    }
    interface Source {
        byte[] read(String url,int limit)throws IOException;
    }
    static int compare(String a,String b){
        String[] l=a.split("\\."),r=b.split("\\.");
        for(int i=0;i<3;i++){
            int diff=Integer.compare(Integer.parseInt(l[i]),Integer.parseInt(r[i]));
            if(diff!=0)return diff;
        }
        return 0;
    }
    static String asset(long id)throws Problem{
        if(id<=0)throw new Problem("发布附件编号异常。");
        return API+"/assets/"+id;
    }
    private static JSONObject one(JSONArray assets,String name)throws JSONException,Problem{
        JSONObject result=null;
        for(int i=0;i<assets.length();i++){
            JSONObject file=assets.getJSONObject(i);
            if(!name.equals(file.getString("name")))continue;
            if(result!=null||!"uploaded".equals(file.optString("state"))||file.getLong("id")<=0)
                throw new Problem("GitHub 发布附件重复或未上传完成。");
            result=file;
        }
        if(result==null)throw new Problem("该版缺少 "+name+"，请在 GitHub 发布页核对。");
        return result;
    }
    private static String sha(byte[] raw)throws IOException{
        try{
            StringBuilder result=new StringBuilder("sha256:");
            for(byte b:MessageDigest.getInstance("SHA-256").digest(raw))
                result.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
            return result.toString();
        }catch(Exception e){throw new Problem("无法核对清单。");}
    }
    static Offer check(Source source,String app,String version,long installed)throws IOException{
        try{
            JSONArray releases=new JSONArray(new String(source.read(API+"?per_page=50",2*1024*1024),StandardCharsets.UTF_8));
            JSONObject best=null;
            String newest=version;
            if(!newest.matches(TRIPLET))throw new Problem("本机版本无法比较。");
            for(int i=0;i<releases.length();i++){
                JSONObject r=releases.getJSONObject(i);
                String tag=r.optString("tag_name","");
                if(r.optBoolean("draft",true)||!tag.matches("v"+TRIPLET))continue;
                if(compare(tag.substring(1),newest)>0){newest=tag.substring(1);best=r;}
            }
            if(best==null)return null;
            JSONArray files=best.getJSONArray("assets");
            JSONObject index=one(files,UpdateRecord.INDEX);
            JSONObject apk=one(files,"SuixinYiXie-"+newest+".apk");
            if(index.getLong("size")<1||index.getLong("size")>12288)throw new Problem("发布清单大小异常。");
            byte[] raw=source.read(asset(index.getLong("id")),12288);
            if(raw.length!=index.getLong("size")||!sha(raw).equals(index.getString("digest")))
                throw new Problem("GitHub 版本清单校验失败。");
            UpdateRecord record=new UpdateRecord(new String(raw,StandardCharsets.UTF_8),app);
            if(!record.name.equals(newest)||!record.newerThan(installed)
                  ||best.getBoolean("prerelease")!="preview".equals(record.channel)
                  ||record.size!=apk.getLong("size")||!("sha256:"+record.digest).equals(apk.getString("digest")))
                throw new Problem("标签、版本清单与 APK 不一致，已停止更新。");
            return new Offer(record,apk.getLong("id"));
        }catch(JSONException e){throw new Problem("GitHub 返回的版本信息不完整。");}
    }
    static boolean approvedCDN(URL u){
        return "https".equals(u.getProtocol())&&(u.getPort()==-1||u.getPort()==443)
                &&u.getUserInfo()==null&&u.getRef()==null&&CDN.contains(u.getHost().toLowerCase(Locale.ROOT));
    }
    static Problem response(int status,boolean limited){
        if(status==401)return new Problem("GitHub 授权无效或已过期，请重新连接。");
        if(status==429||status==403&&limited)return new Problem("GitHub 请求已达上限，稍后再试。");
        if(status==403||status==404)return new Problem("无法读取私有发布。请核对仓库选择、只读权限及附件是否仍在。");
        return new Problem("GitHub 暂不可用（"+status+"），请稍后重试。");
    }
    interface Connection { HttpsURLConnection open(URL url)throws IOException; }
    static final class Client implements Source {
        private final String token;
        private final Connection factory;
        private volatile HttpsURLConnection current;
        private volatile boolean stopped;
        Client(String token){this(token,url->(HttpsURLConnection)url.openConnection());}
        Client(String token,Connection factory){this.token=token;this.factory=factory;}
        void stop(){stopped=true;HttpsURLConnection c=current;if(c!=null)c.disconnect();}
        private interface Reader {void process(InputStream in)throws IOException;}
        private void fetch(String endpoint,int limit,Reader reader)throws IOException{
            boolean list=endpoint.equals(API+"?per_page=50");
            if(!list&&!endpoint.matches(java.util.regex.Pattern.quote(API)+"/assets/[1-9][0-9]*"))
                throw new Problem("更新地址异常。");
            URL u=new URL(endpoint);
            for(int step=0;step<4;step++){
                if(stopped)throw new InterruptedIOException();
                HttpsURLConnection c=factory.open(u);current=c;
                try{
                    c.setInstanceFollowRedirects(false);c.setUseCaches(false);
                    c.setConnectTimeout(12000);c.setReadTimeout(30000);
                    c.setRequestProperty("User-Agent","SuixinYiXie-Android");
                    c.setRequestProperty("Accept-Encoding","identity");
                    if(step==0){
                        c.setRequestProperty("Accept",list?"application/vnd.github+json":"application/octet-stream");
                        c.setRequestProperty("Authorization","Bearer "+token);
                    }
                    int status=c.getResponseCode();
                    if(!list&&(status==301||status==302||status==303||status==307||status==308)){
                        String to=c.getHeaderField("Location");
                        if(to==null||!approvedCDN(u=new URL(to)))throw new Problem("下载跳转地址未通过检查。");
                        continue;
                    }
                    if(status!=200)throw response(status,"0".equals(c.getHeaderField("X-RateLimit-Remaining")));
                    if(c.getContentLengthLong()>limit)throw new Problem("下载内容超过预期大小。");
                    try(InputStream stream=c.getInputStream()){reader.process(stream);}
                    return;
                }finally{c.disconnect();current=null;}
            }
            throw new Problem("下载跳转次数过多，请稍后再试。");
        }
        public byte[] read(String endpoint,int limit)throws IOException{
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            fetch(endpoint,limit,in->{
                byte[] buffer=new byte[8192];int n;
                while((n=in.read(buffer))!=-1){
                    if(stopped)throw new InterruptedIOException();
                    if(n>limit-bytes.size())throw new Problem("版本信息超过大小限制。");
                    bytes.write(buffer,0,n);
                }
            });
            return bytes.toByteArray();
        }
        void download(Offer offer,OutputStream out)throws IOException{
            fetch(asset(offer.id),offer.record.size,in->offer.record.copyAndVerify(in,out));
        }
    }
}
