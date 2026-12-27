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
}
