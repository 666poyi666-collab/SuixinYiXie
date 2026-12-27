package local.poyi.handnote;

import android.content.Context;
import android.text.TextUtils;
import android.view.ViewGroup;
import android.webkit.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Offline typesetting only. No Java bridge, file access, external requests or active note markup. */
final class MathCard {
    private static final String ORIGIN="https://formula.invalid/";
    private final WebView page;
    MathCard(Context c) {
        page=new WebView(c);
        page.setBackgroundColor(Ui.PAPER);
        page.setHorizontalScrollBarEnabled(false);
        WebSettings settings=page.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        settings.setJavaScriptEnabled(true);
        page.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest req){return true;}
            @Override public WebResourceResponse shouldInterceptRequest(WebView w,WebResourceRequest req) {
                String url=req.getUrl().toString();
                if(url.startsWith(ORIGIN)) {
                    String name=url.substring(ORIGIN.length());
                    if(name.matches("fonts/KaTeX_[a-zA-Z0-9_-]+\\.woff2")||name.equals("katex.min.css")||
                            name.equals("katex.min.js")||name.equals("auto-render.min.js")) {
                        try {
                            boolean font=name.endsWith(".woff2");
                            String mime=font?"font/woff2":name.endsWith("css")?"text/css":"application/javascript";
                            return new WebResourceResponse(mime,font?null:"UTF-8",c.getAssets().open("katex/"+name));
                        } catch(IOException ignored) {}
                    }
                }
                return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));
            }
        });
    }
    WebView view(){return page;}
    void close(){
        page.stopLoading();
        if(page.getParent() instanceof ViewGroup) ((ViewGroup)page.getParent()).removeView(page);
        page.destroy();
    }
    void show(String content) {
        String html="<!doctype html><html lang='zh'><head><meta charset='utf-8'>"+
            "<meta name='viewport' content='width=device-width,initial-scale=1'>"+
            "<meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; font-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'\">"+
            "<link rel='stylesheet' href='katex.min.css'><style>"+
            "body{color:#192339;font:16px/1.72 sans-serif;margin:0;padding:12px 18px;white-space:pre-wrap;overflow-wrap:anywhere}"+
            "strong{font-weight:650}.katex{white-space:normal;font-size:1.08em}"+
            ".katex-display{margin:.6em 0;overflow-x:auto;overflow-y:hidden;padding:5px 0}"+
            ".katex-display>.katex{width:max-content;min-width:100%;white-space:nowrap}"+
            "</style><script src='katex.min.js'></script><script src='auto-render.min.js'></script></head><body>"+
            "<main id='paper'>"+TextUtils.htmlEncode(content).replaceAll("\\*\\*([^*\\n]+)\\*\\*","<strong>$1</strong>")+"</main>"+
            "<script>renderMathInElement(document.getElementById('paper'),{trust:false,throwOnError:false,maxExpand:500,maxSize:10,"+
            "delimiters:[{left:'$$',right:'$$',display:true},{left:'\\\\[',right:'\\\\]',display:true},"+
            "{left:'\\\\(',right:'\\\\)',display:false},{left:'$',right:'$',display:false}]});</script></body></html>";
        page.scrollTo(0,0);
        page.loadDataWithBaseURL(ORIGIN,html,"text/html",StandardCharsets.UTF_8.name(),null);
    }
}
