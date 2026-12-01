package io.github.hyeokyoo.tabqp;

import android.content.Context;
import android.content.res.Configuration;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Entry point for the One UI tablet dual-shade & 8-column quick panel module.
 */
public class MainHook implements IXposedHookLoadPackage {
    static final String TAG = "TabQP";
    static final String SYSTEMUI = "com.android.systemui";
    static final String PICKER_LARGE =
            "com.android.systemui.qs.panelresource.SecQSPanelResourceLargePicker";
    static final String SCENE_VM =
            "com.android.systemui.samsung.quicksetting.ui.panel.QuickSettingSceneViewModel";

    private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);
    private static final long CRASH_WINDOW_MS = 30_000L;
    private static final int CRASH_THRESHOLD = 4;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!SYSTEMUI.equals(lpparam.packageName) || !SYSTEMUI.equals(lpparam.processName)) return;
        ClassLoader cl = lpparam.classLoader;
        if (XposedHelpers.findClassIfExists(PICKER_LARGE, cl) == null) return; // secondary loader
        if (!INSTALLED.compareAndSet(false, true)) return; // avoid duplicate install across threads

        if (!Prefs.enabled()) {
            log("disabled by master switch; keeping stock SystemUI");
            return;
        }
        if (Prefs.safeModeGuard() && isCrashLoopSafeMode(lpparam)) {
            log("SAFE MODE: " + CRASH_THRESHOLD + "+ SystemUI starts within "
                    + (CRASH_WINDOW_MS / 1000) + "s; skipping all hooks");
            return;
        }
        log("loaded in " + lpparam.processName);

        boolean land8 = Prefs.landscape8Col();
        installFeature("hookPicker", () -> hookPicker(cl));
        if (land8) {
            installFeature("hookLandscapeLayout", () -> hookLandscapeLayout(cl));
            installFeature("hookLandscapeEdit", () -> hookLandscapeEdit(cl));
        }
        installFeature("DualShade", () -> DualShade.install(cl));
        if (Prefs.enlargeUi()) {
            installFeature("HeaderButtons", () -> HeaderButtons.install(cl));
        }
        installFeature("TwoColumn", () -> TwoColumn.install(cl));
        if (land8) {
            installFeature("DefaultLandscape", () -> DefaultLandscape.install(cl));
            installFeature("LandscapeArranger", () -> LandscapeArranger.install(cl));
            installFeature("GridHeightFix", () -> GridHeightFix.install(cl));
        }
    }

    private interface FeatureInstaller {
        void install() throws Throwable;
    }

    private static void installFeature(String name, FeatureInstaller installer) {
        try {
            installer.install();
        } catch (Throwable t) {
            log(name + " failed: " + t);
        }
    }

    /**
     * Crash-loop guard: if SystemUI starts repeatedly in a short window (e.g. after a
     * One UI update breaks a hook), automatically skip hooks so the tablet stays usable.
     */
    private static boolean isCrashLoopSafeMode(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            if ("0".equals(XposedHelpers.callStaticMethod(Class.forName("android.os.SystemProperties"),
                    "get", "debug.tabqp.safemode", ""))) {
                return false;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (lpparam.appInfo == null || lpparam.appInfo.dataDir == null) return false;
            File marker = new File(lpparam.appInfo.dataDir, "code_cache/tabqp_boot.log");
            long now = System.currentTimeMillis();
            List<Long> recent = new ArrayList<>();
            if (marker.isFile() && marker.length() < 4096) {
                byte[] buf = new byte[(int) marker.length()];
                try (FileInputStream in = new FileInputStream(marker)) {
                    int n = in.read(buf);
                    if (n > 0) {
                        for (String line : new String(buf, 0, n, StandardCharsets.UTF_8).split("\n")) {
                            String s = line.trim();
                            if (s.isEmpty()) continue;
                            try {
                                long ts = Long.parseLong(s);
                                if (now >= ts && now - ts <= CRASH_WINDOW_MS) recent.add(ts);
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                }
            }
            recent.add(now);
            StringBuilder sb = new StringBuilder();
            for (Long ts : recent) sb.append(ts).append('\n');
            File parent = marker.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (FileOutputStream out = new FileOutputStream(marker, false)) {
                out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
            return recent.size() >= CRASH_THRESHOLD;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean isLandscape(Context ctx) {
        return ctx.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
    }

    /**
     * On tablets isPortraitPanel() is always true (pop-over), so the panel keeps the
     * 4-column portrait grid. Returning false in landscape for grid composables makes
     * Samsung's own renderer use the 8-column landscape grid while the header stays on top.
     */
    private static void hookLandscapeLayout(ClassLoader cl) {
        Class<?> vm = XposedHelpers.findClass(SCENE_VM, cl);
        XposedHelpers.findAndHookMethod(vm, "isPortraitPanel", Configuration.class,
                new XC_MethodHook() {
                    private boolean logged;

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Configuration c = (Configuration) param.args[0];
                        if (c != null && c.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                            if (!logged) {
                                logged = true;
                                log("isPortraitPanel stack-scoped override active");
                            }
                            param.setResult(OrientationScope.portraitInLandscape());
                        }
                    }
                });
        log("landscape layout hook installed");
    }

    /**
     * Turns on Samsung's "separate landscape layout" (QuickStar landscape edit) on
     * tablets. The landscape panel then shows, and the edit screen edits, the 8-column
     * layout exactly as it appears, instead of editing the 4-column portrait layout.
     *
     * Stock QuickSettingTilePanel's screenType LaunchedEffect checks isPopOverEnabled()
     * and forces _currentScreenType to PORTRAIT on tablets, causing saves to hit
     * gridTiles_PORTRAIT. Returning false from isPopOverEnabled() only for coroutines
     * inside QuickSettingTilePanelKt lets stock compute LANDSCAPE cleanly without
     * hardcoding any lambda numbers ($6$1/$7$1) or Kotlin delegate fields ($$delegate_2).
     */
    private static void hookLandscapeEdit(ClassLoader cl) {
        XposedHelpers.findAndHookMethod("com.android.systemui.util.SettingsHelper", cl,
                "getAllowedPanelLandscapeEdit", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        param.setResult(true);
                    }
                });

        Class<?> vm = XposedHelpers.findClass(SCENE_VM, cl);
        XposedHelpers.findAndHookMethod(vm, "isPopOverEnabled", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!Boolean.TRUE.equals(param.getResult())) return;
                if (isTilePanelCoroutineCaller()) {
                    param.setResult(false);
                }
            }
        });

        // Belt-and-suspenders: whenever PanelItemStoreImpl updates active items, verify
        // _currentScreenType matches the list backing _qsPanelItems.
        Class<?> storeCls = XposedHelpers.findClass(LandscapeArranger.STORE, cl);
        Class<?> screenType = XposedHelpers.findClass(
                "com.android.systemui.samsung.quicksetting.ui.panel.ScreenType", cl);
        Object portType = XposedHelpers.getStaticObjectField(screenType, "PORTRAIT");
        Object landType = XposedHelpers.getStaticObjectField(screenType, "LANDSCAPE");
        Object coverType = XposedHelpers.getStaticObjectField(screenType, "COVER");
        XposedHelpers.findAndHookMethod(storeCls, "updateQsPanelItems", List.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    Object store = param.thisObject;
                    Object active = XposedHelpers.callMethod(
                            XposedHelpers.getObjectField(store, "_qsPanelItems"), "getValue");
                    Object target;
                    if (active == XposedHelpers.getObjectField(store, "_coverPanelItems")) {
                        target = coverType;
                    } else if (active == XposedHelpers.getObjectField(store, "_landscapePanelItems")) {
                        target = landType;
                    } else {
                        target = portType;
                    }
                    Object curFlow = XposedHelpers.getObjectField(store, "_currentScreenType");
                    if (XposedHelpers.callMethod(curFlow, "getValue") != target) {
                        XposedHelpers.callMethod(curFlow, "setValue", target);
                        log("screenType synced -> " + target);
                    }
                } catch (Throwable t) {
                    log("syncScreenType error: " + t);
                }
            }
        });
        log("landscape edit forced on + resilient screenType sync installed");
    }

    private static boolean isTilePanelCoroutineCaller() {
        StackTraceElement[] stack = new Throwable().getStackTrace();
        for (int i = 0; i < stack.length; i++) {
            String cls = stack[i].getClassName();
            if (cls.startsWith("com.android.systemui.samsung.quicksetting.ui.panel.QuickSettingTilePanelKt$")) {
                return "invokeSuspend".equals(stack[i].getMethodName());
            }
            if (cls.equals("com.android.systemui.samsung.quicksetting.ui.panel.QuickSettingTilePanelKt")) {
                return false; // direct call from QuickSettingTilePanel (e.g. fading edge ratio) keeps true
            }
        }
        return false;
    }

    private static final ThreadLocal<Boolean> IN_NOTI_SIDE_PAD = new ThreadLocal<>();

    private static void hookPicker(ClassLoader cl) {
        Class<?> large = XposedHelpers.findClass(PICKER_LARGE, cl);
        // Stock getNotificationSidePadding multiplies getPanelWidth() by a ratio.
        // When dual shade is off (or on lockscreen), keep stock panelWidth inside that call
        // so stock notification popover padding is never inflated by our wide QS card width.
        XposedHelpers.findAndHookMethod(large, "getNotificationSidePadding", Context.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!DualShade.isDual()) IN_NOTI_SIDE_PAD.set(Boolean.TRUE);
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                IN_NOTI_SIDE_PAD.remove();
            }
        });
        // Landscape: both cards get the same width, with equal outer margins and gap
        // (the pop-over margin). The notification card is the NSSL rows plus NotiCard padding.
        XposedHelpers.findAndHookMethod(large, "getPanelWidth", Context.class, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    if (Boolean.TRUE.equals(IN_NOTI_SIDE_PAD.get())) return;
                    Context ctx = (Context) param.args[0];
                    if (!isLandscape(ctx)) return;
                    if (!Prefs.dualShade() && !Prefs.landscape8Col()) return;
                    param.setResult(cardWidth(param.thisObject, ctx));
                } catch (Throwable t) {
                    log("getPanelWidth hook error: " + t);
                }
            }
        });
        XposedHelpers.findAndHookMethod(large, "getNSSLWidth", Context.class, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    if (!Prefs.dualShade()) return;
                    Context ctx = (Context) param.args[0];
                    // Lock screen keeps the stock width.
                    int state = DualShade.statusBarState();
                    if (state == 1 || state == 2) return;
                    int side = (Integer) XposedHelpers.callMethod(param.thisObject, "getNotificationSidePadding", ctx);
                    int pad = NotiCard.dp(ctx, NotiCard.CARD_PAD_DP);
                    if (isLandscape(ctx)) {
                        param.setResult(cardWidth(param.thisObject, ctx) - 2 * pad + 2 * side);
                        return;
                    }
                    // Portrait: QS keeps its stock width (380dp, the user's 4-column layout) and
                    // the notification card fills the rest with symmetric outer margins and gap.
                    int display = ctx.getResources().getDisplayMetrics().widthPixels;
                    int qs = (Integer) XposedHelpers.callMethod(param.thisObject, "getPanelWidth", ctx);
                    int margin = (Integer) XposedHelpers.callMethod(param.thisObject, "getPopOverMargin", ctx);
                    int notiCardW = display - qs - 3 * margin;
                    int nsslW = notiCardW - 2 * pad + 2 * side;
                    if (nsslW > 0) param.setResult(nsslW);
                } catch (Throwable t) {
                    log("getNSSLWidth hook error: " + t);
                }
            }
        });
        log("picker hooks installed");
    }

    /** Landscape card width: (display - 3 margins) / 2. */
    static int cardWidth(Object picker, Context ctx) {
        int display = ctx.getResources().getDisplayMetrics().widthPixels;
        int margin = (Integer) XposedHelpers.callMethod(picker, "getPopOverMargin", ctx);
        return (display - 3 * margin) / 2;
    }

    static void log(String msg) {
        XposedBridge.log(TAG + ": " + msg);
    }
}
