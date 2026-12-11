package io.github.najip.downroute.app;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import io.github.najip.downroute.core.Downloaders;

/**
 * Moves a finished 1DM download from 1DM's per-type folders (Download/1DM/Compressed,
 * Programs, ...) into Download, without changing any 1DM setting.
 *
 * Only a fallback: with 1DM in DownRoute's scope, the hook inside 1DM (OneDmFolder) makes 1DM
 * save in Download itself, and the watch ends as soon as it sees the file there.
 *
 * Without the hook 1DM cannot be told a folder by another app, so the file is moved after the fact: a small
 * root script watches for it and moves it once 1DM is done with it. "Done" means the file is no
 * longer open in 1DM and has not changed for half a minute, checked twice. The script detaches
 * from this app, so the watch keeps going when the app closes, and gives up after a day.
 */
final class Mover {
    private Mover() {}

    static final String LOG = "moves.log";

    private static final String SCRIPT =
            "# DownRoute: moves one finished 1DM download from 1DM's folders into Download.\n"
            + "# Arguments: file name, 1DM package, hand-off time (epoch s), log file, Download folder,\n"
            + "# 1 to keep 1DM's type folder (Download/1DM/Compressed -> Download/Compressed).\n"
            + "NAME=$1; PKG=$2; SINCE=$3; LOG=$4; DEST=$5; BYTYPE=$6\n"
            + "# Leave the app's process group: Android ends the whole group with the app.\n"
            + "echo $$ > /sys/fs/cgroup/cgroup.procs 2>/dev/null || echo $$ > /acct/cgroup.procs 2>/dev/null\n"
            + "SRC=$DEST/1DM\n"
            + "log() { echo \"$(date '+%m-%d %H:%M') $*\" >> \"$LOG\"; }\n"
            + "END=$(( $(date +%s) + 86400 ))\n"
            + "found=; fsub=; quiet=0\n"
            + "while [ \"$(date +%s)\" -lt \"$END\" ]; do\n"
            + "  sleep 10\n"
            + "  if [ -z \"$found\" ]; then\n"
            + "    for d in \"$SRC\" \"$SRC\"/*; do\n"
            + "      f=\"$d/$NAME\"\n"
            + "      [ -f \"$f\" ] || continue\n"
            + "      m=$(stat -c %Y \"$f\" 2>/dev/null) || continue\n"
            + "      # Only a file written after the hand-off: an older one of the same name is not it.\n"
            + "      if [ \"$m\" -ge $((SINCE - 60)) ]; then\n"
            + "        found=$f; fsub=${d#\"$SRC\"}; fsub=${fsub#/}; break\n"
            + "      fi\n"
            + "    done\n"
            + "    [ -n \"$found\" ] && continue\n"
            + "    # DownRoute's hook in 1DM (1DM in scope) makes 1DM save in Download itself.\n"
            + "    for d in \"$DEST\" \"$DEST\"/*; do\n"
            + "      [ \"$d\" = \"$SRC\" ] && continue\n"
            + "      f=\"$d/$NAME\"\n"
            + "      [ -f \"$f\" ] || continue\n"
            + "      m=$(stat -c %Y \"$f\" 2>/dev/null) || continue\n"
            + "      if [ \"$m\" -ge $((SINCE - 60)) ]; then\n"
            + "        log \"$NAME: saved by 1DM in ${d#\"${DEST%/*}/\"}, nothing to move\"; exit 0\n"
            + "      fi\n"
            + "    done\n"
            + "    continue\n"
            + "  fi\n"
            + "  if [ ! -f \"$found\" ]; then log \"$NAME: gone before it finished\"; exit 0; fi\n"
            + "  busy=0\n"
            + "  for p in $(pgrep -f \"$PKG\"); do\n"
            + "    ls -l \"/proc/$p/fd\" 2>/dev/null | grep -qF -- \"/$NAME\" && busy=1\n"
            + "  done\n"
            + "  age=$(( $(date +%s) - $(stat -c %Y \"$found\") ))\n"
            + "  if [ \"$busy\" -eq 0 ] && [ \"$age\" -ge 30 ]; then quiet=$((quiet + 1)); else quiet=0; fi\n"
            + "  [ \"$quiet\" -ge 2 ] || continue\n"
            + "  base=${NAME%.*}; ext=${NAME##*.}\n"
            + "  if [ \"$base\" = \"$NAME\" ] || [ -z \"$base\" ]; then base=$NAME; ext=; fi\n"
            + "  TDIR=$DEST\n"
            + "  if [ \"$BYTYPE\" = 1 ] && [ -n \"$fsub\" ]; then TDIR=\"$DEST/$fsub\"; mkdir -p \"$TDIR\"; fi\n"
            + "  target=\"$TDIR/$NAME\"; n=1\n"
            + "  while [ -e \"$target\" ]; do\n"
            + "    if [ -n \"$ext\" ]; then target=\"$TDIR/$base ($n).$ext\"; else target=\"$TDIR/$base ($n)\"; fi\n"
            + "    n=$((n + 1))\n"
            + "  done\n"
            + "  if mv \"$found\" \"$target\"; then log \"$NAME: moved to ${TDIR#\"${DEST%/*}/\"}\"; else log \"$NAME: could not be moved\"; fi\n"
            + "  exit 0\n"
            + "done\n"
            + "log \"$NAME: not finished within a day, left in 1DM's folder\"\n";

