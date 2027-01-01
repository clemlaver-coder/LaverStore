package com.clemlaver.laverstore;

import android.content.Context;
import android.content.pm.PackageInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Petites requêtes GitHub sans interface : liste des versions publiées (pour les
 * vérifications en arrière-plan) et version de Laver Store lui-même.
 */
public final class Store {

    public static final String GITHUB_USER = "clemlaver-coder";
    public static final String SELF_REPO = "LaverStore";
    private static final String API = "https://api.github.com";
    private static final String UA = "LaverStore/1.0";

    private Store() {}

    /** Version publiée d'une application (sans captures ni README). */
    public static class Upd {
        public String repo = "", name = "", version = "";
        public boolean hasApk = false;
    }

    /** Dernière version publiée de Laver Store. */
    public static class Self {
        public String version = "", apkUrl = "", apkName = "";
        public long apkSize = 0;
        public boolean hasApk = false;
    }

    public static List<Upd> list() throws Exception {
        List<Upd> out = new ArrayList<>();
        JSONArray repos = new JSONArray(httpGet(API + "/users/" + GITHUB_USER + "/repos?per_page=100&sort=updated"));
        for (int i = 0; i < repos.length(); i++) {
            JSONObject r = repos.getJSONObject(i);
            if (r.optBoolean("fork", false)) continue;
            String repo = r.getString("name");
            if (repo.equalsIgnoreCase(SELF_REPO)) continue;
            String relRaw = httpGetOrNull(API + "/repos/" + GITHUB_USER + "/" + repo + "/releases/latest");
            if (relRaw == null) continue;
            JSONObject rel = new JSONObject(relRaw);
            JSONArray assets = rel.optJSONArray("assets");
            if (assets == null) continue;
            boolean apk = false, exe = false;
            for (int j = 0; j < assets.length(); j++) {
                String an = assets.getJSONObject(j).optString("name", "").toLowerCase(Locale.ROOT);
                if (an.endsWith(".apk")) apk = true;
                else if (an.endsWith(".exe")) exe = true;
            }
            if (!apk && !exe) continue;
            Upd u = new Upd();
            u.repo = repo;
            u.name = prettyName(repo);
            u.version = cleanVersion(rel.optString("tag_name", ""));
            u.hasApk = apk;
            out.add(u);
        }
        return out;
    }

    public static Self self() {
        Self s = new Self();
        try {
            String raw = httpGetOrNull(API + "/repos/" + GITHUB_USER + "/" + SELF_REPO + "/releases/latest");
            if (raw == null) return s;
            JSONObject rel = new JSONObject(raw);
            s.version = cleanVersion(rel.optString("tag_name", ""));
            JSONArray assets = rel.optJSONArray("assets");
            if (assets == null) return s;
            JSONObject pick = null, fallback = null;
            for (int j = 0; j < assets.length(); j++) {
                JSONObject a = assets.getJSONObject(j);
                String an = a.optString("name", "").toLowerCase(Locale.ROOT);
                if (!an.endsWith(".apk")) continue;
                if (an.contains("debug")) {
                    if (fallback == null) fallback = a;
                } else if (pick == null) {
                    pick = a;
                }
            }
            if (pick == null) pick = fallback;
            if (pick != null) {
                s.apkUrl = pick.optString("browser_download_url", "");
                s.apkName = pick.optString("name", "");
                s.apkSize = pick.optLong("size", 0);
                s.hasApk = !s.apkUrl.isEmpty();
            }
        } catch (Exception ignored) {}
        return s;
    }

    public static String ownVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName == null ? "" : pi.versionName;
        } catch (Exception e) {
            return "";
        }
    }

    public static String httpGet(String url) throws Exception {
        String s = httpGetOrNull(url);
        if (s == null) throw new IOException("réponse vide de GitHub");
        return s;
    }

    public static String httpGetOrNull(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            int code = c.getResponseCode();
            if (code != 200) return null;
            InputStream in = c.getInputStream();
            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            char[] buf = new char[8192];
            int n;
            while ((n = br.read(buf)) > 0) sb.append(buf, 0, n);
            br.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    public static String cleanVersion(String tag) {
        tag = tag == null ? "" : tag.trim();
        for (int i = 0; i < tag.length(); i++) {
            char c = tag.charAt(i);
            if (c >= '0' && c <= '9') return tag.substring(i);
        }
        if (tag.startsWith("v") || tag.startsWith("V")) return tag.substring(1);
        return tag;
    }

    public static String prettyName(String repo) {
        String[] parts = repo.split("[-_.]");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1).toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }

    /** Compare deux numéros de version (« 1.6 » et « 1.6.0 » sont égaux). */
    public static int compareVersions(String a, String b) {
        int[] x = nums(a), y = nums(b);
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int va = i < x.length ? x[i] : 0;
            int vb = i < y.length ? y[i] : 0;
            if (va != vb) return va < vb ? -1 : 1;
        }
        return 0;
    }

    private static int[] nums(String v) {
        List<Integer> out = new ArrayList<>();
        if (v == null) return new int[0];
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c >= '0' && c <= '9') {
                cur.append(c);
                if (cur.length() > 8) cur.setLength(8);
            } else if (cur.length() > 0) {
                out.add(Integer.parseInt(cur.toString()));
                cur.setLength(0);
            }
        }
        if (cur.length() > 0) out.add(Integer.parseInt(cur.toString()));
        int[] arr = new int[out.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = out.get(i);
        return arr;
    }
}
