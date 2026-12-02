package io.github.hyeokyoo.tabqp;

import android.view.View;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Scales ColorOS 17's Quick Settings header action buttons on large tablet screens
 * when "Enlarge UI" is enabled.
 */
final class HeaderButtons {
    static final String SIMPLE_HEADER = "com.oplus.systemui.separate.OplusQSSimpleHeader";
    static final float BUTTON_SCALE = 1.25f;

    static void install(ClassLoader cl) {
        Class<?> header = XposedHelpers.findClassIfExists(SIMPLE_HEADER, cl);
        if (header == null) {
            MainHook.log("OplusQSSimpleHeader not found; skipping HeaderButtons");
            return;
        }
        XposedBridge.hookAllMethods(header, "updateButtonAndDateView", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!Prefs.enlargeUi()) return;
                try {
                    Object self = param.thisObject;
                    scaleField(self, "settingsButton");
                    scaleField(self, "editButton");
                    scaleField(self, "powerButton");
                } catch (Throwable ignored) {
                }
            }
        });
        MainHook.log("HeaderButtons hook installed");
    }

    private static void scaleField(Object target, String fieldName) {
        try {
            Object v = XposedHelpers.getObjectField(target, fieldName);
            if (v instanceof View) {
                View view = (View) v;
                view.setScaleX(BUTTON_SCALE);
                view.setScaleY(BUTTON_SCALE);
            }
        } catch (Throwable ignored) {
        }
    }
}
