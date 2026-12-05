package io.github.techynature.nestsigner;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.techynature.nestsigner.core.ApkBundle;
import io.github.techynature.nestsigner.core.ApkUnpacker;
import io.github.techynature.nestsigner.core.RenamedFiles;

/**
 * The "Extract" screen. Two tools:
 * <ul>
 *   <li>From an installed app: saves a copy of an app on this device. Single-APK apps save as one
 *       .apk; split apps (base + split APKs) save as a .apks bundle or as a folder of APKs.</li>
 *   <li>Unzip an APK: unpacks an APK file into a new folder, ready to edit and then sign with
 *       "Unzipped folder" on the Sign screen.</li>
 * </ul>
 */
final class ExtractScreen {

    /** Hands a result over to the Sign screen. */
    interface Listener {
        void signApk(Uri uri, String name);

        void signFolder(Uri treeUri, String docId, String name);
    }

    static final int REQ_SAVE_APP_APK = 60;
    static final int REQ_SAVE_APP_BUNDLE = 61;
    static final int REQ_PICK_APP_FOLDER = 62;
    static final int REQ_PICK_UNZIP_APK = 63;
    static final int REQ_PICK_UNZIP_DEST = 64;

    private final Activity activity;
    private final ScrollView root;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private final TextView appName, appInfo, unzipName, errorText;
    private final Button chooseAppButton, saveApkButton, saveBundleButton, saveFolderButton;
    private final Button pickApkButton, findApkButton, unzipButton, resultSignButton;
    private final View splitGroup, accessGroup, resultCard;
    private final TextView resultTitle, resultText, resultNote;

    private InstalledApps.App app;
    private Uri unzipUri;
    private String unzipInputName;
    private boolean busy;

    // What "Sign this…" on the result card hands to the Sign screen
    private Uri resultApkUri;
    private String resultApkName;
    private Uri resultTreeUri;
    private String resultFolderDocId;
    private String resultFolderName;

    ExtractScreen(Activity activity, ScrollView root, Listener listener) {
        this.activity = activity;
        this.root = root;
        this.listener = listener;
        appName = find(R.id.extract_app_name);
        appInfo = find(R.id.extract_app_info);
        chooseAppButton = find(R.id.extract_choose_app);
        saveApkButton = find(R.id.extract_save_apk);
        splitGroup = find(R.id.extract_split_group);
        saveBundleButton = find(R.id.extract_save_bundle);
        saveFolderButton = find(R.id.extract_save_folder);
        unzipName = find(R.id.extract_unzip_name);
        pickApkButton = find(R.id.extract_pick_apk);
        findApkButton = find(R.id.extract_find_apks);
        unzipButton = find(R.id.extract_unzip_button);
        accessGroup = find(R.id.extract_access_group);
        errorText = find(R.id.extract_error_text);
        resultCard = find(R.id.extract_result_card);
        resultTitle = find(R.id.extract_result_title);
        resultText = find(R.id.extract_result_text);
        resultNote = find(R.id.extract_result_note);
        resultSignButton = find(R.id.extract_result_sign);

        chooseAppButton.setOnClickListener(v -> loadAppsAndPick());
        saveApkButton.setOnClickListener(v -> saveApp(REQ_SAVE_APP_APK));
        saveBundleButton.setOnClickListener(v -> saveApp(REQ_SAVE_APP_BUNDLE));
        saveFolderButton.setOnClickListener(v -> saveApp(REQ_PICK_APP_FOLDER));
        pickApkButton.setOnClickListener(v -> pickUnzipApk());
        findApkButton.setOnClickListener(v -> {
            if (!busy) ApkFinderDialog.show(activity, this::useFoundApk);
        });
        unzipButton.setOnClickListener(v -> onUnzipClicked());
        find(R.id.extract_access_button).setOnClickListener(v -> {
            if (!Ui.requestAllFilesAccess(activity)) {
                showError("Couldn't open the All files access setting on this device.");
            }
        });
        resultSignButton.setOnClickListener(v -> onSignResult());
        find(R.id.extract_again_button).setOnClickListener(v -> {
            resultCard.setVisibility(View.GONE);
            root.smoothScrollTo(0, 0);
        });
    }

