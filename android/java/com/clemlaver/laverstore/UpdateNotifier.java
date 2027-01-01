package com.clemlaver.laverstore;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

/** Prévient l'utilisateur quand une application installée a une nouvelle version. */
public final class UpdateNotifier {

    public static final String CHANNEL = "mises-a-jour";
    public static final String PREFS = "laverstore";
    private static final int NOTIF_ID = 1001;

    private UpdateNotifier() {}

    public static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Mises à jour",
                    NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("Nouvelles versions des applications installées");
            nm.createNotificationChannel(ch);
        } catch (Exception ignored) {}
    }

    public static boolean canNotify(Context ctx) {
        if (Build.VERSION.SDK_INT >= 33) {
            return ctx.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    /**
     * Compare les applications installées aux dernières versions publiées et pose
     * une notification pour chaque nouvelle mise à jour (une seule fois par version).
     */
    public static void check(Context ctx, List<Store.Upd> apps, Store.Self self) {
        if (ctx == null) return;
        if (!canNotify(ctx)) return;
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<Installed.Entry> installed = Installed.scan(ctx);
        List<String> lines = new ArrayList<>();
        SharedPreferences.Editor ed = prefs.edit();
        boolean changed = false;

        if (apps != null) {
            for (Store.Upd a : apps) {
                if (!a.hasApk || a.version.isEmpty()) continue;
                Installed.Entry e = Installed.find(a.repo, a.name, installed);
                if (e == null) continue;
                if (Store.compareVersions(e.versionName, a.version) < 0) {
                    String key = "notified_" + a.repo;
                    if (!a.version.equals(prefs.getString(key, ""))) {
                        lines.add(a.name + " : v" + e.versionName + " → v" + a.version);
                        ed.putString(key, a.version);
                        changed = true;
                    }
                }
            }
        }
        if (self != null && self.hasApk && !self.version.isEmpty()) {
            String own = Store.ownVersion(ctx);
            if (!own.isEmpty() && Store.compareVersions(own, self.version) < 0
                    && !self.version.equals(prefs.getString("notified_self", ""))) {
                lines.add("Laver Store : v" + own + " → v" + self.version + " (mise à jour automatique)");
                ed.putString("notified_self", self.version);
                changed = true;
            }
        }
        if (changed) ed.apply();
        if (lines.isEmpty()) return;

        ensureChannel(ctx);
        Intent open = new Intent(ctx, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, NOTIF_ID, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String title = lines.size() == 1 ? "Mise à jour disponible" : lines.size() + " mises à jour disponibles";
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) big.append('\n');
            big.append("• ").append(lines.get(i));
        }
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(ctx, CHANNEL);
        else b = new Notification.Builder(ctx);
        b.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(title)
                .setContentText(lines.get(0))
                .setStyle(new Notification.BigTextStyle().bigText(big.toString()))
                .setAutoCancel(true)
                .setContentIntent(pi);
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, b.build());
        } catch (Exception ignored) {}
    }
}
