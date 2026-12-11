package io.github.najip.downroute.hook;

import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import io.github.najip.downroute.core.DownloadRequest;
import io.github.najip.downroute.core.Rules;
import io.github.najip.downroute.core.Settings;

/**
 * Engine for Chromium-based browsers (Brave, Chrome, Cromite, Vivaldi, Kiwi, Thorium…).
 *
 * How it stays stable although release builds are obfuscated:
 * Chromium's C++ download code reports to Java through a handful of methods it looks up BY
 * NAME, so those classes and methods can never be renamed by the obfuscator:
 *
 *   DownloadInfo.createDownloadInfo(...)   every field of the download as plain arguments
 *   DownloadItem.createDownloadItem(info, startTime, ...)
 *   DownloadManagerService.onDownloadItemCreated(item) / onDownloadItemUpdated(item)
 *
 * The engine reads the download from the arguments of the first call (never from obfuscated
 * fields), follows the object through the second, and acts on the third.
 *
 * A download is taken over AFTER Chromium created it: the downloader is started first and only
 * when it accepted the link is the browser's copy cancelled, through the same intent the
 * "Cancel" button of Chromium's own download notification sends. If anything fails on the way
 * the browser simply keeps downloading, so a download is never lost.
 */
public final class ChromiumEngine {
    private ChromiumEngine() {}

    private static final String DL = "org.chromium.chrome.browser.download.";
    private static final String ACTION_CANCEL = DL + "DOWNLOAD_CANCEL";
    private static final String EXTRA_ID = DL + "DownloadContentId_Id";
    private static final String EXTRA_NAMESPACE = DL + "DownloadContentId_Namespace";
    private static final String EXTRA_OFF_THE_RECORD = DL + "IS_OFF_THE_RECORD";
    private static final String EXTRA_OTR_PROFILE = DL + "OTR_PROFILE_ID";

    /** DownloadItem.DownloadState.IN_PROGRESS */
    private static final int STATE_IN_PROGRESS = 0;
    /** Older than this when first seen = a resumed or restored download, not a new one. */
    private static final long NEW_DOWNLOAD_WINDOW_MS = 30_000;
    /** How many progress updates to wait for the file name before giving up on it. */
    private static final int MAX_WAIT_EVENTS = 40;
    private static final long POST_MEMORY_MS = 120_000;
    private static final Integer DONE = -1;

    private static volatile boolean installed;

    /** What createDownloadInfo was called with. */
    static final class Info {
        String guid, fileName, mime, url, originalUrl, referrer;
        long total = -1;
        int state = -1;
        Object otrProfileId;
    }

    private static final class Meta {
        final Info info;
        final long startTime;

        Meta(Info info, long startTime) {
            this.info = info;
            this.startTime = startTime;
        }
    }

    private static final Map<Object, Info> INFOS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Meta> ITEMS = Collections.synchronizedMap(new WeakHashMap<>());
    /** guid -> number of events seen while waiting, or DONE once decided. */
    private static final Map<String, Integer> SEEN = lru(256);
    /** Navigations that were form submissions (POST), by URL -> time. */
    private static final Map<String, Long> POSTS = lru(32);
    private static final Map<Object, String> HANDLE_URL =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Class<?>, Field> SPEC_FIELDS = new ConcurrentHashMap<>();

    public static boolean isInstalled() {
        return installed;
    }

