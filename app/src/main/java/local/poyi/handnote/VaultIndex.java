package local.poyi.handnote;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class VaultIndex {
    final List<String> copies=new ArrayList<>();
    private final Map<String,Uri> backupUris=new HashMap<>();
    private final Map<String,Long> lengths=new HashMap<>();
    final Map<String,CopyReview.Result> reviews=new HashMap<>();
    int pendingCopies(){
        int n=0;
        for(String path:copies)if(!reviews.containsKey(path)||!reviews.get(path).covered())n++;
        return n;
    }
    private Map<String,byte[]> readStrokes(String name,Uri uri)throws Exception{
        long length=lengths.getOrDefault(name,-1L);
        if(uri==null||length<=0||length>CopyReview.LIMIT)throw new IOException();
        InputStream raw=resolver.openInputStream(uri);
        if(raw==null)throw new IOException();
        return CopyReview.index(new FilterInputStream(raw){
            private long remaining=length;
            @Override public int read(byte[] b,int off,int len)throws IOException{
                int n=super.read(b,off,len);
                if(n>0)remaining-=n;
                if(remaining<0||n<0&&remaining!=0)throw new IOException();
                return n;
            }
        });
    }
    void reviewCopies(VaultIndex previous) {
        String last=null;
        Map<String,byte[]> originals=null;
        long budget=48L*1024*1024;
        for(String copy:copies){
            String path=CopyReview.original(copy);
            String primary=path+".ink.json";
            if(path.isEmpty()||!sidecars.containsKey(path)||Thread.currentThread().isInterrupted())continue;
            if(previous!=null&&previous.tree.equals(tree)&&previous.reviews.containsKey(copy)
                    &&Objects.equals(versions.get(copy),previous.versions.get(copy))
                    &&Objects.equals(versions.get(primary),previous.versions.get(primary))){
                reviews.put(copy,previous.reviews.get(copy));continue;
            }
            try{
                if(!path.equals(last)){
                    budget-=Math.max(0L,lengths.getOrDefault(primary,0L));
                    if(budget<0)break;
                    originals=readStrokes(primary,sidecars.get(path));last=path;
                }
                budget-=Math.max(0L,lengths.getOrDefault(copy,0L));
                if(budget<0)break;
                reviews.put(copy,CopyReview.compare(originals,readStrokes(copy,backupUris.get(copy))));
            }catch(Exception invalid){/* Missing, large, incomplete and ambiguous files remain visible. */}
        }
    }
    // Only immutable, bounded snapshots of already scanned math cards are retained.
    // StudyStore still reads the authoritative file on open and again on submission.
    private final Map<String,byte[]> cardBytes=new HashMap<>();
    private int remainingCards=6*1024*1024;
    String cardText(String path,int limit)throws IOException{
        byte[] data=cardBytes.get(path);
        if(data==null)return text(path,limit);
        if(data.length>limit)throw new IOException("错题超过载入上限");
        return new String(data,StandardCharsets.UTF_8);
    }
    static byte[] cardSnapshot(InputStream input,int max)throws IOException{
        byte[] part=new byte[8192];
        ByteArrayOutputStream body=new ByteArrayOutputStream();
        for(int n;(n=input.read(part,0,Math.min(part.length,max-body.size()+1)))!=-1;){
            if(n>max-body.size())return null;
            body.write(part,0,n);
        }
        return body.toByteArray();
    }
    private StudyNote noteHeader(String path,InputStream in)throws IOException{
        String label=path.substring(path.lastIndexOf('/')+1,path.length()-3);
        long length=lengths.getOrDefault(path,-1L);
        if(path.startsWith("数学/错题/cards/")&&length>0&&length<=Math.min(remainingCards,StudyJson.MAX_NOTE)){
            byte[] data=cardSnapshot(in,(int)length);
            if(data!=null&&data.length==length){
                String raw=new String(data,StandardCharsets.UTF_8);
                remainingCards-=data.length;
                cardBytes.put(path,data);
                subjects.versions.put(path,StudyJson.hash(raw));
                return new StudyNote(raw.substring(0,Math.min(2048,raw.length())),label,true);
            }
            throw new IOException("错题正在同步");
        }
        InputStreamReader reader=new InputStreamReader(in,StandardCharsets.UTF_8);
        char[] head=new char[2048];int n=reader.read(head);
        return n<=0?null:new StudyNote(new String(head,0,n),label,true);
    }
    private final Map<String,Uri> inputs=new HashMap<>();
    private final Map<String,String> pluginCache=new HashMap<>();
    private final Map<String,Integer> pluginSizes=new HashMap<>();
    private int cachedChars;
    String pluginData(String path,int limit,StudyFiles io)throws IOException{
        String raw=pluginCache.get(path);
        if(raw!=null&&pluginSizes.get(path)<=limit)return raw;
        return io.read(path,limit);
    }
    private void indexPlugin(String path,String raw){
        subjects.read(path,raw);
        if(!subjects.webParts.containsKey(path)&&cachedChars+raw.length()<=12*1024*1024){
            pluginSizes.put(path,raw.getBytes(StandardCharsets.UTF_8).length);
            pluginCache.put(path,raw);cachedChars+=raw.length();
        }
    }
    final SubjectCatalog subjects=new SubjectCatalog();
    final Map<String,Uri> sidecars=new HashMap<>();
    final Set<String> inks=sidecars.keySet();
    final Map<String,String> versions=new HashMap<>();
    ShelfTracker tracker;
    boolean same(VaultIndex other){
        return versions.equals(other.versions)&&copies.equals(other.copies);
    }
    void prepare(android.content.Context context)throws IOException{
        tracker=new ShelfTracker(context,tree,result,sidecars);
    }

    String text(String path,int limit) throws IOException {
        Uri address=inputs.get(path);
        if(address==null) throw new IOException("资料尚未同步");
        try(InputStream in=resolver.openInputStream(address)) {
            if(in==null) throw new IOException("无法读取资料");
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            byte[] buffer=new byte[32768]; int n;
            while((n=in.read(buffer))!=-1) {
                if(data.size()+n>limit) throw new IOException("资料过大，请在电脑端打开");
                data.write(buffer,0,n);
            }
            return data.toString("UTF-8");
        }
    }
    void indexSubjects() {
        subjects.documents(result);
        if(tracker!=null)for(Map.Entry<String,PdfEntry> alias:tracker.result.aliases.entrySet())
            subjects.books.putIfAbsent(alias.getKey(),alias.getValue());
        for(String path:SubjectCatalog.INPUTS) if(inputs.containsKey(path)) {
            try { indexPlugin(path,text(path,8*1024*1024)); }
            catch(Exception e) { subjects.errors.add(path); }
        }
        for(String path:new TreeSet<>(inputs.keySet())) if(SubjectCatalog.note(path)) {
            StudyNote header=null;
            if(path.startsWith("数学/错题/")) {
                try(InputStream in=resolver.openInputStream(inputs.get(path))) {
                    if(in!=null)header=noteHeader(path,in);
                } catch(IOException|SecurityException ignored) { /* Keep the filename for offline entries. */ }
            }
            subjects.noteEntry(path,header);
        }
    }

    private final ContentResolver resolver;
    private final Uri tree;
    private final Set<String> seen = new HashSet<>();
    private final List<PdfEntry> result = new ArrayList<>();
    VaultIndex(ContentResolver resolver, Uri tree) { this.resolver=resolver; this.tree=tree; }

    List<PdfEntry> scan() throws IOException {
        visit(DocumentsContract.getTreeDocumentId(tree),"");
        result.sort(Comparator.comparing(e -> e.path, String.CASE_INSENSITIVE_ORDER));
        Collections.sort(copies);
        for(PdfEntry entry:result)entry.hadInk=inks.contains(entry.path);
        return result;
    }
    private void visit(String parent,String prefix) throws IOException {
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
        if(!seen.add(parent))return;
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,parent);
        Map<String,String> dirs=new LinkedHashMap<>();
        try(Cursor cursor=resolver.query(children,new String[]{Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_LAST_MODIFIED,Document.COLUMN_SIZE},null,null,null)) {
            if(cursor==null||cursor.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING)||
                    cursor.getExtras().getString(DocumentsContract.EXTRA_ERROR)!=null)
                throw new IOException("读取目录失败 " + prefix);
            while(cursor.moveToNext()) {
                String id=cursor.getString(0), name=cursor.getString(1);
                if(name==null||name.isEmpty()||name.contains("/"))continue;
                // The English weekly word list has one fixed data source. Ignore every other desktop plugin.
                if(name.startsWith(".")&&!StudyJournal.watchDirectory(prefix+name)
                        &&!(prefix.isEmpty()&&name.equals(".obsidian")))continue;
                String key=prefix+name;
                if(key.startsWith(".obsidian/")&&!key.equals(".obsidian/plugins")&&
                        !key.equals(".obsidian/plugins/yigou-words")&&!key.equals(SubjectCatalog.WEEKLY))continue;
                boolean dir=Document.MIME_TYPE_DIR.equals(cursor.getString(2));
                if(!dir&&(name.toLowerCase(Locale.ROOT).endsWith(".pdf")||name.endsWith(".pdf.ink.json")
                        ||SubjectCatalog.INPUTS.contains(key)||SubjectCatalog.note(key)||StudyJournal.watches(key)&&!key.startsWith(StudyJournal.ROOT+"/"))){
                    if(versions.put(key,id+"|"+cursor.getLong(3)+"|"+cursor.getLong(4))!=null)
                        throw new IOException("发现相同路径的文件，请核对目录");
                }
                if(dir) {
                    if(prefix.equals("数学/笔记/.data/")||prefix.equals(StudyAtlasSource.BASE))continue;
                    if(!name.equalsIgnoreCase("node_modules")&&(!prefix.equals("生物语文/插件源码/")||
                            name.equals("src")||StudyJournal.watchDirectory(key)))dirs.put(id,prefix+name+"/");
                } else if(name.endsWith(".pdf.ink.json")){
                    sidecars.put(key.substring(0,key.length()-9),DocumentsContract.buildDocumentUriUsingTree(tree,id));
                    lengths.put(key,cursor.getLong(4));
                } else if(name.contains(".pdf.ink.sync-conflict-") || name.contains(".pdf.ink.json.sync-conflict-") ||
                        name.contains(".pdf.ink.json.recovery-") || name.contains(".pdf.ink.json.recovered-")) {
                    copies.add(key);
                    backupUris.put(key,DocumentsContract.buildDocumentUriUsingTree(tree,id));
                    lengths.put(key,cursor.getLong(4));versions.put(key,id+"|"+cursor.getLong(3)+"|"+cursor.getLong(4));
                } else if(SubjectCatalog.INPUTS.contains(prefix+name)||SubjectCatalog.note(prefix+name)) {
                    inputs.put(key,DocumentsContract.buildDocumentUriUsingTree(tree,id));
                    if(key.startsWith("数学/错题/cards/")&&!cursor.isNull(4))lengths.put(key,cursor.getLong(4));
                } else if(name.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
                    result.add(new PdfEntry(name,id,parent,
                            DocumentsContract.buildDocumentUriUsingTree(tree,id),prefix+name,cursor.getLong(3),cursor.isNull(4)?-1:cursor.getLong(4)));
                }
            }
        }
        for(Map.Entry<String,String> entry:dirs.entrySet()) visit(entry.getKey(),entry.getValue());
    }
}
