package app.techo5.panel;

/**
 * Whether replies and chimes play as Android's beacon sound, which the audio policy plays as stream 9
 * (STREAM_TTS) on the built-in speaker (techo5-panel#18).
 *
 * The Meta Portal TV keeps its speaker's amplifier muted and opens it only while something plays on
 * stream 9: its own chimes do, and media sent to the speaker plays into a muted amplifier. On Android 9
 * the audio policy gives a track flagged FLAG_BEACON stream 9 and the speaker-only strategy, whatever its
 * usage (AudioPolicyManager streamTypefromAttributesInt and getStrategyForAttr). No usage does: the
 * nearest public one, USAGE_ASSISTANCE_ACCESSIBILITY, is stream 10.
 *
 * FLAG_BEACON is a system API, so it is used by value. AudioAttributes.Builder.setFlags, which is
 * public, keeps any flag of FLAG_ALL, FLAG_BEACON among them, and the flags reach the audio policy as
 * they are; getFlags() hides it again, so it shows only in the attributes' toString().
 *
 * Plain Java, so tools/test.sh tests it with the JDK alone.
 */
final class Beacon {
    /** AudioAttributes.FLAG_BEACON. */
    static final int FLAG = 1 << 3;

    private Beacon() {
    }

    /**
     * setting is files/play-usage: "beacon" asks for it on any device, and any other value (media,
     * assistant, game) turns it off. With none, only the Portal TV plays as a beacon. model, device and
     * product are Build's.
     */
    static boolean wanted(String setting, String model, String device, String product) {
        if ("beacon".equals(setting)) return true;
        if (setting != null && !setting.isEmpty()) return false;
        return isPortalTv(model, device, product);
    }

    /** The Portal TV reports model PortalTV and product ripley (techo5-panel#18). */
    static boolean isPortalTv(String model, String device, String product) {
        return "PortalTV".equals(model) || "ripley".equals(device) || "ripley".equals(product);
    }
}
