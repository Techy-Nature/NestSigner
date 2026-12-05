package io.github.techynature.nestsigner.core;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * Unzips an APK into a folder, so its files can be edited and then packed and signed again
 * with "Unzipped folder" on the Sign screen.
 *
 * Writes through a {@link Sink}, so it doesn't care whether the folder is reached with
 * java.io.File or Android's file picker.
 */
public final class ApkUnpacker {

    /** Where the files go. Paths are relative to the new folder ("res/layout/main.xml"). */
    public interface Sink {
        /** Creates the file (and any missing parent folders) and opens it for writing. */
        OutputStream create(String path) throws IOException;

        /** Creates a folder (and any missing parents). Used for empty folders in the APK. */
        void mkdirs(String path) throws IOException;
    }

    /** Told how far unzipping has got, so big APKs don't look frozen. */
    public interface Progress {
        void onProgress(int done, int total);
    }

    /** An unzipping failure with a message that's safe to show to the user. */
    public static final class UnpackException extends Exception {
        public UnpackException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** What happened, for showing to the user. */
    public static final class Result {
        public final int files;
        public final long bytes;
        /** Entries left out because their names would land outside the folder. */
        public final List<String> skipped;
        /** Entries left out because the APK repeats the exact same name (the first copy is kept). */
        public final List<String> duplicates;
        /**
         * Files whose name differs from another file's only in upper and lower case (shrunk apps
         * often have these). Phone storage can't keep them apart, so they were saved in
         * {@link RenamedFiles#DIR} and are put back under their real names when the folder is signed.
         */
        public final List<String> caseClashes;
        /**
         * Files with characters that phone storage doesn't allow in names. Also saved in
         * {@link RenamedFiles#DIR} and put back when signing.
         */
        public final List<String> oddNames;

        Result(int files, long bytes, List<String> skipped, List<String> duplicates,
               List<String> caseClashes, List<String> oddNames) {
            this.files = files;
            this.bytes = bytes;
            this.skipped = skipped;
            this.duplicates = duplicates;
            this.caseClashes = caseClashes;
            this.oddNames = oddNames;
        }

        /** How many files were saved under safe names. */
        public int renamed() {
            return caseClashes.size() + oddNames.size();
        }

        /**
         * True if signing the folder rebuilds every file of the APK under its own name. Renamed files
         * count, because signing puts them back; exact repeats count too, since an APK can only
         * hold one copy of each name.
         */
        public boolean isComplete() {
            return skipped.isEmpty();
        }
    }

    private static final int MAX_ENTRIES = 200_000;

    /** Characters FAT-style storage (and Android's file picker service) replaces or refuses. */
    private static final String ODD_CHARS = "\"*:<>?\\|";

    private ApkUnpacker() {}

    public static Result unpack(File apk, Sink sink, Progress progress) throws UnpackException {
        try (ZipFile zip = new ZipFile(apk)) {
            List<ZipEntry> entries = new ArrayList<>();
            boolean manifest = false;
            int innerApks = 0;
            Enumeration<? extends ZipEntry> e = zip.entries();
            while (e.hasMoreElements()) {
                ZipEntry z = e.nextElement();
                entries.add(z);
                if (entries.size() > MAX_ENTRIES) {
                    throw new UnpackException("This file has too many entries to be an APK.", null);
                }
                String n = z.getName();
                if (n.equals("AndroidManifest.xml")) manifest = true;
                if (!z.isDirectory() && n.toLowerCase(Locale.US).endsWith(".apk")) innerApks++;
            }
            if (!manifest) {
                if (innerApks > 0) {
                    throw new UnpackException("This is a bundle of APKs (like .apks, .xapk or a zip of APKs), "
                            + "not a single APK. Unzip the bundle with a file manager first, then choose the "
                            + "APK you want (usually base.apk).", null);
                }
                throw new UnpackException("There's no AndroidManifest.xml in this file, so it isn't an APK.", null);
            }

            List<String> skipped = new ArrayList<>();
            List<String> duplicates = new ArrayList<>();
            List<String> clashes = new ArrayList<>();
            List<String> odd = new ArrayList<>();
            Set<String> exact = new HashSet<>();
            CaseFolder folder = new CaseFolder();
            Map<String, String> renamed = new LinkedHashMap<>();
            byte[] buf = new byte[64 * 1024];
            int files = 0;
            long bytes = 0;
            int done = 0;
            int total = entries.size();
            String current = null;
            try {
                for (ZipEntry z : entries) {
                    String name = safePath(z.getName());
                    done++;
                    if (name == null) {
                        skipped.add(z.getName());
                        continue;
                    }
                    current = name;
                    if (z.isDirectory()) {
                        // Folders are made as files need them. An empty folder isn't packed again anyway.
                        if (!name.isEmpty() && !hasOddChars(name) && !RenamedFiles.isInDir(name) && folder.addDir(name)) {
                            sink.mkdirs(name);
                        }
                    } else {
                        if (!exact.add(name)) {
                            duplicates.add(name);
                            continue;
                        }
                        String target = name;
                        if (hasOddChars(name) || RenamedFiles.isInDir(name)) {
                            odd.add(name);
                            target = putAside(name, renamed);
                        } else if (!folder.addFile(name)) {
                            clashes.add(name);
                            target = putAside(name, renamed);
                        }
                        try (InputStream in = zip.getInputStream(z); OutputStream out = sink.create(target)) {
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                out.write(buf, 0, n);
                                bytes += n;
                            }
                        }
                        files++;
                    }
                    if (progress != null && (done % 25 == 0 || done == total)) progress.onProgress(done, total);
                }
                if (!renamed.isEmpty()) {
                    current = RenamedFiles.MAP;
                    RenamedFiles.write(renamed, sink);
                }
            } catch (IOException io) {
                String where = current == null ? "" : " while writing " + current;
                throw new UnpackException("Couldn't unzip the APK" + where + ". " + friendlyCause(io), io);
            }
            return new Result(files, bytes, skipped, duplicates, clashes, odd);
        } catch (ZipException ze) {
            throw new UnpackException("This file isn't a valid APK or zip. It may be damaged or only partly downloaded.", ze);
        } catch (IOException io) {
            throw new UnpackException("Couldn't read the APK. " + friendlyCause(io), io);
        }
    }

