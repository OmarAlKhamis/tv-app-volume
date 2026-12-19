package io.github.omaralkhamis.appvolume;

import android.content.Context;
import android.content.SharedPreferences;

/** Per-app rules, kept in SharedPreferences on the TV. */
final class Store {
    private static final String PREFS = "rules";
    private static final String DEFAULT_MODE = "default_mode";

    private final SharedPreferences prefs;

    Store(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The mode for apps nobody has set: REMEMBER unless changed on the settings screen. */
    Policy.Mode defaultMode() {
        return parse(prefs.getString(DEFAULT_MODE, null), Policy.Mode.REMEMBER);
    }

    void setDefaultMode(Policy.Mode mode) {
        prefs.edit().putString(DEFAULT_MODE, mode.name()).apply();
    }

    /** The mode set for this app, or null when it follows the default. */
    Policy.Mode explicitMode(String pkg) {
        return parse(prefs.getString("mode_" + pkg, null), null);
    }

    /**
     * The mode in effect. Home screens and system settings follow OFF unless set, so opening the home
     * screen or the sound settings never moves the volume by itself.
     */
    Policy.Mode mode(String pkg, boolean neutralApp) {
        Policy.Mode explicit = explicitMode(pkg);
        if (explicit != null) return explicit;
        return neutralApp ? Policy.Mode.OFF : defaultMode();
    }

    Policy.Rule rule(String pkg, boolean neutralApp) {
        return new Policy.Rule(mode(pkg, neutralApp), fixedLevel(pkg), rememberedLevel(pkg));
    }

    int fixedLevel(String pkg) {
        return prefs.getInt("fixed_" + pkg, 50);
    }

    int rememberedLevel(String pkg) {
        return prefs.getInt("last_" + pkg, -1);
    }

    void setMode(String pkg, Policy.Mode mode) {
        if (mode == null) {
            prefs.edit().remove("mode_" + pkg).apply();
        } else {
            prefs.edit().putString("mode_" + pkg, mode.name()).apply();
        }
    }

    void setFixed(String pkg, int level) {
        prefs.edit().putString("mode_" + pkg, Policy.Mode.FIXED.name()).putInt("fixed_" + pkg, level).apply();
    }

    void remember(String pkg, int level) {
        prefs.edit().putInt("last_" + pkg, level).apply();
    }

    private static Policy.Mode parse(String value, Policy.Mode fallback) {
        if (value == null) return fallback;
        try {
            return Policy.Mode.valueOf(value);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
