package io.github.najip.downroute.hook;

import android.webkit.MimeTypeMap;

final class Mime {
    private Mime() {}

    /** "video/mp4; codecs=..." -> "mp4"; null for unknown or generic types. */
    static String extension(String mime) {
        if (mime == null || mime.isEmpty()) return null;
        int semi = mime.indexOf(';');
        if (semi >= 0) mime = mime.substring(0, semi);
        mime = mime.trim().toLowerCase(java.util.Locale.ROOT);
        if (mime.equals("application/octet-stream") || mime.equals("binary/octet-stream")) return null;
        try {
            return MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        } catch (Throwable t) {
            return null;
        }
    }
}
