package io.github.omaralkhamis.appvolume;

import android.Manifest;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;

/**
 * Android takes an app's accessibility service off the enabled list when the app is force-stopped (Settings, a
 * cleaner app, or am force-stop), and App Volume then does nothing until it is turned on again. When the TV has
 * granted WRITE_SECURE_SETTINGS over adb (see the README), opening App Volume puts the service back. Other
 * enabled services are kept.
 */
final class Repair {
    private Repair() {
    }

    /** True when the service is on the enabled list now (it was, or it was put back). */
    static boolean ensureEnabled(Context context) {
        ContentResolver cr = context.getContentResolver();
        ComponentName mine = new ComponentName(context, VolumeService.class);
        String list = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        StringBuilder entries = new StringBuilder();
        if (list != null && !list.equals("null")) {
            for (String entry : list.split(":")) {
                if (entry.isEmpty()) continue;
                if (mine.equals(ComponentName.unflattenFromString(entry))) return true;
                if (entries.length() > 0) entries.append(':');
                entries.append(entry);
            }
        }
        if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                != PackageManager.PERMISSION_GRANTED) return false;
        if (entries.length() > 0) entries.append(':');
        entries.append(mine.flattenToShortString());
        try {
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, entries.toString());
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            return true;
        } catch (SecurityException e) {
            return false;
        }
    }
}
