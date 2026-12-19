package io.github.omaralkhamis.appvolume;

import android.app.Activity;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * Debug builds only: sends volume presses on request, to measure how a TV and speaker react.
 *
 * adb shell am start -n io.github.omaralkhamis.appvolume.debug/io.github.omaralkhamis.appvolume.ProbeActivity
 *     --es api adjust|suggested --ei dir 1|-1 --ei n 5 --ei gap 400 --ei flags 1
 */
public class ProbeActivity extends Activity {
    private static final String TAG = "AppVolumeProbe";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String api = getIntent().getStringExtra("api");
        int dir = getIntent().getIntExtra("dir", 1) > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
        int n = getIntent().getIntExtra("n", 1);
        int gap = getIntent().getIntExtra("gap", 400);
        int flags = getIntent().getIntExtra("flags", AudioManager.FLAG_SHOW_UI);
        AudioManager audio = getSystemService(AudioManager.class);
        Handler handler = new Handler(Looper.getMainLooper());
        Log.i(TAG, "start api=" + api + " dir=" + dir + " n=" + n + " gap=" + gap + " flags=" + flags
                + " level=" + audio.getStreamVolume(AudioManager.STREAM_MUSIC));
        for (int i = 0; i < n; i++) {
            final int index = i;
            handler.postDelayed(() -> {
                if ("suggested".equals(api)) {
                    audio.adjustSuggestedStreamVolume(dir, AudioManager.STREAM_MUSIC, flags);
                } else {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, flags);
                }
                Log.i(TAG, "press " + index + " level=" + audio.getStreamVolume(AudioManager.STREAM_MUSIC));
                if (index == n - 1) finish();
            }, (long) i * gap);
        }
    }
}
