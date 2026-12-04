package app.techo5.panel;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.UserManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * What Android 7.1 (API 25, Fire OS 6 on the Echo Show 5) lacks of what the app uses: foreground
 * service starts, notification channels and java.nio.file arrived with Android 8.0. Everything else
 * calls these instead, and on Android 8.0 and later they do what the app always did.
 */
final class Compat {
    private Compat() {
    }

    /** Starts PanelService: as a foreground service from Android 8.0, before that as any service. */
    static void startService(Context ctx, Intent service) {
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.startForegroundService(service);
        } else {
            ctx.startService(service);
        }
    }

    /** A notification builder on the channel, which Android 8.0 and later require and before it do not have. */
    static Notification.Builder notification(Context ctx, String channel, String name) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(channel, name, NotificationManager.IMPORTANCE_LOW));
            return new Notification.Builder(ctx, channel);
        }
        return legacyBuilder(ctx);
    }

    @SuppressWarnings("deprecation")
    private static Notification.Builder legacyBuilder(Context ctx) {
        return new Notification.Builder(ctx).setPriority(Notification.PRIORITY_LOW);
    }

    /** Whether the user's storage is unlocked. Fire OS 6 starts the home app before it is (direct boot). */
    static boolean unlocked(Context ctx) {
        return ctx.getSystemService(UserManager.class).isUserUnlocked();
    }

    /** A small file whole (java.nio.file.Files.readAllBytes is Android 8.0's). */
    static byte[] readAll(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
