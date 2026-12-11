package io.github.najip.downroute.hook;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.najip.downroute.core.DownloadRequest;
import io.github.najip.downroute.core.Rules;
import io.github.najip.downroute.core.Settings;

/**
 * Keeps the browser's own download prompts out of the way of routed downloads.
 *
 * Why they appear: for a link with no file type in it (typical for "download" buttons that open
 * a new tab, such as download.php?id=42), the file name only becomes known while the browser
 * decides where to save the file. That step may ask first: "Ask where to save files", or
 * "Download this file again?" when the name already exists. Waiting for the name therefore
 * meant waiting behind that prompt.
 *
 * What this does: the prompt is handed the file name the browser picked, so the decision is made
 * there. A download that will be routed never shows the prompt; one that stays in the browser
 * gets it unchanged.
 *
 * The same goes for the Downloads page: for a download started by another app (a link opened
 * in the browser from the GitHub app, say) Chromium opens its Downloads page and closes the
 * empty tab. That page then covers the download manager's window. It is held back the same way:
 * dropped when the download was routed, opened as usual when it stays in the browser.
 *
 * How a prompt is closed without showing it: both prompts start with "if the window has no
 * activity, cancel", the path Chromium takes when there is no screen to show them on. They are
 * given a stand-in for the window (same data, no activity), so Chromium itself cancels its copy
 * of the download and tidies up, exactly as if the user had pressed Cancel.
 */
final class ChromiumPrompts {
    private ChromiumPrompts() {}

    private static final String DL = "org.chromium.chrome.browser.download.";
    /** A prompt belongs to the newest download seen within this time. */
    private static final long MATCH_WINDOW_MS = 30_000;

    private static final int WAITING = 0, ROUTING = 1, SENT = 2, KEPT = 3;

    /** A prompt held back while the downloader is being started. */
    private static final class Held {
        final Method method;
        final Object self;
        final Object[] args;
        final int windowIndex;
        /** The Downloads page rather than a prompt: dropped (not closed) once routed. */
        final boolean page;

        Held(Method method, Object self, Object[] args, int windowIndex) {
            this(method, self, args, windowIndex, false);
        }

        Held(Method method, Object self, Object[] args, int windowIndex, boolean page) {
            this.method = method;
            this.self = self;
            this.args = args;
            this.windowIndex = windowIndex;
            this.page = page;
        }
    }

    private static final class Pending {
        final String guid;
        final ChromiumEngine.Info info;
        final long seenAt = System.currentTimeMillis();
        int status = WAITING;
        final List<Held> held = new ArrayList<>();

        Pending(String guid, ChromiumEngine.Info info) {
            this.guid = guid;
            this.info = info;
        }
    }

