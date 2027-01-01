package com.clemlaver.laverstore;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Laver Store (Android), interface inspirée du Play Store : liste des applications
 * publiées sur GitHub (clemlaver-coder), page de description avec captures d'écran
 * et README GitHub, installation de l'APK en un clic.
 */
public class MainActivity extends Activity {

    private static final String GITHUB_USER = "clemlaver-coder";
    private static final String API = "https://api.github.com";

    private static final int C_BG = 0xFFFFFFFF;
    private static final int C_TEXT = 0xFF202124;
    private static final int C_BODY = 0xFF3C4043;
    private static final int C_MUTED = 0xFF5F6368;
    private static final int C_FAINT = 0xFF80868B;
    private static final int C_LINE = 0xFFE8EAED;
    private static final int C_CHIP = 0xFFF1F3F4;
    private static final int C_GREEN = 0xFF01875F;
    private static final int C_ERR = 0xFFD93025;

    private static final int[][] GRADS = {
            {0xFF5B8CFF, 0xFF8B5CF6},
            {0xFF06B6D4, 0xFF3B82F6},
            {0xFFF59E0B, 0xFFEF4444},
            {0xFF10B981, 0xFF059669},
            {0xFFEC4899, 0xFF8B5CF6},
            {0xFFF97316, 0xFFF59E0B},
            {0xFF6366F1, 0xFF06B6D4},
    };

