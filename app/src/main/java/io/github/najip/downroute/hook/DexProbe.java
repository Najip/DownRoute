package io.github.najip.downroute.hook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Reads the browser's own code (its dex files) to find two things that release builds hide:
 *
 * 1. The method that writes pending cookies to disk. Its name is scrambled by the obfuscator,
 *    but its body still contains the fixed trace label
 *    "ProfileManagerUtils.commitPendingWritesForAllProfiles", so it is found by that label.
 *    Chromium itself calls it when the browser goes to the background.
 * 2. The Chromium major version, needed to rebuild the browser's exact User-Agent.
 *
 * Pure Java on purpose (no Android classes): it is tested against a real browser's dex files.
 * The result is cached by the caller, so this runs once per browser update.
 */
final class DexProbe {
    private DexProbe() {}

    static final String FLUSH_MARKER = "ProfileManagerUtils.commitPendingWritesForAllProfiles";
    /**
     * Largest body (in 16-bit code units) accepted as the flush helper. The real one is about 20.
     * The limit keeps out a lifecycle method such as onPause if the obfuscator ever inlines the
     * helper into it: calling that would do far more than save cookies.
     */
    static final int MAX_FLUSH_SIZE = 48;

    private static final Pattern CHROME_VERSION =
            Pattern.compile("^(\\d{2,3})\\.\\d+\\.\\d+\\.\\d+$");
    private static final Pattern CHROMIUM_PRODUCT =
            Pattern.compile("^(\\d{3})\\.0\\.\\d{4,5}\\.\\d{1,4}$");

    static final class Result {
        /** Binary class name of the flush method, or null when not found. */
        String flushClass;
        String flushMethod;
        boolean flushStatic;
        /** Chromium major version, or 0 when unknown. */
        int major;

        // Scan state.
        int majorFromName;
        int braveStyle;
        int productStyle;
        int flushSize = Integer.MAX_VALUE;
    }

