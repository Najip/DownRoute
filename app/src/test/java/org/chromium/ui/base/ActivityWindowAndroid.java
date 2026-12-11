package org.chromium.ui.base;

import java.lang.ref.WeakReference;

public class ActivityWindowAndroid extends WindowAndroid {
    private final WeakReference<Object> mActivity;

    public ActivityWindowAndroid(Object activity, Object host, StringBuilder log) {
        super(host, log);
        mActivity = new WeakReference<>(activity);
    }

    @Override
    public WeakReference<Object> getActivity() {
        return mActivity;
    }
}
