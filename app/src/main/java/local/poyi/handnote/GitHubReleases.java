package local.poyi.handnote;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;

/** One fixed repository. Release data may identify an asset, never an arbitrary fetch URL. */
final class GitHubReleases {
    static final String REPO="666poyi666-collab/SuixinYiXie";
    static final String WEB="https://github.com/"+REPO+"/releases";
    static final String FEED=WEB+".atom";
    private static final String TRIPLET="[0-9]{1,4}\\.[0-9]{1,4}\\.[0-9]{1,4}";
    private static final Set<String> CDN=new HashSet<>(Arrays.asList(
        "release-assets.githubusercontent.com","objects.githubusercontent.com",
        "github-releases.githubusercontent.com","github-production-release-asset-2e65be.s3.amazonaws.com"));
    static final class Problem extends IOException {Problem(String text){super(text);}}
    static final class Offer {
        final UpdateRecord record;
        Offer(UpdateRecord r){this.record=r;}
        String apk(){return WEB+"/download/v"+record.name+"/SuixinYiXie-"+record.name+".apk";}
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
    static String manifest(String version){
        return WEB+"/download/v"+version+"/"+UpdateRecord.INDEX;
    }
    private static final String ATOM="http://www.w3.org/2005/Atom";
    // Public GitHub release feed includes prereleases. Only trust a numeric tag on
    // a direct entry link. The caller builds both URLs from constants, never from XML.
    static String newest(byte[] raw)throws IOException{
        String xml=new String(raw,StandardCharsets.UTF_8);
        if(xml.contains("<!DOCTYPE")||xml.contains("<!ENTITY"))
            throw new Problem("版本订阅格式异常。");
        String best=null;
        try{
            DocumentBuilderFactory factory=DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);factory.setExpandEntityReferences(false);
            javax.xml.parsers.DocumentBuilder parser=factory.newDocumentBuilder();
            parser.setEntityResolver((id,url)->{throw new org.xml.sax.SAXException("external reference");});
            Element root=parser.parse(new org.xml.sax.InputSource(new StringReader(xml))).getDocumentElement();
            if(!atom(root,"feed"))throw new Problem("GitHub 发布列表格式异常。");
            String prefix=WEB+"/tag/v";
            for(Node entry=root.getFirstChild();entry!=null;entry=entry.getNextSibling()){
                if(!atom(entry,"entry"))continue;
                for(Node child=entry.getFirstChild();child!=null;child=child.getNextSibling()){
                    if(!atom(child,"link"))continue;
                    Element link=(Element)child;
                    if(!"alternate".equals(link.getAttribute("rel")))continue;
                    String href=link.getAttribute("href");
                    if(!href.startsWith(prefix))continue;
                    String name=href.substring(prefix.length());
                    if(name.matches(TRIPLET)&&(best==null||compare(name,best)>0))best=name;
                }
            }
        }catch(Problem e){throw e;}
        catch(Exception e){throw new Problem("无法读取 GitHub 发布列表，请稍后重试。");}
        if(best==null)throw new Problem("未找到可识别的公开版本，请查看 GitHub 发布页。");
        return best;
    }
    private static boolean atom(Node node,String local){
        return node.getNodeType()==Node.ELEMENT_NODE&&ATOM.equals(node.getNamespaceURI())&&local.equals(node.getLocalName());
    }
    static Offer check(Source source,String app,String version,long installed)throws IOException{
        if(!version.matches(TRIPLET))throw new Problem("本机版本无法比较。");
        String best=newest(source.read(FEED,1024*1024));
        if(compare(best,version)<=0)return null;
        UpdateRecord record=new UpdateRecord(new String(source.read(manifest(best),12288),StandardCharsets.UTF_8),app);
        if(!best.equals(record.name)||!record.newerThan(installed))
            throw new Problem("发布标签、版本名或版本号不一致，已停止更新。");
        return new Offer(record);
    }
    private static boolean validDownload(String endpoint){
        String prefix=WEB+"/download/v";
        if(!endpoint.startsWith(prefix))return false;
        int slash=endpoint.indexOf('/',prefix.length());
        if(slash<0)return false;
        String v=endpoint.substring(prefix.length(),slash);
        if(!v.matches(TRIPLET))return false;
        String file=endpoint.substring(slash+1);
        return file.equals(UpdateRecord.INDEX)||file.equals("SuixinYiXie-"+v+".apk");
    }
    static boolean approvedCDN(URL u){
        return "https".equals(u.getProtocol())&&(u.getPort()==-1||u.getPort()==443)
                &&u.getUserInfo()==null&&u.getRef()==null&&CDN.contains(u.getHost().toLowerCase(Locale.ROOT));
    }
    static Problem response(int status){
        if(status==429)return new Problem("GitHub 暂时限制请求，请稍后再试。");
        if(status==404)return new Problem("暂时找不到版本附件，请查看 GitHub 发布页。");
        if(status==401||status==403)return new Problem("无法访问公开下载，请检查网络或稍后重试。");
        return new Problem("GitHub 暂不可用（"+status+"），请稍后重试。");
    }
    interface Connection { HttpsURLConnection open(URL url)throws IOException; }
    static final class Client implements Source {
        private final Connection factory;
        private volatile HttpsURLConnection current;
        private volatile boolean stopped;
        Client(){this(url->(HttpsURLConnection)url.openConnection());}
        Client(Connection factory){this.factory=factory;}
        void stop(){stopped=true;HttpsURLConnection c=current;if(c!=null)c.disconnect();}
        private interface Reader {void process(InputStream in)throws IOException;}
        private void fetch(String endpoint,int limit,Reader reader)throws IOException{
            boolean list=endpoint.equals(FEED);
            if(!list&&!validDownload(endpoint))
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
                    c.setRequestProperty("Accept",list?"application/atom+xml":"application/octet-stream");
                    int status=c.getResponseCode();
                    if(!list&&(status==301||status==302||status==303||status==307||status==308)){
                        String to=c.getHeaderField("Location");
                        if(to==null||!approvedCDN(u=new URL(to)))throw new Problem("下载跳转地址未通过检查。");
                        continue;
                    }
                    if(status!=200)throw response(status);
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
            fetch(offer.apk(),offer.record.size,in->offer.record.copyAndVerify(in,out));
        }
    }
}
