package local.poyi.handnote;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.pdf.PdfRenderer;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.text.InputType;
import android.text.TextUtils;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 平板原生 PDF + 手写验证原型。生产仓库仍由 Obsidian 插件负责全部业务逻辑。 */
public final class MainActivity extends Activity {
    private static final int PICK_TREE = 1001;
    private static final int MAX_PROTOTYPE_SIDECAR_CHARS = 32 * 1024 * 1024;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<PdfEntry> pdfs = new ArrayList<>();
    private final Set<String> visitedDirectories = new HashSet<>();

    private FrameLayout body;
    private LinearLayout libraryPanel;
    private ListView pdfList;
    private TextView status;
    private TextView appName;
    private TextView documentTitle;
    private LinearLayout pageControls;
    private LinearLayout bottomTools;
    private EditText pageField;
    private TextView pageTotal;
    private TextView penButton;
    private TextView eraserButton;
    private PdfInkView inkView;

    private Uri treeUri;
    private PdfRenderer renderer;
    private android.os.ParcelFileDescriptor pdfDescriptor;
    private JSONObject inkRoot;
    private JSONObject baseRoot;
    private Uri sidecarUri;
    private String sidecarName;
    private String sidecarHash;
    private String currentParentId;
    private String currentPdfName;
    private int currentPage;
    private int pageCount;
    private boolean dirty;
    private int saveVersion;
    private final Runnable delayedSave = this::enqueueSave;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildUi();
        SharedPreferences prefs = getSharedPreferences("handnote", MODE_PRIVATE);
        String savedTree = prefs.getString("treeUri", null);
        if (savedTree != null) {
            try {
                treeUri = Uri.parse(savedTree);
                getContentResolver().takePersistableUriPermission(treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                scanVault();
            } catch (Exception e) { showStatus("请重新选择仓库目录"); }
        } else showStatus("先选择包含 Obsidian 仓库的目录");
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(245, 246, 250));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        topBar.setBackgroundColor(Color.WHITE);

