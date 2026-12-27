package local.poyi.handnote;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Resolve explicit relative names within the already granted SAF tree. Used off the UI thread. */
final class VaultFiles {
    final ContentResolver resolver;
    final Uri tree;
    VaultFiles(ContentResolver resolver,Uri tree){this.resolver=resolver;this.tree=tree;}
    Uri root(){return DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));}
    Uri folder(String... parts)throws IOException {
        Uri current=root();
        for(String name:parts){
            current=child(current,name,true);
            if(current==null)return null;
        }
        return current;
    }
    Uri child(Uri parent,String name,boolean directory)throws IOException {
        if(name.isEmpty() || name.contains("/") || name.equals("..") || name.equals("."))throw new IOException("目录名称异常");
        Uri target=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getDocumentId(parent));
        try(Cursor c=resolver.query(target,new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE},null,null,null)) {
            if(c==null || c.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING))throw new IOException("目录暂不可用");
            Uri found=null;
            while(c.moveToNext())if(name.equals(c.getString(1))) {
                if(found!=null || DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2))!=directory)
                    throw new IOException("存在同名项目");
                found=DocumentsContract.buildDocumentUriUsingTree(tree,c.getString(0));
            }
            return found;
        }
    }
    String read(Uri file,int max)throws IOException {
        if(file==null)return null;
        try(InputStream input=resolver.openInputStream(file)) {
            if(input==null)throw new IOException("文件暂时不可读");
            ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buf=new byte[8192];
            for(int n;(n=input.read(buf))!=-1;){
                if(out.size()+n>max)throw new IOException("同步记录过大");
                out.write(buf,0,n);
            }
            return out.toString("UTF-8");
        }
    }
    // Resolve just the requested relative sidecar within this SAF grant. Stream
    // large files on the receipt worker, never on the reader or UI thread.
    String inkDigest(String pdf)throws Exception{
        if(!pdf.toLowerCase(Locale.ROOT).endsWith(".pdf")||pdf.indexOf('\\')>=0)return null;
        Uri parent=root();
        String[] parts=pdf.split("/",-1);
        for(int i=0;i<parts.length;i++){
            if(parts[i].isEmpty()||parts[i].startsWith("."))return null;
            boolean directory=i<parts.length-1;
            parent=child(parent,directory?parts[i]:parts[i]+".ink.json",directory);
            if(parent==null)return null;
        }
        java.security.MessageDigest hash=java.security.MessageDigest.getInstance("SHA-256");
        try(InputStream in=resolver.openInputStream(parent)){
            if(in==null)return null;
            byte[] block=new byte[65536];int total=0;
            for(int n;(n=in.read(block))!=-1;){
                total+=n;if(total>96*1024*1024)return null;
                hash.update(block,0,n);
            }
            if(total==0)return null;
        }
        StringBuilder out=new StringBuilder(64);
        for(byte b:hash.digest())out.append(Integer.toHexString(256+(b&255)).substring(1));
        return out.toString();
    }
    Uri reviewFolder(boolean create)throws IOException {
        Uri plugin=folder(".obsidian","plugins","pdf-ink");
        if(plugin==null)return null;
        Uri found=child(plugin,"review-sync",true);
        if(found!=null||!create)return found;
        Uri made=DocumentsContract.createDocument(resolver,plugin,DocumentsContract.Document.MIME_TYPE_DIR,"review-sync");
        if(made==null||!made.equals(child(plugin,"review-sync",true)))throw new IOException("无法新建回执目录");
        return made;
    }
    // Only the device's own control file is mutable, never a document, sidecar or another client's queue.
    void request(Uri folder,String device,String type,String payload)throws IOException {
        if(!"request".equals(type)&&!"check".equals(type))throw new IOException("控制文件类型无效");
        if(!device.matches("[a-f0-9]{24}"))throw new IOException("无法识别本机");
        String name=device+"."+type+".json";
        byte[] data=payload.getBytes(StandardCharsets.UTF_8);
        if(data.length>32768)throw new IOException("本次版本记录过长");
        Uri dest=child(folder,name,false);
        if(dest==null) {
            dest=DocumentsContract.createDocument(resolver,folder,"application/json",name);
            if(dest==null||!dest.equals(child(folder,name,false)))throw new IOException("无法创建确认请求");
        }
        try(OutputStream out=resolver.openOutputStream(dest,"wt")){
            if(out==null)throw new IOException("同步目录不可写");
            out.write(data);
        }
        if(!payload.equals(read(dest,32768)))throw new IOException("请求写入未确认");
    }
}