    /** @return true when this class loader contains Chromium's download code and it is hooked. */
    public static synchronized boolean install(HookApi h, ClassLoader cl, Config cfg) {
        if (installed) return true;
        Class<?> infoCls, itemCls, serviceCls;
        try {
            infoCls = cl.loadClass(DL + "DownloadInfo");
            itemCls = cl.loadClass(DL + "DownloadItem");
            serviceCls = cl.loadClass(DL + "DownloadManagerService");
        } catch (ClassNotFoundException | LinkageError e) {
            return false; // not a Chromium browser (or its code lives in a split loaded later)
        }
        Method createInfo = method(infoCls, "createDownloadInfo");
        Method createItem = method(itemCls, "createDownloadItem");
        Method created = method(serviceCls, "onDownloadItemCreated");
        Method updated = method(serviceCls, "onDownloadItemUpdated");
        if (createInfo == null || createItem == null || created == null) {
            h.log("Chromium download classes found, but the expected methods are missing; "
                    + "this browser version is not supported yet");
            return false;
        }
        final Class<?>[] infoTypes = createInfo.getParameterTypes();
        try {
            h.hook(createInfo, call -> {
                Object result = call.proceed();
                try {
                    if (result != null) INFOS.put(result, parse(infoTypes, call.args()));
                } catch (Throwable t) {
                    h.log("reading the download info failed", t);
                }
                return result;
            });
            h.hook(createItem, call -> {
                Object result = call.proceed();
                try {
                    Object[] a = call.args();
                    Info info = a.length > 0 && a[0] != null ? INFOS.get(a[0]) : null;
                    long start = a.length > 1 && a[1] instanceof Long ? (Long) a[1] : 0L;
                    if (result != null && info != null) ITEMS.put(result, new Meta(info, start));
                } catch (Throwable t) {
                    h.log("reading the download item failed", t);
                }
                return result;
            });
            HookApi.Body onEvent = call -> {
                try {
                    Object[] a = call.args();
                    if (a.length > 0 && a[0] != null) onItemEvent(h, cfg, ITEMS.get(a[0]));
                } catch (Throwable t) {
                    h.log("handling a download event failed", t);
                }
                return call.proceed();
            };
            h.hook(created, onEvent);
            if (updated != null) h.hook(updated, onEvent);
        } catch (Throwable t) {
            h.log("hooking Chromium's download code failed", t);
            return false;
        }
        installed = true;
        ChromiumSession.setLoader(cl);
        h.log("Chromium engine active");
        ChromiumPrompts.install(h, cl, cfg);
        try {
            trackFormPosts(h, cl);
        } catch (Throwable t) {
            h.log("form-submission detection unavailable in this browser version", t);
        }
        return true;
    }

    // ---------------------------------------------------------------------------------------
    // Deciding

    private static void onItemEvent(HookApi h, Config cfg, Meta meta) {
        if (meta == null) return;
        Info i = meta.info;
        if (i.guid == null || i.guid.isEmpty() || i.url == null) return;

        int waited;
        synchronized (SEEN) {
            Integer n = SEEN.get(i.guid);
            if (DONE.equals(n)) return;
            if (i.state != STATE_IN_PROGRESS) {
                SEEN.put(i.guid, DONE); // finished, cancelled or interrupted: nothing to route
                return;
            }
            if (n == null) {
                long age = System.currentTimeMillis() - meta.startTime;
                if (meta.startTime > 0 && age > NEW_DOWNLOAD_WINDOW_MS) {
                    SEEN.put(i.guid, DONE); // an old download being resumed stays where it is
                    return;
                }
                n = 0;
                // Lets a browser prompt that shows up for this download be matched to it.
                ChromiumPrompts.track(i.guid, i);
            }
            waited = n;
        }

        Settings s = cfg.get();
        DownloadRequest r = request(i);
        Rules.Decision d = Rules.decide(s, r, waited < MAX_WAIT_EVENTS);
        // Waiting is logged once per download, not on every progress update.
        if (d.verdict != Rules.Verdict.WAIT || waited == 0) h.log(Router.decision(r, d));
        if (d.verdict == Rules.Verdict.WAIT) {
            synchronized (SEEN) {
                SEEN.put(i.guid, waited + 1);
            }
            return;
        }
        markDecided(i.guid);
        if (d.verdict == Rules.Verdict.KEEP) {
            ChromiumPrompts.kept(h, i.guid);
            return;
        }

        // A download that is the reply to a submitted form cannot be repeated by the downloader
        // (it would send a plain GET and get an error page), so it must stay in the browser.
        if (wasFormPost(i)) {
            h.log("kept in the browser: result of a form submission");
            ChromiumPrompts.kept(h, i.guid);
            return;
        }
        startRouting(h, s, r, i.guid, i.otrProfileId);
    }