        TextView libraryButton = iconButton("⌂", v -> showLibrary());
        topBar.addView(libraryButton, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout titleBlock = new LinearLayout(this);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        titleBlock.setGravity(Gravity.CENTER_VERTICAL);
        titleBlock.setPadding(dp(10), 0, dp(8), 0);
        appName = label("HANDNOTE", 11, Color.rgb(99, 108, 132));
        appName.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        documentTitle = label("选择一本讲义开始", 16, Color.rgb(31, 36, 51));
        documentTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleBlock.addView(appName, new LinearLayout.LayoutParams(-1, dp(18)));
        titleBlock.addView(documentTitle, new LinearLayout.LayoutParams(-1, dp(26)));
        topBar.addView(titleBlock, new LinearLayout.LayoutParams(0, -1, 1f));

        pageControls = new LinearLayout(this);
        pageControls.setGravity(Gravity.CENTER_VERTICAL);
        pageControls.setVisibility(View.GONE);
        pageControls.addView(iconButton("‹", v -> changePage(-1)), new LinearLayout.LayoutParams(dp(30), dp(34)));
        pageField = new EditText(this);
        pageField.setTextColor(Color.rgb(31, 36, 51));
        pageField.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pageField.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pageField.setBackground(roundRect(Color.rgb(245, 246, 250), dp(12), Color.TRANSPARENT, 0));
        pageField.setPadding(0, 0, 0, 0);
        pageField.setSingleLine(true);
        pageField.setInputType(InputType.TYPE_CLASS_NUMBER);
        pageField.setText("1");
        pageField.setGravity(Gravity.CENTER);
        pageField.setSelectAllOnFocus(true);
        pageField.setOnEditorActionListener((v, actionId, event) -> { goToPage(); return true; });
        pageControls.addView(pageField, new LinearLayout.LayoutParams(dp(34), dp(34)));
        pageTotal = label("/ —", 13, Color.rgb(99, 108, 132));
        pageControls.addView(pageTotal, new LinearLayout.LayoutParams(dp(40), dp(34)));
        pageControls.addView(iconButton("›", v -> changePage(1)), new LinearLayout.LayoutParams(dp(30), dp(34)));
        topBar.addView(pageControls, new LinearLayout.LayoutParams(dp(140), -1));

        status = label("未打开", 12, Color.rgb(54, 128, 94));
        status.setGravity(Gravity.CENTER);
        status.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        status.setPadding(dp(6), 0, dp(6), 0);
        status.setBackground(roundRect(Color.rgb(235, 248, 239), dp(16), Color.TRANSPARENT, 0));
        topBar.addView(status, new LinearLayout.LayoutParams(dp(72), dp(32)));
        root.addView(topBar, new LinearLayout.LayoutParams(-1, dp(72)));

        body = new FrameLayout(this);
        libraryPanel = new LinearLayout(this);
        boolean wideLibrary = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        libraryPanel.setOrientation(wideLibrary ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        libraryPanel.setPadding(dp(22), dp(20), dp(22), dp(18));
        libraryPanel.setBackgroundColor(Color.rgb(245, 246, 250));

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(24), dp(22), dp(24), dp(20));
        hero.setBackground(roundRect(Color.rgb(236, 239, 255), dp(22), Color.TRANSPARENT, 0));
        TextView heroEyebrow = label("学习讲义", 12, Color.rgb(83, 109, 255));
        heroEyebrow.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView heroTitle = label("把笔写在真正的页面上", 24, Color.rgb(31, 36, 51));
        heroTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView heroHint = label("电脑用 Obsidian，平板专心手写。", 14, Color.rgb(80, 88, 112));
        heroHint.setPadding(0, dp(6), 0, dp(16));
        TextView chooseButton = actionButton("选择 Obsidian 仓库", true);
        chooseButton.setOnClickListener(v -> chooseVault());
        hero.addView(heroEyebrow, new LinearLayout.LayoutParams(-1, dp(20)));
        hero.addView(heroTitle, new LinearLayout.LayoutParams(-1, dp(34)));
        hero.addView(heroHint, new LinearLayout.LayoutParams(-1, dp(40)));
        hero.addView(chooseButton, new LinearLayout.LayoutParams(dp(176), dp(42)));
        TextView libraryHeading = label("你的讲义", 18, Color.rgb(31, 36, 51));
        libraryHeading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        libraryHeading.setPadding(dp(4), dp(12), 0, dp(10));

        pdfList = new ListView(this);
        pdfList.setBackgroundColor(Color.TRANSPARENT);
        pdfList.setDivider(null);
        pdfList.setPadding(0, 0, 0, dp(20));
        pdfList.setOnItemClickListener((parent, view, position, id) -> openPdf(pdfs.get(position)));
        FrameLayout listArea = new FrameLayout(this);
        listArea.addView(pdfList, new FrameLayout.LayoutParams(-1, -1));
        TextView emptyLibrary = label("连接仓库后，你的 PDF 会出现在这里", 14, Color.rgb(121, 128, 150));
        emptyLibrary.setGravity(Gravity.CENTER);
        listArea.addView(emptyLibrary, new FrameLayout.LayoutParams(-1, -1));
        pdfList.setEmptyView(emptyLibrary);
        if (wideLibrary) {
            libraryPanel.addView(hero, new LinearLayout.LayoutParams(0, -1, 0.58f));
            LinearLayout documentsColumn = new LinearLayout(this);
            documentsColumn.setOrientation(LinearLayout.VERTICAL);
            documentsColumn.setPadding(dp(20), 0, 0, 0);
            documentsColumn.addView(libraryHeading, new LinearLayout.LayoutParams(-1, dp(48)));
            documentsColumn.addView(listArea, new LinearLayout.LayoutParams(-1, 0, 1f));
            libraryPanel.addView(documentsColumn, new LinearLayout.LayoutParams(0, -1, 0.42f));
        } else {
            libraryPanel.addView(hero, new LinearLayout.LayoutParams(-1, dp(198)));
            libraryPanel.addView(libraryHeading, new LinearLayout.LayoutParams(-1, dp(54)));
            libraryPanel.addView(listArea, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        body.addView(libraryPanel, new FrameLayout.LayoutParams(-1, -1));

        inkView = new PdfInkView(this, new PdfInkView.Callback() {
            @Override public void onStrokeCommitted(JSONObject stroke) { addStroke(stroke); }
            @Override public void onPageReplaced(JSONArray strokes) { replacePage(strokes); }
        });
        inkView.setVisibility(View.GONE);
        body.addView(inkView, new FrameLayout.LayoutParams(-1, -1));

        bottomTools = new LinearLayout(this);
        bottomTools.setOrientation(LinearLayout.HORIZONTAL);
        bottomTools.setGravity(Gravity.CENTER);
        bottomTools.setPadding(dp(8), dp(6), dp(8), dp(6));
        bottomTools.setBackground(roundRect(Color.WHITE, dp(22), Color.rgb(228, 231, 240), dp(1)));
        bottomTools.setVisibility(View.GONE);
        penButton = toolItem("✎\n笔");
        penButton.setOnClickListener(v -> { inkView.setMode(PdfInkView.Mode.PEN); updateModeButtons(); });
        bottomTools.addView(penButton, new LinearLayout.LayoutParams(dp(72), dp(52)));
        eraserButton = toolItem("⌫\n擦除");
        eraserButton.setOnClickListener(v -> { inkView.setMode(PdfInkView.Mode.ERASER); updateModeButtons(); });
        bottomTools.addView(eraserButton, new LinearLayout.LayoutParams(dp(72), dp(52)));
        TextView save = toolItem("✓\n保存");
        save.setOnClickListener(v -> { if (dirty) enqueueSave(); else showStatus("已保存"); });
        bottomTools.addView(save, new LinearLayout.LayoutParams(dp(72), dp(52)));
        FrameLayout.LayoutParams toolsLayout = new FrameLayout.LayoutParams(dp(240), dp(68), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        toolsLayout.bottomMargin = dp(18);
        body.addView(bottomTools, toolsLayout);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        updateModeButtons();
    }

    private TextView label(String text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text); view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size); view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL); view.setMaxLines(1); view.setEllipsize(TextUtils.TruncateAt.END); return view;
    }

    private TextView iconButton(String text, View.OnClickListener listener) {
        TextView view = label(text, 26, Color.rgb(54, 62, 84));
        view.setGravity(Gravity.CENTER); view.setBackground(roundRect(Color.rgb(245, 246, 250), dp(14), Color.TRANSPARENT, 0));
        view.setOnClickListener(listener); return view;
    }

