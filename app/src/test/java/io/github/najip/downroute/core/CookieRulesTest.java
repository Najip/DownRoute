package io.github.najip.downroute.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class CookieRulesTest {
    private static final long NOW = 13_400_000_000_000_000L; // a time in 2025, Chromium units
    private static final long LATER = NOW + 3_600_000_000L;
    private static final long EARLIER = NOW - 3_600_000_000L;

    private static CookieRules.Row row(String host, String name, String value, String path) {
        CookieRules.Row r = new CookieRules.Row();
        r.hostKey = host;
        r.name = name;
        r.value = value;
        r.path = path;
        r.hasExpires = 1;
        r.expiresUtc = LATER;
        return r;
    }

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    /** Made with openssl from the key and IV in Chromium's source, not with the code under test. */
    private static final String V10_VECTOR = "7631301bb654833fa6f8a731528db92d657dc37c87544a81ba78"
            + "75d0681273543b4e4f8f8753f518470e02f44ff379d718dbed6987654a6cf6053b68aa156d238b7b99";

    @Test
    public void decryptsChromiumAndroidValue() {
        assertEquals("s3cr3t-session-value", CookieRules.decrypt(hex(V10_VECTOR), ".example.com"));
        // The domain hash is only removed when it matches the cookie's own domain.
        String other = CookieRules.decrypt(hex(V10_VECTOR), ".other.com");
        assertTrue(other != null && other.endsWith("s3cr3t-session-value") && other.length() > 20);
        assertNull(CookieRules.decrypt(new byte[] {'v', '1', '1', 1, 2, 3}, ".example.com"));
        assertNull(CookieRules.decrypt(new byte[] {'v', '1', '0', 1, 2, 3}, ".example.com"));
    }

    @Test
    public void buildsTheHeaderTheBrowserWouldSend() {
        CookieRules.Row encrypted = row(".example.com", "sid", "", "/");
        encrypted.encryptedValue = hex(V10_VECTOR);
        CookieRules.Row expired = row("dl.example.com", "old", "x", "/");
        expired.expiresUtc = EARLIER;
        CookieRules.Row session = row("dl.example.com", "tmp", "1", "/");
        session.hasExpires = 0;
        session.expiresUtc = 0;
        CookieRules.Row secure = row("dl.example.com", "sec", "y", "/");
        secure.secure = true;
        CookieRules.Row partitioned = row("dl.example.com", "chips", "z", "/");
        partitioned.topFrameSiteKey = "https://other.com";
        CookieRules.Row deep = row("dl.example.com", "deep", "d", "/files");
        deep.creationUtc = 5;
        CookieRules.Row wrongPath = row("dl.example.com", "nope", "n", "/files2");
        CookieRules.Row otherHost = row("www.example.com", "www", "w", "/");
        CookieRules.Row noName = row("dl.example.com", "", "bare", "/");

        List<CookieRules.Row> rows = new ArrayList<>(Arrays.asList(encrypted, expired, session,
                secure, partitioned, deep, wrongPath, otherHost, noName));
        String header = CookieRules.header(rows, "https://dl.example.com/files/a.zip?x=1", NOW);
        assertEquals("deep=d; sid=s3cr3t-session-value; tmp=1; sec=y; bare", header);

        String plain = CookieRules.header(new ArrayList<>(Arrays.asList(
                row("dl.example.com", "a", "1", "/"), secureRow())), "http://dl.example.com/x", NOW);
        assertEquals("a=1", plain);
        assertNull(CookieRules.header(new ArrayList<>(), "https://dl.example.com/", NOW));
    }

    private static CookieRules.Row secureRow() {
        CookieRules.Row r = row("dl.example.com", "s", "2", "/");
        r.secure = true;
        return r;
    }

    @Test
    public void matchingRules() {
        assertTrue(CookieRules.domainMatches("a.b.com", ".b.com"));
        assertTrue(CookieRules.domainMatches("b.com", ".b.com"));
        assertFalse(CookieRules.domainMatches("ab.com", ".b.com"));
        assertFalse(CookieRules.domainMatches("a.b.com", "b.com"));
        assertTrue(CookieRules.pathMatches("/files/a.zip", "/files"));
        assertTrue(CookieRules.pathMatches("/files/a.zip", "/files/"));
        assertFalse(CookieRules.pathMatches("/files2/a.zip", "/files"));
        assertEquals(Arrays.asList("a.b.com", ".a.b.com", ".b.com", ".com"),
                CookieRules.hostKeys("A.b.com"));
        assertEquals(Arrays.asList("10.0.0.1"), CookieRules.hostKeys("10.0.0.1"));
        assertEquals("/x/y", Urls.path("https://a.com/x/y?q=/z#f"));
        assertEquals("/", Urls.path("https://a.com?q=/z"));
        assertEquals("/", Urls.path("https://a.com"));
    }
}
