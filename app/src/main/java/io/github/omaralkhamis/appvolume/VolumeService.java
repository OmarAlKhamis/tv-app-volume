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
    /** How often the level is read while waiting for the speaker to confirm presses. */
    private static final long POLL_MS = 50;
    /** A batch the speaker has not fully confirmed in this time, plus {@link #CONFIRM_PER_PRESS_MS} a press, stops the run. */
    private static final long CONFIRM_TIMEOUT_MS = 1500;
    /** The HDMI control line carries about 3-4 presses a second, so a batch takes longer to confirm. */
    private static final long CONFIRM_PER_PRESS_MS = 300;

    /**
     * Some speakers on HDMI ARC/eARC (soundbars, AV receivers) take only volume up and down, not a level: the TV
     * asks the speaker for its volume and puts its own back to that, so a direct set does not hold. This presses
     * volume up or down for it:
     *
     * - the first press goes alone and must be confirmed, which proves the TV is following the speaker's real
     *   level (a stale or muted level never moves);
     * - then batches of {@link Policy#BATCH} presses go at once (the TV queues them and sends them as fast as the
     *   HDMI line allows), each batch fully confirmed before the next, never more than the distance left;
     * - muted, a move the other way, or a move further than pressed stops it; see {@link Policy#afterBatch}.
     */
    private final class Stepper implements Runnable {
        private final int target;
        private boolean started;
        private boolean up;
        private int batchStart;
        private int sent;
        private long sentAt;

        Stepper(int target) {
            this.target = target;
        }

        @Override
        public void run() {
            // Muted (by the remote, the speaker, or a level of 0): never press. A press would unmute it.
            if (isMuted()) return;
            int now = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            long t = android.os.SystemClock.uptimeMillis();

            if (!started) {
                if (now == target) return;
                started = true;
                up = now < target;
                sendBatch(now, t, true);
                return;
            }

            long timeout = CONFIRM_TIMEOUT_MS + CONFIRM_PER_PRESS_MS * sent;
            switch (Policy.afterBatch(up, batchStart, now, sent, target, t - sentAt, timeout)) {
                case WAIT:
                    handler.postDelayed(this, POLL_MS);
                    break;
                case PRESS:
                    sendBatch(now, t, false);
                    break;
                case STOP:
                default:
                    break;
            }
        }

        private void sendBatch(int now, long t, boolean first) {
            int count = Policy.nextBatch(first, now, target);
            if (count <= 0) return;
            int direction = up ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
            try {
                for (int i = 0; i < count; i++) {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
                }
            } catch (SecurityException e) {
                Log.w(TAG, "volume change refused", e);
                return;
            }
            batchStart = now;
            sent = count;
            sentAt = t;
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
