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

    /** Whether su runs for this app. Off the UI thread: Magisk may ask the user first. */
    static Result check() {
        return run("id -u\n");
    }

    /** Runs commands as root and returns what they printed, or null without root. */
    static String output(String commands) {
        Process p;
        try {
            p = new ProcessBuilder("su").redirectErrorStream(true).start();
        } catch (IOException e) {
            return null;
        }
        try {
            try (OutputStream in = p.getOutputStream()) {
                in.write((commands + "\nexit 0\n").getBytes(StandardCharsets.UTF_8));
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            try (InputStream s = p.getInputStream()) {
                while ((n = s.read(buf)) > 0) {
                    if (out.size() < 4 * 1024 * 1024) out.write(buf, 0, n);
                }
            }
            if (!p.waitFor(30, TimeUnit.SECONDS)) {
                p.destroy();
                return null;
            }
            return p.exitValue() == 0 ? out.toString("UTF-8") : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroy();
            return null;
        }
    }

    /**
     * Starts a command that keeps running after this app's process ends (setsid, in the
     * background). Returns once su has accepted it.
     */
    static Result startDetached(String command) {
        return run("setsid sh -c " + quote(command) + " </dev/null >/dev/null 2>&1 &\n");
    }

    /** Single-quotes a value for sh. */
    static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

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
        return run(cmd.toString());
    }

    private static Result run(String commands) {
        StringBuilder cmd = new StringBuilder(commands);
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