    /** A name 1DM could have saved: one path segment, nothing that steps out of a folder. */
    static boolean validName(String name) {
        if (name == null || name.isEmpty() || name.length() > 255) return false;
        if (name.equals(".") || name.equals("..")) return false;
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch == '/' || ch == '\u0000' || ch == '\n' || ch == '\r') return false;
        }
        return true;
    }

    /** Starts the watch for one file. Off the UI thread. */
    static RootShell.Result watch(Context c, String pkg, String name, long sinceMillis, boolean byType) {
        if (!Downloaders.isOneDm(pkg) || !validName(name)) return RootShell.Result.OK;
        File script = new File(c.getFilesDir(), "move.sh");
        File log = new File(c.getFilesDir(), LOG);
        try {
            try (OutputStream out = new FileOutputStream(script)) {
                out.write(SCRIPT.getBytes(StandardCharsets.UTF_8));
            }
            trimLog(log);
            append(log, name + ": waiting for " + Downloaders.label(pkg) + " to finish");
        } catch (IOException e) {
            return RootShell.Result.DENIED;
        }
        String cmd = "sh " + RootShell.quote(script.getAbsolutePath())
                + " " + RootShell.quote(name)
                + " " + RootShell.quote(pkg)
                + " " + (sinceMillis / 1000)
                + " " + RootShell.quote(log.getAbsolutePath())
                + " " + RootShell.quote(Downloaders.downloadDir())
                + " " + (byType ? "1" : "0");
        RootShell.Result r = RootShell.startDetached(cmd);
        if (r != RootShell.Result.OK) {
            append(log, name + ": no root, left in " + Downloaders.label(pkg) + "'s folder");
        }
        return r;
    }

    /** Newest line of the move log, or null. */
    static String lastLine(Context c) {
        File log = new File(c.getFilesDir(), LOG);
        if (!log.isFile()) return null;
        try (RandomAccessFile f = new RandomAccessFile(log, "r")) {
            long len = f.length();
            int size = (int) Math.min(len, 4096);
            byte[] buf = new byte[size];
            f.seek(len - size);
            f.readFully(buf);
            String[] lines = new String(buf, StandardCharsets.UTF_8).trim().split("\n");
            return lines.length == 0 ? null : lines[lines.length - 1];
        } catch (IOException e) {
            return null;
        }
    }

    private static void append(File log, String line) {
        String stamp = new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date());
        try (OutputStream out = new FileOutputStream(log, true)) {
            out.write((stamp + " " + line + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
    }

    /** Keeps the log small: past 64 KB it starts over. */
    private static void trimLog(File log) {
        if (log.length() > 64 * 1024) //noinspection ResultOfMethodCallIgnored
            log.delete();
    }
}