    private static final Map<String, Pending> RECENT = new LinkedHashMap<String, Pending>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Pending> eldest) {
            return size() > 32;
        }
    };
    /** Set while DownRoute itself calls a prompt method, so the hook lets it through. */
    private static final ThreadLocal<Boolean> BYPASS = new ThreadLocal<>();

    // -------------------------------------------------------------------------------------------
    // Called by ChromiumEngine

    static void track(String guid, ChromiumEngine.Info info) {
        synchronized (RECENT) {
            if (!RECENT.containsKey(guid)) RECENT.put(guid, new Pending(guid, info));
        }
    }

    static void routing(String guid) {
        Pending p = get(guid);
        if (p != null) synchronized (p) {
            p.status = ROUTING;
        }
    }

    /** The downloader took it: a held prompt is closed the way Cancel would close it. */
    static void sent(HookApi h, String guid) {
        for (Held held : finish(guid, SENT)) {
            if (held.page) h.log("browser's Downloads page skipped: the download is in the download manager");
            else invoke(h, held, true);
        }
    }

    /** It stays in the browser: a held prompt is shown as the browser meant to. */
    static void kept(HookApi h, String guid) {
        for (Held held : finish(guid, KEPT)) invoke(h, held, false);
    }

    /** Hooks the prompts that can appear before a download's file name is final. */
    static void install(HookApi h, ClassLoader cl, Config cfg) {
        int hooked = 0;
        // "Ask where to save" / name conflict, and "Download this file again?".
        for (String name : new String[] {"DownloadDialogBridge", "DuplicateDownloadDialogBridge"}) {
            try {
                Class<?> c = cl.loadClass(DL + name);
                for (Method m : c.getDeclaredMethods()) {
                    int w = windowIndex(m);
                    if (!m.getName().equals("showDialog") || w < 0) continue;
                    h.hook(m, call -> onPrompt(h, cfg, m, w, call));
                    hooked++;
                }
            } catch (Throwable t) {
                // Not in this browser version: the download still routes, after the prompt.
            }
        }
        if (hooked > 0) h.log("download prompts handled: " + hooked);
        try {
            Class<?> c = cl.loadClass(DL + "DownloadManagerService");
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] t = m.getParameterTypes();
                if (!m.getName().equals("openDownloadsPage") || t.length == 0
                        || t[t.length - 1] != int.class) continue;
                h.hook(m, call -> onDownloadsPage(h, m, call));
                h.log("Downloads page after downloads from other apps handled");
            }
        } catch (Throwable t) {
            // Not in this browser version: the page opens, the download still routes.
        }
    }

    /** Chromium's DownloadOpenSource.kExternalApp: a download started by another app. */
    static final int SOURCE_EXTERNAL_APP = 15;

    private static Object onDownloadsPage(HookApi h, Method m, HookApi.Call call) throws Throwable {
        if (Boolean.TRUE.equals(BYPASS.get())) return call.proceed();
        Object[] args = call.args();
        Object source = args[args.length - 1];
        if (!(source instanceof Integer) || (Integer) source != SOURCE_EXTERNAL_APP) return call.proceed();
        Pending p = latest();
        if (p == null) return call.proceed();
        synchronized (p) {
            switch (p.status) {
                case KEPT:
                    return call.proceed();
                case SENT:
                    h.log("browser's Downloads page skipped: the download is in the download manager");
                    return null;
                default:
                    p.held.add(new Held(m, call.self(), args.clone(), -1, true));
                    return null;
            }
        }
    }

    // -------------------------------------------------------------------------------------------
    // The prompt hook

    private static Object onPrompt(HookApi h, Config cfg, Method m, int windowIndex,
            HookApi.Call call) throws Throwable {
        if (Boolean.TRUE.equals(BYPASS.get())) return call.proceed();
        Object[] args = call.args();
        Pending p = latest();
        if (p == null) return call.proceed();

        synchronized (p) {
            switch (p.status) {
                case KEPT:
                    return call.proceed();
                case SENT:
                    // Already in the downloader; this prompt is for a copy being cancelled.
                    return proceedClosed(h, call, args, windowIndex, m);
                case ROUTING:
                    p.held.add(new Held(m, call.self(), args.clone(), windowIndex));
                    return null;
                default:
                    break;
            }
        }

        // Still waiting for a name: the prompt carries the one the browser chose.
        DownloadRequest r = ChromiumEngine.request(p.info);
        String path = firstString(args);
        if (path != null) r.fileName = baseName(path);
        long size = firstLong(args);
        if (size > 0) r.size = size;
        Settings s = cfg.get();
        Rules.Decision d = Rules.decide(s, r, false);
        h.log("at the browser's prompt: " + Router.decision(r, d));
        ChromiumEngine.markDecided(p.guid);
        if (d.verdict != Rules.Verdict.FORWARD || ChromiumEngine.wasFormPost(p.info)) {
            synchronized (p) {
                p.status = KEPT;
            }
            return call.proceed();
        }
        synchronized (p) {
            p.held.add(new Held(m, call.self(), args.clone(), windowIndex));
        }
        ChromiumEngine.startRouting(h, s, r, p.guid, p.info.otrProfileId);
        return null;
    }

    private static Object proceedClosed(HookApi h, HookApi.Call call, Object[] args,
            int windowIndex, Method m) throws Throwable {
        Object[] closed = args.clone();
        try {
            closed[windowIndex] = standIn(args[windowIndex], m.getParameterTypes()[windowIndex]);
        } catch (Throwable t) {
            h.log("could not close the browser's prompt; it will show", t);
            return call.proceed();
        }
        return call.proceed(closed);
    }

    // -------------------------------------------------------------------------------------------
    // Helpers

    private static List<Held> finish(String guid, int status) {
        Pending p = get(guid);
        if (p == null) return new ArrayList<>();
        synchronized (p) {
            p.status = status;
            List<Held> held = new ArrayList<>(p.held);
            p.held.clear();
            return held;
        }
    }

    /** Runs a held prompt, either as it was or closed through the stand-in window. */
    private static void invoke(HookApi h, Held held, boolean close) {
        Object[] args = held.args;
        if (close) {
            try {
                args = args.clone();
                args[held.windowIndex] = standIn(args[held.windowIndex],
                        held.method.getParameterTypes()[held.windowIndex]);
            } catch (Throwable t) {
                // The browser's copy is cancelled anyway; showing its prompt is the safe fallback.
                h.log("could not close the browser's prompt; it will show", t);
                args = held.args;
            }
        }
        BYPASS.set(true);
        try {
            held.method.setAccessible(true);
            held.method.invoke(held.self, args);
        } catch (InvocationTargetException e) {
            h.log("the browser's prompt reported an error", e.getCause());
        } catch (Throwable t) {
            h.log("could not hand the prompt back to the browser", t);
        } finally {
            BYPASS.remove();
        }
    }

    /**
     * A copy of the window object with every field of the base window class, but of the base
     * class itself. The base class reports no activity, so the prompt takes its "cannot show,
     * cancel" path, while everything else it looks up (such as the new-tab download page it
     * closes on cancel) is found through the copied fields.
     */
    static Object standIn(Object window, Class<?> baseClass) throws Exception {
        if (window == null) throw new IllegalStateException("no window");
        Object copy = allocate(baseClass);
        for (Class<?> c = baseClass; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                f.set(copy, f.get(window));
            }
        }
        return copy;
    }

    private static volatile Method allocateInstance;
    private static volatile Object unsafe;

    /** Creates an object without running its constructor (which would register a real window). */
    private static Object allocate(Class<?> c) throws Exception {
        if (allocateInstance == null) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("Lsun/misc/Unsafe;");
            } catch (Throwable ignored) {
            }
            Class<?> u = Class.forName("sun.misc.Unsafe");
            Field f = u.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            unsafe = f.get(null);
            allocateInstance = u.getMethod("allocateInstance", Class.class);
        }
        return allocateInstance.invoke(unsafe, c);
    }

    private static Pending get(String guid) {
        synchronized (RECENT) {
            return RECENT.get(guid);
        }
    }

    private static Pending latest() {
        long now = System.currentTimeMillis();
        Pending best = null;
        synchronized (RECENT) {
            List<Pending> all = new ArrayList<>(RECENT.values());
            for (Pending p : all) {
                if (now - p.seenAt > MATCH_WINDOW_MS) continue;
                if (best == null || p.seenAt >= best.seenAt) best = p;
            }
        }
        return best;
    }

    private static int windowIndex(Method m) {
        Class<?>[] types = m.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            if (types[i].getSimpleName().equals("WindowAndroid")) return i;
        }
        return -1;
    }

    private static String firstString(Object[] args) {
        for (Object a : args) if (a instanceof String && !((String) a).isEmpty()) return (String) a;
        return null;
    }

    private static long firstLong(Object[] args) {
        for (Object a : args) if (a instanceof Long) return (Long) a;
        return -1;
    }

    static String baseName(String path) {
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(slash + 1) : path;
    }
}
