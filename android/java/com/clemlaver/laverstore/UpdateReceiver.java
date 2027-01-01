package com.clemlaver.laverstore;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.List;

/** Vérification des mises à jour en arrière-plan : toutes les 6 heures et au démarrage. */
public class UpdateReceiver extends BroadcastReceiver {

    public static final String ACTION_CHECK = "com.clemlaver.laverstore.CHECK_UPDATES";
    private static final long INTERVAL = 6L * 3600L * 1000L;

    /** Programme la vérification périodique. */
    public static void schedule(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(ctx, UpdateReceiver.class);
            i.setAction(ACTION_CHECK);
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 7, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setInexactRepeating(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + INTERVAL, INTERVAL, pi);
        } catch (Exception ignored) {}
    }

    @Override
    public void onReceive(final Context context, Intent intent) {
        if (intent != null && Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            schedule(context);
            return;
        }
        UpdateNotifier.ensureChannel(context);
        if (!UpdateNotifier.canNotify(context)) return;
        final Context app = context.getApplicationContext();
        final PendingResult pr = goAsync();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    List<Store.Upd> apps = null;
                    try {
                        apps = Store.list();
                    } catch (Exception ignored) {}
                    Store.Self self = Store.self();
                    UpdateNotifier.check(app, apps, self);
                } finally {
                    pr.finish();
                }
            }
        }).start();
    }
}
