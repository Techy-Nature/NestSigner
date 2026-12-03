package io.github.techynature.nestsigner;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import io.github.techynature.nestsigner.core.ApkUnpacker;

/**
 * Makes a new folder inside a folder picked with the system folder picker, and writes files into it.
 *
 * With "All files access" granted, it writes straight to storage, which is much faster for APKs with
 * thousands of files. Otherwise it goes through the picker's storage service, retrying when that
 * service briefly stops responding.
 */
final class TreeWriter implements ApkUnpacker.Sink {

    private static final String FILE_MIME = "application/octet-stream";

    final Uri treeUri;
    /** The new folder's id, so the Sign screen can open it later. */
    final String folderDocId;
    /** The new folder's name as storage shows it. */
    final String folderName;

    private final ContentResolver cr;
    private final File directRoot; // null when going through the storage service
    private final Map<String, String> dirIds = new HashMap<>();

    private TreeWriter(ContentResolver cr, Uri treeUri, String folderDocId, String folderName, File directRoot) {
        this.cr = cr;
        this.treeUri = treeUri;
        this.folderDocId = folderDocId;
        this.folderName = folderName;
        this.directRoot = directRoot;
        dirIds.put("", folderDocId);
    }

    /** Whether files are written straight to storage rather than through the storage service. */
    boolean isDirect() {
        return directRoot != null;
    }

    /**
     * Creates a new, empty folder called {@code wanted} inside the picked folder. If that name is
     * taken, " (2)", " (3)" and so on is added, so nothing that's already there is touched.
     */
    static TreeWriter newFolder(Context ctx, Uri treeUri, String wanted) throws IOException {
        ContentResolver cr = ctx.getContentResolver();
        String clean = cleanName(wanted);
        String parentId = DocumentsContract.getTreeDocumentId(treeUri);

        File parentDir = SafFolder.directPath(treeUri, null);
        if (parentDir != null && parentDir.canWrite()) {
            String name = clean;
            for (int i = 2; new File(parentDir, name).exists(); i++) name = clean + " (" + i + ")";
            File dir = new File(parentDir, name);
            if (!dir.mkdirs()) throw new IOException("Couldn't create the folder " + name + ".");
            return new TreeWriter(cr, treeUri, SafFolder.childDocumentId(parentId, name), name, dir);
        }

        Set<String> taken = childNames(cr, treeUri, parentId);
        String name = clean;
        for (int i = 2; taken.contains(name.toLowerCase(Locale.ROOT)); i++) name = clean + " (" + i + ")";
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId);
        Uri created = createWithRetry(cr, parent, DocumentsContract.Document.MIME_TYPE_DIR, name);
        return new TreeWriter(cr, treeUri, DocumentsContract.getDocumentId(created),
                displayName(cr, created, name), null);
    }

    @Override
    public OutputStream create(String path) throws IOException {
        if (directRoot != null) {
            File f = new File(directRoot, path);
            File parent = f.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new IOException("Couldn't create the folder " + parentOf(path) + ".");
            }
            return new FileOutputStream(f);
        }
        String dirId = ensureDir(parentOf(path));
        String fileName = path.substring(path.lastIndexOf('/') + 1);
        Uri doc = createWithRetry(cr, DocumentsContract.buildDocumentUriUsingTree(treeUri, dirId), FILE_MIME, fileName);
        OutputStream out = null;
        for (String mode : new String[] {"w", "rwt", "wt"}) {
            try {
                out = cr.openOutputStream(doc, mode);
                if (out != null) break;
            } catch (Exception ignored) {
                // try the next mode
            }
        }
        if (out == null) throw new IOException("Couldn't open " + path + " for writing.");
        return out;
    }

    @Override
    public void mkdirs(String path) throws IOException {
        if (directRoot != null) {
            File d = new File(directRoot, path);
            if (!d.isDirectory() && !d.mkdirs()) throw new IOException("Couldn't create the folder " + path + ".");
            return;
        }
        ensureDir(path);
    }

    /** Returns the id of the folder at {@code rel}, creating it and its parents if needed. */
    private String ensureDir(String rel) throws IOException {
        String id = dirIds.get(rel);
        if (id != null) return id;
        String parentId = ensureDir(parentOf(rel));
        String name = rel.substring(rel.lastIndexOf('/') + 1);
        Uri created = createWithRetry(cr, DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId),
                DocumentsContract.Document.MIME_TYPE_DIR, name);
        id = DocumentsContract.getDocumentId(created);
        dirIds.put(rel, id);
        return id;
    }

    private static String parentOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    /** The storage service can drop out under heavy use and restart; wait and try again. */
    private static Uri createWithRetry(ContentResolver cr, Uri parent, String mime, String name) throws IOException {
        Throwable last = null;
        for (int attempt = 0; attempt <= SafFolder.BACKOFF_MS.length; attempt++) {
            try {
                Uri u = DocumentsContract.createDocument(cr, parent, mime, name);
                if (u != null) return u;
            } catch (Exception e) {
                last = e;
                if (!SafFolder.isTransient(e)) break;
            }
            if (attempt < SafFolder.BACKOFF_MS.length) SafFolder.sleep(SafFolder.BACKOFF_MS[attempt]);
        }
        throw new IOException("Couldn't create " + name + (last == null || last.getMessage() == null
                ? "." : ": " + last.getMessage()), last);
    }

    private static Set<String> childNames(ContentResolver cr, Uri treeUri, String parentId) {
        Set<String> names = new HashSet<>();
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId);
        try (Cursor c = cr.query(children, new String[] {DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null, null, null)) {
            while (c != null && c.moveToNext()) {
                String n = c.getString(0);
                if (n != null) names.add(n.toLowerCase(Locale.ROOT));
            }
        } catch (Throwable ignored) {
            // if listing fails, the storage service picks a free name itself
        }
        return names;
    }

    private static String displayName(ContentResolver cr, Uri doc, String fallback) {
        try (Cursor c = cr.query(doc, new String[] {DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Throwable ignored) {
            // fall through
        }
        return fallback;
    }

    /** A name that's safe for a file or folder on any phone storage. */
    static String cleanName(String wanted) {
        String n = wanted == null ? "" : wanted.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", "_").trim();
        while (n.startsWith(".")) n = n.substring(1);
        if (n.length() > 100) n = n.substring(0, 100).trim();
        return n.isEmpty() ? "app" : n;
    }
}
