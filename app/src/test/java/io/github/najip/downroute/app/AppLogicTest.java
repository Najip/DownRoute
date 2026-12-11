package io.github.najip.downroute.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import io.github.najip.downroute.BuildConfig;

public class AppLogicTest {

    @Test
    public void updaterPicksTheApkOfThisBuildsKind() {
        boolean legacy = "legacy".equals(BuildConfig.FLAVOR);
        assertEquals(!legacy, Updater.matchesThisBuild("DownRoute-v0.0.1-canary-dd683e5-api102.apk"));
        assertEquals(!legacy, Updater.matchesThisBuild("DownRoute-v0.0.2-api103.apk"));
        assertEquals(legacy, Updater.matchesThisBuild("DownRoute-v0.0.1-canary-dd683e5-legacy.apk"));
        assertFalse(Updater.matchesThisBuild("SHA256SUMS.txt"));
    }

    @Test
    public void moverOnlyAcceptsPlainFileNames() {
        assertTrue(Mover.validName("it's a file (v2).zip"));
        assertFalse(Mover.validName("../evil.zip"));
        assertFalse(Mover.validName("a/b.zip"));
        assertFalse(Mover.validName(".."));
        assertFalse(Mover.validName(""));
        assertFalse(Mover.validName(null));
        assertFalse(Mover.validName("line\nbreak.zip"));
    }

    @Test
    public void shellQuoting() {
        assertEquals("'it'\\''s a file.zip'", RootShell.quote("it's a file.zip"));
    }
}
