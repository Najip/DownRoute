package io.github.najip.downroute.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Turns rows of Chromium's cookie database into the Cookie header the browser itself would send
 * for a link, the way IDM's browser add-on hands the browser's cookies to IDM.
 *
 * Pure Java (no Android classes) so it is covered by plain unit tests. Reading the database file
 * is done by the caller.
 */
public final class CookieRules {
    private CookieRules() {}

    /** Microseconds between 1601-01-01 (Chromium's time origin) and 1970-01-01. */
    private static final long EPOCH_DELTA_MICROS = 11_644_473_600_000_000L;

    /**
     * Chromium on Android stores cookie values encrypted with a fixed key (os_crypt_async
     * PosixKeyProvider, tag "v10", AES-128-CBC, IV of 16 spaces). The key is public in Chromium's
     * source; the encryption only keeps the values from being read by accident.
     */
    private static final byte[] V10_KEY = {
            (byte) 0xfd, 0x62, 0x1f, (byte) 0xe5, (byte) 0xa2, (byte) 0xb4, 0x02, 0x53,
            (byte) 0x9d, (byte) 0xfa, 0x14, 0x7c, (byte) 0xa9, 0x27, 0x27, 0x78};
    private static final byte[] V10_TAG = {'v', '1', '0'};
    private static final int HASH_LENGTH = 32;

    /** One row of the "cookies" table; fields a schema does not have stay at their defaults. */
    public static final class Row {
        public String hostKey = "";
        public String name = "";
        /** Plain value (old databases), or "" when the value is encrypted. */
        public String value = "";
        public byte[] encryptedValue;
        public String path = "/";
        public long expiresUtc;
        /** -1 when the column is missing: then expiresUtc == 0 means "session cookie". */
        public int hasExpires = -1;
        public boolean secure;
        /** Non-empty for partitioned (CHIPS) cookies, which a top-level download never gets. */
        public String topFrameSiteKey = "";
        public long creationUtc;
    }

    public static long nowMicros() {
        return System.currentTimeMillis() * 1000L + EPOCH_DELTA_MICROS;
    }

    /** host_key values that can apply to a host: itself, and ".suffix" for each parent domain. */
    public static List<String> hostKeys(String host) {
        List<String> keys = new ArrayList<>();
        if (host == null || host.isEmpty()) return keys;
        host = host.toLowerCase(Locale.ROOT);
        keys.add(host);
        if (isIp(host)) return keys; // no domain cookies for IP addresses
        String rest = host;
        while (true) {
            keys.add("." + rest);
            int dot = rest.indexOf('.');
            if (dot < 0) break;
            rest = rest.substring(dot + 1);
        }
        return keys;
    }

    /**
     * The Cookie header for {@code url}, or null when no stored cookie applies.
     * Applies the same rules as the browser: domain, path, secure-only, expiry; sorted longest
     * path first, then oldest first (RFC 6265 section 5.4).
     */
    public static String header(List<Row> rows, String url, long nowMicros) {
        String host = Urls.host(url);
        if (host == null) return null;
        boolean https = url.regionMatches(true, 0, "https:", 0, 6);
        String path = Urls.path(url);

        List<Row> picked = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Row r : rows) {
            if (!r.topFrameSiteKey.isEmpty()) continue;
            if (!domainMatches(host, r.hostKey)) continue;
            if (!pathMatches(path, r.path)) continue;
            if (r.secure && !https) continue;
            boolean expires = r.hasExpires >= 0 ? r.hasExpires == 1 : r.expiresUtc != 0;
            if (expires && r.expiresUtc <= nowMicros) continue;
            String value = valueOf(r);
            if (value == null) continue;
            // Same name, domain and path can exist twice (set over http and https); send once.
            if (!seen.add(r.name + '\u0000' + r.hostKey + '\u0000' + r.path)) continue;
            r.value = value;
            r.encryptedValue = null;
            picked.add(r);
        }
        if (picked.isEmpty()) return null;
        picked.sort(Comparator.<Row>comparingInt(r -> -r.path.length())
                .thenComparingLong(r -> r.creationUtc));
        StringBuilder sb = new StringBuilder();
        for (Row r : picked) {
            if (sb.length() > 0) sb.append("; ");
            if (!r.name.isEmpty()) sb.append(r.name).append('=');
            sb.append(r.value);
        }
        return sb.toString();
    }

    /** Plain value of a row, decrypting it if needed; null when it cannot be read. */
    static String valueOf(Row r) {
        boolean hasEncrypted = r.encryptedValue != null && r.encryptedValue.length > 0;
        if (!hasEncrypted) return r.value == null ? "" : r.value;
        return decrypt(r.encryptedValue, r.hostKey);
    }

    /**
     * Decrypts a "v10" value. Since database version 24 the plaintext starts with the SHA-256
     * of the cookie's domain, which is checked and removed.
     */
    public static String decrypt(byte[] encrypted, String hostKey) {
        if (encrypted == null || encrypted.length <= V10_TAG.length) return null;
        if (!Arrays.equals(Arrays.copyOf(encrypted, V10_TAG.length), V10_TAG)) return null;
        try {
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            byte[] iv = new byte[16];
            Arrays.fill(iv, (byte) ' ');
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(V10_KEY, "AES"), new IvParameterSpec(iv));
            byte[] plain = c.doFinal(encrypted, V10_TAG.length, encrypted.length - V10_TAG.length);
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(hostKey.getBytes(StandardCharsets.UTF_8));
            int start = 0;
            if (plain.length >= HASH_LENGTH
                    && Arrays.equals(Arrays.copyOf(plain, HASH_LENGTH), hash)) {
                start = HASH_LENGTH;
            }
            return new String(plain, start, plain.length - start, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null; // another key or a damaged value: leave this cookie out
        }
    }

    static boolean domainMatches(String host, String hostKey) {
        if (hostKey == null || hostKey.isEmpty()) return false;
        String key = hostKey.toLowerCase(Locale.ROOT);
        if (!key.startsWith(".")) return host.equals(key); // host-only cookie
        String domain = key.substring(1);
        return host.equals(domain) || host.endsWith(key);
    }

    static boolean pathMatches(String requestPath, String cookiePath) {
        if (cookiePath == null || cookiePath.isEmpty() || cookiePath.equals("/")) return true;
        if (requestPath.equals(cookiePath)) return true;
        if (!requestPath.startsWith(cookiePath)) return false;
        return cookiePath.endsWith("/") || requestPath.charAt(cookiePath.length()) == '/';
    }

    private static boolean isIp(String host) {
        if (host.startsWith("[")) return true;
        for (int i = 0; i < host.length(); i++) {
            char ch = host.charAt(i);
            if (ch != '.' && (ch < '0' || ch > '9')) return false;
        }
        return true;
    }
}
