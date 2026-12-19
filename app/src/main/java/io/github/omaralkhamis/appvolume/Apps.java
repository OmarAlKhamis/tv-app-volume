package io.github.omaralkhamis.appvolume;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.os.Build;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.provider.Settings;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the TV has installed, and which window changes are a real switch to another app. */
final class Apps {

    static final class Entry {
        final String pkg;
        final String label;
        final Drawable icon;
        /** A video or music app: listed in its own group near the top. */
        final boolean media;

        Entry(String pkg, String label, Drawable icon, boolean media) {
            this.pkg = pkg;
            this.label = label;
            this.icon = icon;
            this.media = media;
        }
    }

    /**
     * Streaming apps that are media apps whatever they declare. Most apps are found without this list (see
     * {@link #mediaApps()}); it covers the big ones that declare nothing a TV can read.
     */
    private static final Set<String> KNOWN_MEDIA = new HashSet<>(Arrays.asList(
            "com.netflix.ninja",
            "com.google.android.youtube.tv",
            "com.google.android.youtube.tvkids",
            "com.google.android.youtube.tvmusic",
            "com.google.android.videos",
            "com.amazon.amazonvideo.livingroom",
            "com.disney.disneyplus",
            "com.apple.atve.androidtv.appletv",
            "com.wbd.stream",
            "com.spotify.tv.android",
            "tv.twitch.android.app",
            "com.plexapp.android",
            "org.jellyfin.androidtv",
            "org.videolan.vlc",
            "com.mxtech.videoplayer.ad",
            "net.mbc.shahidTV"));

    private static final Set<String> SETTINGS_APPS = new HashSet<>();

    static {
        SETTINGS_APPS.add("com.android.tv.settings");
        SETTINGS_APPS.add("com.android.settings");
        SETTINGS_APPS.add("com.google.android.tv.settings");
    }

    private final Context context;
    private final PackageManager pm;
    /** "pkg/class" to whether that class is an activity. Cleared when apps are installed or removed. */
    private final Map<String, Boolean> activityCache = new HashMap<>();
    private Set<String> homeApps;
    private Set<String> launchable;
    private Set<String> keyboards;

    Apps(Context context) {
        this.context = context.getApplicationContext();
        this.pm = this.context.getPackageManager();
    }

    synchronized void invalidate() {
        activityCache.clear();
        homeApps = null;
        launchable = null;
        keyboards = null;
    }

    /**
     * Whether a window event means the TV switched to this app: the window is one of the app's activities
     * (not a dialog, a volume panel or a keyboard), and the app is one you can open or a home screen.
     */
    synchronized boolean isAppSwitch(CharSequence pkgSeq, CharSequence classSeq) {
        if (pkgSeq == null || classSeq == null) return false;
        String pkg = pkgSeq.toString();
        if (keyboards().contains(pkg)) return false;
        if (!launchable().contains(pkg) && !homeApps().contains(pkg)) return false;
        String key = pkg + "/" + classSeq;
        Boolean known = activityCache.get(key);
        if (known == null) {
            known = isActivity(pkg, classSeq.toString());
            activityCache.put(key, known);
        }
        return known;
    }

    /** Home screens, system settings and App Volume itself never move the volume unless you set them. */
    synchronized boolean isNeutral(String pkg) {
        return homeApps().contains(pkg) || SETTINGS_APPS.contains(pkg) || pkg.equals(context.getPackageName());
    }

    /** Every app you can open from the TV's app list, sorted by name. */
    List<Entry> list() {
        Set<String> seen = new HashSet<>();
        Set<String> media = mediaApps();
        List<Entry> out = new ArrayList<>();
        for (ResolveInfo info : launcherActivities()) {
            String pkg = info.activityInfo.packageName;
            if (!seen.add(pkg) || pkg.equals(context.getPackageName())) continue;
            out.add(new Entry(pkg, String.valueOf(info.loadLabel(pm)), info.loadIcon(pm), media.contains(pkg)));
        }
        Collator collator = Collator.getInstance();
        Collections.sort(out, (a, b) -> collator.compare(a.label, b.label));
        return out;
    }

    /**
     * Video and music apps, found from what they declare: the Play Store category (video or audio), a media
     * browser service or media-button receiver (how music and video apps talk to the system's media controls),
     * opening video or audio files, plus {@link #KNOWN_MEDIA}. Home screens and settings never count.
     */
    private Set<String> mediaApps() {
        Set<String> media = new HashSet<>(KNOWN_MEDIA);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            for (ApplicationInfo info : pm.getInstalledApplications(0)) {
                if (info.category == ApplicationInfo.CATEGORY_VIDEO
                        || info.category == ApplicationInfo.CATEGORY_AUDIO) {
                    media.add(info.packageName);
                }
            }
        }
        for (ResolveInfo info : pm.queryIntentServices(new Intent("android.media.browse.MediaBrowserService"), 0)) {
            media.add(info.serviceInfo.packageName);
        }
        for (ResolveInfo info : pm.queryBroadcastReceivers(new Intent(Intent.ACTION_MEDIA_BUTTON), 0)) {
            media.add(info.activityInfo.packageName);
        }
        for (String type : new String[]{"video/*", "audio/*"}) {
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(Uri.parse("file:///x"), type);
            for (ResolveInfo info : pm.queryIntentActivities(view, 0)) media.add(info.activityInfo.packageName);
        }
        Set<String> neutral = new HashSet<>();
        for (String pkg : media) if (isNeutral(pkg)) neutral.add(pkg);
        media.removeAll(neutral);
        return media;
    }

    private boolean isActivity(String pkg, String cls) {
        try {
            ActivityInfo info = pm.getActivityInfo(new ComponentName(pkg, cls), 0);
            return info != null;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private List<ResolveInfo> launcherActivities() {
        List<ResolveInfo> all = new ArrayList<>();
        Intent leanback = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        all.addAll(pm.queryIntentActivities(leanback, 0));
        Intent phone = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        all.addAll(pm.queryIntentActivities(phone, 0));
        return all;
    }

    private Set<String> launchable() {
        if (launchable == null) {
            launchable = new HashSet<>();
            for (ResolveInfo info : launcherActivities()) launchable.add(info.activityInfo.packageName);
        }
        return launchable;
    }

    private Set<String> homeApps() {
        if (homeApps == null) {
            homeApps = new HashSet<>();
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            for (ResolveInfo info : pm.queryIntentActivities(home, 0)) {
                homeApps.add(info.activityInfo.packageName);
            }
        }
        return homeApps;
    }

    private Set<String> keyboards() {
        if (keyboards == null) {
            keyboards = new HashSet<>();
            InputMethodManager imm = context.getSystemService(InputMethodManager.class);
            if (imm != null) {
                for (InputMethodInfo info : imm.getInputMethodList()) keyboards.add(info.getPackageName());
            }
            String current = Settings.Secure.getString(context.getContentResolver(),
                    Settings.Secure.DEFAULT_INPUT_METHOD);
            if (current != null) {
                ComponentName name = ComponentName.unflattenFromString(current);
                if (name != null) keyboards.add(name.getPackageName());
            }
        }
        return keyboards;
    }
}