    private TextView actionButton(String text, boolean primary) {
        TextView view = label(text, 13, primary ? Color.WHITE : Color.rgb(54, 62, 84));
        view.setGravity(Gravity.CENTER); view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setBackground(roundRect(primary ? Color.rgb(83, 109, 255) : Color.WHITE, dp(14), Color.TRANSPARENT, 0));
        return view;
    }

    private TextView toolItem(String text) {
        TextView view = label(text, 12, Color.rgb(73, 80, 102));
        view.setGravity(Gravity.CENTER); view.setMaxLines(2); view.setEllipsize(null); view.setLineSpacing(0, 0.9f);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setBackground(roundRect(Color.TRANSPARENT, dp(16), Color.TRANSPARENT, 0));
        return view;
    }

    private GradientDrawable roundRect(int fill, int radius, int stroke, int strokeWidth) {
        GradientDrawable drawable = new GradientDrawable(); drawable.setColor(fill); drawable.setCornerRadius(radius);
        if (strokeWidth > 0) drawable.setStroke(strokeWidth, stroke); return drawable;
    }

    private void updateModeButtons() {
        if (inkView == null) return;
        boolean pen = inkView.getMode() == PdfInkView.Mode.PEN;
        penButton.setTextColor(pen ? Color.rgb(66, 86, 220) : Color.rgb(73, 80, 102));
        eraserButton.setTextColor(pen ? Color.rgb(73, 80, 102) : Color.rgb(210, 83, 83));
        penButton.setBackground(roundRect(pen ? Color.rgb(235, 239, 255) : Color.TRANSPARENT, dp(16), Color.TRANSPARENT, 0));
        eraserButton.setBackground(roundRect(pen ? Color.TRANSPARENT : Color.rgb(255, 239, 239), dp(16), Color.TRANSPARENT, 0));
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void showLibrary() {
        if (dirty) enqueueSave();
        inkView.setVisibility(View.GONE);
        bottomTools.setVisibility(View.GONE);
        pageControls.setVisibility(View.GONE);
        libraryPanel.setVisibility(View.VISIBLE);
        appName.setVisibility(View.VISIBLE);
        documentTitle.setText("选择一本讲义开始");
        documentTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        showStatus(treeUri == null ? "未连接" : "书库");
    }

    private void chooseVault() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION |
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        startActivityForResult(intent, PICK_TREE);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_TREE || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        treeUri = data.getData();
        int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try { getContentResolver().takePersistableUriPermission(treeUri, flags); } catch (Exception ignored) { }
        getSharedPreferences("handnote", MODE_PRIVATE).edit().putString("treeUri", treeUri.toString()).apply();
        scanVault();
    }

    private void scanVault() {
        if (treeUri == null) return;
        showStatus("正在扫描仓库目录…");
        pdfs.clear();
        visitedDirectories.clear();
        io.submit(() -> {
            try {
                scanDirectory(DocumentsContract.getTreeDocumentId(treeUri), "", 0);
                Collections.sort(pdfs, (a, b) -> a.path.compareToIgnoreCase(b.path));
                mainHandler.post(() -> {
                    pdfList.setAdapter(new PdfAdapter());
                    showStatus("找到 " + pdfs.size() + " 个 PDF，选择要打开的文件");
                });
            } catch (Exception e) { mainHandler.post(() -> showStatus("扫描失败：" + shortError(e))); }
        });
    }

