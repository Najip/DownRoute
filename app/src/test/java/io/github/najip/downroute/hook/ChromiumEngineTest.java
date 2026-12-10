package io.github.najip.downroute.hook;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.chromium.chrome.browser.profiles.OtrProfileId;
import org.chromium.url.GURL;
import org.chromium.url.Origin;
import org.junit.Test;

import java.lang.reflect.Method;

/**
 * The signatures below are copied from a real release build (Brave 1.101, Chromium 159), where
 * only the method names survive obfuscation. They pin down that the engine reads the right
 * argument for each field.
 */
public class ChromiumEngineTest {

    @SuppressWarnings("unused")
    static Object createDownloadInfo(String guid, String fileName, String filePath, GURL url,
            String mimeType, long bytesReceived, long bytesTotal, OtrProfileId otr, int state,
            int percent, boolean paused, boolean gesture, boolean resumable, boolean parallel,
            GURL originalUrl, GURL referrer, long remaining, long lastAccess, int dangerType,
            boolean dangerous, int failState, boolean isTransient, boolean autoOpen) {
        return null;
    }

    @SuppressWarnings("unused")
    static void didStart(GURL referrer, int referrerPolicy, GURL baseUrl, boolean primaryMainFrame,
            boolean sameDocument, Origin initiator, int transition, boolean isPost,
            boolean hasUserGesture, boolean isRedirect, boolean isExternalProtocol, long id,
            boolean pageActivation, boolean isPdf, String mimeType, long startMs, Object contents) {
    }

    private static Method find(String name) {
        for (Method m : ChromiumEngineTest.class.getDeclaredMethods()) {
            if (m.getName().equals(name)) return m;
        }
        throw new AssertionError(name);
    }

    @Test
    public void readsEveryFieldOfARealSignature() {
        Object[] args = {"guid-1", "movie.mkv", "/sdcard/Download/movie.mkv",
                new GURL("https://cdn.example.com/f?sig=1"), "video/x-matroska", 10L, 5000L, null,
                0, 1, false, true, true, false, new GURL("https://example.com/get/1"),
                new GURL("https://example.com/page"), 1L, 2L, 0, false, 0, false, true};
        ChromiumEngine.Info i = ChromiumEngine.parse(find("createDownloadInfo").getParameterTypes(), args);
        assertEquals("guid-1", i.guid);
        assertEquals("movie.mkv", i.fileName);
        assertEquals("video/x-matroska", i.mime);
        assertEquals("https://cdn.example.com/f?sig=1", i.url);
        assertEquals("https://example.com/get/1", i.originalUrl);
        assertEquals("https://example.com/page", i.referrer);
        assertEquals(5000L, i.total);
        assertEquals(0, i.state);
        assertNull(i.otrProfileId);
    }

    @Test
    public void emptyNameAndPrivateProfile() {
        Object[] args = {"guid-2", "", "", new GURL("https://a.com/x.zip"), "", 0L, -1L,
                new OtrProfileId(), 3, -1, false, true, true, false, new GURL(""), new GURL(""),
                0L, 0L, 0, false, 0, false, false};
        ChromiumEngine.Info i = ChromiumEngine.parse(find("createDownloadInfo").getParameterTypes(), args);
        assertNull(i.fileName);
        assertNull(i.referrer);
        assertEquals(3, i.state);
        assertNotNull(i.otrProfileId);
    }

    @Test
    public void findsIsPostInARealSignature() {
        assertEquals(7, ChromiumEngine.postIndex(find("didStart").getParameterTypes()));
        assertEquals(-1, ChromiumEngine.postIndex(find("createDownloadInfo").getParameterTypes()));
    }
}
