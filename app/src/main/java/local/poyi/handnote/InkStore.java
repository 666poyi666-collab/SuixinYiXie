package local.poyi.handnote;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Arrays;

/** One immutable document address. All calls run on the serial storage worker. */
final class InkStore {
    private static final byte[] EMPTY = "{\"version\":3,\"pages\":{},\"saved\":{}}".getBytes(StandardCharsets.UTF_8);
    private final ContentResolver resolver;
    private final Uri tree;
    private final String parent, name;
    private final File directory;

    InkStore(Context context, Uri tree, String parent, String name) {
        this.resolver = context.getContentResolver();
        this.tree = tree;
        this.parent = parent;
        this.name = name + ".ink.json";
        this.directory = new File(context.getNoBackupFilesDir(), java.util.UUID.nameUUIDFromBytes(
                (tree + "/" + parent + "/" + name).getBytes(StandardCharsets.UTF_8)).toString());
    }

    static final class Page {
        final JSONArray base, strokes;
        final boolean existed;
        Page(JSONArray base, JSONArray strokes, boolean existed) {
            this.base = base; this.strokes = strokes; this.existed = existed;
        }
    }

    private Uri locate() throws IOException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
        try (Cursor cursor = resolver.query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cursor == null || cursor.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING))
                throw new IOException("目录尚未就绪");
            Uri found = null;
            while (cursor.moveToNext()) if (name.equals(cursor.getString(1))) {
                if (found != null) throw new IOException("检测到同名笔迹文件");
                found = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
            }
            return found;
        }
    }

    private InputStream open(Uri uri) throws IOException {
        InputStream in = resolver.openInputStream(uri);
        if (in == null) throw new IOException("无法读取笔迹");
        return in;
    }

    private AtomicFile draft(int page) {
        return new AtomicFile(new File(directory, "draft-" + page + ".json"));
    }

    Page load(int page) throws Exception {
        Uri uri = locate();
        JSONArray remote = uri == null ? new JSONArray() : InkPage.read(open(uri), page);
        AtomicFile pending = draft(page);
        if (!pending.getBaseFile().exists() && !new File(pending.getBaseFile() + ".bak").exists())
            return new Page(remote, remote, uri != null);
        JSONObject data = new JSONObject(new String(pending.readFully(), StandardCharsets.UTF_8));
        if (uri == null && data.getBoolean("existed")) throw new IOException("原文件暂时找不到，本机草稿仍在");
        JSONArray recovered = InkPage.merge(data.getJSONArray("base"), data.getJSONArray("local"), remote);
        if (remote.toString().equals(recovered.toString())) {
            pending.delete();
            return new Page(remote, remote, uri != null);
        }
        return new Page(remote, recovered, uri != null);
    }

    void journal(int page, Page state) throws Exception {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建恢复目录");
        JSONObject data = new JSONObject().put("base", state.base).put("local", state.strokes)
                .put("existed", state.existed);
        AtomicFile pending = draft(page);
        FileOutputStream stream = pending.startWrite();
        try {
            stream.write(data.toString().getBytes(StandardCharsets.UTF_8));
            pending.finishWrite(stream);
        } catch (Exception e) { pending.failWrite(stream); throw e; }
    }

    private static byte[] copy(InputStream input, OutputStream output) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = input; OutputStream out = output) {
            byte[] block = new byte[65536];
            int n;
            while ((n = in.read(block)) != -1) {
                digest.update(block, 0, n);
                if (out != null) out.write(block, 0, n);
            }
            if (out instanceof FileOutputStream) ((FileOutputStream) out).getFD().sync();
            return digest.digest();
        }
    }

    Page save(int page, Page state) throws Exception {
        journal(page, state);
        Uri uri = locate();
        if (uri == null && state.existed) throw new IOException("原文件已移动或删除，已暂停写回");
        File source = new File(directory, "incoming.json");
        File staged = new File(directory, "staged.json");
        File backup = new File(directory, "previous.json");
        byte[] before = copy(uri == null ? new ByteArrayInputStream(EMPTY) : open(uri), new FileOutputStream(source));
        JSONArray remote = InkPage.read(new FileInputStream(source), page);
        JSONArray result = InkPage.merge(state.base, state.strokes, remote);
        if (uri != null && remote.toString().equals(result.toString())) {
            draft(page).delete();
            source.delete();
            return new Page(result, result, true);
        }
        InkPage.write(new FileInputStream(source), page, result, new FileOutputStream(staged));
        JSONArray check = InkPage.read(new FileInputStream(staged), page);
        if (!check.toString().equals(result.toString())) throw new IOException("暂存校验失败");
        byte[] expected = copy(new FileInputStream(staged), null);
        Uri latest = locate();
        if (uri == null ? latest != null : !uri.equals(latest) || !Arrays.equals(before, copy(open(uri), null)))
            throw new IOException("文件刚更新，请重试保存");
        if (uri == null) {
            Uri folder = DocumentsContract.buildDocumentUriUsingTree(tree, parent);
            uri = DocumentsContract.createDocument(resolver, folder, "application/json", name);
            if (uri == null || !uri.equals(locate())) throw new IOException("无法按原名创建笔迹文件");
            source.delete();
        } else {
            Files.move(source.toPath(), backup.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
        // SAF has no universal conditional atomic replace. Retain the old file and journal on failure.
        OutputStream out = resolver.openOutputStream(uri, "wt");
        if (out == null) throw new IOException("无法写入笔迹文件");
        copy(new FileInputStream(staged), out);
        if (!uri.equals(locate()) || !Arrays.equals(expected, copy(open(uri), null)))
            throw new IOException("保存后校验失败，已保留备份");
        draft(page).delete();
        staged.delete();
        return new Page(result, result, true);
    }
}
