package io.github.hyeokyoo.tabqp;

/**
 * Decides what QuickSettingSceneViewModel.isPortraitPanel() answers in landscape.
 *
 * The tile grid must see "landscape" (8-column grid, landscape arrangement), but the
 * panel frame and header must keep seeing "portrait" so the stock tablet header
 * (clock, date, edit / power / settings / profile) stays on top instead of the
 * phone-landscape side column.
 *
 * Instead of hooking dozens of R8-numbered $$ExternalSyntheticLambda classes (which
 * break on every One UI update), this inspects the immediate caller inside
 * com.android.systemui.samsung.quicksetting.* when isPortraitPanel() is called.
 */
final class OrientationScope {
    private static final String QS_PKG = "com.android.systemui.samsung.quicksetting.";

    /** Answer for landscape orientation based on the immediate QS caller on the stack. */
    static boolean portraitInLandscape() {
        StackTraceElement[] stack = new Throwable().getStackTrace();
        for (int i = 0; i < stack.length; i++) {
            String cls = stack[i].getClassName();
            if (!cls.startsWith(QS_PKG)) continue;
            int dot = cls.lastIndexOf('.');
            String simple = dot >= 0 ? cls.substring(dot + 1) : cls;
            if (simple.equals("QuickSettingSceneViewModel")
                    || simple.startsWith("QuickSettingSceneViewModel$")) {
                continue;
            }
            return matchesPrefix(simple, "SecQuickPanelSceneKt")
                    || matchesPrefix(simple, "SecQuickSettingHeaderKt")
                    || matchesPrefix(simple, "TooltipPositionProvider");
        }
        return false;
    }

    private static boolean matchesPrefix(String simple, String name) {
        return simple.equals(name) || simple.startsWith(name + "$");
    }

    private OrientationScope() {}
}
