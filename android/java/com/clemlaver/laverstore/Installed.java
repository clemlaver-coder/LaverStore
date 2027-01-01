package com.clemlaver.laverstore;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Détecte les applications de Laver Store déjà installées sur l'appareil. */
public final class Installed {

    private Installed() {}

    public static class Entry {
        public String pkg = "", label = "", normLabel = "", normPkg = "", versionName = "";
    }

    /** Liste les applications installées (sauf Laver Store lui-même). */
    public static List<Entry> scan(Context ctx) {
        List<Entry> out = new ArrayList<>();
        String self = ctx.getPackageName();
        try {
            PackageManager pm = ctx.getPackageManager();
            List<PackageInfo> pkgs = pm.getInstalledPackages(0);
            for (PackageInfo pi : pkgs) {
                if (pi == null || pi.packageName == null || pi.packageName.equals(self)) continue;
                Entry e = new Entry();
                e.pkg = pi.packageName;
                ApplicationInfo ai = pi.applicationInfo;
                CharSequence cs = ai != null ? pm.getApplicationLabel(ai) : null;
                e.label = cs == null ? "" : cs.toString();
                e.normLabel = norm(e.label);
                e.normPkg = norm(pi.packageName);
                e.versionName = pi.versionName == null ? "" : pi.versionName;
                out.add(e);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** Retrouve l'application installée qui correspond à un dépôt GitHub. */
    public static Entry find(String repo, String name, List<Entry> installed) {
        if (installed == null || installed.isEmpty()) return null;
        String repoNorm = norm(repo);
        String nameNorm = norm(name);
        // 1. Même nom affiché (ex. « Mes Instants »).
        for (Entry e : installed) {
            if (!e.normLabel.isEmpty() && (e.normLabel.equals(nameNorm) || e.normLabel.equals(repoNorm))) return e;
        }
        // 2. Le nom du paquet contient le nom du dépôt (ex. com.clemlaver.mesinstants).
        for (Entry e : installed) {
            if (repoNorm.length() >= 4 && e.normPkg.contains(repoNorm)) return e;
            if (nameNorm.length() >= 4 && e.normPkg.contains(nameNorm)) return e;
        }
        // 3. Dernière partie du nom du paquet (ex. com.exemple.mesinstants).
        String repoFlat = flat(repo);
        String nameFlat = flat(name);
        for (Entry e : installed) {
            int dot = e.pkg.lastIndexOf('.');
            String last = (dot >= 0 ? e.pkg.substring(dot + 1) : e.pkg).toLowerCase(Locale.ROOT);
            if (repoFlat.length() >= 4 && (repoFlat.equals(last) || repoFlat.startsWith(last))) return e;
            if (nameFlat.length() >= 4 && nameFlat.equals(last)) return e;
        }
        return null;
    }

    private static String flat(String s) {
        if (s == null) return "";
        String low = s.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < low.length(); i++) {
            char c = low.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) sb.append(c);
        }
        return sb.toString();
    }

    static String norm(String s) {
        if (s == null) return "";
        String d = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("[\\p{M}]", "");
        return flat(d);
    }

    /** Ouvre une application installée. */
    public static boolean launch(Context ctx, String pkg) {
        try {
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
