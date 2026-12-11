package io.github.najip.downroute.hook;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.chromium.ui.base.ActivityWindowAndroid;
import org.chromium.ui.base.WindowAndroid;
import org.junit.Test;

public class ChromiumPromptsTest {

    @Test
    public void standInHasNoActivityButKeepsTheWindowData() throws Exception {
        StringBuilder log = new StringBuilder();
        Object activity = new Object();
        Object host = new Object();
        ActivityWindowAndroid real = new ActivityWindowAndroid(activity, host, log);
        assertNotNull(real.getActivity().get());

        Object copy = ChromiumPrompts.standIn(real, WindowAndroid.class);
        WindowAndroid stand = (WindowAndroid) copy;
        assertSame(WindowAndroid.class, stand.getClass());
        assertNull(stand.getActivity().get()); // the prompt takes its "cancel" path
        assertSame(host, stand.getUnownedUserDataHost()); // cleanup still finds the real data
        assertEquals("constructed;", log.toString()); // no second window was set up
    }

    @Test
    public void baseName() {
        assertEquals("file.zip", ChromiumPrompts.baseName("/storage/emulated/0/Download/file.zip"));
        assertEquals("file.zip", ChromiumPrompts.baseName("file.zip"));
    }
}