    @SuppressWarnings("unchecked")
    private <T extends View> T find(int id) {
        return (T) activity.findViewById(id);
    }

    /** Shows the "All files access" offer only when an APK is chosen to unzip and access isn't granted. */
    void refreshAccessOffer() {
        boolean offer = unzipUri != null && Build.VERSION.SDK_INT >= 30 && !SafFolder.hasAllFilesAccess();
        accessGroup.setVisibility(offer ? View.VISIBLE : View.GONE);
    }

    // ---------- choosing an installed app ----------

    private void loadAppsAndPick() {
        if (busy) return;
        showError(null);
        chooseAppButton.setEnabled(false);
        chooseAppButton.setText(R.string.loading_apps);
        new Thread(() -> {
            List<InstalledApps.App> apps;
            Throwable problem = null;
            try {
                apps = InstalledApps.loadLaunchable(activity);
            } catch (Throwable t) {
                apps = null;
                problem = t;
            }
            final List<InstalledApps.App> finalApps = apps;
            final Throwable finalProblem = problem;
            main.post(() -> {
                chooseAppButton.setEnabled(!busy);
                chooseAppButton.setText(R.string.choose_app);
                if (activity.isFinishing()) return;
                if (finalApps == null || finalApps.isEmpty()) {
                    String msg = "Couldn't list the apps on this device.";
                    showError(msg);
                    if (finalProblem != null) Ui.showProblem(activity, "Couldn't list apps", msg, finalProblem);
                    return;
                }
                showAppPicker(finalApps);
            });
        }, "nestsigner-apps").start();
    }

