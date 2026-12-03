package io.github.techynature.nestsigner;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.techynature.nestsigner.core.ApkFinder;

/**
 * "Find APKs on this phone…": looks through the phone's storage (and any SD card or USB drive)
 * for .apk files and lets you pick one from a searchable list. Needs All files access, so it
 * works on Android 11 and newer.
 */
final class ApkFinderDialog {

    interface Callback {
        void onChosen(File apk);
    }

    private ApkFinderDialog() {}

    static void show(Activity activity, Callback callback) {
        if (Build.VERSION.SDK_INT < 30) {
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.find_apks_title)
                    .setMessage(R.string.find_needs_android11)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        if (!SafFolder.hasAllFilesAccess()) {
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.find_apks_title)
                    .setMessage(R.string.find_needs_access)
                    .setPositiveButton(R.string.open_settings, (d, w) -> {
                        if (!Ui.requestAllFilesAccess(activity)) {
                            Toast.makeText(activity, "Couldn't open the All files access setting on this device.",
                                    Toast.LENGTH_LONG).show();
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }
        scan(activity, callback);
    }

    // ---------- looking ----------

    private static void scan(Activity activity, Callback callback) {
        final Map<File, String> roots = storageRoots(activity);
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Handler main = new Handler(Looper.getMainLooper());
        final AlertDialog progress = new AlertDialog.Builder(activity)
                .setTitle(R.string.find_apks_title)
                .setMessage(R.string.finding_apks)
                .setNegativeButton(android.R.string.cancel, (d, w) -> cancelled.set(true))
                .setCancelable(true)
                .create();
        progress.setOnCancelListener(d -> cancelled.set(true));
        progress.show();

        new Thread(() -> {
            ApkFinder.Result result = null;
            Throwable problem = null;
            try {
                result = ApkFinder.find(new ArrayList<>(roots.keySet()), (folders, found) -> main.post(() -> {
                    if (progress.isShowing()) {
                        progress.setMessage(activity.getString(R.string.finding_progress, folders, found));
                    }
                }), cancelled::get);
            } catch (Throwable t) {
                problem = t;
            }
            final ApkFinder.Result r = result;
            final Throwable p = problem;
            main.post(() -> {
                if (activity.isFinishing() || cancelled.get()) return;
                if (progress.isShowing()) progress.dismiss();
                if (r == null) {
                    Ui.showProblem(activity, "Couldn't look for APKs",
                            "Something went wrong while looking through storage.", p);
                    return;
                }
                if (r.files.isEmpty()) {
                    new AlertDialog.Builder(activity)
                            .setTitle(R.string.find_apks_title)
                            .setMessage(activity.getString(R.string.find_nothing, r.folders))
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                    return;
                }
                if (r.stoppedEarly) {
                    Toast.makeText(activity, R.string.find_stopped_early, Toast.LENGTH_LONG).show();
                }
                showList(activity, r.files, roots, callback);
            });
        }, "nestsigner-find-apks").start();
    }

    /** The root of every storage volume that's mounted, with the name Android shows for it. */
    private static Map<File, String> storageRoots(Activity activity) {
        Map<File, String> roots = new LinkedHashMap<>();
        File primary = Environment.getExternalStorageDirectory();
        if (primary != null) roots.put(primary, "Phone storage");
        try {
            StorageManager sm = activity.getSystemService(StorageManager.class);
            if (sm != null) {
                for (StorageVolume v : sm.getStorageVolumes()) {
                    if (!Environment.MEDIA_MOUNTED.equals(v.getState()) && !Environment.MEDIA_MOUNTED_READ_ONLY.equals(v.getState())) {
                        continue;
                    }
                    File dir = v.getDirectory();
                    if (dir == null || sameFile(dir, primary)) continue;
                    String label = v.getDescription(activity);
                    roots.put(dir, label == null || label.isEmpty() ? dir.getName() : label);
                }
            }
        } catch (Throwable ignored) {
            // phone storage alone still works
        }
        return roots;
    }

    private static boolean sameFile(File a, File b) {
        if (a == null || b == null) return false;
        try {
            return a.getCanonicalPath().equals(b.getCanonicalPath());
        } catch (Exception e) {
            return a.getAbsolutePath().equals(b.getAbsolutePath());
        }
    }

    /** "Phone storage › Download" for a file in /storage/emulated/0/Download. */
    private static String folderLabel(File file, Map<File, String> roots) {
        File parent = file.getParentFile();
        String path = parent == null ? "" : parent.getAbsolutePath();
        for (Map.Entry<File, String> e : roots.entrySet()) {
            String root = e.getKey().getAbsolutePath();
            if (path.equals(root)) return e.getValue();
            if (path.startsWith(root + "/")) {
                return e.getValue() + " › " + path.substring(root.length() + 1).replace("/", " › ");
            }
        }
        return path;
    }

    // ---------- choosing ----------

    private static void showList(Activity activity, List<ApkFinder.Found> files, Map<File, String> roots,
                                 Callback callback) {
        View content = LayoutInflater.from(activity).inflate(R.layout.dialog_app_picker, null);
        ((TextView) content.findViewById(R.id.picker_title)).setText(
                activity.getString(R.string.find_list_title, files.size()));
        EditText search = content.findViewById(R.id.picker_search);
        search.setHint(R.string.find_search);
        ListView list = content.findViewById(R.id.picker_list);
        TextView empty = content.findViewById(R.id.picker_empty);
        empty.setText(R.string.find_none_match);
        FoundAdapter adapter = new FoundAdapter(activity, files, roots);
        list.setAdapter(adapter);

        AlertDialog dialog = new AlertDialog.Builder(activity).setView(content).create();
        list.setOnItemClickListener((parent, view, position, id) -> {
            File f = adapter.getItem(position).file;
            if (!f.isFile() || !f.canRead()) {
                Toast.makeText(activity, R.string.find_gone, Toast.LENGTH_LONG).show();
                return;
            }
            dialog.dismiss();
            callback.onChosen(f);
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

    /** Lists found APKs: name, folder, date and size, filtered by the search box. */
    private static final class FoundAdapter extends BaseAdapter {
        private final Activity activity;
        private final List<Row> all = new ArrayList<>();
        private final List<Row> shown = new ArrayList<>();

        private static final class Row {
            final ApkFinder.Found found;
            final String line;
            final String size;
            final String search;

            Row(ApkFinder.Found found, String folder, String line, String size) {
                this.found = found;
                this.line = line;
                this.size = size;
                this.search = (found.name + "\n" + folder).toLowerCase(Locale.getDefault());
            }
        }

        FoundAdapter(Activity activity, List<ApkFinder.Found> files, Map<File, String> roots) {
            this.activity = activity;
            DateFormat df = DateFormat.getDateInstance(DateFormat.MEDIUM);
            for (ApkFinder.Found f : files) {
                String folder = folderLabel(f.file, roots);
                String date = f.modified > 0 ? df.format(new Date(f.modified)) + " · " : "";
                all.add(new Row(f, folder, date + folder, Ui.formatSize(f.size)));
            }
            shown.addAll(all);
        }

        void filter(String query) {
            String q = query.trim().toLowerCase(Locale.getDefault());
            shown.clear();
            for (Row r : all) {
                if (q.isEmpty() || r.search.contains(q)) shown.add(r);
            }
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public ApkFinder.Found getItem(int position) {
            return shown.get(position).found;
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView != null ? convertView
                    : LayoutInflater.from(activity).inflate(R.layout.item_app, parent, false);
            Row r = shown.get(position);
            v.findViewById(R.id.app_icon).setVisibility(View.GONE);
            ((TextView) v.findViewById(R.id.app_label)).setText(r.found.name);
            ((TextView) v.findViewById(R.id.app_package)).setText(r.line);
            ((TextView) v.findViewById(R.id.app_split)).setText(r.size);
            return v;
        }
    }
}
