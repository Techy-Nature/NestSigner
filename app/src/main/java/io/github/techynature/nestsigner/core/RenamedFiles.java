package io.github.techynature.nestsigner.core;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Files that phone storage can't hold under their real names.
 *
 * <p>Phone storage ignores upper and lower case, so an APK with both {@code res/hq.xml} and
 * {@code res/HQ.xml} can't be unzipped as is, and some characters ({@code ? : *} and so on) aren't
 * allowed in names at all. {@link ApkUnpacker} saves such files under safe names in the folder
 * {@link #DIR}, one per numbered subfolder, and writes {@link #MAP} listing each one's real name.
 * {@link FolderPacker} reads the list and packs the files back under their real names, so the
 * folder always rebuilds the whole APK.</p>
 *
 * <p>The list is plain text: a header line, then one line per file, "stored path TAB real name",
 * with the stored path relative to {@link #DIR}. In the real name, "%", tab, line breaks and
 * other control characters are written as %XX.</p>
 */
public final class RenamedFiles {

    /** The folder, at the top of the unzipped APK, that holds the renamed files. */
    public static final String DIR = "_renamed_by_nestsigner";
    /** The list of real names, inside {@link #DIR}. */
    public static final String MAP = DIR + "/names.txt";
    /** A note for whoever opens the folder. */
    public static final String README = DIR + "/README.txt";

    static final String HEADER = "# NestSigner renamed files v1";

    private static final String README_TEXT =
            "These files are part of the APK, but phone storage can't hold them under their real names\n"
            + "(two names that differ only in upper and lower case, or characters storage doesn't allow).\n"
            + "\n"
            + "NestSigner saved each one here under a safe name and listed its real name in names.txt.\n"
            + "When you sign this folder, NestSigner packs them back under their real names.\n"
            + "\n"
            + "You can edit these files, but don't rename, move or delete them, and don't change names.txt.\n";

    private RenamedFiles() {}

    /** True if a path inside the APK folder is in {@link #DIR}, in any case. */
    static boolean isInDir(String path) {
        String l = path.toLowerCase(Locale.ROOT);
        String d = DIR.toLowerCase(Locale.ROOT);
        return l.equals(d) || l.startsWith(d + "/");
    }

    /** A file name storage will accept: odd characters become "_". */
    static String safeFileName(String name) {
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            sb.append(c < 0x20 || "\"*:<>?\\|/".indexOf(c) >= 0 ? '_' : c);
        }
        String s = sb.toString().trim();
        if (s.isEmpty() || s.equals(".") || s.equals("..")) s = "file";
        return s;
    }

    /** Writes names.txt and README.txt. {@code map} goes from stored path (inside DIR) to real name. */
    static void write(Map<String, String> map, ApkUnpacker.Sink sink) throws IOException {
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        for (Map.Entry<String, String> e : map.entrySet()) {
            sb.append(e.getKey()).append('\t').append(encode(e.getValue())).append('\n');
        }
        try (OutputStream out = sink.create(MAP)) {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        try (OutputStream out = sink.create(README)) {
            out.write(README_TEXT.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Reads names.txt: stored path (inside DIR) to real name. Throws IOException if it's damaged. */
    static Map<String, String> read(InputStream in) throws IOException {
        Map<String, String> map = new LinkedHashMap<>();
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String first = r.readLine();
        if (first == null || !first.trim().equals(HEADER)) throw new IOException("It doesn't start with \"" + HEADER + "\".");
        String line;
        int n = 1;
        while ((line = r.readLine()) != null) {
            n++;
            if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
            if (line.isEmpty()) continue;
            int tab = line.indexOf('\t');
            if (tab <= 0 || tab == line.length() - 1) throw new IOException("Line " + n + " isn't \"stored name, tab, real name\".");
            String stored = line.substring(0, tab);
            String real = decode(line.substring(tab + 1));
            if (map.put(stored, real) != null) throw new IOException("Line " + n + " repeats " + stored + ".");
        }
        return map;
    }

    static String encode(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' || c < 0x20 || c == 0x7F) sb.append(String.format(Locale.ROOT, "%%%02X", (int) c));
            else sb.append(c);
        }
        return sb.toString();
    }

    static String decode(String s) throws IOException {
        if (s.indexOf('%') < 0) return s;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] utf8 = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < utf8.length; i++) {
            if (utf8[i] == '%') {
                if (i + 2 >= utf8.length) throw new IOException("Bad %-escape in \"" + s + "\".");
                int hi = Character.digit(utf8[i + 1], 16), lo = Character.digit(utf8[i + 2], 16);
                if (hi < 0 || lo < 0) throw new IOException("Bad %-escape in \"" + s + "\".");
                bytes.write(hi * 16 + lo);
                i += 2;
            } else {
                bytes.write(utf8[i]);
            }
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }
}
