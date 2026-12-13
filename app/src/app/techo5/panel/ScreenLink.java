package app.techo5.panel;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.util.Log;
import android.view.Display;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/**
 * echod's screen: the canvas it draws, kept here in the service so frames land while no activity is
 * up, and the way back for touches. One abstract socket, "techo5.screen"; see docs/screen-protocol.md.
 */
final class ScreenLink {
    private static final String TAG = "techo5-panel";

    /** What draws the canvas: the activity, while it is up. */
    interface Viewer {
        void frameChanged();

        void backlight(int level);
    }

    // Where the way the tablet stands is remembered (Standing): one small preferences file, written only
    // when the tablet is turned.
    private static final String PREFS = "screen";
    private static final String PREF_PORTRAIT = "portrait";

    private static final Object lock = new Object();
    private static Bitmap canvas;
    // Whether the canvas holds a whole frame of the connection there is: false from a turn until the
    // first frame of the next connection has landed. Until then nothing is drawn (black) and no touch
    // is sent: the old picture is the other shape, and the new canvas is still empty.
    private static boolean whole;
    private static Viewer viewer;
    private static OutputStream out;
    // The connection there is, to end it from the side when the tablet is turned.
    private static LocalSocket live;
    // Which way the tablet stands, once read from the preferences (null before).
    private static Boolean portrait;
    private static int backlight = 255;

    private ScreenLink() {
    }

    static void setViewer(Viewer v) {
        int level;
        synchronized (lock) {
            viewer = v;
            level = backlight;
        }
        if (v != null) {
            v.backlight(level);
            v.frameChanged();
        }
    }

    /**
     * The canvas, or null before echod has drawn anything and from a turn until the first frame for the
     * new shape has come. Callers draw it while holding lock().
     */
    static Bitmap canvas() {
        synchronized (lock) {
            return whole ? canvas : null;
        }
    }

    /**
     * Whether the tablet stands in portrait: the remembered choice, landscape until it is first turned.
     * Read only once the user's storage is unlocked (the preferences are in it).
     */
    static boolean portrait(Context ctx) {
        synchronized (lock) {
            if (portrait == null) {
                portrait = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .getBoolean(PREF_PORTRAIT, false);
            }
            return portrait;
        }
    }

    /**
     * The tablet was turned: the choice is remembered, and the connection is ended so that echod, which
     * connects again by itself, is told the canvas of the new shape in the next hello (see
     * docs/screen-protocol.md). The picture there was is the old shape: it is not drawn again.
     */
    static void turned(Context ctx, boolean nowPortrait) {
        LocalSocket c;
        synchronized (lock) {
            if (portrait != null && portrait == nowPortrait) return;
            portrait = nowPortrait;
            whole = false;
            out = null;
            c = live;
            live = null;
        }
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(PREF_PORTRAIT, nowPortrait).apply();
        Log.i(TAG, "the tablet was turned to " + (nowPortrait ? "portrait" : "landscape"));
        if (c != null) {
            try {
                // Shut down first: a close alone does not always wake a thread blocked in read.
                c.shutdownInput();
                c.shutdownOutput();
            } catch (IOException ignored) {
                // closed already
            }
            try {
                c.close();
            } catch (IOException ignored) {
                // closed already
            }
        }
    }

    static Object lock() {
        return lock;
    }

    /** One touch record. Called off the UI thread. */
    static void touch(int action, int pointer, int x, int y) {
        OutputStream o;
        Bitmap c;
        synchronized (lock) {
            o = out;
            c = whole ? canvas : null;
        }
        if (o == null || c == null) return;
        x = Math.max(0, Math.min(x, c.getWidth() - 1));
        y = Math.max(0, Math.min(y, c.getHeight() - 1));
        byte[] b = {'T', (byte) action, (byte) pointer, (byte) x, (byte) (x >> 8), (byte) y, (byte) (y >> 8)};
        try {
            synchronized (o) {
                o.write(b);
            }
        } catch (IOException e) {
            Log.w(TAG, "touch: " + e.getMessage());
        }
    }

    /**
     * Serves echod one connection at a time, for as long as the service runs: once it stops, its socket
     * is closed and accept fails, and the loop ends rather than spinning on it.
     */
    static void serve(PanelService svc, LocalServerSocket server) {
        while (!svc.stopping()) {
            LocalSocket conn;
            try {
                conn = server.accept();
            } catch (IOException e) {
                if (svc.stopping()) return;
                Log.w(TAG, "screen socket: " + e.getMessage());
                if (!pause()) return;
                continue;
            }
            try (LocalSocket c = conn) {
                if (!LocalPeer.isOwn(c, "techo5.screen")) continue;
                Log.i(TAG, "echod connected to the screen");
                run(svc, c);
            } catch (IOException e) {
                Log.w(TAG, "screen connection ended: " + e.getMessage());
            } finally {
                synchronized (lock) {
                    out = null;
                    if (live == conn) live = null;
                }
            }
        }
    }

