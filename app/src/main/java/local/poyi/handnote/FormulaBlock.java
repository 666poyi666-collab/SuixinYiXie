package local.poyi.handnote;

import android.content.Context;
import android.net.Uri;
import android.text.TextUtils;
import android.view.View;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.util.Locale;

/** Lazy, isolated typesetting for the current card. Text and fonts are local and fail back to native text. */
final class FormulaBlock extends FrameLayout {
    private static final String HOST="formula.sxxy.invalid";
    private final Ui u;
    private final TextView plain;
    private WebView web;
    private boolean closed;
    private int tries;
    static boolean needed(String source){
        return source!=null&&source.length()<24000&&(source.contains("\\(")||source.contains("\\[")
                ||source.indexOf('$')>=0&&source.indexOf('$')!=source.lastIndexOf('$'));
    }
    FormulaBlock(Ui u,TextView fallback,String text,int size,int color){
        super(u.c);this.u=u;plain=fallback;
        addView(plain,new LayoutParams(-1,-2));
        // Never delay the first native frame or the input handling of a card that has already gone away.
        post(()->{if(isAttachedToWindow()&&!closed)start(text,size,color);});
    }
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    @SuppressWarnings("deprecation")
    private void start(String source,int size,int color){
        try {
            WebView view=new WebView(getContext());web=view;
            WebSettings settings=view.getSettings();
            settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
            settings.setAllowFileAccessFromFileURLs(false);settings.setAllowUniversalAccessFromFileURLs(false);
            settings.setBlockNetworkLoads(true);settings.setDomStorageEnabled(false);
            settings.setJavaScriptCanOpenWindowsAutomatically(false);settings.setJavaScriptEnabled(true);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            settings.setTextZoom(Math.round(100*getResources().getConfiguration().fontScale));
            view.setVerticalScrollBarEnabled(false);view.setHorizontalScrollBarEnabled(false);
            view.setBackgroundColor(android.graphics.Color.TRANSPARENT);view.setOverScrollMode(View.OVER_SCROLL_NEVER);
            view.setWebViewClient(new LocalOnly(getContext().getApplicationContext()){
                @Override public void onPageFinished(WebView v,String url){if(!closed&&v==web)measureContent();}
                @Override public boolean onRenderProcessGone(WebView v,RenderProcessGoneDetail detail){
                    if(v==web)discard();return true;
                }
            });
            view.setAlpha(0);view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            addView(view,new LayoutParams(-1,1));
            String ink=String.format(Locale.ROOT,"#%06X",color&0xffffff);
            String html="<!doctype html><html lang='zh'><head><meta charset='utf-8'>"+
              "<meta name='viewport' content='width=device-width,initial-scale=1'>"+
              "<meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; script-src 'self'; font-src 'self'; style-src 'self' 'unsafe-inline'; base-uri 'none'\">"+
              "<link rel='stylesheet' href='/katex.min.css'><script src='/katex.min.js'></script>"+
              "<script src='/auto-render.min.js'></script><style>"+
              "body,html{padding:0;margin:0}#lesson{padding:3px 0;overflow-wrap:anywhere;white-space:pre-wrap;"+
              "font:"+size+"px/1.85 sans-serif;color:"+ink+"} .heading{font-weight:650;font-size:.92em;margin-top:5px}"+
              ".katex{font-size:1.09em;white-space:normal}.katex-display>.katex{white-space:nowrap}.katex-display{overflow-x:auto;overflow-y:hidden;padding:5px 0;margin:.5em 0}"+
              "</style></head><body><main id='lesson'>"+TextUtils.htmlEncode(source)+
              "</main><script src='/formula-render.js'></script></body></html>";
            view.loadDataWithBaseURL("https://"+HOST+"/",html,"text/html","UTF-8",null);
        }catch(RuntimeException|LinkageError failure){discard();}
    }
    private void measureContent(){
        if(web==null||closed)return;
        WebView current=web;
        current.evaluateJavascript("document.documentElement.dataset.rendered==='yes' && document.querySelector('.katex') ? Math.ceil(document.querySelector('#lesson').getBoundingClientRect().height) : 0",value->{
            if(web!=current||closed)return;
            int height;
            try{height=Integer.parseInt(value);}catch(Exception bad){height=0;}
            if(height<=0&&tries++<12){postDelayed(this::measureContent,60);return;}
            if(height<1||height>4300){discard();return;}
            current.setLayoutParams(new LayoutParams(-1,u.d(height+3)));
            current.setAlpha(1);current.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            plain.setVisibility(GONE);
        });
    }
    void discard(){
        if(closed)return;closed=true;
        plain.setVisibility(VISIBLE);
        if(web==null)return;
        WebView old=web;web=null;removeView(old);old.destroy();
    }
    @Override protected void onDetachedFromWindow(){discard();super.onDetachedFromWindow();}
    private static class LocalOnly extends WebViewClient {
        private final Context app;
        LocalOnly(Context app){this.app=app;}
        @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest request){return true;}
        @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest request){
            Uri uri=request.getUrl();String name=uri.getPath();
            if(HOST.equals(uri.getHost())&&"https".equals(uri.getScheme())&&name!=null)try{
                if(name.equals("/formula-render.js"))return resource("application/javascript","formula-render.js");
                if(name.equals("/katex.min.js"))return resource("application/javascript","formula/dist/katex.min.js");
                if(name.equals("/auto-render.min.js"))return resource("application/javascript","formula/dist/contrib/auto-render.min.js");
                if(name.equals("/katex.min.css"))return resource("text/css","formula/dist/katex.min.css");
                if(name.matches("/fonts/KaTeX_[A-Za-z0-9_-]+\\.woff2"))return resource("font/woff2","formula/dist"+name);
            }catch(IOException ignored){}
            return new WebResourceResponse("text/plain","utf-8",new ByteArrayInputStream(new byte[0]));
        }
        private WebResourceResponse resource(String mime,String name)throws IOException{
            return new WebResourceResponse(mime,mime.startsWith("font/")?null:"utf-8",app.getAssets().open(name));
        }
    }
}
