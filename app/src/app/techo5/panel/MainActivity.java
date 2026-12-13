package app.techo5.panel;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.view.Display;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * Asks for the microphone once and starts the service, then shows echod's screen: the canvas the
 * service keeps, scaled to fill the display, with touches sent back. The screen is held in landscape
 * or in portrait, whichever way the tablet was last stood upright (Standing).
 */
public class MainActivity extends Activity implements ScreenLink.Viewer {
    private static final String TAG = "techo5-panel";
    private static final int ASK_MIC = 1;
    private static final int ASK_BLE = 2;
    private static final int ASK_CAMERA = 3;
    // HomeGuard answers a microphone prompt only this soon after this screen asked for one.
    private static final long ASK_WINDOW_MS = 30_000;
    // How long wakeScreen holds the screen on by itself, until the panel in front keeps it on; also how
    // long the panel turns the screen on as it comes forward, after a start that asked it to.
    private static final long WAKE_MS = 5_000;
    // The extra on wakeScreen's start: only that start turns a sleeping screen on.
    private static final String EXTRA_WAKE = "app.techo5.panel.WAKE";
    private static volatile long askedForMicAt;
    private static volatile MainActivity foreground;
    private static volatile boolean bleOn;
    private static volatile boolean askedForBle;
    private static volatile boolean cameraOn;
    private static volatile boolean cameraPrompted;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Handler touches;
    private PanelView view;
    private TextView text;
    private boolean permissionPending;
    private BroadcastReceiver unlockWait;

