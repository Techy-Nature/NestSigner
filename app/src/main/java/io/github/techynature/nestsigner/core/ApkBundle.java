package io.github.techynature.nestsigner.core;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes a split app's APKs (base.apk plus its split_*.apk files) into one .apks file:
 * a plain zip with each APK stored uncompressed, which split-APK installers can open.
 */
public final class ApkBundle {

    /** One APK to put in the bundle, and the name it gets inside it. */
    public static final class Part {
        public final File file;
        public final String name;

        public Part(File file, String name) {
            this.file = file;
            this.name = name;
        }
    }

    /** Told how many bytes have been written so far, so big apps don't look frozen. */
    public interface Progress {
        void onProgress(long done, long total);
    }

    private ApkBundle() {}

    /** Writes the parts to {@code out} and closes it. Returns the number of bytes of APK data written. */
    public static long write(List<Part> parts, OutputStream out, Progress progress) throws IOException {
        long total = 0;
        Set<String> names = new HashSet<>();
        for (Part p : parts) {
            if (!names.add(p.name)) throw new IOException("Two APKs are both named " + p.name + ".");
            total += p.file.length();
        }
        long done = 0;
        byte[] buf = new byte[64 * 1024];
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(out, 1 << 16))) {
            for (Part p : parts) {
                // STORED entries need their CRC and size up front; APKs are already compressed,
                // so reading each one twice is cheaper than deflating it for nothing
                CRC32 crc = new CRC32();
                long size = 0;
                try (InputStream in = new FileInputStream(p.file)) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        crc.update(buf, 0, n);
                        size += n;
                    }
                }
                ZipEntry entry = new ZipEntry(p.name);
                entry.setMethod(ZipEntry.STORED);
                entry.setSize(size);
                entry.setCompressedSize(size);
                entry.setCrc(crc.getValue());
                entry.setTime(p.file.lastModified());
                zip.putNextEntry(entry);
                long copied = 0;
                try (InputStream in = new FileInputStream(p.file)) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        zip.write(buf, 0, n);
                        copied += n;
                        done += n;
                        if (progress != null) progress.onProgress(done, total);
                    }
                }
                if (copied != size) throw new IOException(p.name + " changed while it was being saved. Try again.");
                zip.closeEntry();
            }
        }
        return done;
    }
}
