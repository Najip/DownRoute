package io.github.najip.downroute.app;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import io.github.najip.downroute.BuildConfig;
import io.github.najip.downroute.R;
import io.github.najip.downroute.core.DownloadRequest;
import io.github.najip.downroute.core.Downloaders;
import io.github.najip.downroute.core.Keys;
import io.github.najip.downroute.core.Settings;

/**
 * The whole settings UI: one scrolling page built in code from three small layouts (card,
 * section title, row). Every change is written at once and pushed to the framework, so there is
 * no save button and the browser does not need a restart.
 */
public class MainActivity extends AppCompatActivity {
    private static final String SOURCE_URL = "https://github.com/Najip/DownRoute";
    /**
     * Used by "Send a test download": a public echo service that replies with the request
     * headers it received, so the downloaded file shows whether the test cookie arrived.
     */
    private static final String TEST_URL = "https://httpbin.org/headers";
    private static final String TEST_FILE = "DownRoute-header-check.json";
    private static final String TEST_COOKIE = "downroute_check=ok";

    /** Browsers offered for a restart when the framework cannot say which apps are in scope. */
    private static final String[] KNOWN_BROWSERS = {
            "com.brave.browser", "com.brave.browser_beta", "com.brave.browser_nightly",
            "com.android.chrome", "com.chrome.beta", "org.cromite.cromite",
            "com.kiwibrowser.browser", "com.duckduckgo.mobile.android", "mark.via.gp"};