    /** Picks a safe place in {@link RenamedFiles#DIR} for a file and notes its real name. */
    private static String putAside(String name, Map<String, String> renamed) {
        String base = name.substring(name.lastIndexOf('/') + 1);
        // Each file gets its own numbered folder, so names can't clash there either
        String stored = (renamed.size() + 1) + "/" + RenamedFiles.safeFileName(base);
        renamed.put(stored, name);
        return RenamedFiles.DIR + "/" + stored;
    }

    /**
     * Tracks what case-insensitive storage would make of the paths written so far. A path fits if
     * no earlier file or folder has the same name apart from case, and each of its folders is
     * spelled the same way as before ("res/Drawable/a.png" would land in an existing
     * "res/drawable" folder and come back under the wrong name).
     */
    static final class CaseFolder {
        private final Map<String, String> dirs = new HashMap<>();
        private final Set<String> files = new HashSet<>();

        boolean addFile(String path) {
            String lower = path.toLowerCase(Locale.ROOT);
            if (files.contains(lower) || dirs.containsKey(lower) || !parentsFit(path)) return false;
            addParents(path);
            files.add(lower);
            return true;
        }

        boolean addDir(String path) {
            String lower = path.toLowerCase(Locale.ROOT);
            String known = dirs.get(lower);
            if (known != null) return known.equals(path);
            if (files.contains(lower) || !parentsFit(path)) return false;
            addParents(path);
            dirs.put(lower, path);
            return true;
        }

        private boolean parentsFit(String path) {
            for (int i = path.indexOf('/'); i > 0; i = path.indexOf('/', i + 1)) {
                String dir = path.substring(0, i);
                String lower = dir.toLowerCase(Locale.ROOT);
                if (files.contains(lower)) return false;
                String known = dirs.get(lower);
                if (known != null && !known.equals(dir)) return false;
            }
            return true;
        }

        private void addParents(String path) {
            for (int i = path.indexOf('/'); i > 0; i = path.indexOf('/', i + 1)) {
                String dir = path.substring(0, i);
                dirs.putIfAbsent(dir.toLowerCase(Locale.ROOT), dir);
            }
        }
    }

    /**
     * Forward slashes, no leading slash, and nothing that climbs out of the folder.
     * Returns null for names that can't be written safely. Directory names keep no trailing slash.
     */
    static String safePath(String path) {
        if (path == null) return null;
        String p = path.replace('\\', '/');
        while (p.startsWith("/")) p = p.substring(1);
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        if (p.contains("\0")) return null;
        for (String part : p.split("/", -1)) {
            if (part.equals("..") || part.equals(".")) return null;
            if (part.isEmpty() && !p.isEmpty()) return null;
        }
        return p;
    }

    private static boolean hasOddChars(String path) {
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c < 0x20 || ODD_CHARS.indexOf(c) >= 0) return true;
        }
        return false;
    }

    private static String friendlyCause(IOException e) {
        String m = String.valueOf(e.getMessage());
        if (m.contains("No content provider") || m.contains("dead") || m.contains("Binder")) {
            return "Android's storage service stopped responding. Try again, or allow All files access "
                    + "in NestSigner for big APKs.";
        }
        if (m.contains("ENOSPC") || m.toLowerCase(Locale.US).contains("no space")) {
            return "The device ran out of storage space.";
        }
        return m;
    }
}
