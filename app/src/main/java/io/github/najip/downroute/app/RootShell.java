package io.github.najip.downroute.app;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Runs the few root commands the settings app needs. Call off the UI thread. */
final class RootShell {
    private RootShell() {}

    enum Result { OK, NO_ROOT, DENIED }

    /** Package names only; anything else never reaches the shell. */
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+");

    /**
     * Force-stops each package. Android restarts an app from scratch the next time it is opened,
     * and that is when the Xposed framework loads (or stops loading) a module into it.
     */
    static Result forceStop(List<String> packages) {
        StringBuilder cmd = new StringBuilder();
        for (String pkg : packages) {
            if (PACKAGE.matcher(pkg).matches()) cmd.append("am force-stop ").append(pkg).append('\n');
        }
        if (cmd.length() == 0) return Result.OK;
        cmd.append("exit 0\n");

        Process p;
        try {
            p = new ProcessBuilder("su").redirectErrorStream(true).start();
        } catch (IOException e) {
            return Result.NO_ROOT; // no su binary on this device
        }
        try {
            try (OutputStream in = p.getOutputStream()) {
                in.write(cmd.toString().getBytes(StandardCharsets.UTF_8));
            }
            drain(p.getInputStream());
            // Magisk asks the user on the first request, so allow time for the answer.
            if (!p.waitFor(30, TimeUnit.SECONDS)) {
                p.destroy();
                return Result.DENIED;
            }
            return p.exitValue() == 0 ? Result.OK : Result.DENIED;
        } catch (IOException e) {
            // su ended before reading the commands: the request was refused.
            return Result.DENIED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroy();
            return Result.DENIED;
        }
    }

    /** Reads output on a side thread so a full pipe can never block su. */
    private static void drain(InputStream out) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[1024];
            try (InputStream s = out) {
                while (s.read(buf) > 0) {
                    // discard
                }
            } catch (IOException ignored) {
            }
        }, "DownRoute-su");
        t.setDaemon(true);
        t.start();
    }
}
