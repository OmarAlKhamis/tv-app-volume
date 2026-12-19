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

        if (pending != null) handler.removeCallbacks(pending);
        pending = null;
        // Muted: leave everything alone. A muted TV reads its level as 0, so stepping "up to 60" from there
        // unmutes the speaker on the first press and keeps going; and 0 is not a level to remember.
        if (isMuted()) return;

        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int now = Policy.toPercent(audio.getStreamVolume(AudioManager.STREAM_MUSIC), max);
        Policy.Rule previousRule = previous == null ? null : store.rule(previous, apps.isNeutral(previous));
        Policy.Decision decision = Policy.onSwitch(previousRule, store.rule(next, apps.isNeutral(next)), now);

        if (decision.rememberForPrevious >= 0) store.remember(previous, decision.rememberForPrevious);
        if (decision.setLevel < 0) return;

        int target = Policy.toStep(decision.setLevel, max);
        pending = () -> {
            if (isMuted()) return;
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
    /** How often the level is read while waiting for the speaker to confirm a press. */
    private static final long POLL_MS = 50;
    /** A press the speaker has not confirmed in this time stops the run. */
    private static final long CONFIRM_TIMEOUT_MS = 1500;
    /** Pause after a confirmed press before the next one. */
    private static final long PRESS_GAP_MS = 100;

    /**
     * Some speakers on HDMI ARC/eARC (soundbars, AV receivers) take only volume up and down, not a level: the TV
     * asks the speaker for its volume and puts its own back to that, so a direct set does not hold. This presses
     * once, waits for the TV to show the speaker's new level, and only then presses again; see
     * {@link Policy#afterPress}. It never presses while muted (a press would unmute) and never sends more presses
     * than the distance to the target.
     */
    private final class Stepper implements Runnable {
        private final int target;
        private boolean up;
        private int maxPresses = -1;
        private int presses;
        private int before;
        private long pressedAt;
        private boolean pressNext;

        Stepper(int target) {
            this.target = target;
        }

        @Override
        public void run() {
            // Muted (by the remote, the speaker, or a level of 0): never press. A press would unmute it.
            if (isMuted()) return;
            int now = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            long t = android.os.SystemClock.uptimeMillis();

            if (pressNext) {
                pressNext = false;
                press(now, t);
                return;
            }

            if (maxPresses < 0) {
                if (now == target) return;
                up = now < target;
                maxPresses = Policy.maxPresses(now, target);
                press(now, t);
                return;
            }

            switch (Policy.afterPress(up, before, now, target, presses, maxPresses, t - pressedAt,
                    CONFIRM_TIMEOUT_MS)) {
                case WAIT:
                    handler.postDelayed(this, POLL_MS);
                    break;
                case PRESS:
                    pressNext = true;
                    handler.postDelayed(this, PRESS_GAP_MS);
                    break;
                case STOP:
                default:
                    break;
            }
        }

        private void press(int level, long t) {
            try {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        up ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
            } catch (SecurityException e) {
                Log.w(TAG, "volume change refused", e);
                return;
            }
            presses++;
            before = level;
            pressedAt = t;
            handler.postDelayed(this, POLL_MS);
        }
    }
    /** Muted, by the stream's own flag or by a level of 0 (some TVs report a muted speaker only that way). */
    private boolean isMuted() {
        return audio.isStreamMute(AudioManager.STREAM_MUSIC) || audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0;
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
