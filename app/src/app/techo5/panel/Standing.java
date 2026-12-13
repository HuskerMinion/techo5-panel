package app.techo5.panel;

/**
 * Which way the tablet stands, landscape or portrait, decided by how it is held and remembered: the
 * rule, and the canvas that goes with each way. No setting. Plain Java with nothing of Android's, so
 * tools/test.sh runs its tests on any machine.
 *
 * <p>The rule: the tablet turns once it has stood upright the other way for {@link #HOLD_MS} without a
 * break, and stays that way until it has stood upright the first way as long. Lying flat gives no
 * reading, and neither does the slant between the two ways, so a tablet in a flat frame, one picked up
 * and put down again, and one on a shallow stand all stay as they were. A new install starts in
 * landscape, which is how every install before this one was held.
 */
final class Standing {
    /** How long the tablet has to stand the other way before the panel turns. */
    static final long HOLD_MS = 3000;
    /** How far, in degrees either side of upright, still counts as standing that way. */
    static final int NEAR = 30;
    /**
     * The most the canvas's longer side can be: the widest canvas echod draws for (its panelscreen takes
     * sides up to 1920, a Skylight's width). A 1080p screen gets its own pixels, either way it stands:
     * scaled from 1280, text and tiles came out soft (techo5-panel#15).
     */
    static final int LONG_SIDE = 1920;

    /** What a reading says about the way the tablet stands. */
    static final int UNKNOWN = 0, LANDSCAPE = 1, PORTRAIT = 2;

    private boolean portrait;
    // When the tablet began standing the other way without a break, in the caller's clock; -1 for not.
    private long otherSince = -1;

    Standing(boolean portrait) {
        this.portrait = portrait;
    }

    /** The way chosen: true for portrait. */
    boolean portrait() {
        return portrait;
    }

    /**
     * What a tilt reading says: degrees is OrientationEventListener's (0 with the tablet's natural top
     * up, 90 and 270 on its sides, 180 upside down, -1 for lying flat), and naturalPortrait whether the
     * tablet's natural way up is portrait (a Fire HD 8's is; many larger tablets' is landscape).
     */
    static int way(int degrees, boolean naturalPortrait) {
        if (degrees < 0) return UNKNOWN;
        int d = degrees % 360;
        int off = d % 90; // how far past one of the four upright ways
        if (off > NEAR && off < 90 - NEAR) return UNKNOWN;
        int quarter = ((d + 45) / 90) % 4; // 0 and 2: the natural way up or upside down; 1 and 3: on a side
        boolean natural = quarter % 2 == 0;
        return natural == naturalPortrait ? PORTRAIT : LANDSCAPE;
    }

    /**
     * One reading at nowMs (any clock that only goes forward). True when the panel is to turn now: the
     * way chosen has changed, and the caller turns the screen and remembers it.
     */
    boolean reading(int degrees, boolean naturalPortrait, long nowMs) {
        int way = way(degrees, naturalPortrait);
        int chosen = portrait ? PORTRAIT : LANDSCAPE;
        if (way == UNKNOWN || way == chosen) {
            otherSince = -1;
            return false;
        }
        if (otherSince < 0) {
            otherSince = nowMs;
            return false;
        }
        if (nowMs - otherSince < HOLD_MS) return false;
        portrait = !portrait;
        otherSince = -1;
        return true;
    }

    /**
     * Forgets a count under way: the tilt stopped being watched (the panel left the front), and what
     * the tablet did meanwhile is not known. The way chosen stays; the next reading starts a new count,
     * so a tablet that comes back to the front standing the other way still has to stand so for the
     * whole of {@link #HOLD_MS}.
     */
    void reset() {
        otherSince = -1;
    }

    /**
     * How long from nowMs until the tablet, if it stays as it stands, will have stood the other way long
     * enough; -1 when it is not standing the other way. The tilt is reported only as it changes, so a
     * tablet set down and left still says nothing more: the caller looks again after this long.
     */
    long turnsIn(long nowMs) {
        if (otherSince < 0) return -1;
        return Math.max(0, HOLD_MS - (nowMs - otherSince));
    }

    /**
     * The canvas echod is asked for on a display realW by realH (either way round): the display's own
     * pixels, scaled down only when its longer side is over {@link #LONG_SIDE}, with the longer side as
     * the width in landscape and as the height in portrait: the same size either way, turned. Width
     * first.
     */
    static int[] canvas(int realW, int realH, boolean portrait) {
        int longer = Math.max(realW, realH), shorter = Math.min(realW, realH);
        if (longer > LONG_SIDE) {
            shorter = Math.round(shorter * (float) LONG_SIDE / longer);
            longer = LONG_SIDE;
        }
        return portrait ? new int[] {shorter, longer} : new int[] {longer, shorter};
    }
}
