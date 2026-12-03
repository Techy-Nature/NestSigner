package io.github.techynature.nestsigner;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Build;

import java.io.File;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds the apps on this device and where their APK files are.
 *
 * Only apps with a launcher icon are listed. That needs no permission (the manifest declares
 * the launcher query), unlike listing every package on the device.
 */
final class InstalledApps {

    /** One installed app and its APK files. */
    static final class App {
        final String label;
        final String packageName;
        final String versionName;
        final long versionCode;
        final boolean system;
        /** base.apk */
        final File base;
        /** split_*.apk files, in the order Android lists them. Empty for single-APK apps. */
        final List<File> splits;
        Drawable icon;

        App(String label, String packageName, String versionName, long versionCode, boolean system,
                File base, List<File> splits) {
            this.label = label;
            this.packageName = packageName;
            this.versionName = versionName;
            this.versionCode = versionCode;
            this.system = system;
            this.base = base;
            this.splits = splits;
        }

        boolean isSplit() {
            return !splits.isEmpty();
        }

        List<File> allApks() {
            List<File> all = new ArrayList<>();
            all.add(base);
            all.addAll(splits);
            return all;
        }

        long totalSize() {
            long sum = 0;
            for (File f : allApks()) sum += f.length();
            return sum;
        }

        /** "Version 1.2 (34)", or just the code if there's no version name. */
        String versionText() {
            String name = versionName == null || versionName.isEmpty() ? null : versionName;
            return name == null ? "Version code " + versionCode : "Version " + name + " (" + versionCode + ")";
        }

        /** A file name base like "My App_1.2". */
        String fileBase() {
            String v = versionName == null || versionName.isEmpty() ? String.valueOf(versionCode) : versionName;
            return TreeWriter.cleanName(label + "_" + v).replace(' ', '_');
        }
    }

    private InstalledApps() {}

    /** Every app with a launcher icon, sorted by name. Slow-ish (loads icons): call off the main thread. */
    static List<App> loadLaunchable(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> found = pm.queryIntentActivities(launcher, 0);
        Set<String> packages = new LinkedHashSet<>();
        for (ResolveInfo r : found) {
            if (r.activityInfo != null) packages.add(r.activityInfo.packageName);
        }
        List<App> apps = new ArrayList<>();
        for (String pkg : packages) {
            App a = load(ctx, pkg);
            if (a == null) continue;
            try {
                a.icon = pm.getApplicationIcon(pkg);
            } catch (Throwable ignored) {
                // no icon; the list shows a blank space
            }
            apps.add(a);
        }
        final Collator collator = Collator.getInstance(Locale.getDefault());
        collator.setStrength(Collator.PRIMARY);
        Collections.sort(apps, (x, y) -> collator.compare(x.label, y.label));
        return apps;
    }

    /** Fresh details for one app, or null if it's gone or its files can't be read. */
    static App load(Context ctx, String packageName) {
        PackageManager pm = ctx.getPackageManager();
        try {
            PackageInfo pi = pm.getPackageInfo(packageName, 0);
            ApplicationInfo ai = pi.applicationInfo;
            if (ai == null || ai.sourceDir == null) return null;
            File base = new File(ai.sourceDir);
            if (!base.canRead()) return null;
            List<File> splits = new ArrayList<>();
            if (ai.splitSourceDirs != null) {
                for (String s : ai.splitSourceDirs) {
                    if (s != null) splits.add(new File(s));
                }
            }
            long code = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : legacyVersionCode(pi);
            CharSequence label = pm.getApplicationLabel(ai);
            boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            return new App(label == null ? packageName : label.toString(), packageName, pi.versionName, code,
                    system, base, splits);
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static long legacyVersionCode(PackageInfo pi) {
        return pi.versionCode;
    }
}
