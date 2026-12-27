package local.poyi.handnote;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.IOException;
import java.util.*;

final class VaultIndex {
    private final ContentResolver resolver;
    private final Uri tree;
    private final Set<String> seen = new HashSet<>();
    private final List<PdfEntry> result = new ArrayList<>();
    VaultIndex(ContentResolver resolver, Uri tree) { this.resolver=resolver; this.tree=tree; }

    List<PdfEntry> scan() throws IOException {
        visit(DocumentsContract.getTreeDocumentId(tree),"");
        result.sort(Comparator.comparing(e -> e.path, String.CASE_INSENSITIVE_ORDER));
        return result;
    }
    private void visit(String parent,String prefix) throws IOException {
        if (!seen.add(parent) || Thread.currentThread().isInterrupted()) return;
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,parent);
        Map<String,String> dirs=new LinkedHashMap<>();
        try(Cursor cursor=resolver.query(children,new String[]{Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_LAST_MODIFIED},null,null,null)) {
            if(cursor==null) throw new IOException("读取目录失败 " + prefix);
            while(cursor.moveToNext()) {
                String id=cursor.getString(0), name=cursor.getString(1);
                if(name==null || name.startsWith(".")) continue;
                if(Document.MIME_TYPE_DIR.equals(cursor.getString(2))) {
                    if(!name.equalsIgnoreCase("node_modules")) dirs.put(id,prefix+name+"/");
                } else if(name.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
                    result.add(new PdfEntry(name,id,parent,
                            DocumentsContract.buildDocumentUriUsingTree(tree,id),prefix+name,cursor.getLong(3)));
                }
            }
        }
        for(Map.Entry<String,String> entry:dirs.entrySet()) visit(entry.getKey(),entry.getValue());
    }
}
