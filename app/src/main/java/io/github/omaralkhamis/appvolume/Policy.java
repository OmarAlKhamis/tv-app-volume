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

    /** Presses sent together once the first one is confirmed. */
    public static final int BATCH = 4;

    /**
     * How many presses to send next: the first one alone (it proves the TV is following the speaker's real level),
     * then up to {@link #BATCH} at a time, never more than the distance left.
     */
    public static int nextBatch(boolean first, int now, int target) {
        int left = Math.abs(target - now);
        return Math.min(first ? 1 : BATCH, left);
    }

    /**
     * After a batch of presses, what to do next.
     *
     * @param up true when stepping up
     * @param start the level when the batch was sent
     * @param now the level now
     * @param sent presses in the batch
     * @param target the level wanted
     * @param waitedMs time since the batch was sent
     * @param timeoutMs how long the batch may take to be confirmed
     */
    public static Step afterBatch(boolean up, int start, int now, int sent, int target, long waitedMs,
                                  long timeoutMs) {
        int moved = up ? now - start : start - now;
        if (moved < 0) return Step.STOP;        // the other way: someone else is changing the volume
        if (moved > sent) return Step.STOP;     // further than we pressed: someone else is pressing too
        boolean reached = up ? now >= target : now <= target;
        if (reached) return Step.STOP;
        if (moved == sent) return Step.PRESS;   // every press confirmed: next batch
        return waitedMs >= timeoutMs ? Step.STOP : Step.WAIT;
    }

    public enum Step { PRESS, WAIT, STOP }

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