    /**
     * A second between tries at a socket that failed for a reason of its own, so it is not a busy loop.
     * False when the thread was interrupted: the flag stays set, so every sleep after it would return at
     * once, and the caller's loop ends instead.
     */
    static boolean pause() {
        try {
            Thread.sleep(1000);
            return true;
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void run(Context ctx, LocalSocket conn) throws IOException {
        // The way the tablet stands is read with the connection made the live one, in one step: a turn
        // after it ends this connection, and a turn before it is what the hello says.
        boolean tall = portrait(ctx);
        synchronized (lock) {
            tall = portrait;
            live = conn;
        }
        int[] size = canvasSize(ctx, tall);
        int w = size[0], h = size[1];
        int dpi = ctx.getResources().getDisplayMetrics().densityDpi;

        OutputStream o = conn.getOutputStream();
        byte[] hello = {'T', '5', 'P', '1', (byte) w, (byte) (w >> 8), (byte) h, (byte) (h >> 8),
                (byte) dpi, (byte) (dpi >> 8), 0, 0};
        o.write(hello);
        Log.i(TAG, "screen canvas " + w + "x" + h + " at " + dpi + " dpi");

        synchronized (lock) {
            if (live != conn) return; // turned while the hello went out: the next connection says the new shape
            if (canvas == null || canvas.getWidth() != w || canvas.getHeight() != h) {
                // Another shape: nothing of it is drawn, and no touch sent, until its first frame is here.
                canvas = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                whole = false;
            }
            out = o;
        }

        DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(conn.getInputStream(), 1 << 16));
        byte[] head = new byte[8];
        byte[] pixels = new byte[0];
        Bitmap scratch = null;
        // The first level of a connection is where echod's screen starts (a restart, its own or the
        // app's), not a light coming on: it never wakes a screen Android has put to sleep.
        boolean first = true;
        while (true) {
            int kind = in.read();
            if (kind < 0) return;
            if (kind == 'F') {
                in.readFully(head, 0, 8);
                int x = u16(head, 0), y = u16(head, 2), fw = u16(head, 4), fh = u16(head, 6);
                int n = fw * fh * 4;
                if (pixels.length < n) pixels = new byte[n];
                in.readFully(pixels, 0, n);
                if (fw == 0 || fh == 0) continue;
                if (scratch == null || scratch.getWidth() != fw || scratch.getHeight() != fh) {
                    if (scratch != null) scratch.recycle();
                    scratch = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888);
                }
                // ARGB_8888 is R, G, B, A in memory, which is what echod sends.
                scratch.copyPixelsFromBuffer(ByteBuffer.wrap(pixels, 0, n));
                Viewer v;
                synchronized (lock) {
                    if (live != conn) return; // turned: this frame is the old shape's
                    new Canvas(canvas).drawBitmap(scratch, x, y, null);
                    // The first frame of a connection is the whole canvas.
                    if (x == 0 && y == 0 && fw == canvas.getWidth() && fh == canvas.getHeight()) whole = true;
                    v = viewer;
                }
                if (v != null) v.frameChanged();
            } else if (kind == 'B') {
                in.readFully(head, 0, 2);
                int level = u16(head, 0);
                Viewer v;
                int was;
                synchronized (lock) {
                    was = backlight;
                    backlight = level;
                    v = viewer;
                }
                // Lit from off (somebody near, a call, the light before an alarm): on a screen Android
                // put to sleep meanwhile the panel is not even in front to be lit, so it is woken. A
                // level that only moves (the room's light) leaves a screen somebody put to sleep alone.
                if (level > 0 && was == 0 && !first) MainActivity.wakeScreen(ctx);
                first = false;
                if (v != null) v.backlight(level);
            } else {
                throw new IOException("unknown record " + kind);
            }
        }
    }

    /**
     * The canvas for the way the tablet stands: the display's own pixels, scaled down only when the
     * longer side is over 1920 (the widest canvas echod's panelscreen takes, techo5-panel#15), the
     * longer side across in landscape and up in portrait (Standing.canvas).
     */
    private static int[] canvasSize(Context ctx, boolean tall) {
        Display d = ctx.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Point p = new Point();
        d.getRealSize(p);
        return Standing.canvas(p.x, p.y, tall);
    }

    private static int u16(byte[] b, int at) {
        return (b[at] & 0xff) | (b[at + 1] & 0xff) << 8;
    }
}