    private SharedPreferences prefs;
    private LinearLayout content;
    private LayoutInflater inflater;
    private final Runnable frameworkChanged = () -> runOnUiThread(this::render);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setSubtitle(BuildConfig.VERSION_NAME);
        content = findViewById(R.id.content);
        inflater = LayoutInflater.from(this);
    }

    @Override
    protected void onStart() {
        super.onStart();
        Backend.addListener(frameworkChanged);
        render();
    }

    @Override
    protected void onStop() {
        Backend.removeListener(frameworkChanged);
        super.onStop();
    }

    // ---------------------------------------------------------------------------------------
    // Page

    private void render() {
        prefs = Backend.prefs(this); // re-opened each time: also refreshes the "active" state
        Settings s = Settings.from(prefs);
        content.removeAllViews();

        status();

        section("Routing");
        LinearLayout c = card();
        toggle(c, "Route downloads", "Also on the Quick Settings tile", Keys.ENABLED, true);
        item(c, "Download manager", downloaderSummary(s), v -> pickDownloader(s));
        List<String> scoped = scopedApps();
        item(c, "Restart scoped apps",
                (scoped.isEmpty() ? "Force-stops the browsers DownRoute works in"
                        : "Force-stops " + labels(scoped))
                        + ", so a change in LSPosed applies when they open again. Needs root",
                v -> restartScoped());
        item(c, "Send a test download",
                "Downloads " + TEST_FILE + ", a small file listing what the download manager "
                        + "sent. If it contains " + TEST_COOKIE + ", downloads that need a login will work",
                v -> sendTest());

        section("What to route");
        c = card();
        toggle(c, "All downloads", "Off: only the file types listed below", Keys.ALL_FILES, false);
        if (!s.allFiles) {
            item(c, "File types", s.extensions.size() + " types: " + preview(s), v -> editTypes(s));
        }
        item(c, "Minimum size",
                s.minSizeBytes <= 0 ? "Any size" : "At least " + (s.minSizeBytes >> 20) + " MB",
                v -> editMinSize(s));
        item(c, "Excluded sites",
                s.excludedHosts.isEmpty() ? "None. Downloads from sites listed here stay in the browser"
                        : String.join(", ", s.excludedHosts),
                v -> editHosts(s));
        toggle(c, "Private tabs", "Also route downloads started in private or incognito tabs",
                Keys.INCOGNITO, false);

        section("Behaviour");
        c = card();
        toggle(c, "Ask each time", "Show \"Send or keep?\" in the browser before routing",
                Keys.ASK, false);
        toggle(c, "Send login and browser identity",
                "Passes the browser's cookies and User-Agent with each link, like IDM's browser "
                        + "add-on, so downloads that need a login work. Not for private tabs",
                Keys.SEND_HEADERS, true);
        if (s.sendHeaders) {
            item(c, "User-Agent",
                    s.userAgent.isEmpty() ? "Same as the browser" : "Custom: " + s.userAgent,
                    v -> input("User-Agent", s.userAgent,
                            "Leave empty to use the browser's own", false,
                            text -> put(Keys.USER_AGENT, text.trim())));
        }
        toggle(c, "Show a message", "Short \"Sent to…\" note in the browser", Keys.TOAST, true);

        section("Non-Chromium browsers");
        c = card();
        toggle(c, "WebView browsers", "DuckDuckGo, Via and other apps that browse with the system WebView",
                Keys.ENGINE_WEBVIEW, true);
        toggle(c, "System download manager", "Apps that pass downloads to Android's own downloader",
                Keys.ENGINE_DM, true);

        section("About");
        c = card();
        item(c, "Version", BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")\n"
                + "Built for the " + Backend.API_NAME, null);
        item(c, "Source code", SOURCE_URL, v -> open(SOURCE_URL));
    }

    private void status() {
        View v = inflater.inflate(R.layout.status, content, false);
        MaterialCardView cardView = (MaterialCardView) v;
        TextView title = v.findViewById(R.id.status_title);
        TextView summary = v.findViewById(R.id.status_summary);
        boolean active = Backend.isActive();
        int bg = active ? com.google.android.material.R.attr.colorPrimaryContainer
                : com.google.android.material.R.attr.colorErrorContainer;
        int fg = active ? com.google.android.material.R.attr.colorOnPrimaryContainer
                : com.google.android.material.R.attr.colorOnErrorContainer;
        cardView.setCardBackgroundColor(MaterialColors.getColor(v, bg));
        title.setTextColor(MaterialColors.getColor(v, fg));
        summary.setTextColor(MaterialColors.getColor(v, fg));

        if (!active) {
            title.setText("Module is not active");
            summary.setText("Enable DownRoute in LSPosed and tick the browsers it should work in. "
                    + "Then tap Restart scoped apps below.");
        } else {
            title.setText("Module is active");
            StringBuilder sb = new StringBuilder();
            String fw = Backend.framework();
            if (fw != null) sb.append(fw).append('\n');
            List<String> scope = Backend.scope();
            if (scope == null) {
                sb.append("Tick your browsers in LSPosed, then tap Restart scoped apps below.");
            } else {
                List<String> names = new ArrayList<>();
                for (String pkg : scope) {
                    if (!pkg.equals(getPackageName()) && !pkg.equals("system")) names.add(appLabel(pkg));
                }
                sb.append(names.isEmpty()
                        ? "No browser ticked yet. Open LSPosed, Modules, DownRoute and tick one."
                        : "Working in: " + String.join(", ", names));
            }
            summary.setText(sb.toString());
        }
        content.addView(v);
    }

    // ---------------------------------------------------------------------------------------
    // Dialogs

    private void pickDownloader(Settings s) {
        List<String> packages = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        packages.add("");
        labels.add("Automatic (first installed)");
        for (Map.Entry<String, String> e : Downloaders.KNOWN.entrySet()) {
            if (!installed(e.getKey())) continue;
            packages.add(e.getKey());
            labels.add(e.getValue());
        }
        // Any other app that opens web links may be a download manager this list does not know.
        Intent probe = new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/file.zip"));
        List<String> scope = Backend.scope();
        for (ResolveInfo ri : getPackageManager().queryIntentActivities(probe, PackageManager.MATCH_ALL)) {
            String pkg = ri.activityInfo.packageName;
            if (packages.contains(pkg) || pkg.equals(getPackageName())) continue;
            if (scope != null && scope.contains(pkg)) continue; // a routed browser is not a target
            packages.add(pkg);
            labels.add(ri.loadLabel(getPackageManager()) + "  (generic)");
        }
        if (!s.downloader.isEmpty() && !packages.contains(s.downloader)) {
            packages.add(s.downloader);
            labels.add(Downloaders.label(s.downloader) + "  (not installed)");
        }
        packages.add(null);
        labels.add("Enter a package name…");

        int checked = Math.max(0, packages.indexOf(s.downloader));
        new MaterialAlertDialogBuilder(this)
                .setTitle("Download manager")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, which) -> {
                    d.dismiss();
                    String pkg = packages.get(which);
                    if (pkg == null) {
                        input("Package name", s.downloader, "com.example.downloader", false,
                                text -> put(Keys.DOWNLOADER, text.trim()));
                    } else {
                        put(Keys.DOWNLOADER, pkg);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void editTypes(Settings s) {
        String current = String.join(" ", new TreeSet<>(s.extensions));
        EditText box = editor(current, "zip apk mp4", true);
        new MaterialAlertDialogBuilder(this)
                .setTitle("File types")
                .setMessage("Extensions separated by spaces. A download whose name ends in one of these is routed.")
                .setView(wrap(box))
                .setPositiveButton("Save", (d, w) -> put(Keys.EXTENSIONS,
                        String.join(" ", new TreeSet<>(Settings.parseExtensions(box.getText().toString())))))
                .setNeutralButton("Reset", (d, w) -> put(Keys.EXTENSIONS, Keys.DEFAULT_EXTENSIONS))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void editMinSize(Settings s) {
        EditText box = editor(s.minSizeBytes <= 0 ? "" : String.valueOf(s.minSizeBytes >> 20), "0", false);
        box.setInputType(InputType.TYPE_CLASS_NUMBER);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Minimum size (MB)")
                .setMessage("Smaller downloads stay in the browser. 0 routes any size. "
                        + "Downloads of unknown size are always routed.")
                .setView(wrap(box))
                .setPositiveButton("Save", (d, w) -> {
                    int mb = 0;
                    try {
                        mb = Integer.parseInt(box.getText().toString().trim());
                    } catch (NumberFormatException ignored) {
                    }
                    prefs.edit().putInt(Keys.MIN_SIZE_MB, Math.max(0, Math.min(mb, 1024 * 1024))).apply();
                    changed();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void editHosts(Settings s) {
        EditText box = editor(String.join("\n", s.excludedHosts), "drive.google.com", true);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Excluded sites")
                .setMessage("One site per line. Sub-domains are included. Use this for sites where "
                        + "the download only works while logged in.")
                .setView(wrap(box))
                .setPositiveButton("Save", (d, w) -> put(Keys.EXCLUDED_HOSTS,
                        String.join("\n", Settings.parseHosts(box.getText().toString()))))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * Apps to restart: the module's scope as the framework reports it (modern build), otherwise
     * the installed browsers it is usually enabled for (legacy build).
     */
    private List<String> scopedApps() {
        List<String> out = new ArrayList<>();
        List<String> scope = Backend.scope();
        if (scope != null) {
            for (String pkg : scope) {
                // No "installed" check here: Android hides apps this app does not declare, and
                // the framework only lists apps that exist.
                if (pkg.equals(getPackageName()) || pkg.equals("system") || pkg.equals("android")) continue;
                out.add(pkg);
            }
        } else {
            for (String pkg : KNOWN_BROWSERS) if (installed(pkg)) out.add(pkg);
        }
        return out;
    }

    private void restartScoped() {
        List<String> apps = scopedApps();
        if (apps.isEmpty()) {
            Toast.makeText(this, "No browser to restart. Tick one for DownRoute in LSPosed first.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[apps.size()];
        boolean[] checked = new boolean[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            names[i] = appLabel(apps.get(i));
            checked[i] = true;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Restart scoped apps")
                .setMultiChoiceItems(names, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Restart", (d, w) -> {
                    List<String> picked = new ArrayList<>();
                    for (int i = 0; i < apps.size(); i++) if (checked[i]) picked.add(apps.get(i));
                    if (picked.isEmpty()) return;
                    new Thread(() -> {
                        RootShell.Result r = RootShell.forceStop(picked);
                        runOnUiThread(() -> {
                            String msg;
                            switch (r) {
                                case OK:
                                    msg = "Restarted " + labels(picked) + ". DownRoute loads when you open it again.";
                                    break;
                                case NO_ROOT:
                                    // KernelSU hides su from apps it has not been allowed for.
                                    msg = "DownRoute has no root access. Allow it in your root manager "
                                            + "(KernelSU: Superuser), or force-stop the browser in its app info.";
                                    break;
                                default:
                                    msg = "Root was refused. Allow DownRoute in your root manager "
                                            + "(KernelSU: Superuser list), then try again.";
                            }
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                        });
                    }, "DownRoute-restart").start();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private String labels(List<String> packages) {
        List<String> names = new ArrayList<>();
        for (String pkg : packages) names.add(appLabel(pkg));
        return String.join(", ", names);
    }

    private void sendTest() {
        Settings s = Settings.from(prefs);
        DownloadRequest r = new DownloadRequest();
        r.source = "test";
        r.url = TEST_URL;
        r.fileName = TEST_FILE;
        r.referer = SOURCE_URL;
        r.cookies = TEST_COOKIE;
        r.userAgent = "DownRoute-check";
        String pkg = Downloaders.launch(this, s, r);
        if (pkg == null) {
            Toast.makeText(this, "No download manager could be opened. Install 1DM or ADM, or pick another app.",
                    Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, "Open " + TEST_FILE + " when it finishes and look for "
                    + TEST_COOKIE, Toast.LENGTH_LONG).show();
        }
    }

    // ---------------------------------------------------------------------------------------
    // Building blocks

    private interface TextResult {
        void accept(String text);
    }

    private void input(String title, String value, String hint, boolean multiLine, TextResult result) {
        EditText box = editor(value, hint, multiLine);
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setView(wrap(box))
                .setPositiveButton("Save", (d, w) -> result.accept(box.getText().toString()))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private EditText editor(String value, String hint, boolean multiLine) {
        EditText box = new EditText(this);
        box.setText(value);
        box.setHint(hint);
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | (multiLine ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        if (multiLine) box.setMinLines(3);
        box.setSelection(box.getText().length());
        return box;
    }

    /** Dialog content needs side margins the bare EditText does not have. */
    private View wrap(EditText box) {
        FrameLayout frame = new FrameLayout(this);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        frame.setPadding(pad, 0, pad, 0);
        frame.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return frame;
    }

    private void section(String title) {
        TextView t = (TextView) inflater.inflate(R.layout.section, content, false);
        t.setText(title);
        content.addView(t);
    }

    private LinearLayout card() {
        View v = inflater.inflate(R.layout.card, content, false);
        content.addView(v);
        return v.findViewById(R.id.card_body);
    }

    private View row(LinearLayout parent, String title, String summary) {
        View v = inflater.inflate(R.layout.row, parent, false);
        ((TextView) v.findViewById(R.id.row_title)).setText(title);
        TextView s = v.findViewById(R.id.row_summary);
        s.setText(summary);
        s.setVisibility(summary == null || summary.isEmpty() ? View.GONE : View.VISIBLE);
        parent.addView(v);
        return v;
    }

    private void item(LinearLayout parent, String title, String summary, View.OnClickListener onClick) {
        View v = row(parent, title, summary);
        if (onClick != null) v.setOnClickListener(onClick);
        else v.setBackground(null);
    }

    private void toggle(LinearLayout parent, String title, String summary, String key, boolean def) {
        View v = row(parent, title, summary);
        MaterialSwitch sw = v.findViewById(R.id.row_switch);
        sw.setVisibility(View.VISIBLE);
        sw.setChecked(prefs.getBoolean(key, def));
        v.setOnClickListener(x -> {
            prefs.edit().putBoolean(key, !prefs.getBoolean(key, def)).apply();
            changed();
        });
    }

    private void put(String key, String value) {
        prefs.edit().putString(key, value).apply();
        changed();
    }

    private void changed() {
        Backend.sync(this);
        render();
    }

    private String downloaderSummary(Settings s) {
        if (!s.downloader.isEmpty()) {
            String label = Downloaders.KNOWN.containsKey(s.downloader)
                    ? Downloaders.label(s.downloader) : appLabel(s.downloader);
            return installed(s.downloader) ? label : label + " (not installed)";
        }
        for (Map.Entry<String, String> e : Downloaders.KNOWN.entrySet()) {
            if (installed(e.getKey())) return "Automatic: " + e.getValue();
        }
        return "Automatic: none installed yet (1DM, ADM, FDM or Download Navi)";
    }

    private static String preview(Settings s) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String e : new TreeSet<>(s.extensions)) {
            if (n++ == 8) {
                sb.append("…");
                break;
            }
            sb.append(e).append(' ');
        }
        return sb.toString().trim();
    }

    private boolean installed(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (RuntimeException ignored) {
        }
    }
}
