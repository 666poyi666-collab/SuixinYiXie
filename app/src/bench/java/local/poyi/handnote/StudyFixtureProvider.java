package local.poyi.handnote;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import java.io.*;

/** Non-exported, benchmark-only provider; exposes only two files in the benchmark app's cache. */
public final class StudyFixtureProvider extends ContentProvider {
    static final java.util.concurrent.atomic.AtomicInteger pdfOpens=new java.util.concurrent.atomic.AtomicInteger();
    static final String AUTH="local.poyi.handnote.measure.fixtures";
    static final String PDF="fixture.pdf", INK=PDF+".ink.json";
    static final Uri TREE=DocumentsContract.buildTreeDocumentUri(AUTH,"root");
    public boolean onCreate(){return true;}
    public String getType(Uri uri){return PDF.equals(uri.getLastPathSegment())?"application/pdf":"application/json";}
    public Cursor query(Uri uri,String[] projection,String filter,String[] values,String order){
        MatrixCursor out=new MatrixCursor(projection);
        File pdf=new File(getContext().getCacheDir(),PDF);
        if(pdf.exists())out.addRow(new Object[]{"fixture",PDF,pdf.length(),pdf.lastModified()});
        File ink=new File(getContext().getCacheDir(),INK);
        if(ink.exists())out.addRow(new Object[]{INK,INK,ink.length(),ink.lastModified()});
        return out;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        String name=uri.getLastPathSegment();
        if(!INK.equals(name)&&!(PDF.equals(name)&&"r".equals(mode)))throw new FileNotFoundException();
        if(PDF.equals(name))pdfOpens.incrementAndGet();
        return ParcelFileDescriptor.open(new File(getContext().getCacheDir(),name),ParcelFileDescriptor.parseMode(mode));
    }
    public Uri insert(Uri uri,ContentValues v){throw new UnsupportedOperationException();}
    public int update(Uri uri,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    public int delete(Uri uri,String s,String[] a){throw new UnsupportedOperationException();}
}
