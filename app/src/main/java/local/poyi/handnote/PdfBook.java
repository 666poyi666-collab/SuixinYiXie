package local.poyi.handnote;

import android.content.ContentResolver;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import java.io.IOException;

final class PdfBook implements AutoCloseable {
    private final PdfRenderer renderer;
    final int count;
    PdfBook(ContentResolver resolver, PdfEntry entry) throws IOException {
        ParcelFileDescriptor file=resolver.openFileDescriptor(entry.uri,"r");
        if(file==null) throw new IOException("无法打开讲义");
        try { renderer=new PdfRenderer(file); }
        catch(Exception e) { file.close(); throw e; }
        count=renderer.getPageCount();
        if(count==0) { close(); throw new IOException("讲义没有页面"); }
    }
    Bitmap render(int index, int previewWidth) throws IOException {
        try(PdfRenderer.Page page=renderer.openPage(index)) {
            int w=previewWidth>0 ? previewWidth : Math.min(2600,Math.max(1700,page.getWidth()*3));
            int h=Math.max(1,Math.round(w*(float)page.getHeight()/page.getWidth()));
            if((long)w*h>(previewWidth>0?1200000:12000000)) throw new IOException("页面尺寸过大");
            Bitmap b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            page.render(b,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return b;
        }
    }
    @Override public void close() { renderer.close(); }
}
