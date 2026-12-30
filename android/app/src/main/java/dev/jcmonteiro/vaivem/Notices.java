package dev.jcmonteiro.vaivem;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.webkit.MimeTypeMap;

final class Notices {
    static final int ONGOING = 1;

    static NotificationManager manager(Context c) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel("sync", "Conexão com o Mac", NotificationManager.IMPORTANCE_MIN));
        m.createNotificationChannel(new NotificationChannel("in", "Coisas recebidas", NotificationManager.IMPORTANCE_HIGH));
        return m;
    }

    static Notification ongoing(Context c, String text) {
        manager(c);
        return new Notification.Builder(c, "sync").setSmallIcon(R.drawable.ic_stat).setContentTitle("Vaivém")
                .setContentText(text).setContentIntent(open(c, 0, new Intent(c, MainActivity.class))).setOngoing(true).build();
    }

    private static PendingIntent open(Context c, int code, Intent i) {
        return PendingIntent.getActivity(c, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static Intent view(String uri, String name) {
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.ROOT);
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), mime == null ? "*/*" : mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** Carries only the id: a long text does not fit in an Intent. */
    static Intent copy(Context c, String id) {
        return new Intent(c, CopyActivity.class).putExtra("id", id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static void show(Context c, int id, String title, String body, Intent tap) {
        Notification.Builder b = new Notification.Builder(c, "in").setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title).setContentText(body).setAutoCancel(true);
        NotificationManager m = manager(c);
        if (tap != null) {
            tap.setIdentifier("n" + id); // keeps each notification's extras apart
            b.setContentIntent(open(c, id, tap));
        }
        m.notify(id, b.build());
    }
}
