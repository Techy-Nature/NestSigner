package io.github.techynature.nestsigner.core;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
        /**
         * Entries left out because another file has the same name apart from upper/lower case.
         * Phone storage can't hold both (shrunk apps sometimes have such names).
         */
        public final List<String> caseClashes;
        /** Entries whose names have characters that phone storage may not allow. */
        public final List<String> oddNames;

        Result(int files, long bytes, List<String> skipped, List<String> caseClashes, List<String> oddNames) {
            this.files = files;
            this.bytes = bytes;
            this.skipped = skipped;
            this.caseClashes = caseClashes;
            this.oddNames = oddNames;
        }

        /** True if the folder holds every file of the APK under its own name. */
        public boolean isComplete() {
            return skipped.isEmpty() && caseClashes.isEmpty() && oddNames.isEmpty();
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
            List<String> clashes = new ArrayList<>();
            List<String> odd = new ArrayList<>();
            Set<String> written = new HashSet<>();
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
                        if (!name.isEmpty()) sink.mkdirs(name);
                    } else {
                        // Keep the first of two names that differ only in case (or repeat exactly)
                        if (!written.add(name.toLowerCase(Locale.ROOT))) {
                            clashes.add(name);
                            continue;
                        }
                        if (hasOddChars(name)) odd.add(name);
                        try (InputStream in = zip.getInputStream(z); OutputStream out = sink.create(name)) {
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
            } catch (IOException io) {
                String where = current == null ? "" : " while writing " + current;
                throw new UnpackException("Couldn't unzip the APK" + where + ". " + friendlyCause(io), io);
            }
            return new Result(files, bytes, skipped, clashes, odd);
        } catch (ZipException ze) {
            throw new UnpackException("This file isn't a valid APK or zip. It may be damaged or only partly downloaded.", ze);
        } catch (IOException io) {
            throw new UnpackException("Couldn't read the APK. " + friendlyCause(io), io);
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
