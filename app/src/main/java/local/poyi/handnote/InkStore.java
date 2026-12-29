package local.poyi.handnote;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Collections;
import java.util.HashSet;

/** One immutable document address. All calls run on the serial storage worker. */
final class InkStore {
    private static final byte[] EMPTY = "{\"version\":3,\"pages\":{},\"saved\":{}}".getBytes(StandardCharsets.UTF_8);
    private final ContentResolver resolver;
    private final Uri tree;
    private final String parent, name;
    private final File directory;
    // Only the serial storage worker touches the source index or writes the vault.
    private InkDirectory indexed;
    private byte[] indexDigest;
    private long documentSize=-1,documentTime=-1;
    private Uri indexedUri;
    private InkSource indexedSource;
    private volatile Boolean legacy;
    boolean readOnly(){return Boolean.TRUE.equals(legacy);}
    private final HashMap<Integer,Long> draftVersions=new HashMap<>();

    InkStore(Context context, Uri tree, String parent, String name) {
        this.resolver = context.getContentResolver();
        this.tree = tree;
        this.parent = parent;
        this.name = name + ".ink.json";
        this.directory=ShelfTracker.localFolder(context,tree,parent,name);
    }
    static final class Page {
        final JSONArray base, strokes;
        final boolean existed;
        final byte[] fingerprint;
        final InkSource source;
        final String revision;
        Page(JSONArray base,JSONArray strokes,boolean existed,byte[] fingerprint,InkSource source,String revision){
            this.base=base;this.strokes=strokes;this.existed=existed;this.fingerprint=fingerprint;
            this.source=source;this.revision=revision;
        }
        Page edit(JSONArray next){return new Page(base,next,existed,fingerprint,source,revision);}
        Page savedAs(JSONArray clean,JSONArray next){return new Page(clean,next,true,fingerprint,source,revision);}
        boolean clean(){return base==strokes;}
    }

