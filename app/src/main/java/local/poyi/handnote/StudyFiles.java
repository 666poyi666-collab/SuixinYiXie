package local.poyi.handnote;

import android.content.ContentResolver;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static local.poyi.handnote.StudyJson.*;

/** Android SAF adapter. Only creates content-addressed files in the dedicated submission directory. */
final class StudyFiles implements StudyIO {
    private final VaultFiles files;
    private final Map<String,Uri> listed=new HashMap<>();
    private final Map<String,String> stamps=new HashMap<>();

    StudyFiles(ContentResolver resolver,Uri tree) { files=new VaultFiles(resolver,tree); }

    private Uri folder(String path,boolean create) throws IOException {
        if(!path(path)) throw new IOException("学习目录无效");
        Uri parent=files.root();
        for(String name:path.split("/")) {
            Uri next=files.child(parent,name,true);
            if(next==null && create) {
                Uri result=DocumentsContract.createDocument(files.resolver,parent,Document.MIME_TYPE_DIR,name);
                next=files.child(parent,name,true);
                if(result==null || !result.equals(next)) throw new IOException("无法确认学习目录");
            }
            if(next==null) return null;
            parent=next;
        }
        return parent;
    }
    private Uri address(String path) throws IOException {
        if(!path(path)||!path.contains("/")) throw new IOException("学习资料路径无效");
        if(listed.containsKey(path)) return listed.get(path);
        int i=path.lastIndexOf('/');
        Uri parent=folder(path.substring(0,i),false);
        return parent==null?null:files.child(parent,path.substring(i+1),false);
    }
    private byte[] bytes(Uri file,int limit) throws IOException {
        try(InputStream in=files.resolver.openInputStream(file)) {
            if(in==null) throw new IOException("学习资料不可读");
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] buf=new byte[32768];
            for(int n;(n=in.read(buf))!=-1;) {
                if(n>limit-out.size()) throw new IOException("学习资料超出大小限制");
                out.write(buf,0,n);
            }
            return out.toByteArray();
        }
    }
    @Override public String read(String path,int limit) throws IOException {
        try {
            Uri uri=address(path);
            if(uri==null) return null;
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes(uri,limit))).toString();
        } catch(SecurityException | IllegalStateException e) { throw new IOException("请核对学习目录读取授权"); }
    }
    @Override public String stamp(String path) { return stamps.get(path); }
    @Override public List<String> list(String folder) throws IOException {
        List<String> names=new ArrayList<>();
        try {
            listed.keySet().removeIf(p->p.startsWith(folder+"/"));
            stamps.keySet().removeIf(p->p.startsWith(folder+"/"));
            Uri dir=folder(folder,false);
            if(dir==null) return names;
            Uri target=DocumentsContract.buildChildDocumentsUriUsingTree(files.tree,DocumentsContract.getDocumentId(dir));
            try(Cursor c=files.resolver.query(target,new String[]{Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,
                    Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED},null,null,null)) {
                if(c==null||c.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING)) throw new IOException("学习收件目录尚未就绪");
                while(c.moveToNext()) {
                    String name=c.getString(1);
                    if(name==null||Document.MIME_TYPE_DIR.equals(c.getString(2))) continue;
                    if(listed.put(folder+"/"+name,DocumentsContract.buildDocumentUriUsingTree(files.tree,c.getString(0)))!=null)
                        throw new IOException("学习收件目录有重名文件");
                    if(!c.isNull(3)&&!c.isNull(4)&&c.getLong(3)>0&&c.getLong(4)>0)
                        stamps.put(folder+"/"+name,c.getLong(3)+"/"+c.getLong(4));
                    names.add(name);
                }
            }
        } catch(SecurityException | IllegalStateException e) { throw new IOException("无法读取学习收件目录"); }
        return names;
    }
    @Override public void publish(String digest,String raw) throws IOException {
        if(!hash(raw).equals(digest)) throw new IOException("提交版本校验失败");
        String name=digest+".json";
        byte[] data=raw.getBytes(StandardCharsets.UTF_8);
        if(data.length>MAX_EVENT) throw new IOException("提交内容过大，草稿已保留");
        try {
            Uri dir=folder(StudyJournal.OUT,true);
            Uri dest=files.child(dir,name,false);
            if(dest==null) {
                dest=DocumentsContract.createDocument(files.resolver,dir,"application/json",name);
                if(dest==null || !dest.equals(files.child(dir,name,false)) || bytes(dest,1).length!=0)
                    throw new IOException("无法确认新建的学习记录");
                try(OutputStream out=files.resolver.openOutputStream(dest,"w")) {
                    if(out==null) throw new IOException("学习目录不可写");
                    out.write(data);
                }
            }
            if(!Arrays.equals(data,bytes(dest,MAX_EVENT))) throw new IOException("学习记录回读不一致，请保留原件");
        } catch(SecurityException | IllegalStateException e) { throw new IOException("请核对学习目录写入授权"); }
    }
    @Override public byte[] picture(StudyBiology.Picture image) throws IOException {
        try {
            Uri file=address(image.path);
            if(file==null) throw new IOException("示意图未同步");
            byte[] raw=bytes(file,MAX_IMAGE);
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(raw,0,raw.length,options);
            if(options.outWidth<1||options.outHeight<1||options.outWidth>32768||options.outHeight>32768)
                throw new IOException("示意图无法解码");
            options.inSampleSize=1;
            while((long)options.outWidth*options.outHeight/options.inSampleSize/options.inSampleSize>5000000L) options.inSampleSize*=2;
            if(image.masks.isEmpty() && options.inSampleSize==1) return raw;
            options.inJustDecodeBounds=false;
            options.inMutable=true;
            Bitmap bmp=BitmapFactory.decodeByteArray(raw,0,raw.length,options);
            if(bmp==null) throw new IOException("示意图无法解码");
            try {
                Canvas canvas=new Canvas(bmp);
                Paint mask=new Paint(); mask.setColor(0xffb8cae9);
                int w=bmp.getWidth(), h=bmp.getHeight();
                for(double[] r:image.masks) canvas.drawRect((int)(w*r[0]),(int)(h*r[1]),
                        (int)Math.ceil(w*(r[0]+r[2])),(int)Math.ceil(h*(r[1]+r[3])),mask);
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                if(!bmp.compress(Bitmap.CompressFormat.PNG,100,out)) throw new IOException("示意图遮挡失败");
                return out.toByteArray();
            } finally { bmp.recycle(); }
        } catch(SecurityException | IllegalStateException e) { throw new IOException("示意图不可用"); }
    }
}