    // Which way the tablet stands (Standing): the tilt is watched only while the panel is in front, and
    // the last reading is kept for the look that follows a tablet set down and left still. Both null
    // while the user's storage is locked, where the choice is kept: the manifest's landscape until then.
    private Standing standing;
    private OrientationEventListener tilt;
    private int lastTilt = OrientationEventListener.ORIENTATION_UNKNOWN;

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Over the lock screen. The screen is turned on as the panel comes to the front only when the
        // start asked for it (wakeScreen: a light coming on, as for somebody near, on a tablet Android
        // has put to sleep); every other start (boot, an update, the home guard, the microphone asked
        // for again) leaves a sleeping screen dark. Android 8.0 and older have the window flags only.
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(false);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        }
        turnScreenOnIfAsked(getIntent());

        HandlerThread t = new HandlerThread("touch");
        t.start();
        touches = new Handler(t.getLooper());

        // Fire OS 6 starts the home app before the user's storage is unlocked, and finishes booting only
        // when a home app runs then (directBootAware in the manifest). Nothing of the app's own files is
        // touched until it is unlocked: a blank screen meanwhile, then the activity starts over.
        if (!Compat.unlocked(this)) {
            setContentView(new View(this));
            waitForUnlock();
            return;
        }

        // The way the tablet was last stood, before anything is drawn: landscape (the manifest's) for a
        // new install and every install from before the panel could turn.
        standing = new Standing(ScreenLink.portrait(this));
        hold(standing.portrait());
        tilt = new OrientationEventListener(this) {
            @Override
            public void onOrientationChanged(int degrees) {
                lastTilt = degrees;
                tilted();
            }
        };

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            text = new TextView(this);
            text.setPadding(48, 48, 48, 48);
            text.setTextSize(20);
            text.setText("TECHO5 Panel needs the microphone.");
            setContentView(text);
            askForMic();
            return;
        }
        start();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        turnScreenOnIfAsked(intent);
    }

    private final Runnable screenOnOff = new Runnable() {
        @Override
        public void run() {
            turnScreenOn(false);
        }
    };

    /**
     * The screen turned on as the panel comes forward, for a start that asked (wakeScreen's extra), for
     * WAKE_MS: long enough to come to the front, and not so long that a later return to the front (the
     * home guard's, overnight) lights the screen too.
     */
    private void turnScreenOnIfAsked(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_WAKE, false)) return;
        intent.removeExtra(EXTRA_WAKE);
        turnScreenOn(true);
        ui.removeCallbacks(screenOnOff);
        ui.postDelayed(screenOnOff, WAKE_MS);
    }

    @SuppressWarnings("deprecation")
    private void turnScreenOn(boolean on) {
        if (Build.VERSION.SDK_INT >= 27) {
            setTurnScreenOn(on);
        } else if (on) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
    }

    /**
     * Turns the screen on if Android has put it to sleep, and brings the panel to the front: for a
     * backlight rising from off (ScreenLink), as echod's screen does when somebody comes near. This
     * start alone asks the panel to turn the screen on as it comes forward (EXTRA_WAKE,
     * setTurnScreenOn), and a moment's bright wake lock does it where that alone does not (Fire OS 7);
     * once the panel is in front its own keep-screen-on holds it, as the backlight says. A service may
     * start the panel from the background because HomeGuard, an accessibility service, is bound, or
     * the app may show over others (SYSTEM_ALERT_WINDOW, docs/install.md). Nothing when the screen is
     * on. On Android 14 and later the wake lock wakes the screen only with TURN_SCREEN_ON, declared in
     * the manifest.
     */
    @SuppressWarnings("deprecation")
    static void wakeScreen(Context ctx) {
        PowerManager pm = ctx.getSystemService(PowerManager.class);
        if (pm == null || pm.isInteractive()) return;
        Log.i(TAG, "the screen is asleep: waking it");
        try {
            ctx.startActivity(new Intent(ctx, MainActivity.class).putExtra(EXTRA_WAKE, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        } catch (RuntimeException e) {
            Log.w(TAG, "bringing the panel forward: " + e.getMessage());
        }
        try {
            pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP
                    | PowerManager.ON_AFTER_RELEASE, "techo5:wake").acquire(WAKE_MS);
        } catch (RuntimeException e) {
            Log.w(TAG, "waking the screen: " + e.getMessage());
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        permissionPending = false;
        if (code == ASK_BLE) {
            if (results.length == 0) { askForCameraIfNeeded(); return; }
            for (int result : results) if (result != PackageManager.PERMISSION_GRANTED) {
                askForCameraIfNeeded();
                return;
            }
            askedForBle = false;
            askForBleIfNeeded();
            askForCameraIfNeeded();
            return;
        }
        if (code == ASK_CAMERA) {
            // Declining camera access leaves voice available. Toggling Camera streaming off and on
            // allows another request, without pestering the user on every screen resume.
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED)
                Compat.startService(this, new Intent(this, PanelService.class));
            askForBleIfNeeded();
            return;
        }
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            if (view != null) return; // asked again while running: the service picks the microphone back up
            start();
        } else if (text != null) {
            text.setText("Without the microphone there is no wake word. Allow it in Settings > Apps.");
        }
    }

    private void askForMic() {
        if (permissionPending) return;
        permissionPending = true;
        askedForMicAt = android.os.SystemClock.elapsedRealtime();
        requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, ASK_MIC);
    }

    /** Permission requests follow the proxy switch, which is off by default. */
    static void bleSwitch(boolean on) {
        bleOn = on;
        if (!on) askedForBle = false;
        MainActivity activity = foreground;
        if (activity != null) activity.runOnUiThread(new Runnable() {
            @Override public void run() { activity.askForBleIfNeeded(); }
        });
    }

    private void askForBleIfNeeded() {
        if (!bleOn || view == null || askedForBle || permissionPending) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            askedForBle = true;
            permissionPending = true;
            requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION}, ASK_BLE);
        } else if (android.os.Build.VERSION.SDK_INT >= 31 &&
                (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED ||
                 checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)) {
            askedForBle = true;
            permissionPending = true;
            requestPermissions(new String[] {Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT}, ASK_BLE);
        }
    }

    /** Called by the same-UID control line when Camera streaming is switched on or off. */
    static void cameraSwitch(boolean on) {
        cameraOn = on;
        if (!on) cameraPrompted = false;
        MainActivity activity = foreground;
        if (activity != null) activity.runOnUiThread(new Runnable() {
            @Override public void run() { activity.askForCameraIfNeeded(); }
        });
    }

    private void askForCameraIfNeeded() {
        if (!cameraOn || cameraPrompted || permissionPending || view == null ||
                checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) return;
        cameraPrompted = true;
        permissionPending = true;
        requestPermissions(new String[] {Manifest.permission.CAMERA}, ASK_CAMERA);
    }
    /** Whether this screen asked for the microphone in the last half minute, so a prompt now is its own. */
    static boolean justAskedForMic() {
        long at = askedForMicAt;
        return at != 0 && android.os.SystemClock.elapsedRealtime() - at < ASK_WINDOW_MS;
    }

    private void start() {
        Compat.startService(this, new Intent(this, PanelService.class));
        view = new PanelView(this);
        setContentView(view);
        fullScreen();
        askForCameraIfNeeded();
        askForBleIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = this;
        // The microphone can be taken back while the app runs (Fire OS does, see HomeGuard): ask again.
        if (view != null && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askForMic();
        }
        fullScreen();
        if (view != null) {
            ScreenLink.setViewer(this);
            // Started again from the front, so the service may keep the microphone (see PanelService).
            Compat.startService(this, new Intent(this, PanelService.class));
            askForCameraIfNeeded();
            askForBleIfNeeded();
        }
        // The tilt, while the panel is in front. A tablet with no accelerometer has none, and stays as
        // it is. A count from before the panel left the front is not carried on: the time away is not
        // time the tablet is known to have stood that way.
        if (tilt != null) {
            standing.reset();
            lastTilt = OrientationEventListener.ORIENTATION_UNKNOWN;
            if (tilt.canDetectOrientation()) tilt.enable();
        }
    }

    @Override
    protected void onPause() {
        if (foreground == this) foreground = null;
        ScreenLink.setViewer(null);
        if (tilt != null) {
            tilt.disable();
            ui.removeCallbacks(tiltAgain);
            standing.reset();
        }
        super.onPause();
    }

    /** Holds the screen the way the tablet stands, either way up of it. */
    private void hold(boolean portrait) {
        setRequestedOrientation(portrait ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    /** Whether the tablet's natural way up is portrait: what the tilt's degrees are counted from. */
    @SuppressWarnings("deprecation")
    private boolean naturalPortrait() {
        Display d = getWindowManager().getDefaultDisplay();
        Point p = new Point();
        d.getRealSize(p);
        int r = d.getRotation();
        boolean turned = r == Surface.ROTATION_90 || r == Surface.ROTATION_270;
        return turned ? p.x > p.y : p.y > p.x;
    }

    private final Runnable tiltAgain = new Runnable() {
        @Override
        public void run() {
            tilted();
        }
    };

    /**
     * A tilt reading, or the look after one: when the tablet has stood upright the other way long enough
     * (Standing) the screen turns with it, the choice is remembered, and echod is told the new canvas
     * (ScreenLink.turned). The tilt is only reported as it changes, so while a turn is pending the last
     * reading is looked at again when its time is up.
     */
    private void tilted() {
        long now = android.os.SystemClock.elapsedRealtime();
        ui.removeCallbacks(tiltAgain);
        if (standing.reading(lastTilt, naturalPortrait(), now)) {
            boolean portrait = standing.portrait();
            ScreenLink.turned(this, portrait);
            hold(portrait);
            if (view != null) view.invalidate();
            return;
        }
        long wait = standing.turnsIn(now);
        if (wait >= 0) ui.postDelayed(tiltAgain, wait);
    }

    private void waitForUnlock() {
        unlockWait = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                startOver();
            }
        };
        registerReceiver(unlockWait, new IntentFilter(Intent.ACTION_USER_UNLOCKED));
        // Unlocked between the look and the receiver: that broadcast has gone already.
        if (Compat.unlocked(this)) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    startOver();
                }
            });
        }
    }

    private void startOver() {
        if (unlockWait == null) return;
        unregisterReceiver(unlockWait);
        unlockWait = null;
        recreate();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(screenOnOff);
        ui.removeCallbacks(tiltAgain);
        if (unlockWait != null) {
            unregisterReceiver(unlockWait);
            unlockWait = null;
        }
        touches.getLooper().quitSafely();
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private void fullScreen() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void frameChanged() {
        PanelView v = view;
        if (v != null) v.postInvalidate();
    }

    @Override
    public void backlight(final int level) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                if (level == 0) {
                    // An app cannot switch the panel off; black and dimmed is its off, and letting go of
                    // keep-screen-on lets Android sleep it.
                    lp.screenBrightness = 0f;
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                } else {
                    lp.screenBrightness = Math.max(level, 1) / 255f;
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
                getWindow().setAttributes(lp);
                if (view != null) {
                    view.dark = level == 0;
                    view.invalidate();
                }
            }
        });
    }

    /** Draws the canvas scaled to fill the view and maps touches back to canvas pixels. */
    private final class PanelView extends View {
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Rect dst = new Rect();
        boolean dark;

        PanelView(Context ctx) {
            super(ctx);
            setBackgroundColor(Color.BLACK);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (dark) {
                c.drawColor(Color.BLACK);
                return;
            }
            dst.set(0, 0, getWidth(), getHeight());
            synchronized (ScreenLink.lock()) {
                Bitmap b = ScreenLink.canvas();
                if (b != null) c.drawBitmap(b, null, dst, paint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            Bitmap b = ScreenLink.canvas();
            if (b == null || getWidth() == 0 || getHeight() == 0) return true;
            final float sx = (float) b.getWidth() / getWidth(), sy = (float) b.getHeight() / getHeight();
            int action = e.getActionMasked();
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_POINTER_DOWN:
                    send(0, e, e.getActionIndex(), sx, sy);
                    break;
                case MotionEvent.ACTION_MOVE:
                    for (int i = 0; i < e.getPointerCount(); i++) send(1, e, i, sx, sy);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_POINTER_UP:
                    send(2, e, e.getActionIndex(), sx, sy);
                    break;
                case MotionEvent.ACTION_CANCEL:
                    for (int i = 0; i < e.getPointerCount(); i++) send(2, e, i, sx, sy);
                    break;
                default:
                    break;
            }
            return true;
        }

        private void send(final int action, MotionEvent e, int index, float sx, float sy) {
            final int id = Math.min(e.getPointerId(index), 9);
            final int x = Math.round(e.getX(index) * sx), y = Math.round(e.getY(index) * sy);
            touches.post(new Runnable() {
                @Override
                public void run() {
                    ScreenLink.touch(action, id, x, y);
                }
            });
        }
    }
}
