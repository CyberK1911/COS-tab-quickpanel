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
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Entry point for the ColorOS 17 tablet dual-shade & 8-column quick panel module.
 */
public class MainHook implements IXposedHookLoadPackage {
    static final String TAG = "TabQP";
    static final String SYSTEMUI = "com.android.systemui";
    static final String PAGER_CTRL =
            "com.oplus.systemui.separate.OplusPanelViewPagerController";

    private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);
    private static final long CRASH_WINDOW_MS = 30_000L;
    private static final int CRASH_THRESHOLD = 4;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!SYSTEMUI.equals(lpparam.packageName) || !SYSTEMUI.equals(lpparam.processName)) return;
        ClassLoader cl = lpparam.classLoader;
        if (XposedHelpers.findClassIfExists(PAGER_CTRL, cl) == null) return; // secondary loader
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
        log("loaded in " + lpparam.processName + " (ColorOS 17)");

        installFeature("DualShade", () -> DualShade.install(cl));
        installFeature("TwoColumn", () -> TwoColumn.install(cl));
        if (Prefs.landscape8Col()) {
            installFeature("LandscapeArranger", () -> LandscapeArranger.install(cl));
        }
        if (Prefs.enlargeUi()) {
            installFeature("HeaderButtons", () -> HeaderButtons.install(cl));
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
     * Crash-loop guard: if SystemUI starts repeatedly in a short window (e.g. after an
     * OS update breaks a hook), automatically skip hooks so the tablet stays usable.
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
        return ctx != null && ctx.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
    }

    static void log(String msg) {
        XposedBridge.log(TAG + ": " + msg);
    }
}
