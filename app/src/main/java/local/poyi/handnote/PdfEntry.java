package local.poyi.handnote;

import android.net.Uri;

final class PdfEntry {
    final String name, id, parentId, path, folder, title;
    final Uri uri;
    final long modified, bytes;
    PdfEntry(String name,String id,String parentId,Uri uri,String path,long modified) {
        this(name,id,parentId,uri,path,modified,-1);
    }
    PdfEntry(String name,String id,String parentId,Uri uri,String path,long modified,long bytes) {
        this.bytes=bytes;
        this.name=name; this.id=id; this.parentId=parentId; this.uri=uri;
        this.path=path; this.modified=modified;
        folder=path.contains("/") ? path.substring(0,path.indexOf('/')) : "根目录";
        title=name.substring(0,name.length()-4);
    }
}
