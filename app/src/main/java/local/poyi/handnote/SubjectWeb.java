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

/** Offline plugin UI. The sole outbound operation is a confirmed visit to a native catalog PDF. */
final class SubjectWeb {
    private SubjectWeb() {}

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

    static Dialog show(Activity activity, Uri tree, VaultIndex vault, String subject,
                       Consumer<SubjectCatalog.Item> openPage, Runnable study) {
        if (activity.isFinishing() || activity.isDestroyed()) return null;
        if (tree == null || vault == null || !available(activity, subject)) {
            return new AlertDialog.Builder(activity).setTitle("离线插件")
                    .setMessage(!supports(subject) ? "该科目请使用原生学科中心。" :
                            tree == null || vault == null ? "请先选择并扫描学习目录。" : "此版本未包含该科目的离线资源，请使用原生学科中心。")
                    .setPositiveButton("知道了", null).show();
        }
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar);
        Ui ui = new Ui(activity);
        LinearLayout layout = ui.col(), bar = ui.row();
        layout.setBackgroundColor(Ui.PAPER);
        bar.setPadding(ui.d(5),0,ui.d(11),0);
        ui.add(bar,ui.button(R.drawable.ic_back,"返回",dialog::dismiss),44,44);
        int index=Subjects.index(subject);
        ui.add(bar,ui.icon(Subjects.GLYPHS[index],Subjects.color(index),0),21,21);
        ui.gap(bar,9);
        ui.add(bar,ui.text(subject + " · 电脑插件",15,Ui.TEXT,true),0,-1);
        ui.add(bar,ui.text(ui.width<600?"仅浏览":"网页练习不保存",12,Ui.SUB,false),-2,-1);
        ui.gap(bar,12);
        TextView desk=ui.center("学科中心",13,Ui.BLUE,true);
        ui.label(desk,"进入"+subject+"学科中心作答和提交");
        ui.tap(desk,Ui.TINT,12,()->{
            if(!dialog.isShowing())return;
            dialog.dismiss();
            if(!activity.isFinishing()&&!activity.isDestroyed())study.run();
        });
        ui.add(bar,desk,88,36);
        ui.add(layout,bar,-1,46);
        ui.divider(layout, false);
        FrameLayout content = new FrameLayout(activity);
        ui.add(layout, content, -1, 0);
        TextView status = ui.text("正在读取本机资料…", 16, Ui.SUB, false);
        status.setMaxLines(6);
        status.setGravity(Gravity.CENTER);
        status.setBackgroundColor(Ui.PAPER);
        status.setClickable(true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.pad(status, 24, 12);
        dialog.setContentView(layout);
        fitWindow(dialog.getWindow(), layout);
        Client client = new Client(activity, dialog, tree, vault, subject, openPage, status);
        WebView web = null;
        try {
            web = new WebView(activity);
            WebView owned = web;
            dialog.setOnDismissListener(ignored -> client.release(owned));
            secure(web, client);
            content.addView(web, new FrameLayout.LayoutParams(-1, -1));
            content.addView(status, new FrameLayout.LayoutParams(-1, -1));
            if (Build.VERSION.SDK_INT >= 29) watchRenderer(web, client);
            dialog.show();
            status.postDelayed(client.slow, 10000L);
            web.loadUrl(SubjectWebPolicy.START);
            return dialog;
        } catch (RuntimeException | LinkageError e) {
            dialog.dismiss();
            if (web != null) client.release(web);
            return new AlertDialog.Builder(activity).setMessage("系统网页组件暂不可用，请使用原生学科中心。")
                    .setPositiveButton("知道了", null).show();
        }
    }

    @android.annotation.TargetApi(29)
    private static void watchRenderer(WebView web, Client client) {
        web.setWebViewRenderProcessClient(new WebViewRenderProcessClient() {
            @Override public void onRenderProcessUnresponsive(WebView view, WebViewRenderProcess renderer) {
                client.problem("网页暂时没有响应。可稍候，或点返回使用原生学科中心。");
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
        boolean ready;
        final Runnable slow = () -> {
            if (!ready) problem("读取时间较长。可继续等待，或点返回核对目录授权和本机资料。");
        };
        volatile boolean closed;
        AlertDialog confirmation;

        Client(Activity activity, Dialog dialog, Uri tree, VaultIndex vault, String subject,
               Consumer<SubjectCatalog.Item> open, TextView status) {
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

        void release(WebView web) {
            if (closed) return;
            closed = true;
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
            status.setText(message);
            status.setVisibility(View.VISIBLE);
        }

        @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame() && SubjectWebPolicy.START.equals(request.getUrl().toString()))
                problem("离线入口加载失败。请点返回，使用原生学科中心。");
        }

        @Override public void onPageFinished(WebView view, String url) {
            if (!live() || !SubjectWebPolicy.START.equals(url)) return;
            // Fixed DOM check only. No data or code from the study folder is interpolated.
            view.evaluateJavascript("!!document.querySelector('#root .sw-view > *, #root [role=alert]')", result -> {
                if (!live()) return;
                status.removeCallbacks(slow);
                if ("true".equals(result)) {
                    ready = true;
                    status.setVisibility(View.GONE);
                } else {
                    problem("网页未能启动。可点右上角的学科中心继续。");
                }
            });
        }

        @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            problem("网页组件已退出。请点返回，重新打开或使用原生学科中心。");
            release(view);
            return true;
        }

        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            if (!live() || confirmation != null || req.isRedirect()) return true;
            SubjectWebPolicy.Target t = policy.request(req.getUrl().toString(), view.getUrl(),
                    req.isForMainFrame(), req.hasGesture(), req.getMethod());
            if (t == null || vault.subjects.resolve(t.path) == null) return true;
            confirmation = new AlertDialog.Builder(activity).setTitle("用原生阅读器打开")
                    .setMessage(t.path + "\nPDF 第 " + t.page + " 页\n离开后不保留网页临时状态。")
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
                InputStream asset = activity.getAssets().open(path);
                if (!req.isForMainFrame())
                    return response(file.endsWith(".woff2") ? "font/woff2" :
                            file.endsWith(".js") ? "application/javascript" : "text/css", asset);
                StringBuilder html = new StringBuilder();
                try (Reader reader = new InputStreamReader(asset, StandardCharsets.UTF_8)) {
                    char[] chars = new char[2048];
                    for (int n; (n = reader.read(chars)) != -1;) html.append(chars, 0, n);
                }
                StudyFiles sources = new StudyFiles(activity.getContentResolver(), tree);
                SubjectWebData data = new SubjectWebData(sources::read, vault::text, () -> closed);
                return response("text/html", data.page(html.toString(), subject, policy,
                        vault.subjects.groups.get(subject), dark));
            } catch (IOException | RuntimeException e) {
                if (!closed && req.isForMainFrame()) return response("text/plain", new ByteArrayInputStream(
                        "离线资料读取失败，请核对目录授权、同步情况和资料格式，或返回原生学科中心。".getBytes(StandardCharsets.UTF_8)));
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
