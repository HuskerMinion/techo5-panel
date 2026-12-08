package app.techo5.panel;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;

/**
 * The installer's answer to an update Updater committed: on Androids that want it confirmed, the
 * prompt is brought up (HomeGuard presses it); anything else is logged, and a failure is told to echod
 * ("update failed <status> <message>", ControlLink). A successful update replaces this process, and
 * BootReceiver starts the new one.
 */
public class UpdateReceiver extends BroadcastReceiver {
    private static final String TAG = "techo5-panel";

    @Override
    public void onReceive(Context ctx, Intent i) {
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        int sessionId = i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (Updater.isStaleSession(sessionId)) {
                Log.i(TAG, "updates: ignoring confirm prompt for older session " + sessionId);
                return;
            }
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm == null) {
                Log.w(TAG, "updates: confirm prompt had no intent; clearing pending state");
                Updater.settled(sessionId);
                abandon(ctx, sessionId);
                return;
            }
            // The prompt this brings up is the committed update's, however long after the commit.
            Updater.promptComing(sessionId);
            try {
                ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException e) {
                Log.w(TAG, "updates: could not open confirm prompt: " + e.getMessage());
                Updater.settled(sessionId);
                abandon(ctx, sessionId);
            }
            return;
        }
        String message = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        if (status != PackageInstaller.STATUS_SUCCESS && Updater.isStaleSession(sessionId)) {
            Log.i(TAG, "updates: ignoring install status " + status + " for older session " + sessionId
                    + (message == null ? "" : " " + message));
            return;
        }
        // Installed (this process is about to be replaced), failed or turned down: settled either way.
        Updater.settled(sessionId);
        Log.i(TAG, "updates: install status " + status + (message == null ? "" : " " + message));
        if (status != PackageInstaller.STATUS_SUCCESS) {
            // Said to echod, which shows it on the Updates row and tells Home Assistant: without it a
            // refused update (Meta's app verifier on a Portal, Play Protect) just never arrives. One
            // line, whatever the message holds.
            String said = message == null ? "" : message.replaceAll("\\s+", " ").trim();
            ControlLink.tell(("update failed " + status + " " + said).trim());
        }
    }

    private static void abandon(Context ctx, int sessionId) {
        if (sessionId == -1) return;
        try {
            ctx.getPackageManager().getPackageInstaller().abandonSession(sessionId);
        } catch (RuntimeException ignored) {
        }
    }
}
