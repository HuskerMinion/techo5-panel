package app.techo5.panel;

/** Runs with a plain JDK: which devices and settings play replies as a beacon (stream 9). */
public final class BeaconTest {
    public static void main(String[] args) {
        if (Beacon.FLAG != 0x8) throw new AssertionError("FLAG_BEACON is 0x8 in AudioAttributes");
        // The Portal TV, by any of its names.
        if (!Beacon.wanted("", "PortalTV", "ripley", "ripley")) throw new AssertionError("Portal TV not a beacon");
        if (!Beacon.wanted("", "PortalTV", "", "")) throw new AssertionError("model PortalTV missed");
        if (!Beacon.wanted("", "", "", "ripley")) throw new AssertionError("product ripley missed");
        if (!Beacon.wanted(null, "", "ripley", "")) throw new AssertionError("device ripley missed");
        // Every other device keeps media.
        if (Beacon.wanted("", "Portal", "omni", "omni_prod")) throw new AssertionError("Portal 2nd gen a beacon");
        if (Beacon.wanted("", "KFONWI", "onyx", "onyx")) throw new AssertionError("Fire tablet a beacon");
        if (Beacon.wanted("", "SM-P613", "gta4xlvewifi", "gta4xlvewifixx")) throw new AssertionError("Galaxy Tab a beacon");
        if (Beacon.wanted(null, null, null, null)) throw new AssertionError("unknown device a beacon");
        // The setting wins either way.
        if (!Beacon.wanted("beacon", "SM-P613", "gta4xlvewifi", "gta4xlvewifixx")) throw new AssertionError("beacon setting ignored");
        if (Beacon.wanted("media", "PortalTV", "ripley", "ripley")) throw new AssertionError("media setting ignored on the Portal TV");
        if (Beacon.wanted("assistant", "PortalTV", "ripley", "ripley")) throw new AssertionError("assistant setting ignored on the Portal TV");
        System.out.println("Beacon tests passed");
    }
}