    /**
     * @param versionName the browser's versionName. Chrome-like browsers use the Chromium version
     *                    itself; Brave uses its own ("1.101.63") and keeps "159.1.101.63" in code.
     */
    static Result scanApks(List<String> apks, String versionName) {
        Result out = new Result();
        if (versionName != null) {
            Matcher m = CHROME_VERSION.matcher(versionName);
            if (m.matches()) out.majorFromName = Integer.parseInt(m.group(1));
        }
        for (String apk : apks) {
            if (apk == null) continue;
            try (ZipFile zip = new ZipFile(apk)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    if (!e.getName().matches("classes\\d*\\.dex")) continue;
                    try (InputStream in = zip.getInputStream(e)) {
                        scanDex(readAll(in, e.getSize()), versionName, out);
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // An unreadable split must not stop the others.
            }
        }
        finish(out);
        return out;
    }

    static void finish(Result out) {
        if (out.majorFromName > 0) out.major = out.majorFromName;
        else if (out.braveStyle > 0) out.major = out.braveStyle;
        else out.major = out.productStyle;
    }

    // -------------------------------------------------------------------------------------------
    // Dex format (https://source.android.com/docs/core/runtime/dex-format)

    static void scanDex(byte[] d, String versionName, Result out) {
        try {
            int stringIdsSize = i32(d, 0x38), stringIdsOff = i32(d, 0x3C);
            int typeIdsOff = i32(d, 0x44);
            int protoIdsOff = i32(d, 0x4C);
            int methodIdsOff = i32(d, 0x5C);
            int classDefsSize = i32(d, 0x60), classDefsOff = i32(d, 0x64);

            byte[] marker = FLUSH_MARKER.getBytes(StandardCharsets.US_ASCII);
            String braveSuffix = versionName == null ? null : "." + versionName;
            int markerIdx = -1;
            for (int i = 0; i < stringIdsSize; i++) {
                int[] pos = {i32(d, stringIdsOff + i * 4)};
                int len = uleb(d, pos);
                int p = pos[0];
                if (len == marker.length && matches(d, p, marker)) {
                    markerIdx = i;
                } else if (out.majorFromName == 0 && len >= 7 && len <= 24
                        && d[p] >= '0' && d[p] <= '9') {
                    String s = mutf8(d, p);
                    if (braveSuffix != null && s.endsWith(braveSuffix)) {
                        String head = s.substring(0, s.length() - braveSuffix.length());
                        if (head.matches("\\d{2,3}")) out.braveStyle = Integer.parseInt(head);
                    }
                    Matcher m = CHROMIUM_PRODUCT.matcher(s);
                    if (m.matches()) {
                        out.productStyle = Math.max(out.productStyle, Integer.parseInt(m.group(1)));
                    }
                }
            }
            if (markerIdx < 0) return;

            for (int c = 0; c < classDefsSize; c++) {
                int classDataOff = i32(d, classDefsOff + c * 32 + 24);
                if (classDataOff == 0) continue;
                int[] pos = {classDataOff};
                int staticFields = uleb(d, pos), instanceFields = uleb(d, pos);
                int directMethods = uleb(d, pos), virtualMethods = uleb(d, pos);
                for (int f = 0; f < staticFields + instanceFields; f++) {
                    uleb(d, pos);
                    uleb(d, pos);
                }
                for (int list = 0; list < 2; list++) {
                    int count = list == 0 ? directMethods : virtualMethods;
                    int methodIdx = 0;
                    for (int k = 0; k < count; k++) {
                        methodIdx += uleb(d, pos);
                        int access = uleb(d, pos);
                        int codeOff = uleb(d, pos);
                        if (codeOff == 0) continue;
                        int insnsSize = i32(d, codeOff + 12);
                        if (insnsSize > MAX_FLUSH_SIZE || insnsSize >= out.flushSize) continue;
                        if (!loadsString(d, codeOff + 16, insnsSize, markerIdx)) continue;
                        consider(d, methodIdsOff, typeIdsOff, protoIdsOff, stringIdsOff,
                                methodIdx, (access & 0x8) != 0, insnsSize, out);
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Malformed or unexpected dex: keep whatever was found so far.
        }
    }

    /** True when the code contains const-string (0x1a) or const-string/jumbo (0x1b) of idx. */
    private static boolean loadsString(byte[] d, int insns, int units, int idx) {
        for (int k = 0; k + 1 < units; k++) {
            int op = d[insns + k * 2] & 0xff;
            if (op == 0x1a && u16(d, insns + (k + 1) * 2) == idx) return true;
            if (op == 0x1b && k + 2 < units && i32(d, insns + (k + 1) * 2) == idx) return true;
        }
        return false;
    }

    /** Keeps the method if it is a plain "void name()" and smaller than the best so far. */
    private static void consider(byte[] d, int methodIdsOff, int typeIdsOff, int protoIdsOff,
            int stringIdsOff, int methodIdx, boolean isStatic, int size, Result out) {
        int m = methodIdsOff + methodIdx * 8;
        int classIdx = u16(d, m), protoIdx = u16(d, m + 2), nameIdx = i32(d, m + 4);
        int shortyIdx = i32(d, protoIdsOff + protoIdx * 12);
        if (!"V".equals(string(d, stringIdsOff, shortyIdx))) return; // must be void, no params
        String name = string(d, stringIdsOff, nameIdx);
        if (name.startsWith("<")) return; // constructor or static initialiser
        String descriptor = string(d, stringIdsOff, i32(d, typeIdsOff + classIdx * 4));
        if (!descriptor.startsWith("L") || !descriptor.endsWith(";")) return;
        out.flushClass = descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
        out.flushMethod = name;
        out.flushStatic = isStatic;
        out.flushSize = size;
    }

    // -------------------------------------------------------------------------------------------
    // Finding one method by the strings it uses

    /** A method found by {@link #findMethod}: enough to look it up again with reflection. */
    static final class Found {
        String className;
        String name;
        boolean isStatic;
        /** Dex type descriptors of the parameters, such as "Landroid/content/Context;" or "I". */
        String[] params;
        /** How many methods matched. Only exactly one is trusted. */
        int matches;
    }

    /**
     * Finds the one method whose code loads every string in {@code needles} and whose shape
     * ("shorty": return type, then each parameter, L for any object) is {@code shorty}.
     * Returns null when none or more than one match, so a changed app is never hooked blindly.
     */
    static Found findMethod(List<String> apks, String shorty, String... needles) {
        Found out = new Found();
        for (String apk : apks) {
            if (apk == null) continue;
            try (ZipFile zip = new ZipFile(apk)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    if (!e.getName().matches("classes\\d*\\.dex")) continue;
                    try (InputStream in = zip.getInputStream(e)) {
                        findInDex(readAll(in, e.getSize()), shorty, needles, out);
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // An unreadable split must not stop the others.
            }
        }
        return out.matches == 1 ? out : null;
    }

    static void findInDex(byte[] d, String shorty, String[] needles, Found out) {
        try {
            int stringIdsSize = i32(d, 0x38), stringIdsOff = i32(d, 0x3C);
            int typeIdsOff = i32(d, 0x44);
            int protoIdsOff = i32(d, 0x4C);
            int methodIdsOff = i32(d, 0x5C);
            int classDefsSize = i32(d, 0x60), classDefsOff = i32(d, 0x64);

            // Most dex files lack the strings entirely: skip those without looking at code.
            int[] idx = new int[needles.length];
            byte[][] want = new byte[needles.length][];
            for (int n = 0; n < needles.length; n++) {
                idx[n] = -1;
                want[n] = needles[n].getBytes(StandardCharsets.US_ASCII);
            }
            int left = needles.length;
            for (int i = 0; i < stringIdsSize && left > 0; i++) {
                int[] pos = {i32(d, stringIdsOff + i * 4)};
                int len = uleb(d, pos);
                for (int n = 0; n < needles.length; n++) {
                    if (idx[n] < 0 && len == want[n].length && matches(d, pos[0], want[n])) {
                        idx[n] = i;
                        left--;
                    }
                }
            }
            if (left > 0) return;

            for (int c = 0; c < classDefsSize; c++) {
                int classDataOff = i32(d, classDefsOff + c * 32 + 24);
                if (classDataOff == 0) continue;
                int[] pos = {classDataOff};
                int staticFields = uleb(d, pos), instanceFields = uleb(d, pos);
                int directMethods = uleb(d, pos), virtualMethods = uleb(d, pos);
                for (int f = 0; f < staticFields + instanceFields; f++) {
                    uleb(d, pos);
                    uleb(d, pos);
                }
                for (int list = 0; list < 2; list++) {
                    int count = list == 0 ? directMethods : virtualMethods;
                    int methodIdx = 0;
                    for (int k = 0; k < count; k++) {
                        methodIdx += uleb(d, pos);
                        int access = uleb(d, pos);
                        int codeOff = uleb(d, pos);
                        if (codeOff == 0) continue;
                        int insnsSize = i32(d, codeOff + 12);
                        boolean all = true;
                        for (int n = 0; n < idx.length && all; n++) {
                            all = loadsString(d, codeOff + 16, insnsSize, idx[n]);
                        }
                        if (!all) continue;
                        int m = methodIdsOff + methodIdx * 8;
                        int classIdx = u16(d, m), protoIdx = u16(d, m + 2), nameIdx = i32(d, m + 4);
                        int proto = protoIdsOff + protoIdx * 12;
                        if (!shorty.equals(string(d, stringIdsOff, i32(d, proto)))) continue;
                        out.matches++;
                        String descriptor = string(d, stringIdsOff, i32(d, typeIdsOff + classIdx * 4));
                        out.className = descriptor.substring(1, descriptor.length() - 1)
                                .replace('/', '.');
                        out.name = string(d, stringIdsOff, nameIdx);
                        out.isStatic = (access & 0x8) != 0;
                        int paramsOff = i32(d, proto + 8);
                        int size = paramsOff == 0 ? 0 : i32(d, paramsOff);
                        out.params = new String[size];
                        for (int p = 0; p < size; p++) {
                            int typeIdx = u16(d, paramsOff + 4 + p * 2);
                            out.params[p] = string(d, stringIdsOff, i32(d, typeIdsOff + typeIdx * 4));
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Malformed or unexpected dex: keep whatever was found so far.
        }
    }

    // -------------------------------------------------------------------------------------------
    // Primitive readers

    private static String string(byte[] d, int stringIdsOff, int idx) {
        int[] pos = {i32(d, stringIdsOff + idx * 4)};
        uleb(d, pos);
        return mutf8(d, pos[0]);
    }

    private static boolean matches(byte[] d, int p, byte[] ascii) {
        for (int i = 0; i < ascii.length; i++) {
            if (d[p + i] != ascii[i]) return false;
        }
        return d[p + ascii.length] == 0;
    }

    /** Dex strings are "modified UTF-8", terminated by a zero byte. */
    private static String mutf8(byte[] d, int p) {
        StringBuilder sb = new StringBuilder();
        while (true) {
            int a = d[p++] & 0xff;
            if (a == 0) break;
            if (a < 0x80) {
                sb.append((char) a);
            } else if ((a & 0xe0) == 0xc0) {
                int b = d[p++] & 0x3f;
                sb.append((char) (((a & 0x1f) << 6) | b));
            } else if ((a & 0xf0) == 0xe0) {
                int b = d[p++] & 0x3f, c = d[p++] & 0x3f;
                sb.append((char) (((a & 0x0f) << 12) | (b << 6) | c));
            } else {
                break;
            }
        }
        return sb.toString();
    }

    private static int uleb(byte[] d, int[] pos) {
        int result = 0, shift = 0, b;
        do {
            b = d[pos[0]++] & 0xff;
            result |= (b & 0x7f) << shift;
            shift += 7;
        } while ((b & 0x80) != 0 && shift < 35);
        return result;
    }

    private static int u16(byte[] d, int p) {
        return (d[p] & 0xff) | ((d[p + 1] & 0xff) << 8);
    }

    private static int i32(byte[] d, int p) {
        return (d[p] & 0xff) | ((d[p + 1] & 0xff) << 8) | ((d[p + 2] & 0xff) << 16)
                | ((d[p + 3] & 0xff) << 24);
    }

    private static byte[] readAll(InputStream in, long size) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(size > 0 ? (int) size : 1 << 20);
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }
}
