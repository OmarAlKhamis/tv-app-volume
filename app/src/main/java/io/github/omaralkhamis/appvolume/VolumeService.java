package io.github.omaralkhamis.appvolume;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

/**
 * Watches which app is on screen and sets the volume for it.
 *
 * It listens only for window changes. It does not ask to filter key events, so the remote's buttons,
 * holding volume up or down included, reach the TV exactly as without it. It reads no screen content.
 */
public class VolumeService extends AccessibilityService {
    private static final String TAG = "AppVolume";
    /** Wait a moment after the switch so the app's own start-up does not race the change. */
    private static final long APPLY_DELAY_MS = 300;

    private static volatile boolean running;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Store store;
    private Apps apps;
    private AudioManager audio;
    private String current;
    private Runnable pending;

    private final BroadcastReceiver packagesChanged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            apps.invalidate();
        }
    };

    static boolean isRunning() {
        return running;
    }

    @Override
    protected void onServiceConnected() {
        store = new Store(this);
        apps = new Apps(this);
        audio = getSystemService(AudioManager.class);
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addDataScheme("package");
        registerReceiver(packagesChanged, filter);
        running = true;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || audio == null) return;
        if (!apps.isAppSwitch(event.getPackageName(), event.getClassName())) return;
        String next = event.getPackageName().toString();
        if (next.equals(current)) return;
        String previous = current;
        current = next;

        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int now = Policy.toPercent(audio.getStreamVolume(AudioManager.STREAM_MUSIC), max);
        Policy.Rule previousRule = previous == null ? null : store.rule(previous, apps.isNeutral(previous));
        Policy.Decision decision = Policy.onSwitch(previousRule, store.rule(next, apps.isNeutral(next)), now);

        if (decision.rememberForPrevious >= 0) store.remember(previous, decision.rememberForPrevious);
        if (pending != null) handler.removeCallbacks(pending);
        pending = null;
        if (decision.setLevel < 0) return;

        int target = Policy.toStep(decision.setLevel, max);
        pending = () -> {
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI);
            } catch (SecurityException e) {
                // Do Not Disturb can refuse a change; the volume stays where it was.
                Log.w(TAG, "volume change refused", e);
                return;
            }
            pending = new Stepper(target);
            handler.postDelayed(pending, CHECK_DELAY_MS);
        };
        handler.postDelayed(pending, APPLY_DELAY_MS);
    }

    /** How long a direct set gets to hold before App Volume checks it. */
    private static final long CHECK_DELAY_MS = 800;
    /**
     * Time between volume presses when stepping. Each press is several messages on the HDMI control line, and a
     * soundbar measured at about 2.6 steps a second fell behind anything faster, then caught up long after.
     */
    private static final long PRESS_INTERVAL_MS = 400;
    /** How often the level is read while waiting for the speaker to finish. */
    private static final long POLL_MS = 100;
    /** The speaker is done once its level has not moved for this long. */
    private static final long SETTLE_MS = 1200;
    /** Stop waiting for the speaker after this long. */
    private static final long SETTLE_TIMEOUT_MS = 6000;
    /** Rounds of correction after the first run of presses. */
    private static final int MAX_CORRECTIONS = 2;
    /** A larger miss than this after a run means someone used the remote meanwhile: leave it. */
    private static final int MAX_CORRECTION_STEPS = 6;

    /**
     * Some speakers on HDMI ARC/eARC (soundbars, AV receivers) take only volume up and down, not a level: the TV
     * asks the speaker for its volume and puts its own back to that, so a direct set does not hold. Their level
     * also comes back late, so steering by it overshoots. This counts the presses from the level at the start,
     * sends them at a pace the speaker keeps up with, waits for it to settle, and corrects a small miss.
     */
    private final class Stepper implements Runnable {
        private final int target;
        private boolean settling;
        private int direction;
        private int remaining;
        private int corrections;
        private int lastSeen;
        private long lastChangeAt;
        private long settleStart;

        Stepper(int target) {
            this.target = target;
        }

        @Override
        public void run() {
            int now = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            long t = android.os.SystemClock.uptimeMillis();

            if (direction == 0) {
                if (!plan(now)) return;
            }

            if (!settling) {
                try {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
                } catch (SecurityException e) {
                    Log.w(TAG, "volume change refused", e);
                    return;
                }
                if (--remaining > 0) {
                    handler.postDelayed(this, PRESS_INTERVAL_MS);
                } else {
                    settling = true;
                    settleStart = t;
                    lastSeen = now;
                    lastChangeAt = t;
                    handler.postDelayed(this, POLL_MS);
                }
                return;
            }

            if (now != lastSeen) {
                lastSeen = now;
                lastChangeAt = t;
            }
            if (t - lastChangeAt < SETTLE_MS && t - settleStart < SETTLE_TIMEOUT_MS) {
                handler.postDelayed(this, POLL_MS);
                return;
            }
            if (corrections >= MAX_CORRECTIONS) return;
            corrections++;
            if (Math.abs(target - now) > MAX_CORRECTION_STEPS) return;
            settling = false;
            if (plan(now)) handler.post(this);
        }

        /** Sets up a run of presses from now to the target; false when there is nothing to do. */
        private boolean plan(int now) {
            if (now == target) return false;
            direction = now < target ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
            remaining = Policy.presses(now, target);
            return true;
        }
    }
    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        running = false;
        if (pending != null) handler.removeCallbacks(pending);
        try {
            unregisterReceiver(packagesChanged);
        } catch (IllegalArgumentException ignored) {
            // Never registered: the service was not connected.
        }
        super.onDestroy();
    }
}
