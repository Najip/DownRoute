package io.github.najip.downroute.hook;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.util.Collections;

/**
 * Runs the scan on a real browser APK when one is given (not stored in the repository):
 * DOWNROUTE_TEST_APK=/path/Brave.apk DOWNROUTE_TEST_APK_VERSION=1.101.63
 * DOWNROUTE_TEST_EXPECT=gcf.a,159 ./gradlew test
 */
public class DexProbeTest {

    @Test
    public void findsCookieSaveAndVersionInARealBrowser() {
        String apk = System.getenv("DOWNROUTE_TEST_APK");
        Assume.assumeTrue(apk != null && new File(apk).isFile());
        DexProbe.Result r = DexProbe.scanApks(Collections.singletonList(apk),
                System.getenv("DOWNROUTE_TEST_APK_VERSION"));
        String expect = System.getenv("DOWNROUTE_TEST_EXPECT");
        System.out.println("probe: " + r.flushClass + "." + r.flushMethod + " static="
                + r.flushStatic + " major=" + r.major);
        if (expect != null) {
            String[] parts = expect.split(",");
            assertEquals(parts[0], r.flushClass + "." + r.flushMethod);
            assertEquals(Integer.parseInt(parts[1]), r.major);
        }
        assertTrue(r.flushStatic);
    }

    @Test
    public void versionFromChromeStyleName() {
        DexProbe.Result r = DexProbe.scanApks(Collections.emptyList(), "159.0.8154.59");
        assertEquals(159, r.major);
        r = DexProbe.scanApks(Collections.emptyList(), "1.101.63");
        assertEquals(0, r.major);
    }

    /**
     * Finds 1DM's folder helper in a real 1DM APK when one is given:
     * DOWNROUTE_TEST_1DM_APK=/path/1dm.apk ./gradlew test
     */
    @Test
    public void findsOneDmFolderHelper() {
        String apk = System.getenv("DOWNROUTE_TEST_1DM_APK");
        Assume.assumeTrue(apk != null && new File(apk).isFile());
        DexProbe.Found f = DexProbe.findMethod(Collections.singletonList(apk), "LLLIZ",
                "/Compressed", "/Programs");
        assertTrue("helper not found or not unique", f != null);
        System.out.println("1DM helper: " + f.className + "." + f.name + " "
                + String.join(",", f.params));
        assertTrue(f.isStatic);
        assertEquals(4, f.params.length);
        assertEquals("Landroid/content/Context;", f.params[0]);
        assertEquals("Ljava/lang/String;", f.params[1]);
        assertEquals("I", f.params[2]);
        assertEquals("Z", f.params[3]);
    }

    /** The same APK: 1DM's default base folder (Download/1DM), an instance method. */
    @Test
    public void findsOneDmDefaultBase() {
        String apk = System.getenv("DOWNROUTE_TEST_1DM_APK");
        Assume.assumeTrue(apk != null && new File(apk).isFile());
        DexProbe.Found f = DexProbe.findMethod(Collections.singletonList(apk), "L",
                "/1DM", "/Download/", "/storage/emulated/0");
        assertTrue("base not found or not unique", f != null);
        System.out.println("1DM base: " + f.className + "." + f.name);
        assertEquals(0, f.params.length);
    }

    @Test
    public void noApkFindsNothing() {
        assertEquals(null, DexProbe.findMethod(Collections.emptyList(), "LLLIZ", "/Compressed"));
    }
}
