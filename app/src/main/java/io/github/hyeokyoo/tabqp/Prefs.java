package io.github.hyeokyoo.tabqp;

import android.os.SystemClock;

import de.robv.android.xposed.XSharedPreferences;

/**
 * Shared preference keys, defaults, and SystemUI-side reader backed by LSPosed/Vector's
 * xposedsharedprefs (SELinux-safe, read-only from hooked targets).
 */
final class Prefs {
    static final String PKG = "io.github.hyeokyoo.tabqp";
    static final String NAME = "tabqp_prefs";

    // Master switch
    static final String KEY_ENABLED = "module_enabled";

    // Live-reloaded preferences (take effect without restarting SystemUI)
    static final String KEY_DUAL_SHADE = "dual_shade";
    static final String KEY_FULL_BLUR = "full_blur";
    static final String KEY_TWO_COL_NOTI = "two_col_noti";
    static final String KEY_TWO_COL_HEADERS = "two_col_headers";

    // Boot-time preferences (read when SystemUI hooks install / layout initializes)
    static final String KEY_LANDSCAPE_8COL = "landscape_8col";
    static final String KEY_TILE_BOX_8COL = "tile_box_8col";
    static final String KEY_ENLARGE_UI = "enlarge_ui";
    static final String KEY_SAFE_MODE_GUARD = "safe_mode_guard";

    // Defaults
    static final boolean DEF_ENABLED = true;
    static final boolean DEF_DUAL_SHADE = true;
    static final boolean DEF_FULL_BLUR = true;
    static final boolean DEF_TWO_COL_NOTI = true;
    static final boolean DEF_TWO_COL_HEADERS = false;
    static final boolean DEF_LANDSCAPE_8COL = true;
    static final boolean DEF_TILE_BOX_8COL = true;
    static final boolean DEF_ENLARGE_UI = true;
    static final boolean DEF_SAFE_MODE_GUARD = true;

    private static final long RELOAD_INTERVAL_MS = 150L;
    private static volatile XSharedPreferences xprefs;
    private static volatile long lastReloadAt;

    private static XSharedPreferences get() {
        XSharedPreferences p = xprefs;
        if (p == null) {
            synchronized (Prefs.class) {
                p = xprefs;
                if (p == null) {
                    p = new XSharedPreferences(PKG, NAME);
                    p.makeWorldReadable();
                    xprefs = p;
                    lastReloadAt = SystemClock.uptimeMillis();
                }
            }
            return p;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastReloadAt >= RELOAD_INTERVAL_MS) {
            lastReloadAt = now;
            if (p.hasFileChanged()) {
                p.reload();
            }
        }
        return p;
    }

    /** Immediately reloads preferences from disk (called at the start of every panel pull). */
    static void forceReload() {
        try {
            XSharedPreferences p = get();
            lastReloadAt = SystemClock.uptimeMillis();
            p.reload();
        } catch (Throwable ignored) {
        }
    }

    private static boolean getBool(String key, boolean def) {
        try {
            return get().getBoolean(key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    static boolean enabled() { return getBool(KEY_ENABLED, DEF_ENABLED); }
    static boolean dualShade() { return enabled() && getBool(KEY_DUAL_SHADE, DEF_DUAL_SHADE); }
    static boolean fullBlur() { return enabled() && getBool(KEY_FULL_BLUR, DEF_FULL_BLUR); }
    static boolean twoColNoti() { return enabled() && getBool(KEY_TWO_COL_NOTI, DEF_TWO_COL_NOTI); }
    static boolean twoColHeaders() { return enabled() && getBool(KEY_TWO_COL_HEADERS, DEF_TWO_COL_HEADERS); }
    static boolean landscape8Col() { return enabled() && getBool(KEY_LANDSCAPE_8COL, DEF_LANDSCAPE_8COL); }
    static boolean tileBox8Col() { return enabled() && getBool(KEY_TILE_BOX_8COL, DEF_TILE_BOX_8COL); }
    static boolean enlargeUi() { return enabled() && getBool(KEY_ENLARGE_UI, DEF_ENLARGE_UI); }
    static boolean safeModeGuard() { return getBool(KEY_SAFE_MODE_GUARD, DEF_SAFE_MODE_GUARD); }

    private Prefs() {}
}
