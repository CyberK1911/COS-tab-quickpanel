package io.github.hyeokyoo.tabqp;

import android.content.res.Configuration;
import android.content.res.Resources;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Size tweaks from the reference design, applied to the dimen resources the compose QS reads:
 *  - header buttons (edit, power, settings) and the account picture: 1.3x, always;
 *  - round tiles: 1.2x in landscape, so 8 tiles fill a tile box row.
 */
final class HeaderButtons {
    static final String[] NAMES = {
            "sec_qs_button_width", "sec_qs_button_height", "sec_qs_mum_user_avatar_diameter",
            "sec_qs_buttons_container_height", "qs_panel_header_content_height",
            "sec_style_qs_tile_image_size", "sec_style_qs_tile_icon_size"};
    static final float[] SCALE = {1.3f, 1.3f, 1.3f, 1.3f, 1.3f, 1.2f, 1.2f};
    static final boolean[] LANDSCAPE_ONLY = {false, false, false, false, false, true, true};
    private static volatile int[] ids;

    static void install(ClassLoader cl) {
        XC_MethodHook scale = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    int id = (Integer) param.args[0];
                    if ((id >>> 24) == 0x01) return; // framework resource
                    Resources res = (Resources) param.thisObject;
                    int i = index(res, id);
                    if (i < 0) return;
                    if (LANDSCAPE_ONLY[i] && res.getConfiguration().orientation != Configuration.ORIENTATION_LANDSCAPE) {
                        return;
                    }
                    Object r = param.getResult();
                    if (r instanceof Float) param.setResult((Float) r * SCALE[i]);
                    else if (r instanceof Integer) param.setResult(Math.round((Integer) r * SCALE[i]));
                } catch (Throwable ignored) {
                }
            }
        };
        XposedHelpers.findAndHookMethod(Resources.class, "getDimension", int.class, scale);
        XposedHelpers.findAndHookMethod(Resources.class, "getDimensionPixelSize", int.class, scale);
        MainHook.log("size hooks installed");
    }

    private static int index(Resources res, int id) {
        int[] a = ids;
        if (a == null) {
            int[] r = new int[NAMES.length];
            for (int i = 0; i < NAMES.length; i++) {
                r[i] = res.getIdentifier(NAMES[i], "dimen", MainHook.SYSTEMUI);
                if (r[i] == 0) return -1; // not SystemUI's resources (yet): try again later
            }
            ids = a = r;
        }
        for (int i = 0; i < a.length; i++) if (a[i] == id) return i;
        return -1;
    }

    private HeaderButtons() {}
}
