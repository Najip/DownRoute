package io.github.najip.downroute.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class RulesTest {

    private static Settings settings(boolean all, long minBytes, boolean incognito, String... hosts) {
        List<String> h = new ArrayList<>(Arrays.asList(hosts));
        return new Settings(true, "", all, Settings.parseExtensions("zip apk mp4"), minBytes, h,
                false, incognito, true, true, true, true, "", false, true);
    }

    private static DownloadRequest req(String url, String name) {
        DownloadRequest r = new DownloadRequest();
        r.url = url;
        r.fileName = name;
        return r;
    }

    private static Rules.Verdict verdict(Settings s, DownloadRequest r, boolean mayWait) {
        return Rules.decide(s, r, mayWait).verdict;
    }

    @Test
    public void listedTypeIsForwardedByNameOrLink() {
        Settings s = settings(false, 0, false);
        assertEquals(Rules.Verdict.FORWARD, verdict(s, req("https://a.com/get?id=1", "App.APK"), true));
        assertEquals(Rules.Verdict.FORWARD, verdict(s, req("https://a.com/f/file.zip?token=x#y", null), true));
        assertEquals(Rules.Verdict.KEEP, verdict(s, req("https://a.com/get?id=1", "notes.txt"), true));
    }

    @Test
    public void unknownNameWaitsThenKeeps() {
        Settings s = settings(false, 0, false);
        DownloadRequest r = req("https://a.com/download.php?id=1", null);
        assertEquals(Rules.Verdict.WAIT, verdict(s, r, true));
        assertEquals(Rules.Verdict.KEEP, verdict(s, r, false));
        r.mimeType = "video/mp4";
        r.mimeExtension = "mp4";
        assertEquals(Rules.Verdict.FORWARD, verdict(s, r, false));
    }

    @Test
    public void nonHttpAndPrivateAndExcludedStay() {
        Settings s = settings(true, 0, false, "drive.google.com");
        assertEquals(Rules.Verdict.KEEP, verdict(s, req("blob:https://a.com/123", "a.zip"), true));
        assertEquals(Rules.Verdict.KEEP, verdict(s, req("data:text/plain,hi", "a.zip"), true));
        assertEquals(Rules.Verdict.KEEP, verdict(s, req("https://doc-0.drive.google.com/x.zip", null), true));
        assertEquals(Rules.Verdict.FORWARD, verdict(s, req("https://notdrive.google.com.evil.io/x.zip", null), true));

        DownloadRequest priv = req("https://a.com/x.zip", null);
        priv.incognito = true;
        assertEquals(Rules.Verdict.KEEP, verdict(s, priv, true));
        assertEquals(Rules.Verdict.FORWARD, verdict(settings(true, 0, true), priv, true));
    }

    @Test
    public void minimumSizeOnlyAppliesToKnownSizes() {
        Settings s = settings(true, 5L << 20, false);
        DownloadRequest r = req("https://a.com/x.zip", null);
        assertEquals(Rules.Verdict.FORWARD, verdict(s, r, true)); // size unknown
        r.size = 1L << 20;
        assertEquals(Rules.Verdict.KEEP, verdict(s, r, true));
        r.size = 6L << 20;
        assertEquals(Rules.Verdict.FORWARD, verdict(s, r, true));
    }

    @Test
    public void switchedOffKeepsEverything() {
        Settings off = new Settings(false, "", true, Settings.parseExtensions("zip"), 0,
                new ArrayList<>(), false, true, true, true, true, true, "", false, true);
        assertEquals(Rules.Verdict.KEEP, verdict(off, req("https://a.com/x.zip", "x.zip"), true));
    }

    @Test
    public void urlHelpers() {
        assertEquals("a.example.com", Urls.host("https://user:pw@A.Example.com:8443/p/x.zip?q=1"));
        assertEquals("[::1]", Urls.host("http://[::1]:8080/x"));
        assertNull(Urls.host("not a url"));
        assertEquals("gz", Urls.pathExtension("https://a.com/dir.v2/file.TAR.GZ?x=a.b/c.d"));
        assertEquals("", Urls.pathExtension("https://a.com"));
        assertEquals("", Urls.pathExtension("https://a.com/download"));
        assertEquals("", Urls.extension(".hidden"));
        assertEquals("", Urls.extension("weird.na me"));
        assertTrue(Urls.hostMatches("dl.site.com", "site.com"));
        assertFalse(Urls.hostMatches("mysite.com", "site.com"));
    }

    @Test
    public void typeFoldersLikeOneDm() {
        assertEquals("Compressed", Downloaders.typeFolder("zip"));
        assertEquals("Programs", Downloaders.typeFolder("apk"));
        assertEquals("Videos", Downloaders.typeFolder("mkv"));
        assertEquals("Others", Downloaders.typeFolder("ko"));
        assertEquals("Others", Downloaders.typeFolder(""));
        assertEquals("Photos", Downloaders.typeFolder("jpg"));
        assertEquals("Subtitles", Downloaders.typeFolder("srt"));
        assertEquals("Torrents", Downloaders.typeFolder("torrent"));
    }

    @Test
    public void typeFoldersByDefault() {
        assertTrue(Settings.defaults().saveByType);
    }

    @Test
    public void parsing() {
        assertEquals(Settings.parseExtensions("zip rar 7z"), Settings.parseExtensions(" .ZIP, *.rar;7z "));
        assertEquals(Arrays.asList("drive.google.com", "mega.nz"),
                Settings.parseHosts("https://drive.google.com/file/d/1\n*.mega.nz mega.nz"));
    }
}