    private PdfEntry expectedBook;
    void bind(PdfEntry expected){expectedBook=expected;}
    private Uri locate() throws IOException {
        documentTime=documentSize=-1;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
        try (Cursor cursor = resolver.query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
            if (cursor == null || cursor.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING))
                throw new IOException("目录尚未就绪");
            Uri found = null;
            boolean foundPdf=false;
            while (cursor.moveToNext()){
                if(expectedBook!=null&&expectedBook.name.equals(cursor.getString(1))){
                    if(foundPdf||!expectedBook.id.equals(cursor.getString(0))||
                       expectedBook.bytes>0&&expectedBook.bytes!=cursor.getLong(2)||
                       expectedBook.modified>0&&expectedBook.modified!=cursor.getLong(3))
                        throw new IOException("讲义已经变化，请返回书库核对后再写");
                    foundPdf=true;
                }
                if(!name.equals(cursor.getString(1)))continue;
                if (found != null) throw new IOException("检测到同名笔迹文件");
                documentSize=cursor.isNull(2)?-1:cursor.getLong(2);
                documentTime=cursor.isNull(3)?-1:cursor.getLong(3);
                found = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
            }
            if(expectedBook!=null&&!foundPdf)throw new IOException("讲义已经移动，暂停写回，草稿保留在本机");
            if(expectedBook!=null&&expectedBook.hadInk&&found==null)
                throw new IOException("原笔迹暂未到达，暂停写回");
            if(expectedBook!=null&&found!=null)expectedBook.hadInk=true;
            return found;
        }
    }

    private InputStream open(Uri uri) throws IOException {
        InputStream in = resolver.openInputStream(uri);
        if (in == null) throw new IOException("无法读取笔迹");
        return in;
    }

    private AtomicFile draft(int page) {
        return new AtomicFile(new File(directory, "draft-" + page + ".json"));
    }

    private static byte[] digest(byte[] input)throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(input);
    }

    private static byte[] bounded(InputStream source,int size)throws IOException {
        try(InputStream in=source) {
            byte[] data=new byte[size];
            int offset=0;
            while(offset<size) {
                int n=in.read(data,offset,size-offset);
                if(n<0)throw new IOException("笔迹文件正在变化，请稍后重试");
                offset+=n;
            }
            if(in.read()!=-1)throw new IOException("笔迹文件正在变化，请稍后重试");
            return data;
        }
    }

    private InkSource source(Uri uri)throws IOException{
        return new InkSource(uri==null?null:uri.toString(),documentSize,documentTime,uri==null?null:open(uri));
    }

    private void remember(Uri uri,InkDirectory table,byte[] hash,InkSource source){
        indexedUri=uri;indexed=table;indexDigest=hash;indexedSource=source;
    }
    private InkDirectory directory(byte[] raw)throws Exception {
        try {return InkDirectory.open(raw);}
        catch(IOException unsupported) {
            // Only the official strict reader can decide whether a non-indexable document is valid.
            InkPage.read(new ByteArrayInputStream(raw),0);return null;
        }
    }
    // Runs only on the serial storage executor. No journal, save, or draft recovery
    // in this path. Reject a moving/incomplete source before publishing any page.
    Map<Integer,Page> refresh(Map<Integer,Page> resident,boolean force)throws Exception{
        Uri uri=locate();
        InkSource next=source(uri);
        HashSet<Integer> wanted=new HashSet<>();
        for(Map.Entry<Integer,Page> e:resident.entrySet()){
            Page old=e.getValue();
            if(old!=null&&!old.clean())continue;
            if(uri==null&&old!=null&&old.existed)throw new IOException("原笔迹暂未到达");
            if(force||old==null||!next.same(old.source))wanted.add(e.getKey());
        }
        if(wanted.isEmpty())return Collections.emptyMap();
        InkDirectory table=null;
        InkPage.Batch batch=null;
        byte[] hash=null;
        if(uri!=null){
            if(documentSize>0&&documentSize<=InkDirectory.LIMIT){
                if(!force&&indexed!=null&&uri.equals(indexedUri)&&next.same(indexedSource)){
                    table=indexed;hash=indexDigest;
                }else{
                    byte[] raw=bounded(open(uri),(int)documentSize);
                    try{table=InkDirectory.open(raw);hash=digest(raw);}
                    catch(IOException unsupported){
                        batch=InkPage.readForDisplay(new ByteArrayInputStream(raw),wanted);
                    }
                }
            }
            if(table==null&&batch==null)batch=InkPage.readForDisplay(open(uri),wanted);
        }
        String revision=table!=null?table.revision():batch!=null?batch.revision:null;
        Map<Integer,Page> changes=new HashMap<>();
        for(int p:wanted){
            Page old=resident.get(p);
            byte[] fingerprint=table==null?null:table.fingerprint(p);
            JSONArray remote;
            if(old!=null&&fingerprint!=null&&Arrays.equals(fingerprint,old.fingerprint))remote=old.base;
            else{
                remote=table!=null?table.read(p):batch!=null?batch.pages.get(p):new JSONArray();
                if(old!=null&&remote.length()==old.base.length()&&remote.toString().equals(old.base.toString()))
                    remote=old.base;
            }
            changes.put(p,new Page(remote,remote,uri!=null,fingerprint,next,revision));
        }
        if(!next.same(source(locate())))throw new IOException("笔迹正在传输");
        // Never change a document's editing mode under an open page or a draft.
        boolean oldFormat=batch!=null&&batch.legacy;
        if(legacy!=null&&legacy!=oldFormat)throw new IOException("笔迹格式改变，请重新打开讲义");
        legacy=oldFormat;
        remember(uri,table,hash,next);
        return changes;
    }

    Page load(int page)throws Exception {
        Page loaded=refresh(Collections.singletonMap(page,null),false).get(page);
        JSONArray remote=loaded.strokes;
        synchronized(draftVersions) {
            AtomicFile pending=draft(page);
            if(!pending.getBaseFile().exists()&&!new File(pending.getBaseFile()+".bak").exists())
                return loaded;
            if(readOnly())throw new IOException("旧版笔迹无法合入本机草稿，已保留两份内容");
            JSONObject data=new JSONObject(new String(pending.readFully(),StandardCharsets.UTF_8));
            if(!loaded.existed&&data.getBoolean("existed"))throw new IOException("原文件暂时找不到，本机草稿仍在");
            JSONArray recovered=DraftCodec.recover(data,remote);
            if(remote.toString().equals(recovered.toString())) {
                pending.delete();
                return loaded;
            }
            return loaded.edit(recovered);
        }
    }

    void journal(int page,Page state,long version,JSONArray inFlight)throws Exception {
        synchronized(draftVersions) {
            if(draftVersions.getOrDefault(page,-1L)>=version)return;
        }
        if(!directory.isDirectory()&&!directory.mkdirs()&&!directory.isDirectory())throw new IOException("无法创建恢复目录");
        JSONObject json=DraftCodec.encode(state.base,state.strokes,state.existed,inFlight);
        byte[] bytes=json.toString().getBytes(StandardCharsets.UTF_8);
        synchronized(draftVersions) {
            if(draftVersions.getOrDefault(page,-1L)>=version)return;
            AtomicFile pending=draft(page);
            FileOutputStream stream=pending.startWrite();
            try {
                stream.write(bytes);pending.finishWrite(stream);
                draftVersions.put(page,version);
            } catch(Exception e){pending.failWrite(stream);throw e;}
        }
    }

    private void complete(int page,long version) {
        synchronized(draftVersions) {
            if(draftVersions.getOrDefault(page,-1L)<=version) {
                draft(page).delete();draftVersions.put(page,version);
            }
        }
    }

    private static byte[] copy(InputStream input, OutputStream output) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = input; OutputStream out = output) {
            byte[] block = new byte[65536];
            int n;
            while ((n = in.read(block)) != -1) {
                digest.update(block, 0, n);
                if (out != null) out.write(block, 0, n);
            }
            if (out instanceof FileOutputStream) ((FileOutputStream) out).getFD().sync();
            return digest.digest();
        }
    }

    String verifiedRevision;
    Page save(int page,Page state,long version)throws Exception {
        if(readOnly())throw new IOException("旧版笔迹只读");
        verifiedRevision=null;
        journal(page,state,version,null);
        Uri uri=locate();
        if(uri==null&&state.existed)throw new IOException("原文件已移动或删除，已暂停写回");
        File source=new File(directory,"incoming.json");
        File staged=new File(directory,"staged.json");
        File backup=new File(directory,"previous.json");
        byte[] before=copy(uri==null?new ByteArrayInputStream(EMPTY):open(uri),new FileOutputStream(source));
        long size=source.length();
        InkDirectory table=null;
        if(size>0&&size<=InkDirectory.LIMIT) {
            table=indexed!=null&&Arrays.equals(indexDigest,before)?indexed:directory(bounded(new FileInputStream(source),(int)size));
        }
        boolean unmodified=table!=null&&state.fingerprint!=null&&Arrays.equals(table.fingerprint(page),state.fingerprint);
        InkPage.Batch batch=table==null?InkPage.readPages(new FileInputStream(source),Collections.singleton(page)):null;
        JSONArray remote=unmodified?state.base:table!=null?table.read(page):batch.pages.get(page);
        JSONArray result=unmodified?state.strokes:InkPage.merge(state.base,state.strokes,remote);
        if(uri!=null&&!unmodified&&remote.toString().equals(result.toString())) {
            if(!Arrays.equals(before,copy(open(uri),null)))throw new IOException("笔迹已更新，请重试");
            complete(page,version);source.delete();
            String current=table==null?batch.revision:table.revision();
            // A no-op merge must not publish a new tablet version for somebody else's edit.
            return new Page(result,result,true,table==null?null:table.fingerprint(page),null,current);
        }
        String revision=java.util.UUID.randomUUID().toString().replace("-","");
        InkDirectory stagedTable=null;
        JSONArray check;
        if(table!=null) {
            byte[] updated=table.rewrite(page,result,revision);
            copy(new ByteArrayInputStream(updated),new FileOutputStream(staged));
            if(updated.length<=InkDirectory.LIMIT)stagedTable=InkDirectory.open(updated);
        } else {
            InkPage.write(new FileInputStream(source),page,result,new FileOutputStream(staged),revision);
        }
        check=stagedTable==null?InkPage.read(new FileInputStream(staged),page):stagedTable.read(page);
        if(!check.toString().equals(result.toString()))throw new IOException("暂存校验失败");
        byte[] expected=copy(new FileInputStream(staged),null);
        Uri latest = locate();
        if (uri == null ? latest != null : !uri.equals(latest) || !Arrays.equals(before, copy(open(uri), null)))
            throw new IOException("文件刚更新，请重试保存");
        if (uri == null) {
            Uri folder = DocumentsContract.buildDocumentUriUsingTree(tree, parent);
            uri = DocumentsContract.createDocument(resolver, folder, "application/json", name);
            if (uri == null || !uri.equals(locate())) throw new IOException("无法按原名创建笔迹文件");
            source.delete();
        } else {
            Files.move(source.toPath(), backup.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
        // SAF has no universal conditional atomic replace. Retain the old file and journal on failure.
        OutputStream out = resolver.openOutputStream(uri, "wt");
        if (out == null) throw new IOException("无法写入笔迹文件");
        copy(new FileInputStream(staged), out);
        if (!uri.equals(locate()) || !Arrays.equals(expected, copy(open(uri), null)))
            throw new IOException("保存后校验失败，已保留备份");
        // Build the source hint from the verified bytes. Another device may
        // already have replaced the path by the time this worker returns.
        InkSource written=new InkSource(uri.toString(),staged.length(),documentTime,new FileInputStream(staged));
        remember(uri,stagedTable,expected,written);
        verifiedRevision=revision;
        complete(page,version);
        staged.delete();
        return new Page(result,result,true,stagedTable==null?null:stagedTable.fingerprint(page),written,revision);
    }
}
