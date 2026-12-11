package org.chromium.ui.base;

import java.lang.ref.WeakReference;

/** Test stand-in with the parts of Chromium's WindowAndroid the prompt code touches. */
public class WindowAndroid {
    private static final WeakReference<Object> NULL_ACTIVITY = new WeakReference<>(null);
    private final Object mUnownedUserDataHost;
    private final StringBuilder mConstructorRan;

    public WindowAndroid(Object host, StringBuilder log) {
        mUnownedUserDataHost = host;
        mConstructorRan = log;
        log.append("constructed;");
    }

    public WeakReference<Object> getActivity() {
        return NULL_ACTIVITY;
    }

    public final Object getUnownedUserDataHost() {
        return mUnownedUserDataHost;
    }
}
