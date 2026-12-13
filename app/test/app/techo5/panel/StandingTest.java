package app.techo5.panel;

/**
 * Standing's tests: the tilt rule as readings in and a turn or not out, and the canvas for both ways
 * up. Plain Java, run by tools/test.sh; a failure throws.
 */
public final class StandingTest {
    private static int checks;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static void canvas(int w, int h, boolean portrait, int wantW, int wantH) {
        int[] c = Standing.canvas(w, h, portrait);
        check(c[0] == wantW && c[1] == wantH, "canvas(" + w + ", " + h + ", " + (portrait ? "portrait" : "landscape")
                + ") = " + c[0] + "x" + c[1] + ", want " + wantW + "x" + wantH);
    }

    public static void main(String[] args) {
        // The canvas: the display's own pixels, the longer side at most 1920 (#15), as the width in
        // landscape and the height in portrait, whichever way round the display says its size.
        canvas(1280, 800, false, 1280, 800); // Fire HD 8
        canvas(800, 1280, false, 1280, 800);
        canvas(1280, 800, true, 800, 1280);
        canvas(800, 1280, true, 800, 1280);
        canvas(1920, 1080, false, 1920, 1080); // a 1080p panel, sharp either way
        canvas(1080, 1920, true, 1080, 1920);
        canvas(1920, 1080, true, 1080, 1920);
        canvas(2000, 1200, false, 1920, 1152); // Galaxy Tab S6 Lite
        canvas(1200, 2000, true, 1152, 1920);
        canvas(1024, 600, false, 1024, 600); // a 7-inch tablet, not scaled up
        canvas(600, 1024, true, 600, 1024);
        canvas(2560, 1600, false, 1920, 1200);
        canvas(2560, 1600, true, 1200, 1920);
        for (int[] d : new int[][] {{1280, 800}, {2000, 1200}, {1024, 600}, {1920, 1080}, {2560, 1600}, {2960, 1848}, {800, 480}}) {
            for (int p = 0; p < 2; p++) {
                int[] c = Standing.canvas(d[0], d[1], p == 1);
                check(c[0] >= 240 && c[0] <= 1920 && c[1] >= 240 && c[1] <= 1920, "a canvas echod refuses: " + c[0] + "x" + c[1]);
                check((c[1] > c[0]) == (p == 1), "the canvas is not the way the tablet stands");
            }
        }

        // What a reading says. A tablet whose natural way up is landscape: 0 and 180 are landscape, 90
        // and 270 portrait; one whose natural way is portrait, the other way round. Flat and the slant
        // between say nothing.
        check(Standing.way(0, false) == Standing.LANDSCAPE, "0 degrees, natural landscape");
        check(Standing.way(180, false) == Standing.LANDSCAPE, "180 degrees, natural landscape");
        check(Standing.way(90, false) == Standing.PORTRAIT, "90 degrees, natural landscape");
        check(Standing.way(270, false) == Standing.PORTRAIT, "270 degrees, natural landscape");
        check(Standing.way(0, true) == Standing.PORTRAIT, "0 degrees, natural portrait");
        check(Standing.way(90, true) == Standing.LANDSCAPE, "90 degrees, natural portrait");
        check(Standing.way(270, true) == Standing.LANDSCAPE, "270 degrees, natural portrait");
        check(Standing.way(-1, false) == Standing.UNKNOWN, "flat");
        check(Standing.way(45, false) == Standing.UNKNOWN, "45 degrees is neither");
        check(Standing.way(31, false) == Standing.UNKNOWN && Standing.way(59, false) == Standing.UNKNOWN, "the slant");
        check(Standing.way(30, false) == Standing.LANDSCAPE && Standing.way(60, false) == Standing.PORTRAIT, "30 either side");
        check(Standing.way(330, false) == Standing.LANDSCAPE && Standing.way(359, false) == Standing.LANDSCAPE, "just short of a turn");
        check(Standing.way(300, true) == Standing.LANDSCAPE, "300 degrees, natural portrait");

        // An install of today: landscape, on a tablet whose natural way is portrait (a Fire HD 8), held
        // on its side at 270. Nothing turns it while it stays there.
        Standing s = new Standing(false);
        for (long t = 0; t < 60_000; t += 500) check(!s.reading(270, true, t), "turned while standing as chosen");
        check(!s.portrait() && s.turnsIn(60_000) == -1, "landscape, nothing pending");

        // Stood on end: not at once, not at 2.9 seconds, at 3.
        check(!s.reading(0, true, 100_000), "turned at the first reading");
        check(s.turnsIn(100_000) == Standing.HOLD_MS, "the wait is the whole hold at first");
        check(!s.reading(2, true, 101_000), "turned after one second");
        check(s.turnsIn(101_000) == 2000, "two seconds left");
        check(!s.reading(0, true, 102_900), "turned at 2.9 seconds");
        check(s.reading(0, true, 103_000), "did not turn at 3 seconds");
        check(s.portrait() && s.turnsIn(103_000) == -1, "portrait now, nothing pending");
        check(!s.reading(0, true, 104_000), "turned again while standing as chosen");

        // Picked up and put down within the 3 seconds: it does not turn, and the count starts over.
        check(!s.reading(90, true, 200_000), "first reading on its side");
        check(!s.reading(90, true, 202_000), "two seconds on its side");
        check(!s.reading(0, true, 202_500), "back on end");
        check(s.turnsIn(202_500) == -1, "nothing pending once back");
        check(!s.reading(90, true, 203_000), "on its side again");
        check(!s.reading(90, true, 205_900), "2.9 seconds on its side the second time");
        check(s.portrait(), "turned by two short spells that add up to more than 3 seconds");

        // Laid flat, or held at a slant, in the middle of the count: the count starts over.
        s = new Standing(false);
        check(!s.reading(90, false, 0), "start");
        check(!s.reading(-1, false, 2000), "flat");
        check(!s.reading(90, false, 2100), "on end again");
        check(!s.reading(90, false, 5000), "2.9 seconds since it was flat");
        check(s.reading(90, false, 5100), "3 seconds since it was flat");
        s = new Standing(true);
        check(!s.reading(0, false, 0), "start");
        check(!s.reading(45, false, 2900), "a slant");
        check(!s.reading(0, false, 3000) && !s.reading(0, false, 5999), "counted through the slant");
        check(s.reading(0, false, 6000) && !s.portrait(), "back to landscape after 3 seconds");

        // A tablet lying flat all along, and one with no reading at all, stay as they were.
        s = new Standing(true);
        for (long t = 0; t < 60_000; t += 1000) check(!s.reading(-1, false, t), "turned while flat");
        check(s.portrait(), "a flat tablet kept its way");

        // Set down and left still: no more readings come, and the caller's look after turnsIn turns it.
        s = new Standing(false);
        check(!s.reading(90, false, 10_000), "set down on end");
        long wait = s.turnsIn(10_000);
        check(wait == 3000, "look again in 3 seconds");
        check(s.reading(90, false, 10_000 + wait), "the look after the wait turns it");

        // The panel leaves the front part way through a count and comes back much later, the tablet
        // standing the other way: the count does not carry over the time away, and it turns only after
        // standing so for the whole hold again.
        s = new Standing(false);
        check(!s.reading(90, false, 0), "on end, a second before the panel leaves the front");
        check(!s.reading(90, false, 1000), "still counting");
        s.reset(); // onPause, and onResume again
        check(s.turnsIn(1000) == -1, "nothing pending after the reset");
        check(!s.reading(90, false, 600_000), "turned at the first reading after ten minutes away");
        check(!s.portrait() && s.turnsIn(600_000) == Standing.HOLD_MS, "a whole new count");
        check(!s.reading(90, false, 602_999), "turned before the new count was up");
        check(s.reading(90, false, 603_000) && s.portrait(), "did not turn once the new count was up");
        // And without the reset it would have turned at once: the fault the reset is for.
        s = new Standing(false);
        s.reading(90, false, 0);
        check(s.reading(90, false, 600_000), "the count carries over without a reset (the test's own premise)");

        System.out.println("StandingTest: " + checks + " checks passed");
    }
}
