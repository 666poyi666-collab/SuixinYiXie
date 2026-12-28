package local.poyi.handnote;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;

/** Offline HTML host. One origin-bound port per subject and at most two live pages. */
final class SubjectWeb {


    static boolean supports(String subject) {
        return SubjectWebPolicy.code(subject) != null;
    }

    private static String directory(String subject) {
        return "subject-web/" + SubjectWebPolicy.code(subject) + "/";
    }

    static boolean available(Context context, String subject) {
        if (!supports(subject)) return false;
        try {
            for (String name : new String[]{"index.html", "app.js", "app.css"}) {
                try (InputStream in = context.getAssets().open(directory(subject) + name)) {
                    if (in.read() == -1) return false;
                }
            }
            return true;
        } catch (IOException e) { return false; }
    }

    private final Activity activity;
    private final java.util.concurrent.Executor io;
    private final LinkedHashMap<String,Client> cached=new LinkedHashMap<>(4,.75f,true);
    private WebView spare;
    private boolean destroyed;
    SubjectWeb(Activity activity,java.util.concurrent.Executor io){this.activity=activity;this.io=io;}
    void prime(){
        if(destroyed||spare!=null||!cached.isEmpty()||activity.isDestroyed())return;
        try{
            WebView view=new WebView(activity);
            spare=view;
            secure(view,new WebViewClient(){
                @Override public boolean onRenderProcessGone(WebView v,RenderProcessGoneDetail d){
                    if(spare==v){spare=null;v.destroy();}
                    return true;
                }
            });
            // Start the local renderer on idle, without reading any lesson or evaluating its code.
            view.loadUrl("about:blank");
        }catch(RuntimeException|LinkageError unavailable){
            if(spare!=null){spare.destroy();spare=null;}
        }
    }
    void trim(){
        if(spare!=null){spare.destroy();spare=null;}
        Iterator<Client> it=cached.values().iterator();
        while(it.hasNext()){
            Client client=it.next();
            if(!client.dialog.isShowing()){it.remove();client.release(client.web);}
        }
    }
    void destroy(){
        destroyed=true;trim();
        for(Client client:cached.values()){
            client.dialog.dismiss();client.release(client.web);
        }
        cached.clear();
    }
    boolean active(){for(Client c:cached.values())if(c.live())return true;return false;}
    void updated(){
        for(Client c:cached.values())if(c.live()&&c.port!=null)c.publish("{\"event\":\"progress\"}");
    }
    private void prune(){
        while(cached.size()>2){
            Iterator<Client> iter=cached.values().iterator();
            Client c=iter.next();iter.remove();c.release(c.web);
        }
    }
    void show(Uri tree,VaultIndex vault,StudyStore store,PluginUpdates updates,String subject,
              Consumer<SubjectCatalog.Item> openPage,Runnable changed,Runnable leave) {
        if(destroyed||activity.isFinishing()||activity.isDestroyed()||active())return;
        long start=android.os.SystemClock.elapsedRealtime();
        PluginBundle bundle=updates==null?null:updates.get(subject);
        Client old=cached.get(subject);
        if(old!=null){
            if(old.vault==vault&&old.bundle==bundle&&!old.closed&&old.ready&&!old.failed&&old.dark==Ui.dark&&old.current()){
                old.web.onResume();old.dialog.show();old.openedAt=start;old.hits++;old.lastMs=-1;
                old.publish("{\"event\":\"resume\"}");old.measure("warm");
                return;
            }
            cached.remove(subject);old.release(old.web);
        }
        if(tree==null||vault==null||store==null||!supports(subject)||bundle==null&&!available(activity,subject)){
            new AlertDialog.Builder(activity).setTitle("插件暂不可用")
                    .setMessage("请检查本机讲义库和插件版本。")
                    .setPositiveButton("知道了",null).show();return;
        }
        Dialog dialog=new Dialog(activity,android.R.style.Theme_Material_Light_NoActionBar);
        Ui ui=new Ui(activity);
        LinearLayout layout=ui.col(),bar=ui.row();
        layout.setBackgroundColor(Ui.PAPER);
        ui.pad(bar,7,0);
        ui.add(bar,ui.button(R.drawable.ic_back,"返回",dialog::dismiss),42,42);
        int index=Subjects.index(subject);
        ui.add(bar,ui.icon(Subjects.GLYPHS[index],Subjects.color(index),0),20,20);ui.gap(bar,8);
        TextView heading=ui.text(subject,15,Ui.TEXT,true);
        ui.add(bar,heading,0,-1);
        TextView sync=ui.text("",12,Ui.SUB,false);ui.pad(sync,9,0);ui.add(bar,sync,-2,-1);
        ui.add(layout,bar,-1,44);ui.divider(layout,false);
        FrameLayout content=new FrameLayout(activity);ui.add(layout,content,-1,0);
        TextView status=ui.text("正在打开"+subject+"…",15,Ui.SUB,false);
        status.setMaxLines(5);status.setGravity(Gravity.CENTER);status.setBackgroundColor(Ui.PAPER);
        status.setClickable(true);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.pad(status,24,12);dialog.setContentView(layout);fitWindow(dialog.getWindow(),layout);
        Client client=new Client(activity,dialog,tree,vault,subject,openPage,status,store,io,changed,sync,bundle);
        client.openedAt=start;
        heading.setTooltipText("查看插件信息");
        heading.setOnClickListener(v->client.info());
        try{
            WebView web=spare==null?new WebView(activity):spare;spare=null;
            client.web=web;
            dialog.setOnDismissListener(ignored->{
                if(!client.closed&&!dialog.isShowing()){
                    web.onPause();
                    if(!client.ready||client.failed){cached.remove(subject,client);client.release(web);}
                    leave.run();
                }
            });
            secure(web,client);
            content.addView(web,new FrameLayout.LayoutParams(-1,-1));
            content.addView(status,new FrameLayout.LayoutParams(-1,-1));
            if(Build.VERSION.SDK_INT>=29)watchRenderer(web,client);
            cached.put(subject,client);prune();
            dialog.show();client.badge();status.postDelayed(client.slow,10000L);
            web.loadUrl(SubjectWebPolicy.START);
        }catch(RuntimeException|LinkageError e){
            cached.remove(subject);dialog.dismiss();
            if(client.web!=null)client.release(client.web);
            new AlertDialog.Builder(activity).setMessage("无法打开插件，请检查系统 WebView 后重试。")
                .setPositiveButton("知道了",null).show();
        }
    }

