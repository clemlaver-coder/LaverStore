package com.clemlaver.laverstore;

import android.app.Activity;
import android.content.Intent;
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
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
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
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Laver Store (Android) : liste les applications publiées sur GitHub (clemlaver-coder)
 * et les installe en un clic (téléchargement de l'APK + installateur système).
 */
public class MainActivity extends Activity {

    private static final String GITHUB_USER = "clemlaver-coder";
    private static final String API = "https://api.github.com";

    private static final int C_BG = 0xFF0B0E1A;
    private static final int C_CARD = 0xFF161B33;
    private static final int C_STROKE = 0xFF2A3258;
    private static final int C_TEXT = 0xFFF2F5FF;
    private static final int C_MUTED = 0xFF9AA4C7;
    private static final int C_BLUE = 0xFF4F7CFF;
    private static final int C_GREEN = 0xFF10B981;

    private final ExecutorService io = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout list;
    private TextView subtitleView;
    private final List<AppItem> apps = new ArrayList<>();
    private boolean busy = false;
    private AppItem pendingApp = null;

    static class AppItem {
        String repo, name, desc, version;
        String apkUrl, apkName;
        long apkSize;
        boolean hasWindows;
        Button btn;
        ProgressBar bar;
        TextView status;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        // En-tête
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int p = dp(18);
        header.setPadding(p, dp(16), p, dp(8));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titlesLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        TextView title = new TextView(this);
        title.setText("Laver Store");
        title.setTextColor(C_TEXT);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titles.addView(title);
        subtitleView = new TextView(this);
        subtitleView.setText("Applications de " + GITHUB_USER);
        subtitleView.setTextColor(C_MUTED);
        subtitleView.setTextSize(13);
        titles.addView(subtitleView);
        header.addView(titles, titlesLp);

        Button refresh = new Button(this);
        refresh.setText("Actualiser");
        refresh.setAllCaps(false);
        refresh.setTextColor(C_TEXT);
        refresh.setTextSize(13);
        refresh.setBackground(rounded(0x22FFFFFF, dp(10), C_STROKE));
        refresh.setPadding(dp(14), dp(6), dp(14), dp(6));
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { loadApps(true); }
        });
        header.addView(refresh);
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(14), dp(4), dp(14), dp(24));
        scroll.addView(list);
        root.addView(scroll, scrollLp);

        setContentView(root);
        loadApps(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingApp != null && canInstall() ) {
            AppItem a = pendingApp;
            pendingApp = null;
            if (!busy) startDownload(a);
        }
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

    // ---------- Chargement de la liste ----------

    private void loadApps(final boolean force) {
        apps.clear();
        list.removeAllViews();
        TextView loading = new TextView(this);
        loading.setText(force ? "Actualisation…" : "Chargement des applications…");
        loading.setTextColor(C_MUTED);
        loading.setTextSize(15);
        loading.setGravity(Gravity.CENTER);
        loading.setPadding(dp(10), dp(50), dp(10), dp(50));
        list.addView(loading);

        io.execute(new Runnable() {
            @Override public void run() {
                try {
                    final List<AppItem> result = fetchApps();
                    ui.post(new Runnable() {
                        @Override public void run() {
                            apps.clear();
                            apps.addAll(result);
                            subtitleView.setText(apps.size() + " application" + (apps.size() > 1 ? "s" : "")
                                    + " sur GitHub · @" + GITHUB_USER);
                            render();
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            list.removeAllViews();
                            TextView err = new TextView(MainActivity.this);
                            err.setText("Impossible de charger la liste : " + e.getMessage());
                            err.setTextColor(0xFFF87171);
                            err.setTextSize(15);
                            err.setGravity(Gravity.CENTER);
                            err.setPadding(dp(10), dp(50), dp(10), dp(20));
                            list.addView(err);
                            Button retry = new Button(MainActivity.this);
                            retry.setText("Réessayer");
                            retry.setAllCaps(false);
                            retry.setTextColor(C_TEXT);
                            retry.setBackground(rounded(C_BLUE, dp(12), 0));
                            retry.setOnClickListener(new View.OnClickListener() {
                                @Override public void onClick(View v) { loadApps(true); }
                            });
                            LinearLayout wrap = new LinearLayout(MainActivity.this);
                            wrap.setGravity(Gravity.CENTER);
                            wrap.addView(retry);
                            list.addView(wrap);
                        }
                    });
                }
            }
        });
    }

    private List<AppItem> fetchApps() throws Exception {
        List<AppItem> result = new ArrayList<>();
        JSONArray repos = new JSONArray(httpGet(API + "/users/" + GITHUB_USER + "/repos?per_page=100&sort=updated"));
        for (int i = 0; i < repos.length(); i++) {
            JSONObject r = repos.getJSONObject(i);
            if (r.optBoolean("fork", false)) continue;
            String repo = r.getString("name");
            String raw = httpGetOrNull(API + "/repos/" + GITHUB_USER + "/" + repo + "/releases/latest");
            if (raw == null) continue;
            JSONObject rel = new JSONObject(raw);
            JSONArray assets = rel.optJSONArray("assets");
            if (assets == null) continue;

            JSONObject apk = null;
            JSONObject apkFallback = null;
            boolean hasExe = false;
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
                }
            }
            if (apk == null) apk = apkFallback;
            if (apk == null && !hasExe) continue;

            AppItem item = new AppItem();
            item.repo = repo;
            item.name = prettyName(repo);
            item.desc = r.optString("description", "").trim();
            if (item.desc.isEmpty()) item.desc = rel.optString("name", "").trim();
            item.version = cleanVersion(rel.optString("tag_name", ""));
            item.hasWindows = hasExe;
            if (apk != null) {
                item.apkUrl = apk.optString("browser_download_url", "");
                item.apkName = apk.optString("name", "");
                item.apkSize = apk.optLong("size", 0);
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

    // ---------- Affichage ----------

    private void render() {
        list.removeAllViews();
        if (apps.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Aucune application publiée pour le moment.");
            empty.setTextColor(C_MUTED);
            empty.setTextSize(15);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(10), dp(50), dp(10), dp(50));
            list.addView(empty);
            return;
        }
        for (AppItem app : apps) list.addView(buildCard(app));
    }

    private View buildCard(final AppItem app) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(C_CARD, dp(16), C_STROKE));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(12);
        card.setLayoutParams(cardLp);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText(app.name);
        name.setTextColor(C_TEXT);
        name.setTextSize(17);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        titleRow.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!app.version.isEmpty()) {
            TextView ver = new TextView(this);
            ver.setText("v" + app.version);
            ver.setTextColor(0xFFCFE0FF);
            ver.setTextSize(11);
            ver.setBackground(rounded(0x225B8CFF, dp(20), 0x555B8CFF));
            ver.setPadding(dp(8), dp(2), dp(8), dp(2));
            titleRow.addView(ver);
        }
        card.addView(titleRow);

        if (!app.desc.isEmpty()) {
            TextView desc = new TextView(this);
            desc.setText(app.desc);
            desc.setTextColor(C_MUTED);
            desc.setTextSize(13.5f);
            desc.setPadding(0, dp(6), 0, dp(4));
            card.addView(desc);
        }

        TextView meta = new TextView(this);
        StringBuilder mb = new StringBuilder();
        if (app.apkUrl != null) {
            mb.append("Android · APK");
            String sz = fmtSize(app.apkSize);
            if (!sz.isEmpty()) mb.append(" · ").append(sz);
        }
        if (app.hasWindows) {
            if (mb.length() > 0) mb.append("   ·   ");
            mb.append("Windows");
        }
        meta.setText(mb.toString());
        meta.setTextColor(0xFF7F89AD);
        meta.setTextSize(12);
        card.addView(meta);

        app.bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        app.bar.setMax(100);
        app.bar.setVisibility(View.GONE);
        card.addView(app.bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));

        app.status = new TextView(this);
        app.status.setTextColor(C_MUTED);
        app.status.setTextSize(12.5f);
        app.status.setPadding(0, dp(4), 0, 0);
        app.status.setVisibility(View.GONE);
        card.addView(app.status);

        app.btn = new Button(this);
        app.btn.setAllCaps(false);
        app.btn.setTextSize(14.5f);
        app.btn.setTypeface(Typeface.DEFAULT_BOLD);
        app.btn.setPadding(dp(14), dp(8), dp(14), dp(8));
        if (app.apkUrl != null) {
            app.btn.setText("⬇  Installer sur ce téléphone");
            app.btn.setTextColor(Color.WHITE);
            app.btn.setBackground(rounded(C_GREEN, dp(12), 0));
            app.btn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { onInstallClick(app); }
            });
        } else {
            app.btn.setText("Application Windows uniquement");
            app.btn.setTextColor(0xFF7F89AD);
            app.btn.setBackground(rounded(0x18FFFFFF, dp(12), C_STROKE));
            app.btn.setEnabled(false);
        }
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(12);
        card.addView(app.btn, btnLp);

        return card;
    }

    // ---------- Installation ----------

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
        app.btn.setEnabled(false);
        app.btn.setAlpha(0.6f);
        app.bar.setVisibility(View.VISIBLE);
        app.bar.setProgress(0);
        app.status.setVisibility(View.VISIBLE);
        app.status.setText("Téléchargement…");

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
                                    int pct = t > 0 ? (int) Math.min(100, g * 100 / t) : 0;
                                    app.bar.setProgress(pct);
                                    String s = "Téléchargement… " + pct + " %";
                                    if (t > 0) s += "  (" + fmtSize(g) + " / " + fmtSize(t) + ")";
                                    app.status.setText(s);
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
                            app.bar.setProgress(100);
                            app.status.setText("Ouverture de l'installateur…");
                            busy = false;
                            app.btn.setEnabled(true);
                            app.btn.setAlpha(1f);
                            launchInstaller(ok);
                        }
                    });
                } catch (final Exception e) {
                    if (fos != null) try { fos.close(); } catch (Exception ignored) {}
                    if (in != null) try { in.close(); } catch (Exception ignored) {}
                    ui.post(new Runnable() {
                        @Override public void run() {
                            busy = false;
                            app.btn.setEnabled(true);
                            app.btn.setAlpha(1f);
                            app.bar.setVisibility(View.GONE);
                            app.status.setTextColor(0xFFF87171);
                            app.status.setText("Erreur : " + e.getMessage());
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