    /**
     * Hands a download to the downloader. The browser's copy is cancelled only once the
     * downloader has accepted it; a browser prompt held meanwhile is closed or shown to match.
     */
    static void startRouting(HookApi h, Settings s, DownloadRequest r, String guid, Object otr) {
        ChromiumPrompts.routing(guid);
        // Like IDM's add-on: hand over the browser's login (cookies, User-Agent) with the link.
        ChromiumSession.enrich(h, s, r, () -> Router.route(h, s, r, () -> {
            cancel(h, guid, otr);
            ChromiumPrompts.sent(h, guid);
        }, () -> ChromiumPrompts.kept(h, guid)));
    }

    /** What the rules need to know about a download, from what Chromium reported. */
    static DownloadRequest request(Info i) {
        DownloadRequest r = new DownloadRequest();
        r.source = "chromium";
        r.url = i.url;
        r.fileName = i.fileName == null || i.fileName.isEmpty() ? null : i.fileName;
        r.mimeType = i.mime;
        r.mimeExtension = Mime.extension(i.mime);
        r.size = i.total > 0 ? i.total : -1;
        r.referer = i.referrer;
        r.incognito = i.otrProfileId != null;
        return r;
    }

    /** Later events for this download are ignored. */
    static void markDecided(String guid) {
        synchronized (SEEN) {
            SEEN.put(guid, DONE);
        }
    }

    static boolean wasFormPost(Info i) {
        return wasFormPost(i.url) || wasFormPost(i.originalUrl);
    }

