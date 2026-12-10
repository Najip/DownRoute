package io.github.najip.downroute.hook;

import java.lang.reflect.Executable;

/**
 * The few things the engines need from an Xposed framework. Each build flavor supplies one
 * implementation (libxposed for "modern", XposedBridge for "legacy"), so the engines themselves
 * are written once.
 */
public interface HookApi {

    /** One intercepted call. */
    interface Call {
        Object self();

        Object[] args();

        /** Runs the original with the original arguments. */
        Object proceed() throws Throwable;

        /** Runs the original with other arguments. */
        Object proceed(Object[] args) throws Throwable;
    }

    interface Body {
        Object run(Call call) throws Throwable;
    }

    void hook(Executable target, Body body) throws Throwable;

    void log(String message);

    void log(String message, Throwable error);
}
