package io.github.omaralkhamis.appvolume;

/**
 * The decision App Volume makes when the TV switches from one app to another. Pure Java, so it is unit-tested
 * without a TV.
 *
 * Each app has a mode:
 * - REMEMBER: the volume you leave the app at is the volume it gets next time.
 * - FIXED: the app always starts at one level.
 * - OFF: App Volume leaves the volume alone for this app.
 *
 * Levels are percentages (0-100) of the TV's music stream, so they mean the same on a TV whose
 * volume goes to 15 and one whose volume goes to 100.
 */
public final class Policy {

    public enum Mode { REMEMBER, FIXED, OFF }

    /** What the store knows about one app. */
    public static final class Rule {
        public final Mode mode;
        /** The fixed level for FIXED. */
        public final int fixedLevel;
        /** The last level the app was left at, or -1 if never. */
        public final int rememberedLevel;

        public Rule(Mode mode, int fixedLevel, int rememberedLevel) {
            this.mode = mode;
            this.fixedLevel = fixedLevel;
            this.rememberedLevel = rememberedLevel;
        }
    }

    /** The result of a switch: what to remember for the app being left, and what level to set. */
    public static final class Decision {
        /** Remember this level for the app being left, or -1 for nothing to remember. */
        public final int rememberForPrevious;
        /** Set the volume to this level, or -1 to leave it alone. */
        public final int setLevel;

        Decision(int rememberForPrevious, int setLevel) {
            this.rememberForPrevious = rememberForPrevious;
            this.setLevel = setLevel;
        }
    }

    private Policy() {
    }

    /**
     * @param previous the rule of the app being left, or null when there is none (first switch after start)
     * @param next the rule of the app coming to the front
     * @param currentLevel the volume right now, 0-100
     */
    public static Decision onSwitch(Rule previous, Rule next, int currentLevel) {
        int remember = -1;
        if (previous != null && previous.mode == Mode.REMEMBER) remember = clamp(currentLevel);

        int set = -1;
        if (next.mode == Mode.FIXED) {
            set = clamp(next.fixedLevel);
        } else if (next.mode == Mode.REMEMBER && next.rememberedLevel >= 0) {
            set = clamp(next.rememberedLevel);
        }
        if (set == clamp(currentLevel)) set = -1;
        return new Decision(remember, set);
    }

    /** Percent (0-100) to a step on a stream whose maximum is max. */
    public static int toStep(int percent, int max) {
        if (max <= 0) return 0;
        return Math.round(clamp(percent) * max / 100f);
    }

    /** A step on a stream whose maximum is max to percent (0-100). */
    public static int toPercent(int step, int max) {
        if (max <= 0) return 0;
        return clamp(Math.round(step * 100f / max));
    }

    /**
     * The most presses waiting to be confirmed at any time, once the first is confirmed. A speaker works through
     * queued presses at its own pace and reports once at the end, over a second later, so sending everything that is
     * left at once is fastest. If you mute while stepping up, presses already sent still arrive, and a volume-up
     * unmutes most speakers.
     */
    public static final int IN_FLIGHT = 100;

    /** {@link #presses} says to stop. */
    public static final int STOP = -1;

    /**
     * How many volume presses to send now, when stepping a speaker that takes only up and down.
     *
     * The first press goes alone and must be confirmed: that proves the TV is following the speaker's real level
     * (a stale or muted level never moves). After that presses keep flowing, topped up as each one is confirmed,
     * with at most {@link #IN_FLIGHT} unconfirmed, and never more in all than the distance to the target.
     *
     * @param up true when stepping up
     * @param origin the level when stepping started
     * @param now the level now
     * @param target the level wanted
     * @param sent presses sent so far
     * @param sinceProgressMs time since the last press was sent or confirmed
     * @param timeoutMs how long one unconfirmed press may wait
     * @param perPressMs extra wait for each further unconfirmed press (a speaker can work through a queue and
     *     report once at the end)
     * @return presses to send now (0 to wait), or {@link #STOP}
     */
    public static int presses(boolean up, int origin, int now, int target, int sent, long sinceProgressMs,
                              long timeoutMs, long perPressMs) {
        int moved = up ? now - origin : origin - now;
        int distance = Math.abs(target - origin);
        if (moved < 0) return STOP;                     // the other way: someone else is changing the volume
        if (moved > sent) return STOP;                  // further than pressed: someone else is pressing too
        if (up ? now >= target : now <= target) return STOP;
        int unconfirmed = sent - moved;
        if (unconfirmed > 0 && sinceProgressMs >= timeoutMs + perPressMs * (unconfirmed - 1)) return STOP;
        int room = moved == 0 ? 1 : IN_FLIGHT; // alone until the first is confirmed
        int send = Math.min(room - unconfirmed, distance - sent);
        return Math.max(0, send);
    }
    /**
     * The settings screen's group for an app: 0 for an app you have set (whatever kind it is), 1 for a video or
     * music app, 2 for the rest.
     */
    public static int group(boolean set, boolean media) {
        if (set) return 0;
        return media ? 1 : 2;
    }

    static int clamp(int level) {
        return Math.max(0, Math.min(100, level));
    }
}
