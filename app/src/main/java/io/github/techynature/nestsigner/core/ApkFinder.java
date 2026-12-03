package io.github.techynature.nestsigner.core;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Walks folders looking for .apk files. Plain Java, so it can be tested off the device.
 *
 * <p>Hidden folders (names starting with ".") and the private app folders Android/data and
 * Android/obb are skipped. The walk stops early at {@link #MAX_RESULTS} files or
 * {@link #MAX_FOLDERS} folders, and when {@code cancelled} returns true.</p>
 */
public final class ApkFinder {

    public static final int MAX_RESULTS = 2000;
    public static final int MAX_FOLDERS = 50_000;
    private static final int MAX_DEPTH = 40;

    /** One .apk file that was found. */
    public static final class Found {
        public final File file;
        public final String name;
        public final long size;
        public final long modified;

        Found(File file) {
            this.file = file;
            this.name = file.getName();
            this.size = file.length();
            this.modified = file.lastModified();
        }
    }

    public interface Progress {
        void onProgress(int folders, int found);
    }

    public static final class Result {
        public final List<Found> files;
        public final int folders;
        /** True when a limit stopped the walk before every folder was looked at. */
        public final boolean stoppedEarly;
        public final boolean cancelled;

        Result(List<Found> files, int folders, boolean stoppedEarly, boolean cancelled) {
            this.files = files;
            this.folders = folders;
            this.stoppedEarly = stoppedEarly;
            this.cancelled = cancelled;
        }
    }

    private ApkFinder() {}

    /** True for names that end in ".apk", in any case. */
    public static boolean isApkName(String name) {
        return name != null && name.length() > 4 && name.toLowerCase(Locale.ROOT).endsWith(".apk");
    }

    public static Result find(List<File> roots, Progress progress, BooleanSupplier cancelled) {
        List<Found> found = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Deque<File> todo = new ArrayDeque<>();
        Deque<Integer> depths = new ArrayDeque<>();
        for (File r : roots) {
            if (r != null && r.isDirectory()) {
                todo.add(r);
                depths.add(0);
            }
        }
        int folders = 0;
        boolean early = false;
        while (!todo.isEmpty()) {
            if (cancelled != null && cancelled.getAsBoolean()) {
                return new Result(sorted(found), folders, true, true);
            }
            if (folders >= MAX_FOLDERS || found.size() >= MAX_RESULTS) {
                early = true;
                break;
            }
            File dir = todo.poll();
            int depth = depths.poll();
            // The same folder can be reached twice through links; look at it once
            if (!seen.add(canonical(dir))) continue;
            folders++;
            File[] kids = dir.listFiles();
            if (kids != null) {
                for (File f : kids) {
                    String n = f.getName();
                    if (f.isDirectory()) {
                        if (depth + 1 > MAX_DEPTH || n.startsWith(".") || isPrivateAppFolder(dir, n)) continue;
                        todo.add(f);
                        depths.add(depth + 1);
                    } else if (isApkName(n) && f.isFile() && found.size() < MAX_RESULTS) {
                        found.add(new Found(f));
                    }
                }
            }
            if (progress != null && (folders % 50 == 0)) progress.onProgress(folders, found.size());
        }
        if (progress != null) progress.onProgress(folders, found.size());
        return new Result(sorted(found), folders, early, false);
    }

    /** Android/data and Android/obb hold other apps' private files, which can't be read anyway. */
    private static boolean isPrivateAppFolder(File parent, String name) {
        return "Android".equals(parent.getName()) && ("data".equals(name) || "obb".equals(name));
    }

    private static String canonical(File f) {
        try {
            return f.getCanonicalPath();
        } catch (IOException e) {
            return f.getAbsolutePath();
        }
    }

    /** Newest first, then by name. */
    private static List<Found> sorted(List<Found> list) {
        list.sort((a, b) -> {
            int c = Long.compare(b.modified, a.modified);
            return c != 0 ? c : a.name.compareToIgnoreCase(b.name);
        });
        return list;
    }
}
