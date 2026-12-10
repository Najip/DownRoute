package io.github.najip.downroute.core;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Knows how to hand a link to each download manager.
 *
 * 1DM and ADM have their own "add this download" entry points that accept a file name and
 * request headers, so those get a dedicated intent. Any other app is reached the generic way:
 * "view this link", then "share this text", restricted to that one app so no chooser appears.
 */
public final class Downloaders {
    private Downloaders() {}

    public static final String ONE_DM_PLUS = "idm.internet.download.manager.plus";
    public static final String ONE_DM = "idm.internet.download.manager";
    public static final String ONE_DM_LITE = "idm.internet.download.manager.adm.lite";
    public static final String ADM = "com.dv.adm";
    public static final String ADM_PRO = "com.dv.adm.pay";
    public static final String ADM_OLD = "com.dv.adm.old";
    public static final String FDM = "org.freedownloadmanager.fdm";
    public static final String NAVI = "com.tachibana.downloader";

    /** Known downloaders in the order "Automatic" tries them. */
    public static final Map<String, String> KNOWN = new LinkedHashMap<>();

    static {
        KNOWN.put(ONE_DM_PLUS, "1DM+");
        KNOWN.put(ONE_DM, "1DM");
        KNOWN.put(ONE_DM_LITE, "1DM Lite");
        KNOWN.put(ADM_PRO, "ADM Pro");
        KNOWN.put(ADM, "ADM");
        KNOWN.put(ADM_OLD, "ADM (classic)");
        KNOWN.put(FDM, "Free Download Manager");
        KNOWN.put(NAVI, "Download Navi");
    }

    public static String label(String pkg) {
        String l = KNOWN.get(pkg);
        return l != null ? l : pkg;
    }

    private static boolean is1dm(String pkg) {
        return pkg.equals(ONE_DM_PLUS) || pkg.equals(ONE_DM) || pkg.equals(ONE_DM_LITE);
    }

    private static boolean isAdm(String pkg) {
        return pkg.startsWith(ADM);
    }

    /**
     * Starts the downloader for this request.
     *
     * @return the package that accepted it, or null when nothing could be started (the caller
     * then leaves the download in the browser).
     */
    public static String launch(Context context, Settings s, DownloadRequest r) {
        List<String> targets = new ArrayList<>();
        if (!s.downloader.isEmpty()) {
            targets.add(s.downloader);
        } else {
            targets.addAll(KNOWN.keySet());
        }
        for (String pkg : targets) {
            for (Intent intent : intentsFor(pkg, r, s.sendHeaders)) {
                // From an Activity the downloader's "add download" sheet opens on top of the
                // browser and returns to it; without one a new task is the only option.
                if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(intent);
                    return pkg;
                } catch (RuntimeException ignored) {
                    // Not installed, entry point missing or not exported: try the next form/app.
                }
            }
        }
        return null;
    }

    static List<Intent> intentsFor(String pkg, DownloadRequest r, boolean withHeaders) {
        List<Intent> out = new ArrayList<>();
        Uri uri = Uri.parse(r.url);
        boolean hasName = r.fileName != null && !r.fileName.isEmpty();

        Bundle headers = new Bundle();
        if (withHeaders) {
            for (Map.Entry<String, String> e : r.headers.entrySet()) {
                headers.putString(e.getKey(), e.getValue());
            }
        }

        if (is1dm(pkg)) {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setComponent(new ComponentName(pkg, "idm.internet.download.manager.Downloader"));
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            i.setData(uri);
            if (hasName) i.putExtra("extra_filename", r.fileName);
            if (notEmpty(r.referer)) i.putExtra("extra_referer", r.referer);
            if (withHeaders) {
                if (notEmpty(r.userAgent)) i.putExtra("extra_useragent", r.userAgent);
                if (notEmpty(r.cookies)) i.putExtra("extra_cookies", r.cookies);
                if (!headers.isEmpty()) i.putExtra("extra_headers", headers);
            }
            out.add(i);
        } else if (isAdm(pkg)) {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.setComponent(new ComponentName(pkg, pkg + ".AEditor"));
            i.putExtra(Intent.EXTRA_TEXT, r.url);
            if (hasName) i.putExtra("com.android.extra.filename", r.fileName);
            Bundle h = new Bundle(headers);
            if (notEmpty(r.referer)) h.putString("Referer", r.referer);
            if (withHeaders) {
                if (notEmpty(r.userAgent)) h.putString("User-Agent", r.userAgent);
                if (notEmpty(r.cookies)) h.putString("Cookie", r.cookies);
            }
            if (!h.isEmpty()) i.putExtra("android.media.intent.extra.HTTP_HEADERS", h);
            out.add(i);
        }

        // Generic forms, also the fallback if a dedicated entry point ever goes away.
        Intent view = new Intent(Intent.ACTION_VIEW, uri);
        view.setPackage(pkg);
        out.add(view);

        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, r.url);
        send.setPackage(pkg);
        out.add(send);
        return out;
    }

    private static boolean notEmpty(String s) {
        return s != null && !s.isEmpty();
    }
}
