package local.poyi.handnote;

import android.content.*;
import android.net.Uri;
import com.google.gson.Gson;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Private history for one grant. A scan never moves, rewrites or removes a user's files. */
final class ShelfTracker {
    static File localFolder(Context context,Uri tree,String parent,String name){
        return new File(context.getNoBackupFilesDir(), java.util.UUID.nameUUIDFromBytes(
                (tree + "/" + parent + "/" + name).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString());
    }

    private final SharedPreferences cache;
    private final Context app;
    private final Uri tree;
    private final Gson gson=new Gson();
    private final ShelfHistory history;
    private final Map<String,String> hashes=new HashMap<>();
    private final List<PdfEntry> seed=new ArrayList<>();
    private final Set<String> drafts=new HashSet<>();
    private final Set<String> inks;
    private final List<PdfEntry> books;
    ShelfHistory.Result result;
    volatile int remaining;
    volatile String failure="";
    ShelfTracker(Context context,Uri uri,List<PdfEntry> entries,Map<String,Uri> sidecars) throws IOException {
        app=context.getApplicationContext();tree=uri;inks=sidecars.keySet();books=entries;
        cache=app.getSharedPreferences("shelf-"+UUID.nameUUIDFromBytes(uri.toString().getBytes("UTF-8")),0);
        String json=cache.getString("history",null);
        history=json==null?new ShelfHistory():gson.fromJson(json,ShelfHistory.class);
        Set<String> live=new HashSet<>();
        for(PdfEntry e:entries)live.add(e.path);
        Set<Long> gone=new HashSet<>();
        for(ShelfHistory.Mark m:history.marks.values())if(!live.contains(m.path)){
            gone.add(m.size);
            if(m.parent!=null){
                String name=m.path.substring(m.path.lastIndexOf('/')+1);
                String[] pending=localFolder(app,tree,m.parent,name).list((dir,file)->file.startsWith("draft-"));
                if(pending!=null&&pending.length>0)drafts.add(m.path);
            }
        }
        for(PdfEntry e:entries){
            ShelfHistory.Mark old=history.marks.get(e.path);
            if(old!=null&&old.matches(e)&&old.hash!=null)hashes.put(e.path,old.hash);
            else if(gone.contains(e.bytes)||old!=null&&old.hash!=null)hashes.put(e.path,digest(e,()->true));
            else seed.add(e);
        }
        remaining=seed.size();
        seed.sort(Comparator.comparingInt(e->inks.contains(e.path)?0:1));
        Set<String> mismatch=new HashSet<>();
        for(ShelfHistory.Mark old:history.marks.values()){
            if(old.hash==null||live.contains(old.path)||!inks.contains(old.path))continue;
            for(PdfEntry e:entries)if(old.hash.equals(hashes.get(e.path))&&inks.contains(e.path)
                    &&!history.marks.containsKey(e.path)){
                if(!Arrays.equals(sidecar(sidecars.get(old.path)),sidecar(sidecars.get(e.path))))
                    mismatch.add(e.path);
            }
        }
        result=history.reconcile(books,hashes,inks,drafts,mismatch);
    }
    private byte[] sidecar(Uri address)throws IOException{
        MessageDigest sha;
        try{sha=MessageDigest.getInstance("SHA-256");}
        catch(Exception e){throw new IOException(e);}
        try(InputStream in=app.getContentResolver().openInputStream(address)){
            if(in==null)throw new IOException("笔迹暂不可读");
            byte[] block=new byte[65536];int n;
            while((n=in.read(block))!=-1)sha.update(block,0,n);
        }
        return sha.digest();
    }
    private String digest(PdfEntry e,BooleanSupplier proceed)throws IOException{
        if(e.bytes<=0)return null;
        MessageDigest sha;
        try{sha=MessageDigest.getInstance("SHA-256");}
        catch(Exception bad){throw new IOException(bad);}
        long size=0;
        try(InputStream in=app.getContentResolver().openInputStream(e.uri)){
            if(in==null)throw new IOException("无法核对 PDF");
            byte[] buf=new byte[128*1024];int n;
            while((n=in.read(buf))!=-1){
                if(!proceed.getAsBoolean())return null;
                sha.update(buf,0,n);size+=n;
            }
        }
        if(size!=e.bytes)throw new IOException("PDF 正在变化");
        return Base64.getEncoder().encodeToString(sha.digest());
    }
    void store(){
        cache.edit().putString("history",gson.toJson(history)).apply();
    }
    // Called by a dedicated low-priority worker. Only the UI installs completed baselines.
    void prepare(BooleanSupplier proceed,java.util.function.BiConsumer<PdfEntry,String> accept){
        failure="";
        for(PdfEntry book:seed){
            if(!proceed.getAsBoolean())return;
            ShelfHistory.Mark current=history.marks.get(book.path);
            if(current!=null&&current.hash!=null)continue;
            try{
                String sha=digest(book,proceed);
                if(sha!=null)accept.accept(book,sha);
                else if(proceed.getAsBoolean())failure="部分讲义缺少大小信息，移动前请核对";
            }catch(Exception unavailable){failure="部分讲义仍在传输，稍后再核对";}
        }
    }
    void accept(PdfEntry e,String hash){
        ShelfHistory.Mark m=history.marks.get(e.path);
        if(m!=null&&m.id.equals(e.id)&&m.hash==null){
            m.hash=hash;remaining--;
            for(ShelfHistory.Mark existing:history.marks.values())if(m!=existing&&hash.equals(existing.hash))
                m.ambiguous=existing.ambiguous=true;
        }
    }
    void saved(String path){
        ShelfHistory.Mark m=history.marks.get(path);
        if(m!=null&&!m.ink){m.ink=true;store();}
    }
    void restore(SharedPreferences prefs){
        SharedPreferences.Editor editor=prefs.edit();
        for(Map.Entry<String,String> pair:result.movedIds.entrySet()){
            String a=pair.getKey(),b=pair.getValue();
            if(prefs.contains("annot:"+a))editor.putInt("annot:"+b,prefs.getInt("annot:"+a,0));
            if(prefs.contains("star:"+a))editor.putBoolean("star:"+b,prefs.getBoolean("star:"+a,false));
            if(prefs.contains("at:"+a))editor.putLong("at:"+b,prefs.getLong("at:"+a,0));
            if(prefs.contains("total:"+a))editor.putInt("total:"+b,prefs.getInt("total:"+a,0));
            if(prefs.contains("page:"+a))editor.putInt("page:"+b,prefs.getInt("page:"+a,0));
            if(a.equals(prefs.getString("lastId","")))editor.putString("lastId",b);
        }
        editor.apply();
    }
}