    @android.annotation.TargetApi(29)
    private static void watchRenderer(WebView web, Client client) {
        web.setWebViewRenderProcessClient(new WebViewRenderProcessClient() {
            @Override public void onRenderProcessUnresponsive(WebView view, WebViewRenderProcess renderer) {
                client.problem("网页暂时没有响应。可稍候，或点返回重新打开插件。");
            }

            @Override public void onRenderProcessResponsive(WebView view, WebViewRenderProcess renderer) {
                if (client.live() && client.ready) client.status.setVisibility(View.GONE);
            }
        });
    }

    @SuppressWarnings("deprecation")
    private static void fitWindow(Window window, View root) {
        if (window == null) return;
        window.setStatusBarColor(Ui.PAPER);
        window.setNavigationBarColor(Ui.PAPER);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Build.VERSION.SDK_INT < 30) return; // Legacy decor already fits system bars.
        window.setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return WindowInsets.CONSUMED;
        });
        // Rotate, resize and IME changes relayout this same WebView. Never reload its document.
        root.post(root::requestApplyInsets);
        WindowInsetsController controller = window.getInsetsController();
        int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        if (controller != null) controller.setSystemBarsAppearance(Ui.dark ? 0 : light, light);
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    @SuppressWarnings("deprecation")
    private static void secure(WebView web, WebViewClient client) {
        WebSettings s = web.getSettings();
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setBlockNetworkLoads(true);
        s.setBlockNetworkImage(true);
        s.setDomStorageEnabled(false);
        s.setDatabaseEnabled(false);
        s.setGeolocationEnabled(false);
        s.setSaveFormData(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptEnabled(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        web.setSaveEnabled(false);
        web.setSaveFromParentEnabled(false);
        web.setBackgroundColor(Ui.PAPER);
        web.setOnLongClickListener(v -> true);
        web.setDownloadListener((url, agent, disposition, type, size) -> {});
        web.setWebViewClient(client);
    }

    private static final class Client extends WebViewClient {
        final Activity activity;
        final Dialog dialog;
        final SubjectWebPolicy policy;
        final VaultIndex vault;
        final String subject;
        final Uri tree;
        final boolean dark = Ui.dark;
        final Consumer<SubjectCatalog.Item> open;
        final TextView status;
        boolean ready,failed;
        WebView web;
        WebMessagePort port;
        long openedAt;
        int queue,hits;
        long firstMs=-1,lastMs=-1;
        void info(){
            if(!live())return;
            String version=bundle==null?"内置 "+PluginBundle.BUILTIN:"独立更新 "+bundle.revision;
            String first=firstMs<0?"尚未完成":firstMs+" 毫秒";
            String last=lastMs<0?"尚未完成":lastMs+" 毫秒";
            new AlertDialog.Builder(activity).setTitle(subject+"插件")
                .setMessage("资源版本  "+version+"\n本页首次打开  "+first+
                    (hits==0?"":"\n最近再次打开  "+last)+
                    "\n\n从点选科目到网页可绘制。整库扫描与同步等待另计。")
                .setPositiveButton("知道了",null).show();
        }
        volatile String revision="";
        boolean current(){return revision.equals(store.revision(subject));}
        final StudyStore store;
        final PluginBundle bundle;
        final Runnable changed;
        final TextView badge;
        final java.util.concurrent.Executor io;
        StudyPortal portal;
        final Runnable slow = () -> {
            if (!ready) problem("读取时间较长。可继续等待，或点返回核对目录授权和本机资料。");
        };
        volatile boolean closed;
        AlertDialog confirmation;

        Client(Activity activity, Dialog dialog, Uri tree, VaultIndex vault, String subject,
               Consumer<SubjectCatalog.Item> open,TextView status,StudyStore store,
               java.util.concurrent.Executor io,Runnable changed,TextView badge,PluginBundle bundle) {
            this.store=store;this.io=io;this.changed=changed;this.badge=badge;this.bundle=bundle;
            this.activity = activity;
            this.dialog = dialog;
            this.vault = vault;
            this.tree = tree;
            this.subject = subject;
            this.open = open;
            this.status = status;
            List<String> paths = new ArrayList<>();
            for (String path : vault.subjects.books.keySet())
                if (vault.subjects.resolve(path) != null) paths.add(path);
            policy = new SubjectWebPolicy(subject, paths);
        }

        void badge(){
            StudyStats s=store.stats();
            badge.setText(ready&&!current()?"新进度已到 · 重开后刷新":s.conflicts+s.invalid>0?"有进度待核对":s.pending>0?"已保存 · "+s.pending+" 条待收件":
                    s.received>s.applied?"电脑已收件":s.total>0?"已导入":"本机资料");
        }
        void measure(String mode){
            long started=openedAt;
            web.postVisualStateCallback(started,new WebView.VisualStateCallback(){
                @Override public void onComplete(long id){
                    if(!live()||started!=openedAt)return;
                    if(!failed)status.setVisibility(View.GONE);
                    lastMs=android.os.SystemClock.elapsedRealtime()-started;
                    if(mode.equals("cold"))firstMs=lastMs;
                    android.util.Log.i("SxPlugin",SubjectWebPolicy.code(subject)+" "+mode+" "+lastMs+" ms");
                }
            });
        }
        void publish(String message){
            if(closed||port==null)return;
            badge();
            try{port.postMessage(new WebMessage(message));}catch(IllegalStateException ignored){}
        }
        private void channel(WebView view){
            if(closed||port!=null||!SubjectWebPolicy.START.equals(view.getUrl()))return;
            WebMessagePort[] pair=view.createWebMessageChannel();port=pair[0];
            port.setWebMessageCallback(new WebMessagePort.WebMessageCallback(){
                @Override public void onMessage(WebMessagePort ignored,WebMessage message){
                    String input=message.getData();
                    if(closed||input==null||input.length()>4*1024*1024||queue>=16)return;
                    boolean visible=live();
                    queue++;
                    io.execute(()->{
                        org.json.JSONObject result=new org.json.JSONObject();
                        boolean saved=false;
                        try{
                            org.json.JSONObject req=new org.json.JSONObject(input);
                            int id=req.getInt("id");
                            if(id<1)throw new IOException();
                            result.put("id",id);
                            if(portal==null)portal=new StudyPortal(subject,vault.subjects,store);
                            String op=req.getString("op");
                            if(!visible&&!op.equals("draft"))throw new IOException("页面已离开");
                            if(op.equals("submit")&&!current())throw new IOException("本学科已有新进度，请核对后重新打开");
                            result.put("data",portal.handle(req));saved="submit".equals(op);
                            if(saved)revision=store.revision(subject);
                        }catch(Exception|OutOfMemoryError ex){
                            try{result.put("error",ex instanceof IOException&&ex.getMessage()!=null?
                                    ex.getMessage():"资料已变化或处理失败，请刷新后重试");}
                            catch(org.json.JSONException ignoredError){}
                        }
                        boolean updated=saved;
                        String response=result.toString();
                        activity.runOnUiThread(()->{
                            queue--;
                            if(!closed)publish(response);
                            if(updated&&!activity.isDestroyed())changed.run();
                        });
                    });
                }
            });
            view.postWebMessage(new WebMessage("sxxy:1",new WebMessagePort[]{pair[1]}),
                    Uri.parse(SubjectWebPolicy.ORIGIN));
        }

        void release(WebView web) {
            if (closed) return;
            closed = true;
            if(port!=null)port.close();
            status.removeCallbacks(slow);
            dialog.setOnDismissListener(null);
            if (confirmation != null) confirmation.dismiss();
            if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
            web.destroy();
        }

        private boolean live() {
            return !closed && dialog.isShowing() && !activity.isFinishing() && !activity.isDestroyed();
        }

        void problem(String message) {
            if (!live()) return;
            status.removeCallbacks(slow);
            failed=true;status.setText(message);
            status.setVisibility(View.VISIBLE);
        }

        @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame() && SubjectWebPolicy.START.equals(request.getUrl().toString()))
                problem("离线入口加载失败。请点返回，重新打开插件。");
        }

        @Override public void onPageFinished(WebView view, String url) {
            if (!live() || !SubjectWebPolicy.START.equals(url)) return;
            // Fixed DOM check only. No data or code from the study folder is interpolated.
            view.evaluateJavascript("!!document.querySelector('#root .sw-view > *, #root [role=alert]')", result -> {
                if (!live()) return;
                status.removeCallbacks(slow);
                if ("true".equals(result)) {
                    failed=false;ready=true;channel(view);badge();measure("cold");
                    status.postDelayed(()->{if(live()&&ready&&!failed)status.setVisibility(View.GONE);},1300L);
                } else {
                    problem("插件启动失败，请返回重新打开。");
                }
            });
        }

        @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            problem("网页组件已退出。请返回书库后重新打开。");
            release(view);
            return true;
        }

        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            if (!live() || confirmation != null || req.isRedirect()) return true;
            SubjectWebPolicy.Target t = policy.request(req.getUrl().toString(), view.getUrl(),
                    req.isForMainFrame(), req.hasGesture(), req.getMethod());
            if (t == null || vault.subjects.resolve(t.path) == null) return true;
            confirmation = new AlertDialog.Builder(activity).setTitle("用原生阅读器打开")
                    .setMessage(t.path + "\nPDF 第 " + t.page + " 页\n未提交的内容不会计入进度。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("打开原书", (ignored, which) -> {
                        if (!live() || vault.subjects.resolve(t.path) == null) return;
                        SubjectCatalog.Item item = target(t);
                        dialog.dismiss();
                        open.accept(item);
                    }).create();
            confirmation.setOnDismissListener(ignored -> confirmation = null);
            confirmation.show();
            return true;
        }

        private SubjectCatalog.Item target(SubjectWebPolicy.Target t) {
            // Only reuse anchors from the native index. A page-only link must not pick an arbitrary exercise.
            if (t.x >= 0 && t.y >= 0) for (SubjectCatalog.Item item : vault.subjects.groups.get(subject)) {
                if (item.page == t.page && item.path.equals(t.path) &&
                        Math.round(item.x * 1000000) == t.x && Math.round(item.y * 1000000) == t.y) return item;
            }
            return new SubjectCatalog.Item(subject, "讲义", "", vault.subjects.resolve(t.path).title,
                    "", t.path, t.page, -1, -1, "");
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
            String file = SubjectWebPolicy.resource(subject, req.getUrl().toString(), req.getMethod(), req.isForMainFrame());
            if (closed || file == null || req.isRedirect()) return denied();
            try {
                String path = file.startsWith("formula/") ? file : directory(subject) + file;
                InputStream asset = bundle!=null&&!file.startsWith("formula/")?
                        bundle.stream(file):activity.getAssets().open(path);
                if (!req.isForMainFrame())
                    return response(file.endsWith(".woff2") ? "font/woff2" :
                            file.endsWith(".js") ? "application/javascript" : "text/css", asset);
                StringBuilder html = new StringBuilder();
                try (Reader reader = new InputStreamReader(asset, StandardCharsets.UTF_8)) {
                    char[] chars = new char[2048];
                    for (int n; (n = reader.read(chars)) != -1;) html.append(chars, 0, n);
                }
                int position=html.indexOf("<!--SUBJECT_DATA-->");
                if(position<0)throw new IOException("插件入口异常");
                StringBuilder header=new StringBuilder("<span id='sx-host' hidden></span>");
                String actions;
                synchronized(store){revision=store.revision(subject);actions=store.pendingActions(subject);}
                header.append("<script type='application/json' id='sw-pending'>")
                        .append(actions.replace("<","\\u003c")).append("</script>");
                if(subject.equals("英语")&&vault.subjects.index.english.weekly!=null)
                    header.append("<script type='application/json' id='sw-weekly'>")
                            .append(vault.subjects.index.english.weekly.replace("<","\\u003c")).append("</script>");
                html.insert(position,header);
                StudyFiles sources = new StudyFiles(activity.getContentResolver(), tree);
                SubjectWebData data = new SubjectWebData((name,limit)->vault.pluginData(name,limit,sources), vault::cardText, () -> closed).projected(vault.subjects.webParts);
                return response("text/html", data.page(html.toString(), subject, policy,
                        vault.subjects.groups.get(subject), dark));
            } catch (IOException | RuntimeException e) {
                if (!closed && req.isForMainFrame()) return response("text/plain", new ByteArrayInputStream(
                        "离线资料读取失败，请核对目录授权、同步情况和资料格式，或返回书库。".getBytes(StandardCharsets.UTF_8)));
                return denied();
            }
        }

        private static WebResourceResponse response(String mime, InputStream stream) {
            Map<String,String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            headers.put("X-Content-Type-Options", "nosniff");
            headers.put("X-Frame-Options", "DENY");
            headers.put("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
            return new WebResourceResponse(mime, mime.equals("font/woff2") ? null : "UTF-8", 200, "OK", headers, stream);
        }

        private static WebResourceResponse denied() {
            return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden",
                    Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
        }
    }
}
