package local.poyi.handnote;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** A private, rebuildable JPEG cache. Stored names never include the document title or URI.
 * All indexing, reads and writes run on the preview worker. */
final class CoverStore {
    interface Encoder { boolean write(OutputStream out) throws IOException; }
    private static final long MAX_ENTRY=2L*1024*1024;
    private final File dir;
    private final long limit;
    private long used;
    private boolean indexed;
    private final LinkedHashMap<String,Long> files=new LinkedHashMap<>(64,.75f,true);

    CoverStore(File dir,long limit) { this.dir=dir; this.limit=limit; }

    static String key(String uri,long modified,long bytes,int page) {
        return (modified>0?"2/300/":"scan/300/")+page+"/"+modified+"/"+bytes+"/"+uri;
    }
    static boolean transientKey(String key) {
        return key.startsWith("scan/");
    }
    static String fileName(String key) {
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            StringBuilder result=new StringBuilder();
            for(byte b:digest) result.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
            return result+".jpg";
        } catch(NoSuchAlgorithmException impossible) {throw new AssertionError(impossible);}
    }

    private void index() {
        if(indexed)return;
        File[] items=dir.listFiles();
        if(items!=null) {
            TreeMap<Long,List<File>> sorted=new TreeMap<>();
            for(File f:items) {
                String n=f.getName();
                if(n.endsWith(".part")) { f.delete();continue; }
                if(n.length()!=68||!n.endsWith(".jpg")||!f.isFile())continue;
                long size=f.length();
                if(size<=0||size>MAX_ENTRY){f.delete();continue;}
                sorted.computeIfAbsent(f.lastModified(),t->new ArrayList<>()).add(f);
            }
            for(List<File> group:sorted.values()) for(File f:group) {
                long size=f.length();
                used+=size;files.put(f.getName(),size);
            }
        }
        indexed=true;
        trim();
    }
    private void trim() {
        Iterator<Map.Entry<String,Long>> it=files.entrySet().iterator();
        while(used>limit && it.hasNext()){
            Map.Entry<String,Long> item=it.next();
            File file=new File(dir,item.getKey());
            if(file.delete()||!file.exists()) {used-=item.getValue();it.remove();}
        }
    }
    File find(String key) {
        index();
        String name=fileName(key);
        Long size=files.get(name);
        if(size==null)return null;
        File file=new File(dir,name);
        if(file.length()!=size) {remove(key);return null;}
        long now=System.currentTimeMillis();
        if(now-file.lastModified()>300000) file.setLastModified(now);
        return file;
    }
    void remove(String key) {
        index();
        String name=fileName(key);
        Long size=files.remove(name);
        if(size!=null){used-=size;new File(dir,name).delete();}
    }
    boolean save(String key,Encoder encoder) {
        index();
        if(!dir.isDirectory()&&!dir.mkdirs())return false;
        String name=fileName(key);
        File file=new File(dir,name);
        File temp=new File(dir,name+".part");
        try {
            try(OutputStream out=new BufferedOutputStream(new FileOutputStream(temp))) {
                if(!encoder.write(out))return false;
            }
            long size=temp.length();
            if(size<=0||size>Math.min(limit,MAX_ENTRY))return false;
            Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
            Long old=files.put(name,size);
            used+=size-(old==null?0:old);
            trim();
            return true;
        } catch(IOException|SecurityException e) {return false;}
        finally {temp.delete();}
    }
    void clear() {
        index();
        for(String name:files.keySet())new File(dir,name).delete();
        used=0;files.clear();indexed=false;
    }
    long bytes() {index();return used;}
    int count() {index();return files.size();}
}
