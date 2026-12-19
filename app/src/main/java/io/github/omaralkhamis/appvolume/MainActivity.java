package io.github.omaralkhamis.appvolume;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** The settings screen: every app on the TV, and what App Volume does when it opens. */
public class MainActivity extends Activity {
    private static final int ROW_STATUS = 0;
    private static final int ROW_DEFAULT = 1;
    private static final int HEADER_ROWS = 2;

    private Store store;
    private Apps apps;
    private List<Apps.Entry> entries = new ArrayList<>();
    private Adapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        store = new Store(this);
        apps = new Apps(this);
        adapter = new Adapter();
        ListView list = findViewById(R.id.list);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> onRow(position));
    }

    @Override
    protected void onResume() {
        super.onResume();
        apps.invalidate();
        entries = apps.list();
        adapter.notifyDataSetChanged();
    }

    private void onRow(int position) {
        if (position == ROW_STATUS) {
            showHowToTurnOn();
        } else if (position == ROW_DEFAULT) {
            chooseDefault();
        } else {
            chooseFor(entries.get(position - HEADER_ROWS));
        }
    }

    private void showHowToTurnOn() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.turn_on_title)
                .setMessage(getString(R.string.turn_on_body, getPackageName() + "/" + VolumeService.class.getName()))
                .setPositiveButton(R.string.open_accessibility, (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    } catch (ActivityNotFoundException ignored) {
                        // Some TVs hide this screen; the adb line in the message still works.
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void chooseDefault() {
        String[] items = {getString(R.string.mode_remember), getString(R.string.mode_off)};
        int checked = store.defaultMode() == Policy.Mode.OFF ? 1 : 0;
        new AlertDialog.Builder(this)
                .setTitle(R.string.default_title)
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    store.setDefaultMode(which == 1 ? Policy.Mode.OFF : Policy.Mode.REMEMBER);
                    adapter.notifyDataSetChanged();
                    d.dismiss();
                })
                .show();
    }

    private void chooseFor(Apps.Entry entry) {
        String[] items = {
                getString(R.string.mode_remember),
                getString(R.string.mode_fixed),
                getString(R.string.mode_off),
                getString(R.string.mode_default, describeMode(defaultFor(entry.pkg)))
        };
        Policy.Mode explicit = store.explicitMode(entry.pkg);
        int checked = explicit == null ? 3 : explicit == Policy.Mode.REMEMBER ? 0 : explicit == Policy.Mode.FIXED ? 1 : 2;
        new AlertDialog.Builder(this)
                .setTitle(entry.label)
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    d.dismiss();
                    if (which == 0) store.setMode(entry.pkg, Policy.Mode.REMEMBER);
                    else if (which == 1) chooseLevel(entry);
                    else if (which == 2) store.setMode(entry.pkg, Policy.Mode.OFF);
                    else store.setMode(entry.pkg, null);
                    adapter.notifyDataSetChanged();
                })
                .show();
    }

    private void chooseLevel(Apps.Entry entry) {
        int start;
        if (store.explicitMode(entry.pkg) == Policy.Mode.FIXED) {
            start = store.fixedLevel(entry.pkg);
        } else {
            AudioManager audio = getSystemService(AudioManager.class);
            int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            start = Policy.toPercent(audio.getStreamVolume(AudioManager.STREAM_MUSIC), max);
        }
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        TextView value = new TextView(this);
        value.setTextSize(32);
        value.setGravity(Gravity.CENTER);
        value.setText(String.valueOf(start));
        SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        bar.setKeyProgressIncrement(1);
        bar.setProgress(start);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                value.setText(String.valueOf(progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        box.addView(value);
        box.addView(bar);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.level_title, entry.label))
                .setView(box)
                .setPositiveButton(R.string.save, (d, w) -> {
                    store.setFixed(entry.pkg, bar.getProgress());
                    adapter.notifyDataSetChanged();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> bar.requestFocus());
        dialog.show();
    }

    private Policy.Mode defaultFor(String pkg) {
        return apps.isNeutral(pkg) ? Policy.Mode.OFF : store.defaultMode();
    }

    private String describeMode(Policy.Mode mode) {
        return getString(mode == Policy.Mode.OFF ? R.string.mode_off : R.string.mode_remember);
    }

    private String summary(String pkg) {
        Policy.Mode explicit = store.explicitMode(pkg);
        Policy.Mode mode = explicit != null ? explicit : defaultFor(pkg);
        String text;
        if (mode == Policy.Mode.FIXED) {
            text = getString(R.string.summary_fixed, store.fixedLevel(pkg));
        } else if (mode == Policy.Mode.OFF) {
            text = getString(R.string.mode_off);
        } else {
            int last = store.rememberedLevel(pkg);
            text = last >= 0 ? getString(R.string.summary_remember, last) : getString(R.string.summary_remember_new);
        }
        return explicit == null ? getString(R.string.summary_default, text) : text;
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return HEADER_ROWS + entries.size();
        }

        @Override
        public Object getItem(int position) {
            return position;
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView != null ? convertView
                    : LayoutInflater.from(MainActivity.this).inflate(R.layout.row_app, parent, false);
            ImageView icon = row.findViewById(R.id.icon);
            TextView title = row.findViewById(R.id.title);
            TextView sub = row.findViewById(R.id.summary);
            if (position == ROW_STATUS) {
                boolean on = VolumeService.isRunning();
                icon.setImageResource(R.mipmap.ic_launcher);
                title.setText(on ? R.string.status_on : R.string.status_off);
                sub.setText(on ? R.string.status_on_sub : R.string.status_off_sub);
            } else if (position == ROW_DEFAULT) {
                icon.setImageResource(R.mipmap.ic_launcher);
                title.setText(R.string.default_title);
                sub.setText(describeMode(store.defaultMode()));
            } else {
                Apps.Entry entry = entries.get(position - HEADER_ROWS);
                icon.setImageDrawable(entry.icon);
                title.setText(entry.label);
                sub.setText(summary(entry.pkg));
            }
            return row;
        }
    }
}
