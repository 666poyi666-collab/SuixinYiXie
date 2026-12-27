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
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 平板原生 PDF + 手写验证原型。生产仓库仍由 Obsidian 插件负责全部业务逻辑。 */
public final class MainActivity extends Activity {
    private static final int PICK_TREE = 1001;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final ExecutorService io = Executors.newSingleThreadExecutor();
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
    private InkStore store;
    private InkStore.Page edits;
    private PdfEntry document;
    private boolean busy, saving, destroyed;
    private Runnable afterSave;
    private final java.util.ArrayDeque<JSONArray> undo = new java.util.ArrayDeque<>(), redo = new java.util.ArrayDeque<>();
    private TextView undoButton, redoButton;
    private EditText filter;
    private final List<PdfEntry> library = new ArrayList<>();
    private final List<PdfEntry> scanned = new ArrayList<>();
    private SharedPreferences preferences() { return getSharedPreferences("handnote", MODE_PRIVATE); }
    private int currentPage;
    private int pageCount;
    private boolean dirty;
    private volatile int saveVersion;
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
        hero.setPadding(dp(16), dp(16), dp(16), dp(16));
        hero.setBackground(roundRect(Color.WHITE, dp(16), Color.rgb(227,232,240), 1));
        TextView resume = label("继续阅读", 13, Color.rgb(82,95,130));
        hero.addView(resume, new LinearLayout.LayoutParams(-1,dp(28)));
        TextView recent = label(preferences().getString("lastTitle", "还没有阅读记录"), 16, Color.rgb(31,36,51));
        recent.setMaxLines(2);
        recent.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        recent.setOnClickListener(v -> {
            for (PdfEntry entry : library) if (entry.id.equals(preferences().getString("lastId",""))) {
                openPdf(entry); return;
            }
            showStatus("请先选择对应仓库");
        });
        hero.addView(recent, new LinearLayout.LayoutParams(-1, dp(58)));
        TextView chooseButton = actionButton("选择仓库", true);
        chooseButton.setOnClickListener(v -> { if (!busy) chooseVault(); });
        hero.addView(chooseButton, new LinearLayout.LayoutParams(-1, dp(44)));
        filter = new EditText(this);
        filter.setHint("搜索讲义名或文件夹");
        filter.setTextSize(15);
        filter.setSingleLine();
        filter.setPadding(dp(16),0,dp(16),0);
        filter.setBackground(roundRect(Color.WHITE, dp(14), Color.rgb(222,228,240), dp(1)));
        filter.addTextChangedListener(new android.text.TextWatcher() {
            public void onTextChanged(CharSequence text,int start,int before,int count) { refreshList(); }
            public void beforeTextChanged(CharSequence x,int a,int b,int c) {}
            public void afterTextChanged(android.text.Editable x) {}
        });
        libraryPanel.setTag(recent);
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
        libraryPanel.addView(hero, new LinearLayout.LayoutParams(wideLibrary ? dp(244) : -1, dp(164)));
        LinearLayout documentsColumn = new LinearLayout(this);
        documentsColumn.setOrientation(LinearLayout.VERTICAL);
        documentsColumn.setPadding(wideLibrary ? dp(18) : 0, wideLibrary ? 0 : dp(12), 0, 0);
        documentsColumn.addView(filter, new LinearLayout.LayoutParams(-1, dp(48)));
        documentsColumn.addView(listArea, new LinearLayout.LayoutParams(-1, 0, 1f));
        libraryPanel.addView(documentsColumn, new LinearLayout.LayoutParams(wideLibrary ? 0 : -1, wideLibrary ? -1 : 0, 1f));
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
        bottomTools.setPadding(0, 0, 0, 0);
        bottomTools.setBackground(roundRect(Color.WHITE, dp(22), Color.rgb(228, 231, 240), dp(1)));
        bottomTools.setVisibility(View.GONE);
        penButton = toolItem("书写");
        penButton.setOnClickListener(v -> { inkView.setMode(PdfInkView.Mode.PEN); updateModeButtons(); });
        eraserButton = toolItem("整笔擦除");
        eraserButton.setOnClickListener(v -> { inkView.setMode(PdfInkView.Mode.ERASER); updateModeButtons(); });
        undoButton = toolItem("撤销");
        redoButton = toolItem("重做");
        undoButton.setOnClickListener(v -> history(undo, redo));
        redoButton.setOnClickListener(v -> history(redo, undo));
        TextView save = toolItem("保存");
        save.setOnClickListener(v -> { if (dirty) enqueueSave(); });
        TextView fit = toolItem("适宽");
        fit.setOnClickListener(v -> inkView.toggleFit());
        for (TextView button : new TextView[]{penButton,eraserButton,undoButton,redoButton,fit,save})
            bottomTools.addView(button, new LinearLayout.LayoutParams(dp(78),dp(44)));
        root.addView(bottomTools, new LinearLayout.LayoutParams(-1,dp(50)));
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));
        status.setOnClickListener(v -> android.widget.Toast.makeText(this, status.getContentDescription(),
                android.widget.Toast.LENGTH_LONG).show());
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
        if (busy || inkView.writing()) return;
        if (dirty) { leaveAfterSave(this::showLibrary); return; }
        if (document != null) {
            ((TextView) libraryPanel.getTag()).setText(preferences().getString("lastTitle",""));
            document = null;
            edits = null;
            io.execute(this::closePdfInternal);
            inkView.setPage(null, null, 0, 0);
        }
        refreshList();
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
        busy = true;
        scanned.clear();
        visitedDirectories.clear();
        io.submit(() -> {
            try {
                scanDirectory(DocumentsContract.getTreeDocumentId(treeUri), "", 0);
                Collections.sort(scanned, (a, b) -> a.path.compareToIgnoreCase(b.path));
                mainHandler.post(() -> {
                    busy = false; library.clear(); library.addAll(scanned); refreshList();
                    showStatus("找到 " + pdfs.size() + " 个 PDF，选择要打开的文件");
                });
            } catch (Exception e) { mainHandler.post(() -> { busy = false; showStatus("扫描失败：" + shortError(e)); }); }
        });
    }

    private void scanDirectory(String directoryId, String prefix, int depth) {
        if (depth > 12 || scanned.size() > 5000 || !visitedDirectories.add(directoryId)) return;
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
                    scanned.add(new PdfEntry(name, id, directoryId, document,
                            prefix.isEmpty() ? name : prefix + "/" + name));
                }
            }
        }
    }

    private void refreshList() {
        String query = filter.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
        pdfs.clear();
        for (PdfEntry entry : library)
            if (entry.path.toLowerCase(java.util.Locale.ROOT).contains(query)) pdfs.add(entry);
        pdfList.setAdapter(new PdfAdapter());
    }

    private void openPdf(PdfEntry entry) {
        if (busy || document != null) return;
        loadPage(entry, preferences().getInt("page:" + entry.id, 0), true);
    }

    private void loadPage(PdfEntry entry, int requested, boolean opening) {
        if (busy || inkView.writing()) return;
        if (dirty) { leaveAfterSave(() -> loadPage(entry, requested, opening)); return; }
        busy = true;
        inkView.setEnabled(false);
        showStatus("正在打开 " + entry.path);
        InkStore target = opening ? new InkStore(this, treeUri, entry.parentId, entry.name) : store;
        io.execute(() -> {
            try {
                if (opening) {
                    closePdfInternal();
                    pdfDescriptor = getContentResolver().openFileDescriptor(entry.uri, "r");
                    if (pdfDescriptor == null) throw new java.io.IOException("无法打开 PDF");
                    renderer = new PdfRenderer(pdfDescriptor);
                    pdfDescriptor = null; // renderer owns it
                }
                int total = renderer.getPageCount();
                int index = Math.max(0, Math.min(total - 1, requested));
                InkStore.Page loaded = target.load(index + 1);
                Bitmap bitmap;
                try (PdfRenderer.Page page = renderer.openPage(index)) {
                    int width = Math.min(2400, Math.max(1200, page.getWidth() * 3));
                    int height = Math.max(1, Math.round(width * (float)page.getHeight() / page.getWidth()));
                    if ((long) width * height > 12000000) throw new java.io.IOException("页面尺寸过大");
                    bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    bitmap.eraseColor(Color.WHITE);
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                }
                mainHandler.post(() -> {
                    if (destroyed) return;
                    currentPage = index; pageCount = total; document = entry; store = target;
                    edits = loaded; dirty = loaded.strokes != loaded.base;
                    busy = false; undo.clear(); redo.clear(); buttons();
                    inkView.setPage(bitmap, edits.strokes, index+1, total);
                    inkView.setEnabled(true);
                    pageField.setText(String.valueOf(index + 1));
                    pageTotal.setText("/ " + total);
                    appName.setVisibility(View.GONE);
                    documentTitle.setText(entry.name);
                    documentTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                    pageControls.setVisibility(View.VISIBLE);
                    libraryPanel.setVisibility(View.GONE);
                    inkView.setVisibility(View.VISIBLE);
                    bottomTools.setVisibility(View.VISIBLE);
                    preferences().edit().putInt("page:" + entry.id, index).putString("lastId", entry.id)
                            .putString("lastTitle", "第 " + (index + 1) + " 页 · " + entry.name).apply();
                    showStatus(dirty ? "本机草稿" : "已载入");
                });
            } catch (Exception e) {
                if (opening) closePdfInternal();
                mainHandler.post(() -> {
                    busy = false; inkView.setEnabled(true);
                    pageField.setText(String.valueOf(currentPage + 1));
                    showStatus("打开失败：" + shortError(e));
                });
            }
        });
    }

    private void changePage(int delta) {
        if (document == null || busy || inkView.writing()) return;
        int next = Math.max(0, Math.min(pageCount - 1, currentPage + delta));
        if (next != currentPage) loadPage(document, next, false);
    }

    private void goToPage() {
        if (document == null || busy) return;
        try { loadPage(document, Integer.parseInt(pageField.getText().toString()) - 1, false); }
        catch (NumberFormatException e) { pageField.setText(String.valueOf(currentPage + 1)); }
    }

    private void addStroke(JSONObject stroke) {
        JSONArray next = new JSONArray();
        for (int i = 0; i < edits.strokes.length(); i++) next.put(edits.strokes.opt(i));
        next.put(stroke);
        replacePage(next);
    }

    private void replacePage(JSONArray strokes) {
        undo.push(edits.strokes);
        if (undo.size() > 60) undo.removeLast();
        redo.clear();
        updatePage(strokes);
    }

    private void history(java.util.ArrayDeque<JSONArray> from, java.util.ArrayDeque<JSONArray> to) {
        if (from.isEmpty() || busy || inkView.writing() || afterSave != null) return;
        to.push(edits.strokes);
        updatePage(from.pop());
    }

    private void buttons() {
        undoButton.setAlpha(undo.isEmpty() ? .35f : 1f);
        redoButton.setAlpha(redo.isEmpty() ? .35f : 1f);
    }

    private void updatePage(JSONArray strokes) {
        edits = new InkStore.Page(edits.base, strokes, edits.existed);
        inkView.setStrokes(strokes);
        buttons();
        dirty = true;
        int version = ++saveVersion;
        InkStore target = store;
        InkStore.Page snapshot = edits;
        int page = currentPage + 1;
        io.execute(() -> {
            if (version != saveVersion) return;
            try { target.journal(page, snapshot); }
            catch (Exception e) { mainHandler.post(() -> {
                if (version == saveVersion && dirty) showStatus("草稿失败：" + shortError(e));
            }); }
        });
        mainHandler.removeCallbacks(delayedSave);
        mainHandler.postDelayed(delayedSave, 650);
        showStatus("正在保存");
    }

    private void leaveAfterSave(Runnable action) {
        if (afterSave != null) return;
        afterSave = action;
        inkView.setEnabled(false);
        enqueueSave();
    }

    private void enqueueSave() {
        if (!dirty || saving || destroyed) return;
        mainHandler.removeCallbacks(delayedSave);
        saving = true;
        int version = saveVersion, page = currentPage + 1;
        InkStore target = store;
        InkStore.Page snapshot = edits;
        showStatus("保存中");
        io.execute(() -> {
            try {
                InkStore.Page saved = target.save(page, snapshot);
                boolean external = !saved.strokes.toString().equals(snapshot.strokes.toString());
                mainHandler.post(() -> {
                    if (destroyed) return;
                    saving = false;
                    try {
                        if (external) { undo.clear(); redo.clear(); buttons(); }
                        if (version != saveVersion) {
                            JSONArray newer = external ? InkPage.merge(snapshot.strokes, edits.strokes, saved.strokes) : edits.strokes;
                            edits = new InkStore.Page(saved.base, newer, true);
                            inkView.setStrokes(newer);
                            enqueueSave();
                            return;
                        }
                        edits = saved; dirty = false;
                        if (external && inkView.writing()) inkView.rebaseErase(snapshot.strokes, saved.strokes);
                        else if (external) inkView.setStrokes(saved.strokes);
                        showStatus(external ? "已合并" : "已保存");
                        Runnable action = afterSave; afterSave = null;
                        inkView.setEnabled(true);
                        if (action != null) action.run();
                    } catch (Exception e) { failedSave(e); }
                });
            } catch (Exception e) { mainHandler.post(() -> failedSave(e)); }
        });
    }

    private void failedSave(Exception error) {
        saving = false; afterSave = null;
        inkView.setEnabled(true);
        pageField.setText(String.valueOf(currentPage + 1));
        showStatus("保存失败：" + shortError(error));
    }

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
        else if (value.contains("失败") || value.contains("无法") || value.contains("超过")) { display = "查看错误"; if (!destroyed) android.widget.Toast.makeText(this,value,android.widget.Toast.LENGTH_LONG).show(); color = Color.rgb(190, 69, 69); fill = Color.rgb(255, 238, 238); }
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
        destroyed = true; mainHandler.removeCallbacksAndMessages(null); io.execute(this::closePdfInternal); super.onDestroy();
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

    public static final class PdfInkView extends View {
        enum Mode { PEN, ERASER }
        interface Callback { void onStrokeCommitted(JSONObject stroke); void onPageReplaced(JSONArray strokes); }
        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint inkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Callback callback;
        private final ScaleGestureDetector scaleDetector;
        private Bitmap bitmap; private JSONArray strokes = new JSONArray(); private Mode mode = Mode.PEN;
        private float baseScale = 1f, zoom = 1f, offsetX, offsetY, lastFingerX, lastFingerY;
        private boolean fingerPanning, erasing, fitWidth;
        private JSONArray currentPoints, beforeErase;
        private long strokeStart;
        private int penId = -1;
        private final Path live = new Path();
        private float firstX, firstY;
        private final ArrayList<Path> paths = new ArrayList<>();
        boolean writing() { return penId != -1; }
        void rebaseErase(JSONArray original, JSONArray saved) throws Exception {
            if (erasing) {
                setStrokes(InkPage.merge(original, strokes, saved));
                beforeErase = saved;
            } else setStrokes(saved);
        }
        void toggleFit() {
            if (bitmap == null || writing() || !isEnabled()) return;
            fitWidth = !fitWidth; zoom = 1; offsetX = 0; offsetY = 0;
            updateScale();
            if (fitWidth) offsetY = Math.max(0,(bitmap.getHeight()*baseScale-getHeight())/2f+dp(12));
            clampOffset(); invalidate();
        }
        PdfInkView(Context context, Callback callback) {
            super(context); this.callback = callback; setBackgroundColor(Color.rgb(226, 230, 237));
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
            this.bitmap = bitmap; fitWidth = false; setStrokes(strokes);
            zoom = 1f; offsetX = offsetY = 0; requestLayout(); invalidate();
        }
        void setStrokes(JSONArray next) {
            if (strokes == next) return;
            strokes = next == null ? new JSONArray() : next;
            paths.clear();
            invalidate();
        }
        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) { super.onSizeChanged(width, height, oldWidth, oldHeight); clampOffset(); }

        private void updateScale() {
            if (bitmap == null || getWidth() == 0 || getHeight() == 0) return;
            float fitW = (getWidth() - dp(24)) / (float) bitmap.getWidth();
            float fitH = (getHeight() - dp(24)) / (float) bitmap.getHeight();
            baseScale = Math.max(0.01f, fitWidth ? fitW : Math.min(fitW, fitH));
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
            drawStrokes(canvas);
            if (currentPoints != null && currentPoints.length() > 0) {
                inkPaint.setColor(Color.rgb(36,87,214)); inkPaint.setAlpha(235);
                inkPaint.setStrokeWidth(Math.max(1.2f, bitmap.getWidth() * .0015f));
                inkPaint.setStrokeCap(Paint.Cap.ROUND); inkPaint.setStrokeJoin(Paint.Join.ROUND);
                inkPaint.setStyle(Paint.Style.STROKE);
                if (currentPoints.length() == 1) canvas.drawPoint(firstX, firstY, inkPaint);
                else canvas.drawPath(live, inkPaint);
            }
            canvas.restore();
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
                inkPaint.setStrokeCap(Paint.Cap.ROUND); inkPaint.setStrokeJoin(Paint.Join.ROUND);
                while (paths.size() <= i) paths.add(null);
                Path cached = paths.get(i);
                if (cached == null) {
                    cached = new Path();
                    for (int p = 0; p < points.length(); p++) {
                        JSONArray point = points.optJSONArray(p);
                        if (point == null || point.length() < 2) continue;
                        float x = (float)point.optDouble(0) * bitmap.getWidth();
                        float y = (float)point.optDouble(1) * bitmap.getHeight();
                        if (p == 0) cached.moveTo(x,y); else cached.lineTo(x,y);
                    }
                    paths.set(i,cached);
                }
                if (points.length() == 1) {
                    JSONArray point = points.optJSONArray(0);
                    if (point != null) canvas.drawPoint((float)point.optDouble(0)*bitmap.getWidth(),
                            (float)point.optDouble(1)*bitmap.getHeight(), inkPaint);
                } else canvas.drawPath(cached,inkPaint);
            }
            inkPaint.setAlpha(255);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (bitmap == null || !isEnabled()) return true;
            int action = event.getActionMasked(), index = event.getActionIndex();
            int tool = event.getToolType(index);
            if (!writing() && (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN)
                    && (tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER)) {
                penId = event.getPointerId(index); fingerPanning = false;
                getParent().requestDisallowInterceptTouchEvent(true);
                requestUnbufferedDispatch(event);
                strokeStart = event.getEventTime();
                erasing = mode == Mode.ERASER || tool == MotionEvent.TOOL_TYPE_ERASER;
                if (erasing) beforeErase = strokes;
                else { live.reset(); currentPoints = new JSONArray(); }
            }
            if (writing()) {
                int pointIndex = event.findPointerIndex(penId);
                boolean finish = (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP)
                        && index == pointIndex;
                boolean cancel = action == MotionEvent.ACTION_CANCEL || pointIndex < 0 ||
                        (finish && (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0);
                if (!cancel && (action == MotionEvent.ACTION_MOVE || finish || event.getPointerId(index) == penId)) {
                    for (int h = 0; h < event.getHistorySize(); h++) {
                        float[] pt = normalized(event.getHistoricalX(pointIndex,h),event.getHistoricalY(pointIndex,h));
                        if (erasing) eraseAt(pt[0],pt[1]);
                        else putPoint(pt[0],pt[1],event.getHistoricalPressure(pointIndex,h),
                                event.getHistoricalEventTime(h)-strokeStart,0,0);
                    }
                    float[] pt = normalized(event.getX(pointIndex),event.getY(pointIndex));
                    if (erasing) eraseAt(pt[0],pt[1]);
                    else putPoint(pt[0],pt[1],event.getPressure(pointIndex),event.getEventTime()-strokeStart,
                            event.getAxisValue(MotionEvent.AXIS_TILT,pointIndex),event.getOrientation(pointIndex));
                }
                if (cancel || finish) {
                    penId = -1;
                    if (erasing) {
                        if (cancel) setStrokes(beforeErase);
                        else if (beforeErase != strokes) callback.onPageReplaced(strokes);
                        beforeErase = null;
                    } else if (!cancel && currentPoints.length() > 0) {
                        try {
                            JSONObject stroke = new JSONObject().put("id",UUID.randomUUID().toString())
                                    .put("t","ballpoint").put("c","#2457D6").put("w",1.5)
                                    .put("p",currentPoints).put("engine",2).put("input",2)
                                    .put("pressure",true).put("zoom",zoom).put("penProfile","android");
                            callback.onStrokeCommitted(stroke);
                        } catch (JSONException e) { android.widget.Toast.makeText(getContext(),"笔迹创建失败",1).show(); }
                    }
                    currentPoints = null;
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                invalidate(); return true;
            }
            scaleDetector.onTouchEvent(event);
            if (event.getPointerCount() > 1) fingerPanning = false;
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

        private void putPoint(float x, float y, float pressure, long time, float tx, float ty) {
            if (currentPoints == null || x < -0.1f || x > 1.1f || y < -0.1f || y > 1.1f) return;
            try {
                JSONArray point = new JSONArray();
                point.put(Math.max(0, Math.min(1, x))); point.put(Math.max(0, Math.min(1, y)));
                point.put(Math.max(0, Math.min(1, pressure))); point.put(Math.max(0, time)); point.put(tx); point.put(ty);
                float px = (float)point.optDouble(0) * bitmap.getWidth();
                float py = (float)point.optDouble(1) * bitmap.getHeight();
                if (currentPoints.length() == 0) {
                    firstX = px; firstY = py; live.moveTo(px,py);
                } else {
                    JSONArray last = currentPoints.optJSONArray(currentPoints.length() - 1);
                    if ((float)last.optDouble(0) == (float)point.optDouble(0)
                            && (float)last.optDouble(1) == (float)point.optDouble(1)) return;
                    live.lineTo(px,py);
                }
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
            if (removed) setStrokes(kept);
        }
        private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    }
}
