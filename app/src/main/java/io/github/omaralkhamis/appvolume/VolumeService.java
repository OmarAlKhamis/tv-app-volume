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
        Log.i(TAG, "switch " + current + " -> " + next + " (" + event.getClassName() + ")");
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
        boolean stepOnly = store.stepOnly(outputRoute());
        pending = () -> {
            if (isMuted()) return;
            if (stepOnly) {
                // This output has needed stepping before: skip the direct set and its wait.
                pending = new Stepper(target, false);
                handler.post(pending);
                return;
            }
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI);
            } catch (SecurityException e) {
                // Do Not Disturb can refuse a change; the volume stays where it was.
                Log.w(TAG, "volume change refused", e);
                return;
            }
            pending = new Stepper(target, true);
            handler.postDelayed(pending, CHECK_DELAY_MS);
        };
        handler.postDelayed(pending, APPLY_DELAY_MS);
    }

    /**
     * Where the sound goes, as far as stepping is concerned: "arc" when a speaker is on HDMI ARC/eARC (it may take
     * only up and down), "local" otherwise.
     */
    private String outputRoute() {
        for (android.media.AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int type = d.getType();
            if (type == android.media.AudioDeviceInfo.TYPE_HDMI_ARC || type == TYPE_HDMI_EARC) return "arc";
        }
        return "local";
    }

    /** AudioDeviceInfo.TYPE_HDMI_EARC, added in API 31. */
    private static final int TYPE_HDMI_EARC = 29;

    /** How long a direct set gets to hold before App Volume checks it. */
    private static final long CHECK_DELAY_MS = 800;
    /** How often the level is read while waiting for the speaker to confirm presses. */
    private static final long POLL_MS = 40;
    /** Presses not confirmed in this time, since the last one was sent or confirmed, stop the run. */
    private static final long CONFIRM_TIMEOUT_MS = 1500;
    /** Extra wait for each further unconfirmed press. */
    private static final long CONFIRM_PER_PRESS_MS = 250;

    /**
     * Some speakers on HDMI ARC/eARC (soundbars, AV receivers) take only volume up and down, not a level: the TV
     * asks the speaker for its volume and puts its own back to that, so a direct set does not hold. This presses
     * volume up or down for it, by {@link Policy#presses}: the first press alone and confirmed, then a steady
     * everything that is left at once, never more than the distance. Muted, a move the
     * other way, or a move further than pressed stops it.
     */
    private final class Stepper implements Runnable {
        private final int target;
        /** A direct set was tried first: learn from whether it held. */
        private final boolean afterDirectSet;
        private boolean started;
        private boolean up;
        private int origin;
        private int sent;
        private int lastNow;
        private long progressAt;
        private boolean resynced;

        Stepper(int target, boolean afterDirectSet) {
            this.target = target;
            this.afterDirectSet = afterDirectSet;
        }

        @Override
        public void run() {
            // Muted (by the remote, the speaker, or a level of 0): never press. A press would unmute it.
            if (isMuted()) return;
            int now = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            long t = android.os.SystemClock.uptimeMillis();

            if (!started) {
                if (afterDirectSet) store.setStepOnly(outputRoute(), now != target);
                if (now == target) return;
                started = true;
                up = now < target;
                origin = now;
                lastNow = now;
                progressAt = t;
            }
            if (now != lastNow) {
                lastNow = now;
                progressAt = t;
            }

            int count = Policy.presses(up, origin, now, target, sent, t - progressAt, CONFIRM_TIMEOUT_MS,
                    CONFIRM_PER_PRESS_MS);
            if (count == Policy.STOP) {
                // Stalled just short: the speaker dropped a press or two. Count them as lost and finish, once.
                int moved = up ? now - origin : origin - now;
                int unconfirmed = sent - moved;
                boolean short_ = up ? now < target : now > target;
                if (!resynced && short_ && moved > 0 && unconfirmed > 0 && unconfirmed <= 2) {
                    resynced = true;
                    sent = moved;
                    progressAt = t;
                    handler.postDelayed(this, POLL_MS);
                }
                return;
            }
            if (count > 0) {
                int direction = up ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
                try {
                    for (int i = 0; i < count; i++) {
                        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
                    }
                } catch (SecurityException e) {
                    Log.w(TAG, "volume change refused", e);
                    return;
                }
                sent += count;
                progressAt = t;
            }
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