    private static final Pattern MD_IMG = Pattern.compile("!\\[[^\\]]*\\]\\(\\s*<?([^)\\s>]+)>?(?:\\s+\"[^\"]*\")?\\s*\\)");
    private static final Pattern HTML_IMG = Pattern.compile("<img[^>]+src\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    private final ExecutorService io = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, Bitmap> bitmaps = new LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
            return size() > 24;
        }
    };

    private final List<AppItem> apps = new ArrayList<>();
    private String loadState = "idle"; // idle | loading | error | ok
    private String loadError = "";
    private String subtitleText = "Applications de " + GITHUB_USER;

    private boolean inDetail = false;
    private AppItem detailApp = null;

    private boolean busy = false;
    private AppItem activeApp = null;
    private int activePct = 0;
    private String activeStatus = "";
    private boolean activeError = false;
    private boolean activeDone = false;
    private AppItem pendingApp = null;
    private Store.Self selfInfo = null;
    private List<Installed.Entry> installedApps = new ArrayList<>();

    static class AppItem {
        String repo, name, desc, version, readme, url;
        String apkUrl, apkName;
        long apkSize;
        boolean hasWindows;
        List<String> screenshots = new ArrayList<>();
        int colorIndex;
        String installedPkg = null;
        String installedVersion = "";
        boolean updateAvailable = false;
        Button btn;
        ProgressBar bar;
        TextView status;
        boolean btnIsDetail;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UpdateReceiver.schedule(this);
        if (Build.VERSION.SDK_INT >= 33 && !UpdateNotifier.canNotify(this)) {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
            } catch (Exception ignored) {}
        }
        showList();
        loadApps(false);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 1 && !apps.isEmpty()) notifyUpdates();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingApp != null && canInstall()) {
            AppItem a = pendingApp;
            pendingApp = null;
            if (!busy) startDownload(a);
        }
        refreshInstalled();
    }

    /** Relit les applications installées (après une installation, par exemple). */
    private void refreshInstalled() {
        final Context ctx = getApplicationContext();
        io.execute(new Runnable() {
            @Override public void run() {
                final List<Installed.Entry> inst = Installed.scan(ctx);
                ui.post(new Runnable() {
                    @Override public void run() {
                        installedApps = inst;
                        if (apps.isEmpty()) return;
                        applyInstalled(apps, inst);
                        if (inDetail && detailApp != null) showDetail(detailApp);
                        else showList();
                    }
                });
            }
        });
    }

    @Override
    public void onBackPressed() {
        if (inDetail) {
            showList();
            return;
        }
        super.onBackPressed();
    }

    private boolean canInstall() {
        if (Build.VERSION.SDK_INT >= 26) {
            return getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable rounded(int fill, int radiusPx, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(radiusPx);
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor);
        return g;
    }

    private void toast(final String msg) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
            }
        });
    }

    private View selectableBg(View v) {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        if (tv.resourceId != 0) v.setBackgroundResource(tv.resourceId);
        return v;
    }

    private View rippleBg(View v) {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
        if (tv.resourceId != 0) v.setBackgroundResource(tv.resourceId);
        return v;
    }

    /** Icône carrée arrondie avec un dégradé et l'initiale de l'application. */
    private TextView iconView(AppItem app, int sizePx, int radiusDp, float textSp) {
        int[] g = GRADS[Math.abs(app.colorIndex) % GRADS.length];
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{g[0], g[1]});
        bg.setCornerRadius(dp(radiusDp));
        TextView v = new TextView(this);
        v.setText((app.name == null || app.name.isEmpty() ? "?" : app.name.substring(0, 1).toUpperCase(Locale.ROOT)));
        v.setTextColor(Color.WHITE);
        v.setTextSize(textSp);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.CENTER);
        v.setBackground(bg);
        v.setLayoutParams(new LinearLayout.LayoutParams(sizePx, sizePx));
        return v;
    }

    private TextView chip(String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(C_MUTED);
        v.setTextSize(11.5f);
        v.setBackground(rounded(C_CHIP, dp(20), 0));
        v.setPadding(dp(10), dp(4), dp(10), dp(4));
        return v;
    }

    private TextView label(String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(C_TEXT);
        v.setTextSize(17);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private void openUrl(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            toast("Lien indisponible.");
        }
    }

    // ---------- Chargement de la liste ----------

    private void loadApps(final boolean force) {
        loadState = "loading";
        loadError = "";
        if (force && !inDetail) showList();

        io.execute(new Runnable() {
            @Override public void run() {
                try {
                    final List<AppItem> result = fetchApps();
                    final List<Installed.Entry> inst = Installed.scan(getApplicationContext());
                    applyInstalled(result, inst);
                    final Store.Self self = Store.self();
                    UpdateNotifier.check(getApplicationContext(), toUpd(result), self);
                    ui.post(new Runnable() {
                        @Override public void run() {
                            apps.clear();
                            apps.addAll(result);
                            installedApps = inst;
                            selfInfo = self;
                            subtitleText = apps.size() + " application" + (apps.size() > 1 ? "s" : "")
                                    + " sur GitHub · @" + GITHUB_USER;
                            loadState = "ok";
                            if (!inDetail) showList();
                            maybeSelfUpdate();
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            loadState = "error";
                            loadError = e.getMessage() == null ? "erreur inconnue" : e.getMessage();
                            if (!inDetail) showList();
                        }
                    });
                }
            }
        });
    }

    /** Marque les applications déjà installées et les mises à jour disponibles. */
    private static void applyInstalled(List<AppItem> list, List<Installed.Entry> inst) {
        for (AppItem a : list) {
            Installed.Entry e = Installed.find(a.repo, a.name, inst);
            if (e != null) {
                a.installedPkg = e.pkg;
                a.installedVersion = e.versionName;
                a.updateAvailable = a.apkUrl != null && !a.version.isEmpty()
                        && Store.compareVersions(e.versionName, a.version) < 0;
            } else {
                a.installedPkg = null;
                a.installedVersion = "";
                a.updateAvailable = false;
            }
        }
    }

    private static List<Store.Upd> toUpd(List<AppItem> list) {
        List<Store.Upd> ups = new ArrayList<>();
        for (AppItem a : list) {
            Store.Upd u = new Store.Upd();
            u.repo = a.repo;
            u.name = a.name;
            u.version = a.version;
            u.hasApk = a.apkUrl != null;
            ups.add(u);
        }
        return ups;
    }

    private void notifyUpdates() {
        final List<Store.Upd> ups = toUpd(apps);
        final Store.Self self = selfInfo;
        final Context ctx = getApplicationContext();
        io.execute(new Runnable() {
            @Override public void run() { UpdateNotifier.check(ctx, ups, self); }
        });
    }

    private boolean selfUpdateReady() {
        return selfInfo != null && selfInfo.hasApk
                && Store.compareVersions(Store.ownVersion(this), selfInfo.version) < 0;
    }

    /** Met à jour Laver Store : télécharge le nouvel APK et ouvre l'installateur (une fois par version). */
    private void maybeSelfUpdate() {
        if (!selfUpdateReady() || busy) return;
        String done = getSharedPreferences(UpdateNotifier.PREFS, MODE_PRIVATE).getString("self_prompted", "");
        if (selfInfo.version.equals(done)) return;
        getSharedPreferences(UpdateNotifier.PREFS, MODE_PRIVATE).edit().putString("self_prompted", selfInfo.version).apply();
        toast("Mise à jour de Laver Store en cours…");
        startSelfUpdate();
    }

    private void startSelfUpdate() {
        if (busy || selfInfo == null || !selfInfo.hasApk) return;
        AppItem upd = new AppItem();
        upd.repo = Store.SELF_REPO;
        upd.name = "Laver Store";
        upd.version = selfInfo.version;
        upd.apkUrl = selfInfo.apkUrl;
        upd.apkName = selfInfo.apkName;
        upd.apkSize = selfInfo.apkSize;
        startDownload(upd);
    }

    private List<AppItem> fetchApps() throws Exception {
        List<AppItem> result = new ArrayList<>();
        JSONArray repos = new JSONArray(httpGet(API + "/users/" + GITHUB_USER + "/repos?per_page=100&sort=updated"));
        for (int i = 0; i < repos.length(); i++) {
            JSONObject r = repos.getJSONObject(i);
            if (r.optBoolean("fork", false)) continue;
            String repo = r.getString("name");
            // Laver Store ne s'affiche pas dans sa propre liste.
            if (repo.equalsIgnoreCase(Store.SELF_REPO)) continue;
            String branch = r.optString("default_branch", "main");
            String raw = httpGetOrNull(API + "/repos/" + GITHUB_USER + "/" + repo + "/releases/latest");
            if (raw == null) continue;
            JSONObject rel = new JSONObject(raw);
            JSONArray assets = rel.optJSONArray("assets");
            if (assets == null) continue;

            JSONObject apk = null;
            JSONObject apkFallback = null;
            boolean hasExe = false;
            List<String> releaseShots = new ArrayList<>();
            for (int j = 0; j < assets.length(); j++) {
                JSONObject a = assets.getJSONObject(j);
                String an = a.optString("name", "").toLowerCase(Locale.ROOT);
                if (an.endsWith(".apk")) {
                    if (an.contains("debug")) {
                        if (apkFallback == null) apkFallback = a;
                    } else if (apk == null) {
                        apk = a;
                    }
                } else if (an.endsWith(".exe")) {
                    hasExe = true;
                } else if (isImageURL(an) && releaseShots.size() < 8) {
                    releaseShots.add(a.optString("browser_download_url", ""));
                }
            }
            if (apk == null) apk = apkFallback;
            if (apk == null && !hasExe) continue;

            AppItem item = new AppItem();
            item.repo = repo;
            item.name = prettyName(repo);
            item.url = "https://github.com/" + GITHUB_USER + "/" + repo;
            item.desc = r.optString("description", "").trim();
            if (item.desc.isEmpty()) item.desc = rel.optString("name", "").trim();
            item.version = cleanVersion(rel.optString("tag_name", ""));
            item.hasWindows = hasExe;
            if (apk != null) {
                item.apkUrl = apk.optString("browser_download_url", "");
                item.apkName = apk.optString("name", "");
                item.apkSize = apk.optLong("size", 0);
            }

            // README GitHub (via raw.githubusercontent.com, hors limite de l'API)
            String readme = "";
            String base = "";
            if (branch.isEmpty()) branch = "main";
            for (String b : new String[]{branch, "master"}) {
                String readmeUrl = "https://raw.githubusercontent.com/" + GITHUB_USER + "/" + repo + "/" + b + "/README.md";
                String text = httpGetOrNull(readmeUrl);
                if (text != null && !text.trim().isEmpty()) {
                    readme = text.trim() + "\n";
                    base = readmeUrl.substring(0, readmeUrl.lastIndexOf('/') + 1);
                    break;
                }
            }
            item.readme = readme;
            if (!readme.isEmpty()) extractScreenshots(readme, base, item.screenshots);
            for (String s : releaseShots) {
                if (item.screenshots.size() >= 8) break;
                if (!s.isEmpty() && !item.screenshots.contains(s)) item.screenshots.add(s);
            }
            result.add(item);
        }
        Collections.sort(result, new Comparator<AppItem>() {
            @Override public int compare(AppItem a, AppItem b) {
                boolean aa = a.apkUrl != null, ba = b.apkUrl != null;
                if (aa != ba) return aa ? -1 : 1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        for (int i = 0; i < result.size(); i++) result.get(i).colorIndex = i;
        return result;
    }

    private String httpGet(String url) throws Exception {
        String s = httpGetOrNull(url);
        if (s == null) throw new IOException("réponse vide de GitHub");
        return s;
    }

    private String httpGetOrNull(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "LaverStore/1.0");
            c.setRequestProperty("Accept", "application/vnd.github+json");
            int code = c.getResponseCode();
            if (code == 404) return null;
            if (code != 200) throw new IOException("GitHub HTTP " + code);
            InputStream in = c.getInputStream();
            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            char[] buf = new char[8192];
            int n;
            while ((n = br.read(buf)) > 0) sb.append(buf, 0, n);
            br.close();
            return sb.toString();
        } catch (IOException e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // ---------- Captures d'écran du README ----------

    private static boolean isImageURL(String u) {
        String low = u.toLowerCase(Locale.ROOT);
        int q = low.indexOf('?');
        if (q >= 0) low = low.substring(0, q);
        q = low.indexOf('#');
        if (q >= 0) low = low.substring(0, q);
        return low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg")
                || low.endsWith(".webp") || low.endsWith(".gif");
    }

    private static void extractScreenshots(String readme, String base, List<String> out) {
        Set<String> seen = new HashSet<>();
        Matcher m = MD_IMG.matcher(readme);
        while (m.find() && out.size() < 8) addShot(m.group(1), base, out, seen);
        m = HTML_IMG.matcher(readme);
        while (m.find() && out.size() < 8) addShot(m.group(1), base, out, seen);
    }

    private static void addShot(String raw, String base, List<String> out, Set<String> seen) {
        if (raw == null || out.size() >= 8) return;
        String ref = raw.trim();
        if (ref.isEmpty()) return;
        String u;
        if (ref.startsWith("http://") || ref.startsWith("https://")) {
            u = ref;
        } else if (ref.startsWith("//")) {
            u = "https:" + ref;
        } else if (ref.startsWith("/")) {
            return;
        } else {
            if (ref.startsWith("./")) ref = ref.substring(2);
            if (ref.contains("../")) return;
            u = base + ref;
        }
        String low = u.toLowerCase(Locale.ROOT);
        if (!isImageURL(low)) return;
        if (low.contains("shields.io") || low.contains("badge")) return;
        if (!seen.add(u)) return;
        out.add(u);
    }

    private static String cleanVersion(String tag) {
        tag = tag == null ? "" : tag.trim();
        for (int i = 0; i < tag.length(); i++) {
            char c = tag.charAt(i);
            if (c >= '0' && c <= '9') return tag.substring(i);
        }
        if (tag.startsWith("v") || tag.startsWith("V")) return tag.substring(1);
        return tag;
    }

    private static String prettyName(String repo) {
        String[] parts = repo.split("[-_.]");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1).toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }

    private static String fmtSize(long bytes) {
        if (bytes <= 0) return "";
        if (bytes >= 1048576L) return String.format(Locale.FRANCE, "%.1f Mo", bytes / 1048576.0);
        return Math.max(1, Math.round(bytes / 1024.0)) + " Ko";
    }

    /** Transforme le README Markdown en texte lisible. */
    private static String cleanReadme(String md) {
        if (md == null) return "";
        String s = md.replace("\r\n", "\n").replace("\r", "\n");
        s = s.replaceAll("(?s)```[^\n]*\n(.*?)```", "$1");
        s = s.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "");
        s = s.replaceAll("(?i)<img[^>]*>", "");
        s = s.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
        s = s.replaceAll("(?m)^\\s*#{1,6}\\s*", "");
        s = s.replaceAll("\\*\\*([^*]+)\\*\\*", "$1");
        s = s.replaceAll("__([^_]+)__", "$1");
        s = s.replaceAll("(?m)^\\s*[-*+]\\s+", "• ");
        s = s.replaceAll("(?m)^\\s*(?:---+|\\*\\*\\*+)\\s*$", "");
        s = s.replaceAll("<[^>]+>", "");
        s = s.replace("`", "");
        s = s.replaceAll("[ \\t]+\\n", "\n");
        s = s.replaceAll("\\n{3,}", "\n\n");
        return s.trim();
    }

    // ---------- État du téléchargement ----------

    private void applyDownloadUI(AppItem app) {
        if (app == null) return;
        boolean mine = (app == activeApp);
        if (app.btn != null && app.apkUrl != null) {
            app.btn.setEnabled(!busy);
            app.btn.setAlpha(busy && !mine ? 0.45f : 1f);
            String label = actionLabel(app);
            if (mine && busy) {
                label = app.btnIsDetail ? "Téléchargement… " + activePct + " %" : activePct + " %";
            } else if (mine && activeDone) {
                label = app.installedPkg != null ? actionLabel(app) : "Réinstaller";
            }
            app.btn.setText(label);
            styleActionButton(app);
        }
        if (app.bar != null) {
            if (mine && busy) {
                app.bar.setVisibility(View.VISIBLE);
                app.bar.setProgress(activePct);
            } else {
                app.bar.setVisibility(View.GONE);
            }
        }
        if (app.status != null) {
            if (mine && (busy || activeError || activeDone)) {
                app.status.setVisibility(View.VISIBLE);
                app.status.setTextColor(activeError ? C_ERR : (activeDone ? C_GREEN : C_MUTED));
                app.status.setText(activeStatus);
            } else {
                app.status.setVisibility(View.GONE);
            }
        }
    }

    private void applyAll() {
        for (AppItem a : apps) applyDownloadUI(a);
    }

    // ---------- Écran liste ----------

    private void showList() {
        inDetail = false;
        detailApp = null;
        for (AppItem a : apps) {
            a.btn = null; a.bar = null; a.status = null; a.btnIsDetail = false;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(14), dp(12), dp(8));

        TextView logo = new TextView(this);
        logo.setText("↓");
        logo.setTextColor(Color.WHITE);
        logo.setTextSize(19);
        logo.setTypeface(Typeface.DEFAULT_BOLD);
        logo.setGravity(Gravity.CENTER);
        GradientDrawable logoBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF5B8CFF, 0xFF8B5CF6});
        logoBg.setCornerRadius(dp(11));
        logo.setBackground(logoBg);
        header.addView(logo, new LinearLayout.LayoutParams(dp(36), dp(36)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titlesLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titlesLp.leftMargin = dp(12);
        TextView title = new TextView(this);
        title.setText("Laver Store");
        title.setTextColor(C_TEXT);
        title.setTextSize(21);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titles.addView(title);
        TextView sub = new TextView(this);
        sub.setText(subtitleText);
        sub.setTextColor(C_MUTED);
        sub.setTextSize(12.5f);
        titles.addView(sub);
        header.addView(titles, titlesLp);

        TextView refresh = new TextView(this);
        refresh.setText("Actualiser");
        refresh.setTextColor(C_GREEN);
        refresh.setTextSize(13.5f);
        refresh.setTypeface(Typeface.DEFAULT_BOLD);
        refresh.setPadding(dp(12), dp(10), dp(10), dp(10));
        rippleBg(refresh);
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { loadApps(true); }
        });
        header.addView(refresh);
        root.addView(header);

        if (selfUpdateReady()) {
            LinearLayout banner = new LinearLayout(this);
            banner.setOrientation(LinearLayout.HORIZONTAL);
            banner.setGravity(Gravity.CENTER_VERTICAL);
            banner.setBackground(rounded(0xFFE6F4EA, dp(16), 0));
            banner.setPadding(dp(14), dp(10), dp(10), dp(10));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.setMargins(dp(16), dp(2), dp(16), dp(8));
            TextView bt = new TextView(this);
            bt.setText("Nouvelle version de Laver Store : v" + selfInfo.version);
            bt.setTextColor(C_TEXT);
            bt.setTextSize(13.5f);
            bt.setTypeface(Typeface.DEFAULT_BOLD);
            banner.addView(bt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView bu = new TextView(this);
            bu.setText("Mettre à jour");
            bu.setTextColor(Color.WHITE);
            bu.setTextSize(13);
            bu.setTypeface(Typeface.DEFAULT_BOLD);
            bu.setBackground(rounded(C_GREEN, dp(18), 0));
            bu.setPadding(dp(14), dp(8), dp(14), dp(8));
            bu.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (busy) { toast("Une installation est déjà en cours."); return; }
                    startSelfUpdate();
                }
            });
            banner.addView(bu);
            root.addView(banner, blp);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(12), dp(2), dp(12), dp(24));
        scroll.addView(list);
        root.addView(scroll, scrollLp);

        if (loadState.equals("loading") || loadState.equals("idle")) {
            TextView loading = new TextView(this);
            loading.setText("Chargement des applications…");
            loading.setTextColor(C_MUTED);
            loading.setTextSize(15);
            loading.setGravity(Gravity.CENTER);
            loading.setPadding(dp(10), dp(60), dp(10), dp(60));
            list.addView(loading);
        } else if (loadState.equals("error")) {
            TextView err = new TextView(this);
            err.setText("Impossible de charger la liste : " + loadError);
            err.setTextColor(C_ERR);
            err.setTextSize(15);
            err.setGravity(Gravity.CENTER);
            err.setPadding(dp(10), dp(60), dp(10), dp(18));
            list.addView(err);
            TextView retry = new TextView(this);
            retry.setText("Réessayer");
            retry.setTextColor(Color.WHITE);
            retry.setTextSize(14.5f);
            retry.setTypeface(Typeface.DEFAULT_BOLD);
            retry.setGravity(Gravity.CENTER);
            retry.setBackground(rounded(C_GREEN, dp(24), 0));
            retry.setPadding(dp(22), dp(11), dp(22), dp(11));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.gravity = Gravity.CENTER_HORIZONTAL;
            retry.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { loadApps(true); }
            });
            list.addView(retry, rlp);
        } else if (apps.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Aucune application publiée pour le moment.");
            empty.setTextColor(C_MUTED);
            empty.setTextSize(15);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(10), dp(60), dp(10), dp(60));
            list.addView(empty);
        } else {
            for (AppItem app : apps) list.addView(buildRow(app));
        }

        setContentView(root);
        applyAll();
    }

    private View buildRow(final AppItem app) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setPadding(dp(6), dp(9), dp(6), dp(9));
        selectableBg(item);
        item.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showDetail(app); }
        });

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        top.addView(iconView(app, dp(52), 15, 22));

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        midLp.leftMargin = dp(14);
        midLp.rightMargin = dp(10);

        TextView name = new TextView(this);
        name.setText(app.name);
        name.setTextColor(C_TEXT);
        name.setTextSize(16);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(name);

        if (!app.desc.isEmpty()) {
            TextView desc = new TextView(this);
            desc.setText(app.desc);
            desc.setTextColor(C_MUTED);
            desc.setTextSize(13);
            desc.setMaxLines(2);
            desc.setEllipsize(android.text.TextUtils.TruncateAt.END);
            desc.setPadding(0, dp(2), 0, 0);
            mid.addView(desc);
        }

        StringBuilder mb = new StringBuilder();
        if (!app.version.isEmpty()) mb.append("v").append(app.version);
        if (app.apkUrl != null) {
            if (mb.length() > 0) mb.append(" · ");
            mb.append("Android");
            String sz = fmtSize(app.apkSize);
            if (!sz.isEmpty()) mb.append(" · ").append(sz);
        }
        if (app.hasWindows) {
            if (mb.length() > 0) mb.append(" · ");
            mb.append("Windows");
        }
        if (app.installedPkg != null) {
            if (mb.length() > 0) mb.append(" · ");
            mb.append(app.updateAvailable ? "Mise à jour disponible" : "Installée");
        }
        if (mb.length() > 0) {
            TextView meta = new TextView(this);
            meta.setText(mb.toString());
            meta.setTextColor(C_FAINT);
            meta.setTextSize(12);
            meta.setPadding(0, dp(3), 0, 0);
            mid.addView(meta);
        }
        top.addView(mid, midLp);

        if (app.apkUrl != null) {
            app.btn = new Button(this);
            app.btn.setAllCaps(false);
            app.btn.setText("Installer");
            app.btn.setTextColor(Color.WHITE);
            app.btn.setTextSize(13);
            app.btn.setTypeface(Typeface.DEFAULT_BOLD);
            app.btn.setBackground(rounded(C_GREEN, dp(20), 0));
            app.btn.setPadding(dp(16), 0, dp(16), 0);
            app.btn.setMinHeight(0);
            app.btn.setMinimumHeight(0);
            app.btn.setMinWidth(0);
            app.btn.setMinimumWidth(0);
            app.btn.setStateListAnimator(null);
            app.btnIsDetail = false;
            app.btn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { onActionClick(app); }
            });
            top.addView(app.btn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        } else {
            TextView pcOnly = chip("PC uniquement");
            top.addView(pcOnly);
        }
        item.addView(top);

        app.bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        app.bar.setMax(100);
        app.bar.setVisibility(View.GONE);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        barLp.topMargin = dp(8);
        barLp.leftMargin = dp(66);
        item.addView(app.bar, barLp);

        app.status = new TextView(this);
        app.status.setTextColor(C_MUTED);
        app.status.setTextSize(12.5f);
        app.status.setVisibility(View.GONE);
        app.status.setPadding(dp(66), dp(4), 0, 0);
        item.addView(app.status);

        return item;
    }

    // ---------- Écran description ----------

    private void showDetail(final AppItem app) {
        inDetail = true;
        detailApp = app;
        for (AppItem a : apps) {
            a.btn = null; a.bar = null; a.status = null; a.btnIsDetail = false;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        // Barre du haut : retour
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(6), dp(8), dp(16), dp(2));
        TextView back = new TextView(this);
        back.setText("←");
        back.setTextColor(C_TEXT);
        back.setTextSize(22);
        back.setGravity(Gravity.CENTER);
        back.setPadding(dp(12), dp(8), dp(12), dp(8));
        rippleBg(back);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showList(); }
        });
        topBar.addView(back);
        TextView topTitle = new TextView(this);
        topTitle.setText("Détails");
        topTitle.setTextColor(C_MUTED);
        topTitle.setTextSize(15);
        topBar.addView(topTitle);
        root.addView(topBar);

        ScrollView scroll = new ScrollView(this);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(8), dp(20), dp(36));
        scroll.addView(body);
        root.addView(scroll, scrollLp);

        // En-tête : icône, nom, développeur, étiquettes
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.addView(iconView(app, dp(72), 19, 30));
        LinearLayout heroInfo = new LinearLayout(this);
        heroInfo.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        heroLp.leftMargin = dp(16);

        TextView name = new TextView(this);
        name.setText(app.name);
        name.setTextColor(C_TEXT);
        name.setTextSize(22);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        heroInfo.addView(name);

        TextView dev = new TextView(this);
        dev.setText("@" + GITHUB_USER);
        dev.setTextColor(C_GREEN);
        dev.setTextSize(13.5f);
        dev.setTypeface(Typeface.DEFAULT_BOLD);
        dev.setPadding(0, dp(2), 0, 0);
        dev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openUrl(app.url); }
        });
        heroInfo.addView(dev);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, dp(8), 0, 0);
        int dpTop = 0;
        if (app.installedPkg != null) {
            TextView ci = chip(app.updateAvailable
                    ? "Installée v" + app.installedVersion + " → v" + app.version
                    : "Installée v" + app.installedVersion);
            chips.addView(ci);
            dpTop = 1;
        }
        if (!app.version.isEmpty()) {
            TextView c = chip("v" + app.version);
            chips.addView(c);
            dpTop = 1;
        }
        if (app.apkUrl != null) {
            TextView c = chip("Android");
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = dpTop * dp(6);
            chips.addView(c, clp);
            dpTop = 1;
        }
        if (app.hasWindows) {
            TextView c = chip("Windows");
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = dpTop * dp(6);
            chips.addView(c, clp);
        }
        heroInfo.addView(chips);
        hero.addView(heroInfo, heroLp);
        body.addView(hero);

        // Courte description
        if (!app.desc.isEmpty()) {
            TextView lead = new TextView(this);
            lead.setText(app.desc);
            lead.setTextColor(C_BODY);
            lead.setTextSize(14.5f);
            lead.setLineSpacing(dp(2), 1f);
            lead.setPadding(0, dp(16), 0, 0);
            body.addView(lead);
        }

        // Bouton d'installation + progression
        LinearLayout installBox = new LinearLayout(this);
        installBox.setOrientation(LinearLayout.VERTICAL);
        installBox.setPadding(0, dp(18), 0, 0);
        if (app.apkUrl != null) {
            app.btn = new Button(this);
            app.btn.setAllCaps(false);
            app.btn.setText("Installer");
            app.btn.setTextColor(Color.WHITE);
            app.btn.setTextSize(15.5f);
            app.btn.setTypeface(Typeface.DEFAULT_BOLD);
            app.btn.setBackground(rounded(C_GREEN, dp(26), 0));
            app.btn.setPadding(dp(20), dp(6), dp(20), dp(6));
            app.btn.setMinHeight(dp(48));
            app.btn.setStateListAnimator(null);
            app.btnIsDetail = true;
            app.btn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { onActionClick(app); }
            });
            installBox.addView(app.btn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            app.bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            app.bar.setMax(100);
            app.bar.setVisibility(View.GONE);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
            barLp.topMargin = dp(10);
            installBox.addView(app.bar, barLp);

            app.status = new TextView(this);
            app.status.setTextColor(C_MUTED);
            app.status.setTextSize(13);
            app.status.setVisibility(View.GONE);
            app.status.setPadding(0, dp(6), 0, 0);
            installBox.addView(app.status);
        } else {
            TextView note = new TextView(this);
            note.setText("Application Windows uniquement. Installez-la depuis Laver Store sur votre PC.");
            note.setTextColor(C_MUTED);
            note.setTextSize(13.5f);
            note.setPadding(0, 0, 0, 0);
            installBox.addView(note);
        }
        body.addView(installBox);

        // Captures d'écran
        if (!app.screenshots.isEmpty()) {
            TextView shotsLabel = label("Captures d'écran");
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(26);
            body.addView(shotsLabel, slp);

            HorizontalScrollView hsv = new HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setClipToPadding(false);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = dp(10);
            LinearLayout strip = new LinearLayout(this);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            strip.setPadding(0, dp(2), dp(8), dp(2));
            for (String url : app.screenshots) {
                ImageView iv = new ImageView(this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setBackground(rounded(C_CHIP, dp(14), 0));
                iv.setClipToOutline(true);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(170), dp(340));
                ilp.rightMargin = dp(12);
                strip.addView(iv, ilp);
                loadImage(url, iv);
            }
            hsv.addView(strip);
            body.addView(hsv, hlp);
        } else {
            TextView shotsLabel = label("Captures d'écran");
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(26);
            body.addView(shotsLabel, slp);

            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.HORIZONTAL);
            empty.setGravity(Gravity.CENTER_VERTICAL);
            empty.setBackground(rounded(0xFFFAFAFA, dp(16), 0xFFDADCE0));
            empty.setPadding(dp(14), dp(14), dp(14), dp(14));
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            elp.topMargin = dp(10);
            empty.addView(iconView(app, dp(44), 13, 19));
            TextView et = new TextView(this);
            et.setText("Aucune capture d'écran pour cette application pour le moment.");
            et.setTextColor(C_MUTED);
            et.setTextSize(13);
            et.setPadding(dp(12), 0, 0, 0);
            empty.addView(et);
            body.addView(empty, elp);
        }

        // Description GitHub (README)
        String readme = cleanReadme(app.readme);
        if (!readme.isEmpty()) {
            TextView aboutLabel = label("À propos de cette application");
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.topMargin = dp(26);
            body.addView(aboutLabel, alp);

            TextView about = new TextView(this);
            about.setText(readme);
            about.setTextColor(C_BODY);
            about.setTextSize(14);
            about.setLineSpacing(dp(3), 1f);
            about.setPadding(0, dp(10), 0, 0);
            body.addView(about);
        }

        // Lien vers GitHub
        TextView gh = new TextView(this);
        gh.setText("Voir le dépôt sur GitHub ↗");
        gh.setTextColor(C_GREEN);
        gh.setTextSize(14.5f);
        gh.setTypeface(Typeface.DEFAULT_BOLD);
        gh.setGravity(Gravity.CENTER);
        gh.setBackground(rounded(C_CHIP, dp(22), 0));
        gh.setPadding(dp(20), dp(12), dp(20), dp(12));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.topMargin = dp(26);
        gh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openUrl(app.url); }
        });
        body.addView(gh, glp);

        setContentView(root);
        applyAll();
    }

    // ---------- Images ----------

    private byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[32768];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }

    private void loadImage(final String url, final ImageView iv) {
        final Bitmap cached;
        synchronized (bitmaps) {
            cached = bitmaps.get(url);
        }
        if (cached != null) {
            applyShot(iv, cached);
            return;
        }
        io.execute(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(url).openConnection();
                    c.setInstanceFollowRedirects(true);
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(30000);
                    c.setRequestProperty("User-Agent", "LaverStore/1.0");
                    if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                    InputStream in = c.getInputStream();
                    byte[] data = readAll(in);
                    in.close();

                    BitmapFactory.Options bounds = new BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
                    int sample = 1;
                    int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
                    while (maxDim > 0 && maxDim / (sample * 2) >= 900) sample *= 2;
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inSampleSize = sample;
                    final Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
                    if (bmp == null) throw new IOException("image illisible");
                    synchronized (bitmaps) { bitmaps.put(url, bmp); }
                    ui.post(new Runnable() {
                        @Override public void run() { applyShot(iv, bmp); }
                    });
                } catch (Exception e) {
                    ui.post(new Runnable() {
                        @Override public void run() { iv.setVisibility(View.GONE); }
                    });
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        });
    }

    private void applyShot(final ImageView iv, final Bitmap bmp) {
        if (bmp.getHeight() <= 0) return;
        iv.setImageBitmap(bmp);
        int h = dp(340);
        int w = Math.round(h * (bmp.getWidth() / (float) bmp.getHeight()));
        w = Math.max(dp(110), Math.min(dp(900), w));
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) iv.getLayoutParams();
        lp.width = w;
        lp.height = h;
        iv.setLayoutParams(lp);
    }

    // ---------- Installation ----------

    private String actionLabel(AppItem app) {
        if (app.updateAvailable) return "Mettre à jour";
        if (app.installedPkg != null) return "Ouvrir";
        return "Installer";
    }

    private void styleActionButton(AppItem app) {
        if (app.btn == null) return;
        boolean filled = !(app.installedPkg != null && !app.updateAvailable);
        app.btn.setTextColor(filled ? Color.WHITE : C_GREEN);
        app.btn.setBackground(rounded(filled ? C_GREEN : 0xFFE6F4EA, dp(app.btnIsDetail ? 26 : 20), 0));
    }

    /** « Ouvrir » si l'application est installée et à jour, sinon installer ou mettre à jour. */
    private void onActionClick(AppItem app) {
        if (app.installedPkg != null && !app.updateAvailable) {
            if (!Installed.launch(this, app.installedPkg)) toast("Application introuvable sur l'appareil.");
            return;
        }
        onInstallClick(app);
    }

    private void onInstallClick(AppItem app) {
        if (app.apkUrl == null || app.apkName == null) return;
        if (busy) {
            Toast.makeText(this, "Une installation est déjà en cours.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            pendingApp = app;
            Toast.makeText(this,
                    "Autorisez « Installer des applications inconnues », puis revenez ici.",
                    Toast.LENGTH_LONG).show();
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                Toast.makeText(this, "Réglage introuvable. Autorisez l'installation dans les paramètres.", Toast.LENGTH_LONG).show();
            }
            return;
        }
        startDownload(app);
    }

    private void startDownload(final AppItem app) {
        busy = true;
        activeApp = app;
        activePct = 0;
        activeError = false;
        activeDone = false;
        activeStatus = "Téléchargement… 0 %";
        applyAll();

        io.execute(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                InputStream in = null;
                FileOutputStream fos = null;
                try {
                    File dir = new File(getCacheDir(), "apks");
                    if (!dir.exists() && !dir.mkdirs()) throw new IOException("dossier cache inaccessible");
                    File out = new File(dir, app.apkName);

                    c = (HttpURLConnection) new URL(app.apkUrl).openConnection();
                    c.setInstanceFollowRedirects(true);
                    c.setConnectTimeout(20000);
                    c.setReadTimeout(120000);
                    c.setRequestProperty("User-Agent", "LaverStore/1.0");
                    int code = c.getResponseCode();
                    if (code != 200) throw new IOException("GitHub HTTP " + code);
                    long total = c.getContentLengthLong();
                    if (total <= 0) total = app.apkSize;

                    in = c.getInputStream();
                    fos = new FileOutputStream(out);
                    byte[] buf = new byte[32768];
                    long got = 0, last = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        got += n;
                        long now = SystemClock.uptimeMillis();
                        if (now - last > 150) {
                            last = now;
                            final long g = got, t = total;
                            ui.post(new Runnable() {
                                @Override public void run() {
                                    if (activeApp != app || !busy) return;
                                    int pct = t > 0 ? (int) Math.min(100, g * 100 / t) : 0;
                                    activePct = pct;
                                    String s = "Téléchargement… " + pct + " %";
                                    if (t > 0) s += "  (" + fmtSize(g) + " / " + fmtSize(t) + ")";
                                    activeStatus = s;
                                    applyDownloadUI(app);
                                }
                            });
                        }
                    }
                    fos.close();
                    fos = null;
                    in.close();
                    in = null;

                    final File ok = out;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (activeApp != app) return;
                            busy = false;
                            activePct = 100;
                            activeDone = true;
                            activeError = false;
                            activeStatus = "Téléchargé. Ouverture de l'installateur…";
                            applyAll();
                            launchInstaller(ok);
                        }
                    });
                } catch (final Exception e) {
                    if (fos != null) try { fos.close(); } catch (Exception ignored) {}
                    if (in != null) try { in.close(); } catch (Exception ignored) {}
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (activeApp != app) return;
                            busy = false;
                            activeError = true;
                            activeDone = false;
                            activeStatus = "Erreur : " + e.getMessage();
                            applyAll();
                            Toast.makeText(MainActivity.this, "Échec : " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        });
    }

    private void launchInstaller(File apk) {
        Uri uri = Uri.parse("content://" + ApkProvider.AUTHORITY + "/" + Uri.encode(apk.getName()));
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (Exception e) {
            toast("Installateur indisponible : " + e.getMessage());
        }
    }
}
