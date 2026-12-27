package local.poyi.handnote;

import android.content.ContentResolver;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import java.io.IOException;

final class PdfBook implements AutoCloseable {
    private final PdfRenderer renderer;
    private io.legere.pdfiumandroid.PdfDocument annotated;
    private final int mode;
    // Shared by all page layers of this document, including adjacent pages.
    final PageTiles.Cache<Bitmap> details=new PageTiles.Cache<>(
            Math.min(40L<<20,Runtime.getRuntime().maxMemory()/8));
    final int count;
    PdfBook(ContentResolver resolver, PdfEntry entry) throws IOException {
        ParcelFileDescriptor file=resolver.openFileDescriptor(entry.uri,"r");
        if(file==null) throw new IOException("无法打开讲义");
        try { renderer=new PdfRenderer(file); }
        catch(Exception e) { file.close(); throw e; }
        mode=entry.annotationMode;
        count=renderer.getPageCount();
        if(count==0) { close(); throw new IOException("讲义没有页面"); }
        if(mode!=0){
            ParcelFileDescriptor second=null;
            try{
                second=resolver.openFileDescriptor(entry.uri,"r");
                if(second==null)throw new IOException();
                annotated=new io.legere.pdfiumandroid.PdfiumCore().newDocument(second);
                if(annotated==null)throw new IOException();
            }catch(Exception|LinkageError failure){
                if(second!=null)second.close();
                renderer.close();
                throw new IOException("批注显示组件暂不可用，长按讲义可切回跟随系统",failure);
            }
        }
    }
    private void draw(int index,Bitmap output,int left,int top,int width,int height)throws IOException {
        try(io.legere.pdfiumandroid.PdfPage page=annotated.openPage(index)){
            if(page==null)throw new IOException("无法读取批注页");
            page.renderPageBitmap(output,left,top,width,height,mode==1,false,Color.WHITE,Color.WHITE);
        }catch(RuntimeException|LinkageError failure){throw new IOException("读取原有批注失败",failure);}
    }
    Bitmap render(int index, int previewWidth) throws IOException {
        try(PdfRenderer.Page page=renderer.openPage(index)) {
            int w=previewWidth>0 ? previewWidth : Math.min(1920,Math.max(1536,page.getWidth()*3));
            if(previewWidth==0)w=Math.min(w,(int)Math.sqrt(4750000.0*page.getWidth()/page.getHeight()));
            int h=Math.max(1,Math.round(w*(float)page.getHeight()/page.getWidth()));
            if(w<1||(long)w*h>(previewWidth>0?1200000:12000000)) throw new IOException("页面尺寸过大");
            Bitmap b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            if(annotated==null)page.render(b,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            else draw(index,b,0,0,w,h);
            return b;
        }
    }
    /** Render directly into the padded tile, never into a zoomed full-page image. */
    Bitmap tile(int index,PageTiles.Tile tile,int pageWidth,int pageHeight) throws IOException {
        return viewport(index,tile.width,tile.height,pageWidth*tile.scale,pageHeight*tile.scale,
                tile.dx,tile.dy);
    }

    Bitmap viewport(int index,int w,int h,float pageW,float pageH,float x,float y) throws IOException {
        if(w<=0 || h<=0 || (long)w*h>5_000_000 || !(pageW>0 && pageH>0)
                || !Float.isFinite(pageW+pageH) || !Float.isFinite(x) || !Float.isFinite(y))
            throw new IOException("无效视口");
        Rect clip=new Rect(Math.max(0,(int)Math.floor(x)),Math.max(0,(int)Math.floor(y)),
                Math.min(w,(int)Math.ceil(x+pageW)),Math.min(h,(int)Math.ceil(y+pageH)));
        if(clip.isEmpty())throw new IOException("页面不在视口内");
        Bitmap result=null;
        try(PdfRenderer.Page page=renderer.openPage(index)) {
            result=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            result.eraseColor(Color.WHITE);
            Matrix m=new Matrix();
            m.setScale(pageW/page.getWidth(),pageH/page.getHeight());
            m.postTranslate(x,y);
            if(annotated==null)page.render(result,clip,m,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            else draw(index,result,Math.round(x),Math.round(y),Math.round(pageW),Math.round(pageH));
            result.setHasAlpha(false);
            return result;
        } catch(IOException|RuntimeException|OutOfMemoryError failure) {
            if(result!=null)result.recycle();
            throw failure;
        }
    }
    @Override public void close() { try{if(annotated!=null)annotated.close();}finally{renderer.close();} }
}