    private void showAppPicker(List<InstalledApps.App> apps) {
        View content = LayoutInflater.from(activity).inflate(R.layout.dialog_app_picker, null);
        EditText search = content.findViewById(R.id.picker_search);
        ListView list = content.findViewById(R.id.picker_list);
        TextView empty = content.findViewById(R.id.picker_empty);
        AppAdapter adapter = new AppAdapter(apps);
        list.setAdapter(adapter);

        AlertDialog dialog = new AlertDialog.Builder(activity).setView(content).create();
        list.setOnItemClickListener((parent, view, position, id) -> {
            setApp(adapter.getItem(position));
            dialog.dismiss();
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                adapter.filter(s.toString());
                empty.setVisibility(adapter.getCount() == 0 ? View.VISIBLE : View.GONE);
            }
        });
        dialog.show();
        Ui.sizeListDialog(activity, dialog);
    }

    private void setApp(InstalledApps.App a) {
        app = a;
        showError(null);
        appName.setText(a.label);
        StringBuilder info = new StringBuilder(a.packageName)
                .append('\n').append(a.versionText())
                .append(" · ").append(Ui.formatSize(a.totalSize()))
                .append(" · ");
        info.append(a.isSplit() ? "base + " + a.splits.size() + " split APK" + (a.splits.size() == 1 ? "" : "s") : "1 APK");
        if (a.system) info.append(" · system app");
        appInfo.setText(info);
        appInfo.setVisibility(View.VISIBLE);
        saveApkButton.setVisibility(a.isSplit() ? View.GONE : View.VISIBLE);
        splitGroup.setVisibility(a.isSplit() ? View.VISIBLE : View.GONE);
    }

    /** Lists apps with their icons, filtered by the search box. */
    private final class AppAdapter extends BaseAdapter {
        private final List<InstalledApps.App> all;
        private final List<InstalledApps.App> shown;

        AppAdapter(List<InstalledApps.App> all) {
            this.all = all;
            this.shown = new ArrayList<>(all);
        }

        void filter(String query) {
            String q = query.trim().toLowerCase(Locale.getDefault());
            shown.clear();
            for (InstalledApps.App a : all) {
                if (q.isEmpty() || a.label.toLowerCase(Locale.getDefault()).contains(q)
                        || a.packageName.toLowerCase(Locale.ROOT).contains(q)) {
                    shown.add(a);
                }
            }
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public InstalledApps.App getItem(int position) {
            return shown.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView != null ? convertView
                    : LayoutInflater.from(activity).inflate(R.layout.item_app, parent, false);
            InstalledApps.App a = shown.get(position);
            ((ImageView) v.findViewById(R.id.app_icon)).setImageDrawable(a.icon);
            ((TextView) v.findViewById(R.id.app_label)).setText(a.label);
            ((TextView) v.findViewById(R.id.app_package)).setText(a.packageName);
            ((TextView) v.findViewById(R.id.app_split)).setText(a.isSplit() ? activity.getString(R.string.split_badge) : "");
            return v;
        }
    }

    // ---------- saving an installed app ----------

    private void saveApp(int request) {
        if (busy) return;
        if (app == null) {
            showError("Choose an app first.");
            return;
        }
        showError(null);
        Intent i;
        if (request == REQ_PICK_APP_FOLDER) {
            i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        } else {
            i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            if (request == REQ_SAVE_APP_APK) {
                i.setType("application/vnd.android.package-archive");
                i.putExtra(Intent.EXTRA_TITLE, app.fileBase() + ".apk");
            } else {
                i.setType("application/octet-stream");
                i.putExtra(Intent.EXTRA_TITLE, app.fileBase() + ".apks");
            }
        }
        start(i, request);
    }

    private void saveAppTo(int request, Uri target) {
        final InstalledApps.App fresh = app == null ? null : InstalledApps.load(activity, app.packageName);
        if (fresh == null) {
            showError("That app isn't installed anymore, or its files can't be read.");
            return;
        }
        // The app may have been updated or split differently since it was chosen
        setApp(fresh);
        if (request == REQ_SAVE_APP_APK && fresh.isSplit()) {
            deleteQuietly(target);
            showError("This app is now split into several APKs. Save it as .apks or to a folder instead.");
            return;
        }
        if (request != REQ_SAVE_APP_APK && !fresh.isSplit()) {
            if (request == REQ_SAVE_APP_BUNDLE) deleteQuietly(target);
            showError("This app is now a single APK. Use Save APK instead.");
            return;
        }

        final Button button = request == REQ_SAVE_APP_APK ? saveApkButton
                : request == REQ_SAVE_APP_BUNDLE ? saveBundleButton : saveFolderButton;
        final CharSequence idleText = button.getText();
        setBusy(true, button, activity.getString(R.string.saving));
        new Thread(() -> {
            String error = null;
            Throwable problem = null;
            String shownName = null;
            TreeWriter folder = null;
            try {
                if (request == REQ_SAVE_APP_APK) {
                    Ui.writeToDocument(activity, fresh.base, target);
                    shownName = fresh.fileBase() + ".apk";
                } else if (request == REQ_SAVE_APP_BUNDLE) {
                    List<ApkBundle.Part> parts = new ArrayList<>();
                    for (File f : fresh.allApks()) parts.add(new ApkBundle.Part(f, f.getName()));
                    CountingStream out = new CountingStream(Ui.openForWrite(activity, target));
                    final int[] lastPct = {-1};
                    ApkBundle.write(parts, out, (done, total) -> {
                        int pct = total == 0 ? 100 : (int) (done * 100 / total);
                        if (pct != lastPct[0]) {
                            lastPct[0] = pct;
                            main.post(() -> button.setText(activity.getString(R.string.saving_progress, pct)));
                        }
                    });
                    Ui.checkSaved(activity, target, out.count);
                    shownName = fresh.fileBase() + ".apks";
                } else {
                    folder = TreeWriter.newFolder(activity, target, fresh.fileBase());
                    for (File f : fresh.allApks()) {
                        try (InputStream in = new FileInputStream(f); OutputStream o = folder.create(f.getName())) {
                            copy(in, o);
                        }
                    }
                    shownName = folder.folderName;
                }
            } catch (Throwable t) {
                error = "Couldn't save the app. " + friendly(t);
                problem = t;
                if (request != REQ_PICK_APP_FOLDER) {
                    deleteQuietly(target);
                } else if (folder != null) {
                    // Don't leave a half-filled folder behind
                    deleteQuietly(DocumentsContract.buildDocumentUriUsingTree(folder.treeUri, folder.folderDocId));
                }
            }
            final String finalError = error;
            final Throwable finalProblem = problem;
            final String finalName = shownName;
            main.post(() -> {
                setBusy(false, button, idleText);
                if (finalError != null) {
                    showError(finalError);
                    Ui.showProblem(activity, "Saving failed", finalError, finalProblem);
                } else {
                    showAppResult(request, fresh, finalName, target);
                }
            });
        }, "nestsigner-extract-app").start();
    }

    private void showAppResult(int request, InstalledApps.App a, String name, Uri target) {
        StringBuilder sb = new StringBuilder();
        sb.append(request == REQ_PICK_APP_FOLDER ? "Folder: " : "File: ").append(name)
                .append("\nApp: ").append(a.label)
                .append("\nPackage: ").append(a.packageName)
                .append('\n').append(a.versionText())
                .append("\nSize: ").append(Ui.formatSize(a.totalSize()));
        if (a.isSplit()) {
            sb.append("\nAPKs:");
            for (File f : a.allApks()) sb.append("\n  ").append(f.getName());
        }
        clearResultTargets();
        if (request == REQ_SAVE_APP_APK) {
            resultApkUri = target;
            resultApkName = name;
            showResult(R.string.saved_apk_title, sb.toString(), activity.getString(R.string.note_saved_apk),
                    R.string.sign_this_apk);
        } else {
            showResult(request == REQ_SAVE_APP_BUNDLE ? R.string.saved_bundle_title : R.string.saved_folder_title,
                    sb.toString(), activity.getString(R.string.note_saved_split), 0);
        }
    }

    // ---------- unzipping an APK file ----------

    private void pickUnzipApk() {
        if (busy) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        // Some file managers label APKs as zip or octet-stream
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
                "application/vnd.android.package-archive", "application/zip", "application/octet-stream"});
        start(i, REQ_PICK_UNZIP_APK);
    }

    /** An APK chosen from "Find APKs on this phone…". */
    private void useFoundApk(File apk) {
        if (busy) return;
        showError(null);
        unzipUri = Uri.fromFile(apk);
        unzipInputName = apk.getName();
        unzipName.setText(unzipInputName);
        refreshAccessOffer();
    }

    private void onUnzipClicked() {
        if (busy) return;
        if (unzipUri == null) {
            showError("Choose an APK file to unzip.");
            return;
        }
        showError(null);
        start(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_PICK_UNZIP_DEST);
    }

    private String unzipFolderName() {
        String base = unzipInputName == null ? "app" : unzipInputName;
        return base.replaceAll("(?i)\\.(apk|zip)$", "");
    }

    private void unzipTo(Uri treeUri) {
        if (unzipUri == null) {
            showError("Something changed while choosing the folder. Please try again.");
            return;
        }
        final Uri source = unzipUri;
        final String wanted = unzipFolderName();
        final CharSequence idleText = unzipButton.getText();
        setBusy(true, unzipButton, activity.getString(R.string.unzipping));
        new Thread(() -> {
            File dir = new File(activity.getCacheDir(), "extracting");
            File in = new File(dir, "input.apk");
            String step = "preparing";
            String error = null;
            Throwable problem = null;
            ApkUnpacker.Result result = null;
            TreeWriter writer = null;
            try {
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("No temp space.");
                step = "reading the APK";
                InputStream src = activity.getContentResolver().openInputStream(source);
                if (src == null) throw new IOException("Couldn't open the file.");
                try (InputStream i = src; OutputStream o = new FileOutputStream(in)) {
                    copy(i, o);
                }
                if (in.length() == 0) throw new IllegalStateException("The chosen file is empty.");
                step = "making the folder";
                writer = TreeWriter.newFolder(activity, treeUri, wanted);
                step = "unzipping";
                result = ApkUnpacker.unpack(in, writer, (done, total) -> main.post(() ->
                        unzipButton.setText(activity.getString(R.string.unzipping_progress, done, total))));
            } catch (ApkUnpacker.UnpackException e) {
                error = e.getMessage();
                problem = e;
            } catch (Throwable t) {
                error = "Something went wrong while " + step + ". " + friendly(t);
                problem = t;
            } finally {
                //noinspection ResultOfMethodCallIgnored
                in.delete();
            }
            if (error != null && writer != null) {
                // Don't leave a half-unzipped folder behind
                deleteQuietly(DocumentsContract.buildDocumentUriUsingTree(writer.treeUri, writer.folderDocId));
            }
            final String finalError = error;
            final Throwable finalProblem = problem;
            final ApkUnpacker.Result finalResult = result;
            final TreeWriter finalWriter = writer;
            main.post(() -> {
                setBusy(false, unzipButton, idleText);
                if (finalError != null) {
                    showError(finalError);
                    Ui.showProblem(activity, "Unzipping failed", finalError, finalProblem);
                } else {
                    showUnzipResult(finalResult, finalWriter);
                }
            });
        }, "nestsigner-unzip").start();
    }

    private void showUnzipResult(ApkUnpacker.Result r, TreeWriter w) {
        StringBuilder sb = new StringBuilder();
        sb.append("Folder: ").append(w.folderName)
                .append("\nFrom: ").append(unzipInputName)
                .append("\nFiles: ").append(r.files)
                .append("\nSize: ").append(Ui.formatSize(r.bytes))
                .append("\nWritten: ").append(w.isDirect() ? "directly" : "through the file picker");
        StringBuilder note = new StringBuilder(activity.getString(R.string.note_unzipped));
        if (!r.skipped.isEmpty()) {
            note.append("\n\n").append(r.skipped.size()).append(r.skipped.size() == 1 ? " entry was" : " entries were")
                    .append(" left out because ").append(r.skipped.size() == 1 ? "its name points" : "their names point")
                    .append(" outside the folder: ").append(firstFew(r.skipped));
        }
        if (r.renamed() > 0) {
            List<String> all = new ArrayList<>(r.caseClashes);
            all.addAll(r.oddNames);
            note.append("\n\n").append(r.renamed()).append(r.renamed() == 1 ? " file has a name" : " files have names")
                    .append(" phone storage can't hold");
            if (!r.caseClashes.isEmpty() && r.oddNames.isEmpty()) {
                note.append(" (another file has the same name apart from upper and lower case)");
            } else if (r.caseClashes.isEmpty()) {
                note.append(" (characters storage doesn't allow)");
            }
            note.append(": ").append(firstFew(all)).append(". ")
                    .append(r.renamed() == 1 ? "It's" : "They're")
                    .append(" saved in the folder " + RenamedFiles.DIR + " under safe names, and signing the folder ")
                    .append("puts ").append(r.renamed() == 1 ? "it" : "them")
                    .append(" back under the real names, so the APK is rebuilt in full. ")
                    .append("Don't rename or delete that folder.");
        }
        if (!r.duplicates.isEmpty()) {
            note.append("\n\nThe APK lists ").append(r.duplicates.size() == 1 ? "one file" : r.duplicates.size() + " files")
                    .append(" twice, so only the first copy was kept: ").append(firstFew(r.duplicates)).append('.');
        }
        if (!r.isComplete()) {
            note.append("\n\nBecause of the left-out entries, signing the folder won't rebuild this APK exactly, and the result may not work.");
        }
        clearResultTargets();
        resultTreeUri = w.treeUri;
        resultFolderDocId = w.folderDocId;
        resultFolderName = w.folderName;
        showResult(R.string.unzipped_title, sb.toString(), note.toString(), R.string.sign_this_folder);
    }

    private static String firstFew(List<String> names) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(5, names.size()); i++) sb.append(i == 0 ? "" : ", ").append(names.get(i));
        if (names.size() > 5) sb.append(", …");
        return sb.toString();
    }

    // ---------- picker results ----------

    private void start(Intent i, int request) {
        try {
            activity.startActivityForResult(i, request);
        } catch (Exception e) {
            showError("This device has no file picker.");
        }
    }

    /** Returns true if the request code belonged to this screen. */
    boolean handleResult(int requestCode, int resultCode, Intent data) {
        if (requestCode < REQ_SAVE_APP_APK || requestCode > REQ_PICK_UNZIP_DEST) return false;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        Uri uri = data.getData();
        showError(null);
        switch (requestCode) {
            case REQ_PICK_UNZIP_APK:
                unzipUri = uri;
                unzipInputName = displayName(uri, "app.apk");
                unzipName.setText(unzipInputName);
                refreshAccessOffer();
                break;
            case REQ_PICK_UNZIP_DEST:
                unzipTo(uri);
                break;
            default:
                saveAppTo(requestCode, uri);
                break;
        }
        return true;
    }

    private String displayName(Uri uri, String fallback) {
        try (Cursor c = activity.getContentResolver().query(
                uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String name = c.getString(0);
                if (name != null && !name.isEmpty()) return name;
            }
        } catch (Exception ignored) {
            // fall through
        }
        return fallback;
    }

    // ---------- result card ----------

    private void clearResultTargets() {
        resultApkUri = null;
        resultApkName = null;
        resultTreeUri = null;
        resultFolderDocId = null;
        resultFolderName = null;
    }

    private void showResult(int title, String details, String note, int signLabel) {
        resultTitle.setText(title);
        resultText.setText(details);
        resultNote.setText(note);
        if (signLabel != 0) {
            resultSignButton.setText(signLabel);
            resultSignButton.setVisibility(View.VISIBLE);
        } else {
            resultSignButton.setVisibility(View.GONE);
        }
        resultCard.setVisibility(View.VISIBLE);
        Ui.scrollTo(root, resultCard);
    }

    private void onSignResult() {
        if (resultApkUri != null) {
            listener.signApk(resultApkUri, resultApkName);
        } else if (resultTreeUri != null) {
            listener.signFolder(resultTreeUri, resultFolderDocId, resultFolderName);
        }
    }

    // ---------- helpers ----------

    private void setBusy(boolean b, Button active, CharSequence text) {
        busy = b;
        for (Button btn : new Button[] {chooseAppButton, saveApkButton, saveBundleButton, saveFolderButton,
                pickApkButton, findApkButton, unzipButton}) {
            btn.setEnabled(!b);
        }
        active.setText(text);
    }

    private void deleteQuietly(Uri doc) {
        try {
            DocumentsContract.deleteDocument(activity.getContentResolver(), doc);
        } catch (Throwable ignored) {
            // the provider may not support deleting
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static String friendly(Throwable t) {
        String m = String.valueOf(t.getMessage());
        if (m.contains("ENOSPC") || m.toLowerCase(Locale.US).contains("no space")) {
            return "The device ran out of storage space.";
        }
        return t.getMessage() == null ? "" : t.getMessage();
    }

    private void showError(String msg) {
        errorText.setText(msg);
        errorText.setVisibility(msg == null ? View.GONE : View.VISIBLE);
        if (msg != null) Ui.scrollTo(root, errorText);
    }

    /** Counts bytes on their way to a saved document, so the saved size can be checked. */
    private static final class CountingStream extends FilterOutputStream {
        long count;

        CountingStream(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            count += len;
        }
    }
}