    /** Stops Chromium's own copy the way its notification's Cancel button does. */
    private static void cancel(HookApi h, String guid, Object otrProfileId) {
        try {
            Application app = Proc.app();
            if (app == null) return;
            Intent i = new Intent(ACTION_CANCEL);
            i.setComponent(new ComponentName(app.getPackageName(), DL + "DownloadBroadcastManager"));
            i.putExtra(EXTRA_ID, guid);
            i.putExtra(EXTRA_NAMESPACE, "LEGACY_DOWNLOAD");
            i.putExtra(EXTRA_OFF_THE_RECORD, otrProfileId != null);
            // OtrProfileId.serialize() is its toString(); null stands for the regular profile.
            i.putExtra(EXTRA_OTR_PROFILE, otrProfileId == null ? null : otrProfileId.toString());
            app.startService(i);
        } catch (Throwable t) {
            h.log("could not cancel the browser's copy; it will download twice", t);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Reading Chromium's arguments

    /**
     * Maps createDownloadInfo's arguments by TYPE and order instead of fixed positions, so an
     * argument added in the middle by a newer Chromium does not shift everything:
     * strings are guid, fileName, filePath, mimeType; GURLs are url, originalUrl, referrerUrl;
     * the first two longs are bytesReceived and bytesTotal; the first int is the state.
     * Very old versions passed URLs as strings, which is the second branch.
     */
    static Info parse(Class<?>[] types, Object[] args) {
        List<String> strings = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        List<Long> longs = new ArrayList<>();
        Integer firstInt = null;
        Info info = new Info();
        for (int k = 0; k < types.length && k < args.length; k++) {
            Class<?> t = types[k];
            Object v = args[k];
            String simple = t.getSimpleName();
            if (t == String.class) {
                strings.add((String) v);
            } else if (simple.equals("GURL")) {
                urls.add(spec(v));
            } else if (t == long.class) {
                longs.add((Long) v);
            } else if (t == int.class) {
                if (firstInt == null) firstInt = (Integer) v;
            } else if (simple.equalsIgnoreCase("OtrProfileId")) {
                info.otrProfileId = v;
            }
        }
        info.guid = at(strings, 0);
        info.fileName = at(strings, 1);
        if (!urls.isEmpty()) {
            info.mime = at(strings, 3);
            info.url = at(urls, 0);
            info.originalUrl = at(urls, 1);
            info.referrer = at(urls, 2);
        } else {
            info.url = at(strings, 3);
            info.mime = at(strings, 4);
            info.originalUrl = at(strings, 5);
            info.referrer = at(strings, 6);
        }
        if (longs.size() > 1) info.total = longs.get(1);
        if (firstInt != null) info.state = firstInt;
        return info;
    }

    private static String at(List<String> list, int index) {
        if (index >= list.size()) return null;
        String v = list.get(index);
        return v == null || v.isEmpty() ? null : v;
    }

    /** Text of a GURL: its only String field (the name is obfuscated, the shape is not). */
    private static String spec(Object gurl) {
        if (gurl == null) return null;
        if (gurl instanceof String) return (String) gurl;
        try {
            Field f = SPEC_FIELDS.get(gurl.getClass());
            if (f == null) {
                for (Class<?> c = gurl.getClass(); c != null && f == null; c = c.getSuperclass()) {
                    for (Field candidate : c.getDeclaredFields()) {
                        if (candidate.getType() == String.class
                                && !Modifier.isStatic(candidate.getModifiers())) {
                            candidate.setAccessible(true);
                            f = candidate;
                            break;
                        }
                    }
                }
                if (f == null) return null;
                SPEC_FIELDS.put(gurl.getClass(), f);
            }
            String s = (String) f.get(gurl);
            return s == null || s.isEmpty() ? null : s;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Method method(Class<?> cls, String name) {
        Method best = null;
        for (Method m : cls.getDeclaredMethods()) {
            if (!m.getName().equals(name)) continue;
            if (best == null || m.getParameterTypes().length > best.getParameterTypes().length) {
                best = m;
            }
        }
        return best;
    }

    // ---------------------------------------------------------------------------------------
    // Form submissions

    /**
     * Remembers which navigations were POSTs. NavigationHandle is also called from C++ by name;
     * its start callback carries "..., Origin initiator, int transition, boolean isPost, ...".
     * The isPost flag is located by that neighbourhood. If a version does not match the shape,
     * detection is skipped and everything else keeps working.
     */
    private static void trackFormPosts(HookApi h, ClassLoader cl) throws Throwable {
        Class<?> handle = cl.loadClass("org.chromium.content_public.browser.NavigationHandle");
        Method start = method(handle, "didStart");
        final boolean urlInStart = start == null;
        if (start == null) start = method(handle, "initialize");
        if (start == null) return;
        final Class<?>[] types = start.getParameterTypes();
        final int postIndex = postIndex(types);
        if (postIndex < 0) return;

        if (!urlInStart) {
            for (Constructor<?> c : handle.getDeclaredConstructors()) {
                final int g = firstGurl(c.getParameterTypes());
                if (g < 0) continue;
                h.hook(c, call -> {
                    Object result = call.proceed();
                    try {
                        String url = spec(call.args()[g]);
                        if (url != null && call.self() != null) HANDLE_URL.put(call.self(), url);
                    } catch (Throwable ignored) {
                    }
                    return result;
                });
            }
        }
        final int gurlInStart = firstGurl(types);
        h.hook(start, call -> {
            try {
                Object[] a = call.args();
                if (Boolean.TRUE.equals(a[postIndex])) {
                    String url = urlInStart
                            ? (gurlInStart >= 0 ? spec(a[gurlInStart]) : null)
                            : HANDLE_URL.get(call.self());
                    if (url != null) {
                        synchronized (POSTS) {
                            POSTS.put(url, System.currentTimeMillis());
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            return call.proceed();
        });
    }

    /** Position of isPost: the boolean right after "Origin initiator, int transition", or -1. */
    static int postIndex(Class<?>[] types) {
        for (int k = 0; k + 2 < types.length; k++) {
            if (types[k].getSimpleName().equals("Origin") && types[k + 1] == int.class
                    && types[k + 2] == boolean.class) {
                return k + 2;
            }
        }
        return -1;
    }

    private static int firstGurl(Class<?>[] types) {
        for (int k = 0; k < types.length; k++) {
            if (types[k].getSimpleName().equals("GURL")) return k;
        }
        return -1;
    }

    private static boolean wasFormPost(String url) {
        if (url == null) return false;
        synchronized (POSTS) {
            Long t = POSTS.get(url);
            return t != null && System.currentTimeMillis() - t < POST_MEMORY_MS;
        }
    }

    private static <K, V> Map<K, V> lru(final int max) {
        return new LinkedHashMap<K, V>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > max;
            }
        };
    }
}
