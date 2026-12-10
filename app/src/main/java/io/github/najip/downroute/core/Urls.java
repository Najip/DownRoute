package io.github.najip.downroute.core;

import java.util.Locale;

/**
 * Small URL helpers written by hand on purpose: download links are often not valid java.net.URI
 * input (unescaped brackets, spaces, pipes), and a parser that throws would lose the download.
 */
public final class Urls {
    private Urls() {}

    public static boolean isHttp(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase(Locale.ROOT);
        return u.startsWith("http://") || u.startsWith("https://");
    }

    /** Lower-case host without user info or port, or null. */
    public static String host(String url) {
        if (url == null) return null;
        int start = url.indexOf("://");
        if (start < 0) return null;
        start += 3;
        int end = url.length();
        for (int i = start; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        String authority = url.substring(start, end);
        int at = authority.lastIndexOf('@');
        if (at >= 0) authority = authority.substring(at + 1);
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close > 0) authority = authority.substring(0, close + 1);
        } else {
            int colon = authority.lastIndexOf(':');
            if (colon >= 0) authority = authority.substring(0, colon);
        }
        authority = authority.toLowerCase(Locale.ROOT);
        return authority.isEmpty() ? null : authority;
    }

    /** Path of a URL without query or fragment ("https://a.com/x/y?q" -> "/x/y"); "/" if none. */
    public static String path(String url) {
        if (url == null) return "/";
        int start = url.indexOf("://");
        start = start < 0 ? 0 : start + 3;
        int slash = -1;
        for (int i = start; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c == '?' || c == '#') break;
            if (c == '/') {
                slash = i;
                break;
            }
        }
        if (slash < 0) return "/";
        int end = url.length();
        for (int i = slash; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        return url.substring(slash, end);
    }

    /** Extension of the last path segment of a URL ("…/file.TAR.GZ?x=1" -> "gz"), or "". */
    public static String pathExtension(String url) {
        if (url == null) return "";
        int start = url.indexOf("://");
        start = start < 0 ? 0 : start + 3;
        int end = url.length();
        for (int i = start; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        String path = url.substring(start, end);
        int slash = path.lastIndexOf('/');
        if (slash < 0) return ""; // only a host, no path
        return extension(path.substring(slash + 1));
    }

    /** Extension of a file name ("Movie.Final.MKV" -> "mkv"), or "" when there is none. */
    public static String extension(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return "";
        String e = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (e.length() > 10) return "";
        for (int i = 0; i < e.length(); i++) {
            char c = e.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-';
            if (!ok) return "";
        }
        return e;
    }

    /** True when host equals rule or is a sub-domain of it. */
    public static boolean hostMatches(String host, String rule) {
        if (host == null || rule == null || rule.isEmpty()) return false;
        return host.equals(rule) || host.endsWith("." + rule);
    }
}
