package io.github.najip.downroute.hook;

import android.app.Application;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What DownRoute did in this browser, for the Logs section of DownRoute's app (after
 * HyperLumen's diagnostics).
 *
 * The lines go to a small file in the browser's own cache folder: the browser has no reliable
 * way to send anything to DownRoute's app (Android hides apps from each other), and DownRoute's
 * app reads the file there with root. Writing costs the browser next to nothing: lines are
 * collected in memory and written together about once a second from a background thread, never
 * on the browser's main thread. The file is kept under 128 KB, oldest lines going first.
 */
final class EventLog {
    private EventLog() {}

    static final String DIR = "downroute", FILE = "events.log";
    private static final long MAX_BYTES = 128 * 1024;

    private static final List<String> PENDING = new ArrayList<>();
    private static Handler worker;
    private static boolean posted;

    static void add(String line) {
        long now = System.currentTimeMillis();
        String stamped = String.format(Locale.ROOT, "%tm-%<td %<tT.%<tL %s", now, line.replace('\n', ' '));
        synchronized (PENDING) {
            if (PENDING.size() < 500) PENDING.add(stamped); // a flood never grows without limit
            if (posted) return;
            posted = true;
            if (worker == null) {
                HandlerThread t = new HandlerThread("DownRoute-log", Process.THREAD_PRIORITY_BACKGROUND);
                t.start();
                worker = new Handler(t.getLooper());
            }
            worker.postDelayed(EventLog::flush, 1000);
        }
    }

    private static void flush() {
        Application app = Proc.app();
        List<String> lines;
        synchronized (PENDING) {
            posted = false;
            if (app == null) { // too early in the browser's start: try again shortly
                posted = true;
                worker.postDelayed(EventLog::flush, 2000);
                return;
            }
            lines = new ArrayList<>(PENDING);
            PENDING.clear();
        }
        if (lines.isEmpty()) return;
        File dir = new File(app.getCacheDir(), DIR);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File f = new File(dir, FILE);
        try {
            if (f.length() > MAX_BYTES) keepNewestHalf(f);
            StringBuilder sb = new StringBuilder();
            for (String l : lines) sb.append(l).append('\n');
            try (OutputStream out = new FileOutputStream(f, true)) {
                out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {
            // Cache full or cleared: the next lines try again.
        }
    }

    private static void keepNewestHalf(File f) throws IOException {
        byte[] tail;
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long keep = MAX_BYTES / 2;
            r.seek(r.length() - keep);
            tail = new byte[(int) keep];
            r.readFully(tail);
        }
        int start = 0;
        while (start < tail.length && tail[start] != '\n') start++; // start on a whole line
        try (OutputStream out = new FileOutputStream(f, false)) {
            out.write(tail, Math.min(start + 1, tail.length), tail.length - Math.min(start + 1, tail.length));
        }
    }
}