    private void scanDirectory(String directoryId, String prefix, int depth) {
        if (depth > 12 || pdfs.size() > 5000 || !visitedDirectories.add(directoryId)) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, directoryId);
        try (Cursor cursor = getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (cursor == null) return;
            while (cursor.moveToNext()) {
                String id = cursor.getString(0);
                String name = cursor.getString(1);
                String mime = cursor.getString(2);
                if (name == null) continue;
                Uri document = DocumentsContract.buildDocumentUriUsingTree(treeUri, id);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    if (!name.startsWith(".") && !name.equalsIgnoreCase("node_modules"))
                        scanDirectory(id, prefix.isEmpty() ? name : prefix + "/" + name, depth + 1);
                } else if (name.toLowerCase().endsWith(".pdf")) {
                    pdfs.add(new PdfEntry(name, id, directoryId, document,
                            prefix.isEmpty() ? name : prefix + "/" + name));
                }
            }
        }
    }

    private void openPdf(PdfEntry entry) {
        showStatus("正在打开 " + entry.path + "…");
        io.submit(() -> {
            try {
                closePdfInternal();
                pdfDescriptor = getContentResolver().openFileDescriptor(entry.uri, "r");
                if (pdfDescriptor == null) throw new IllegalStateException("无法打开 PDF");
                renderer = new PdfRenderer(pdfDescriptor);
                pageCount = renderer.getPageCount();
                currentPage = 0;
                currentParentId = entry.parentId;
                currentPdfName = entry.name;
                sidecarName = entry.name + ".ink.json";
                sidecarUri = findSibling(entry.parentId, sidecarName);
                String sidecarText = sidecarUri == null ? null : readText(sidecarUri);
                if (sidecarText != null && sidecarText.length() > MAX_PROTOTYPE_SIDECAR_CHARS)
                    throw new IllegalStateException("笔迹文件超过初版原型的 32 MB 限制，请先使用流式版本");
                inkRoot = sidecarText == null || sidecarText.isEmpty() ? newEmptyDocument() : new JSONObject(sidecarText);
                if (!inkRoot.has("version")) inkRoot.put("version", 3);
                if (!inkRoot.has("pages")) inkRoot.put("pages", new JSONObject());
                if (!inkRoot.has("saved")) inkRoot.put("saved", new JSONObject());
                baseRoot = copyJson(inkRoot);
                sidecarHash = sidecarText == null ? null : hash(sidecarText);
                dirty = false;
                renderCurrentPage();
            } catch (Exception e) {
                mainHandler.post(() -> showStatus("打开失败：" + shortError(e)));
                closePdfInternal();
            }
        });
    }

    private void renderCurrentPage() {
        final int targetPage = currentPage;
        io.submit(() -> {
            try {
                if (renderer == null) return;
                PdfRenderer.Page page = renderer.openPage(targetPage);
                int renderWidth = Math.min(2400, Math.max(900, page.getWidth() * 2));
                int renderHeight = Math.max(1, Math.round(renderWidth * page.getHeight() / (float) page.getWidth()));
                Bitmap bitmap = Bitmap.createBitmap(renderWidth, renderHeight, Bitmap.Config.ARGB_8888);
                bitmap.eraseColor(Color.WHITE);
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                page.close();
                JSONArray strokes = pageStrokes(inkRoot, targetPage + 1);
                mainHandler.post(() -> {
                    inkView.setPage(bitmap, strokes, targetPage + 1, pageCount);
                    pageField.setText(String.valueOf(targetPage + 1));
                    pageTotal.setText("/ " + pageCount);
                    appName.setVisibility(View.GONE);
                    documentTitle.setText(currentPdfName == null ? "正在阅读" : currentPdfName);
                    documentTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                    pageControls.setVisibility(View.VISIBLE);
                    libraryPanel.setVisibility(View.GONE);
                    inkView.setVisibility(View.VISIBLE);
                    bottomTools.setVisibility(View.VISIBLE);
                    showStatus(dirty ? "未保存" : "已保存");
                });
            } catch (Exception e) { mainHandler.post(() -> showStatus("渲染失败：" + shortError(e))); }
        });
    }

    private void changePage(int delta) {
        if (renderer == null) return;
        int requested;
        try { requested = Integer.parseInt(pageField.getText().toString()) - 1 + delta; }
        catch (Exception e) { requested = currentPage + delta; }
        requested = Math.max(0, Math.min(pageCount - 1, requested));
        if (requested == currentPage && delta != 0) return;
        if (dirty) saveSoon(); currentPage = requested; renderCurrentPage();
    }

    private void goToPage() {
        if (renderer == null) return;
        int requested;
        try { requested = Integer.parseInt(pageField.getText().toString()) - 1; }
        catch (Exception e) { return; }
        requested = Math.max(0, Math.min(pageCount - 1, requested));
        if (requested != currentPage) { if (dirty) saveSoon(); currentPage = requested; renderCurrentPage(); }
    }

    private void addStroke(JSONObject stroke) {
        if (inkRoot == null) return;
        try {
            JSONObject pages = inkRoot.optJSONObject("pages");
            if (pages == null) { pages = new JSONObject(); inkRoot.put("pages", pages); }
            String key = String.valueOf(currentPage + 1);
            JSONArray strokes = pages.optJSONArray(key);
            if (strokes == null) { strokes = new JSONArray(); pages.put(key, strokes); }
            strokes.put(stroke);
            saveSoon(); inkView.setStrokes(strokes); showStatus("正在保存…");
        } catch (JSONException e) { showStatus("笔迹写入失败：" + shortError(e)); }
    }

    private void replacePage(JSONArray strokes) {
        if (inkRoot == null) return;
        try {
            JSONObject pages = inkRoot.optJSONObject("pages");
            if (pages == null) { pages = new JSONObject(); inkRoot.put("pages", pages); }
            pages.put(String.valueOf(currentPage + 1), strokes);
            saveSoon(); showStatus("正在保存擦除…");
        } catch (JSONException e) { showStatus("擦除失败：" + shortError(e)); }
    }

    private void saveSoon() {
        dirty = true; saveVersion++;
        mainHandler.removeCallbacks(delayedSave);
        mainHandler.postDelayed(delayedSave, 850);
    }

    private void enqueueSave() {
        if (!dirty || inkRoot == null || currentPdfName == null) return;
        final int version = saveVersion;
        final JSONObject localSnapshot, baseSnapshot;
        try {
            localSnapshot = copyJson(inkRoot);
            baseSnapshot = copyJson(baseRoot == null ? inkRoot : baseRoot);
        } catch (JSONException e) { showStatus("保存失败：无法复制笔迹"); return; }
        showStatus("保存中…");
        io.submit(() -> {
            try {
                SaveResult result = writeSnapshot(localSnapshot, baseSnapshot);
                mainHandler.post(() -> {
                    if (version != saveVersion) return;
                    try { inkRoot = result.root; baseRoot = copyJson(result.root); } catch (JSONException ignored) { }
                    sidecarHash = result.hash; dirty = false;
                    inkView.setStrokes(pageStrokes(inkRoot, currentPage + 1));
                    showStatus(result.merged ? "已保存，已合并另一端新增笔迹" : "已保存");
                });
            } catch (Exception e) {
                mainHandler.post(() -> { if (version == saveVersion)
                    showStatus("保存失败，已保留本地笔迹：" + shortError(e)); });
            }
        });
    }

    private SaveResult writeSnapshot(JSONObject local, JSONObject base) throws Exception {
        JSONObject remote = null;
        if (sidecarUri == null) sidecarUri = findSibling(currentParentId, sidecarName);
        if (sidecarUri != null) {
            String currentText = readText(sidecarUri);
            if (currentText != null && (sidecarHash == null || !sidecarHash.equals(hash(currentText))))
                remote = new JSONObject(currentText);
        }
        boolean merged = remote != null;
        JSONObject output = merged ? mergeThreeWay(base, local, remote) : local;
        if (sidecarUri == null) {
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentParentId);
            sidecarUri = DocumentsContract.createDocument(getContentResolver(), parent,
                    "application/json", sidecarName);
            if (sidecarUri == null) throw new IllegalStateException("无法创建笔迹文件");
        }
        String text = output.toString();
        try (OutputStream out = getContentResolver().openOutputStream(sidecarUri, "wt")) {
            if (out == null) throw new IllegalStateException("无法写入笔迹文件");
            out.write(text.getBytes(StandardCharsets.UTF_8)); out.flush();
        }
        return new SaveResult(output, hash(text), merged);
    }

    /** 三方合并按 stroke.id 处理，单端新增、删除都能保留，双端同时修改时保留本端版本。 */
    private JSONObject mergeThreeWay(JSONObject base, JSONObject local, JSONObject remote) throws JSONException {
        JSONObject output = copyJson(remote);
        for (String key : new String[]{"version", "reviewRevision", "saved"})
            if (local.has(key)) output.put(key, local.get(key));
        output.put("pages", mergeGroups(base.optJSONObject("pages"), local.optJSONObject("pages"), remote.optJSONObject("pages")));
        if (local.has("scratch") || base.has("scratch") || remote.has("scratch"))
            output.put("scratch", mergeGroups(base.optJSONObject("scratch"), local.optJSONObject("scratch"), remote.optJSONObject("scratch")));
        return output;
    }

    private JSONObject mergeGroups(JSONObject base, JSONObject local, JSONObject remote) throws JSONException {
        JSONObject result = new JSONObject();
        Set<String> pages = new HashSet<>(); addKeys(pages, base); addKeys(pages, local); addKeys(pages, remote);
        for (String page : pages) {
            JSONArray b = base == null ? null : base.optJSONArray(page);
            JSONArray l = local == null ? null : local.optJSONArray(page);
            JSONArray r = remote == null ? null : remote.optJSONArray(page);
            JSONArray merged = mergePage(b, l, r);
            if (merged.length() > 0) result.put(page, merged);
        }
        return result;
    }

    private void addKeys(Set<String> keys, JSONObject object) {
        if (object == null) return;
        java.util.Iterator<String> it = object.keys();
        while (it.hasNext()) keys.add(it.next());
    }

    private JSONArray mergePage(JSONArray base, JSONArray local, JSONArray remote) throws JSONException {
        LinkedHashMap<String, JSONObject> b = strokeMap(base), l = strokeMap(local), r = strokeMap(remote);
        LinkedHashMap<String, JSONObject> out = new LinkedHashMap<>();
        Set<String> ids = new HashSet<>(); ids.addAll(b.keySet()); ids.addAll(l.keySet()); ids.addAll(r.keySet());
        for (String id : ids) {
            JSONObject bv = b.get(id), lv = l.get(id), rv = r.get(id);
            boolean lc = !sameStroke(bv, lv), rc = !sameStroke(bv, rv);
            JSONObject chosen = lc && rc ? (sameStroke(lv, rv) ? lv : lv) : (lc ? lv : rv);
            if (chosen != null) out.put(id, chosen);
        }
        JSONArray result = new JSONArray();
        for (JSONObject stroke : l.values()) { String id = strokeId(stroke); if (out.containsKey(id)) result.put(out.remove(id)); }
        for (JSONObject stroke : r.values()) { String id = strokeId(stroke); if (out.containsKey(id)) result.put(out.remove(id)); }
        for (JSONObject stroke : b.values()) { String id = strokeId(stroke); if (out.containsKey(id)) result.put(out.remove(id)); }
        return result;
    }

    private LinkedHashMap<String, JSONObject> strokeMap(JSONArray array) throws JSONException {
        LinkedHashMap<String, JSONObject> map = new LinkedHashMap<>();
        if (array == null) return map;
        for (int i = 0; i < array.length(); i++) {
            JSONObject value = array.optJSONObject(i);
            if (value != null) map.put(strokeId(value), value);
        }
        return map;
    }

    private String strokeId(JSONObject stroke) {
        String id = stroke == null ? null : stroke.optString("id", null);
        return id == null || id.isEmpty() ? "legacy:" + (stroke == null ? "null" : stroke.toString()) : id;
    }

    private boolean sameStroke(JSONObject a, JSONObject b) {
        return a == null ? b == null : a.toString().equals(b == null ? null : b.toString());
    }

    private JSONArray pageStrokes(JSONObject root, int page) {
        if (root == null) return new JSONArray();
        JSONObject pages = root.optJSONObject("pages");
        if (pages == null) return new JSONArray();
        JSONArray strokes = pages.optJSONArray(String.valueOf(page));
        return strokes == null ? new JSONArray() : strokes;
    }

    private Uri findSibling(String parentId, String name) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId);
        try (Cursor cursor = getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null, null, null)) {
            if (cursor == null) return null;
            while (cursor.moveToNext()) if (name.equals(cursor.getString(1)))
                return DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(0));
        }
        return null;
    }

    private String readText(Uri uri) throws Exception {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) return null;
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[64 * 1024]; int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    private String hash(String text) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder result = new StringBuilder();
        for (byte value : digest) result.append(String.format("%02x", value));
        return result.toString();
    }

    private JSONObject newEmptyDocument() throws JSONException {
        JSONObject root = new JSONObject();
        root.put("version", 3); root.put("pages", new JSONObject()); root.put("saved", new JSONObject());
        return root;
    }

    private JSONObject copyJson(JSONObject value) throws JSONException { return value == null ? new JSONObject() : new JSONObject(value.toString()); }

    private void closePdfInternal() {
        try { if (renderer != null) renderer.close(); } catch (Exception ignored) { }
        try { if (pdfDescriptor != null) pdfDescriptor.close(); } catch (Exception ignored) { }
        renderer = null; pdfDescriptor = null;
    }

    private void showStatus(String value) {
        if (status == null) return;
        String display = value;
        int color = Color.rgb(54, 128, 94);
        int fill = Color.rgb(235, 248, 239);
        if (value.startsWith("正在扫描")) display = "扫描中";
        else if (value.startsWith("找到")) display = "已连接";
        else if (value.startsWith("正在打开") || value.startsWith("渲染")) display = "打开中";
        else if (value.startsWith("保存中") || value.startsWith("正在保存")) { display = "保存中"; color = Color.rgb(173, 112, 34); fill = Color.rgb(255, 246, 224); }
        else if (value.contains("失败") || value.contains("无法") || value.contains("超过")) { display = "需要处理"; color = Color.rgb(190, 69, 69); fill = Color.rgb(255, 238, 238); }
        else if (value.startsWith("先选择") || value.equals("未连接")) { display = "未连接"; color = Color.rgb(126, 91, 35); fill = Color.rgb(255, 247, 228); }
        status.setText(display);
        status.setTextColor(color);
        status.setBackground(roundRect(fill, dp(16), Color.TRANSPARENT, 0));
        status.setContentDescription(value);
    }
    private String shortError(Exception error) {
        String text = error.getMessage();
        return text == null || text.isEmpty() ? error.getClass().getSimpleName() : text;
    }

    @Override protected void onPause() { if (dirty) enqueueSave(); super.onPause(); }
    @Override protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null); io.shutdownNow(); closePdfInternal(); super.onDestroy();
    }

    private static final class PdfEntry {
        final String name, id, parentId, path; final Uri uri;
        PdfEntry(String name, String id, String parentId, Uri uri, String path) {
            this.name = name; this.id = id; this.parentId = parentId; this.uri = uri; this.path = path;
        }
    }

    private final class PdfAdapter extends BaseAdapter {
        @Override public int getCount() { return pdfs.size(); }
        @Override public Object getItem(int position) { return pdfs.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, android.view.ViewGroup parent) {
            PdfEntry entry = pdfs.get(position);
            FrameLayout outer = new FrameLayout(MainActivity.this);
            outer.setPadding(0, dp(5), 0, dp(5));
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(10), dp(14), dp(10));
            row.setBackground(roundRect(Color.WHITE, dp(18), Color.rgb(232, 234, 242), dp(1)));

            TextView badge = label("PDF", 11, Color.rgb(83, 109, 255));
            badge.setGravity(Gravity.CENTER);
            badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            badge.setBackground(roundRect(Color.rgb(236, 239, 255), dp(11), Color.TRANSPARENT, 0));
            row.addView(badge, new LinearLayout.LayoutParams(dp(48), dp(42)));

            LinearLayout text = new LinearLayout(MainActivity.this);
            text.setOrientation(LinearLayout.VERTICAL);
            text.setGravity(Gravity.CENTER_VERTICAL);
            text.setPadding(dp(12), 0, dp(6), 0);
            TextView title = label(entry.name, 14, Color.rgb(31, 36, 51));
            title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            TextView path = label(entry.path, 11, Color.rgb(121, 128, 150));
            text.addView(title, new LinearLayout.LayoutParams(-1, dp(23)));
            text.addView(path, new LinearLayout.LayoutParams(-1, dp(19)));
            row.addView(text, new LinearLayout.LayoutParams(0, -1, 1f));

            TextView arrow = label("›", 24, Color.rgb(151, 158, 178));
            arrow.setGravity(Gravity.CENTER);
            row.addView(arrow, new LinearLayout.LayoutParams(dp(32), -1));
            outer.addView(row, new FrameLayout.LayoutParams(-1, -1));
            return outer;
        }
    }

    private static final class SaveResult {
        final JSONObject root; final String hash; final boolean merged;
        SaveResult(JSONObject root, String hash, boolean merged) { this.root = root; this.hash = hash; this.merged = merged; }
    }

    public static final class PdfInkView extends View {
        enum Mode { PEN, ERASER }
        interface Callback { void onStrokeCommitted(JSONObject stroke); void onPageReplaced(JSONArray strokes); }
        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint inkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Callback callback;
        private final ScaleGestureDetector scaleDetector;
        private Bitmap bitmap; private JSONArray strokes = new JSONArray(); private Mode mode = Mode.PEN;
        private float baseScale = 1f, zoom = 1f, offsetX, offsetY, lastFingerX, lastFingerY;
        private boolean fingerPanning; private JSONArray currentPoints; private long strokeStart;

        PdfInkView(Context context, Callback callback) {
            super(context); this.callback = callback; setBackgroundColor(Color.rgb(23, 25, 30));
            setLayerType(View.LAYER_TYPE_HARDWARE, null);
            scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector detector) {
                    zoom = Math.max(0.7f, Math.min(4f, zoom * detector.getScaleFactor())); clampOffset(); invalidate(); return true;
                }
            });
        }
        Mode getMode() { return mode; }
        void setMode(Mode mode) { this.mode = mode; }
        void setPage(Bitmap bitmap, JSONArray strokes, int pageNumber, int pageCount) {
            this.bitmap = bitmap; this.strokes = strokes == null ? new JSONArray() : strokes;
            zoom = 1f; offsetX = offsetY = 0; requestLayout(); invalidate();
        }
        void setStrokes(JSONArray strokes) { this.strokes = strokes == null ? new JSONArray() : strokes; invalidate(); }
        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) { super.onSizeChanged(width, height, oldWidth, oldHeight); clampOffset(); }

        private void updateScale() {
            if (bitmap == null || getWidth() == 0 || getHeight() == 0) return;
            float fitW = (getWidth() - dp(24)) / (float) bitmap.getWidth();
            float fitH = (getHeight() - dp(24)) / (float) bitmap.getHeight();
            baseScale = Math.max(0.01f, Math.min(fitW, fitH));
        }
        private void clampOffset() {
            updateScale(); if (bitmap == null) return;
            float scale = baseScale * zoom, contentW = bitmap.getWidth() * scale, contentH = bitmap.getHeight() * scale;
            float centerX = (getWidth() - contentW) / 2f, centerY = (getHeight() - contentH) / 2f;
            float minX = Math.min(centerX, getWidth() - contentW - dp(12)), maxX = Math.max(centerX, dp(12));
            float minY = Math.min(centerY, getHeight() - contentH - dp(12)), maxY = Math.max(centerY, dp(12));
            offsetX = Math.max(minX, Math.min(maxX, centerX + offsetX)) - centerX;
            offsetY = Math.max(minY, Math.min(maxY, centerY + offsetY)) - centerY;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (bitmap == null) {
                Paint text = new Paint(Paint.ANTI_ALIAS_FLAG); text.setColor(Color.LTGRAY); text.setTextSize(dp(16));
                canvas.drawText("选择仓库目录，再打开一个 PDF", dp(24), dp(48), text); return;
            }
            updateScale(); float scale = baseScale * zoom;
            float contentW = bitmap.getWidth() * scale, contentH = bitmap.getHeight() * scale;
            float x = (getWidth() - contentW) / 2f + offsetX, y = (getHeight() - contentH) / 2f + offsetY;
            canvas.save(); canvas.translate(x, y); canvas.scale(scale, scale); canvas.drawBitmap(bitmap, 0, 0, bitmapPaint);
            drawStrokes(canvas); canvas.restore();
        }

        private void drawStrokes(Canvas canvas) {
            for (int i = 0; i < strokes.length(); i++) {
                JSONObject stroke = strokes.optJSONObject(i); if (stroke == null) continue;
                JSONArray points = stroke.optJSONArray("p"); if (points == null || points.length() == 0) continue;
                try { inkPaint.setColor(Color.parseColor(stroke.optString("c", "#2457D6"))); }
                catch (Exception e) { inkPaint.setColor(Color.BLUE); }
                inkPaint.setAlpha("highlighter".equals(stroke.optString("t", "")) ? 82 : 235);
                float width = (float) stroke.optDouble("w", 2.0) * bitmap.getWidth() / 1000f;
                inkPaint.setStyle(Paint.Style.STROKE); inkPaint.setStrokeWidth(Math.max(1.2f, width));
                inkPaint.setStrokeCap(Paint.Cap.ROUND); inkPaint.setStrokeJoin(Paint.Join.ROUND); path.reset();
                boolean moved = false;
                for (int p = 0; p < points.length(); p++) {
                    JSONArray point = points.optJSONArray(p); if (point == null || point.length() < 2) continue;
                    float px = (float) point.optDouble(0) * bitmap.getWidth(), py = (float) point.optDouble(1) * bitmap.getHeight();
                    if (!moved) { path.moveTo(px, py); moved = true; } else path.lineTo(px, py);
                }
                if (moved) {
                    if (points.length() == 1) {
                        JSONArray point = points.optJSONArray(0);
                        canvas.drawCircle((float) point.optDouble(0) * bitmap.getWidth(), (float) point.optDouble(1) * bitmap.getHeight(), Math.max(1.5f, width / 2f), inkPaint);
                    } else canvas.drawPath(path, inkPaint);
                }
            }
            inkPaint.setAlpha(255);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            scaleDetector.onTouchEvent(event);
            boolean stylus = event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS || event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER;
            int action = event.getActionMasked();
            if (stylus) {
                getParent().requestDisallowInterceptTouchEvent(true);
                if (action == MotionEvent.ACTION_DOWN) {
                    float[] point = normalized(event.getX(), event.getY()); strokeStart = event.getEventTime();
                    if (mode == Mode.ERASER || event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER) eraseAt(point[0], point[1]);
                    else { currentPoints = new JSONArray(); addSample(event, point[0], point[1]); }
                    invalidate(); return true;
                }
                if (action == MotionEvent.ACTION_MOVE) {
                    if (mode == Mode.ERASER || event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER) {
                        float[] point = normalized(event.getX(), event.getY()); eraseAt(point[0], point[1]);
                    } else if (currentPoints != null) {
                        for (int h = 0; h < event.getHistorySize(); h++) {
                            float[] point = normalized(event.getHistoricalX(h), event.getHistoricalY(h));
                            addHistorical(event, h, point[0], point[1]);
                        }
                        float[] point = normalized(event.getX(), event.getY()); addSample(event, point[0], point[1]);
                    }
                    invalidate(); return true;
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if (currentPoints != null && currentPoints.length() > 0 && action == MotionEvent.ACTION_UP) {
                        try {
                            JSONObject stroke = new JSONObject(); stroke.put("id", UUID.randomUUID().toString());
                            stroke.put("t", "ballpoint"); stroke.put("c", "#2457D6"); stroke.put("w", 1.5);
                            stroke.put("p", currentPoints); stroke.put("engine", 2); stroke.put("input", 2);
                            stroke.put("pressure", true); stroke.put("zoom", 1.0); stroke.put("penProfile", "android");
                            callback.onStrokeCommitted(stroke);
                        } catch (JSONException ignored) { }
                    }
                    currentPoints = null; getParent().requestDisallowInterceptTouchEvent(false); invalidate(); return true;
                }
                return true;
            }
            if (action == MotionEvent.ACTION_DOWN && event.getPointerCount() == 1) {
                lastFingerX = event.getX(); lastFingerY = event.getY(); fingerPanning = true; return true;
            }
            if (action == MotionEvent.ACTION_MOVE && fingerPanning && event.getPointerCount() == 1 && !scaleDetector.isInProgress()) {
                offsetX += event.getX() - lastFingerX; offsetY += event.getY() - lastFingerY;
                lastFingerX = event.getX(); lastFingerY = event.getY(); clampOffset(); invalidate(); return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                fingerPanning = false; getParent().requestDisallowInterceptTouchEvent(false); return true;
            }
            return true;
        }

        private void addHistorical(MotionEvent event, int index, float x, float y) {
            putPoint(x, y, event.getHistoricalPressure(0, index), event.getHistoricalEventTime(index) - strokeStart, 0, 0);
        }
        private void addSample(MotionEvent event, float x, float y) {
            float pressure = event.getPressure(0); if (!Float.isFinite(pressure) || pressure <= 0) pressure = 0.6f;
            putPoint(x, y, pressure, event.getEventTime() - strokeStart, event.getAxisValue(MotionEvent.AXIS_TILT), event.getOrientation(0));
        }
        private void putPoint(float x, float y, float pressure, long time, float tx, float ty) {
            if (currentPoints == null || x < -0.1f || x > 1.1f || y < -0.1f || y > 1.1f) return;
            try {
                JSONArray point = new JSONArray();
                point.put(Math.max(0, Math.min(1, x))); point.put(Math.max(0, Math.min(1, y)));
                point.put(Math.max(0, Math.min(1, pressure))); point.put(Math.max(0, time)); point.put(tx); point.put(ty);
                currentPoints.put(point);
            } catch (JSONException ignored) { }
        }
        private float[] normalized(float x, float y) {
            updateScale(); float scale = baseScale * zoom;
            float contentW = bitmap == null ? 1 : bitmap.getWidth() * scale, contentH = bitmap == null ? 1 : bitmap.getHeight() * scale;
            float left = (getWidth() - contentW) / 2f + offsetX, top = (getHeight() - contentH) / 2f + offsetY;
            return new float[]{(x - left) / (bitmap.getWidth() * scale), (y - top) / (bitmap.getHeight() * scale)};
        }
        private void eraseAt(float x, float y) {
            if (bitmap == null || x < 0 || x > 1 || y < 0 || y > 1) return;
            float radius = 18f / bitmap.getWidth(); JSONArray kept = new JSONArray(); boolean removed = false;
            for (int i = 0; i < strokes.length(); i++) {
                JSONObject stroke = strokes.optJSONObject(i); boolean hit = false;
                JSONArray points = stroke == null ? null : stroke.optJSONArray("p");
                if (points != null) for (int p = 0; p < points.length(); p++) {
                    JSONArray point = points.optJSONArray(p);
                    if (point != null && Math.hypot(point.optDouble(0) - x, point.optDouble(1) - y) <= radius) { hit = true; break; }
                }
                if (!hit && stroke != null) kept.put(stroke); else removed = true;
            }
            if (removed) { strokes = kept; callback.onPageReplaced(kept); }
        }
        private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    }
}
