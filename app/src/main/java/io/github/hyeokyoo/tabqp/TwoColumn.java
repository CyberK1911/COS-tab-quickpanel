package io.github.hyeokyoo.tabqp;

import android.content.res.Configuration;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Landscape dual shade: notifications in two columns, grouped by stock One UI / AOSP categories:
 *  - Left  (col 0): live activities -> highlights -> conversations -> alerting/normal
 *  - Right (col 1): regular ongoing -> insignificant / silent / bundles
 * When either column is empty, falls back to full-width one column. Portrait stays one column.
 *
 * The stock stack algorithm is inlined into NSSL's pre-draw listener, so:
 *  A/B  rows are measured at column width (side padding is enlarged only inside NSSL.onMeasure),
 *  C    positions are rewritten right before NotificationShelf.updateState (after the stock
 *       clipping loop, before alpha/apply),
 *  D    the content height (scroll range) is the taller column,
 *  E    hit-testing also checks x,
 *  F    group children always keep translationX = 0 relative to their summary row (fixes
 *       auto-grouped / heads-up rows keeping a stale column offset and overlapping the center).
 * On by default; `adb shell setprop debug.tabqp.twocol 0` turns it off.
 */
final class TwoColumn {
    static final String NSSL = "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout";
    static final String ROW = "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow";
    static final String DECOR = "com.android.systemui.statusbar.notification.row.StackScrollerDecorView";
    static final String VIEW_STATE = "com.android.systemui.statusbar.notification.stack.ViewState";

    static final int LIVE = 0, HIGHLIGHT = 1, CONV = 2, ALERT = 3; // col 0 (left)
    static final int ONGOING = 4, SILENT = 5;                       // col 1 (right)
    static final int CAT_COUNT = 6;
    static final int LEFT_CAT_LIMIT = 4;
    static final float MIN_COL_WIDTH_DP = 220f;
    private static final int MAX_CONSECUTIVE_ERRORS = 5;

    private static final ThreadLocal<int[]> MEASURING = new ThreadLocal<>(); // {size, called, realPad}
    static volatile boolean tripped, measuredTwoCol, xDirty, placed, relayoutPosted;
    static volatile int colW, gap;
    static volatile float maxBottom = Float.NaN; // NSSL coords, bottom of the taller column
    private static int consecutiveErrors;
    private static long propCheckedAt;
    private static boolean propOn;
    private static Class<?> rowClass, decorClass, viewStateClass;
    private static int tagAnimTransX;

    // Cached reflected fields for hot pre-draw / touch paths
    private static Field fSuppressMeasure, fSidePad, fShelf, fDismissTransX, fIsExpanded;
    private static Field fAlgo, fAmbientState, fMinInteractH, fTopHun;
    private static Field fPadBetween, fStackY, fVisibleChildren;
    private static Field fViewState, fActualH, fClipTop, fClipBottom;
    private static Field fEntryAdapter, fIsSummary, fChildrenContainer, fAttachedChildren;
    private static Field fIsHeadsUp, fNotiParent, fHunDisappear;
    private static Field fVsX, fVsY, fVsHidden, fVsInShelf, fVsClipTop, fVsClipBottom;

    static void install(ClassLoader cl) {
        Class<?> shelfCls = XposedHelpers.findClassIfExists("com.android.systemui.statusbar.NotificationShelf", cl);
        if (shelfCls == null || !hasMethod(shelfCls, "updateState")) {
            MainHook.log("NotificationShelf.updateState not present on ColorOS 17; keeping single-column notifications");
            return;
        }
        rowClass = XposedHelpers.findClass(ROW, cl);
        decorClass = XposedHelpers.findClass(DECOR, cl);
        viewStateClass = XposedHelpers.findClass(VIEW_STATE, cl);
        try {
            tagAnimTransX = XposedHelpers.getStaticIntField(viewStateClass, "TAG_ANIMATOR_TRANSLATION_X");
        } catch (Throwable ignored) {
            tagAnimTransX = 0;
        }
        Class<?> nssl = XposedHelpers.findClass(NSSL, cl);
        initFields(cl, nssl);

        // A. Mark the measure pass & temporarily enlarge side padding to column width; restore after.
        XposedHelpers.findAndHookMethod(nssl, "onMeasure", int.class, int.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    ViewGroup v = (ViewGroup) param.thisObject;
                    if (!want(v)) return;
                    int width = View.MeasureSpec.getSize((Integer) param.args[0]);
                    int pad = getInt(fSidePad, v, "mSidePaddings", 0);
                    int g = Math.max(pad, DualShade.dp(v.getContext(), 12f));
                    int c = (width - 2 * pad - g) / 2;
                    float density = v.getResources().getDisplayMetrics().density;
                    if (c < Math.round(MIN_COL_WIDTH_DP * density)) return;
                    MEASURING.set(new int[]{width, 1, pad});
                    gap = g;
                    colW = c;
                    setInt(fSidePad, v, "mSidePaddings", (width - c) / 2);
                } catch (Throwable t) {
                    recordError(t);
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                int[] m = MEASURING.get();
                MEASURING.remove();
                relayoutPosted = false;
                try {
                    ViewGroup v = (ViewGroup) param.thisObject;
                    if (m == null) {
                        if (getBool(fSuppressMeasure, v, "mSuppressChildrenMeasureAndLayout", false)) return;
                        if (measuredTwoCol) xDirty = true;
                        measuredTwoCol = false;
                        return;
                    }
                    if (m[1] == 0) return; // early return in stock onMeasure: keep previous state
                    setInt(fSidePad, v, "mSidePaddings", m[2]);
                    measuredTwoCol = true;
                    Object shelf = getObj(fShelf, v, "mShelf");
                    if (shelf != null) {
                        int w = View.MeasureSpec.makeMeasureSpec(m[0] - 2 * m[2], View.MeasureSpec.EXACTLY);
                        int h = View.MeasureSpec.makeMeasureSpec(View.MeasureSpec.getSize((Integer) param.args[1]),
                                View.MeasureSpec.UNSPECIFIED);
                        XposedHelpers.callMethod(v, "measureChild", shelf, w, h);
                    }
                } catch (Throwable t) {
                    recordError(t);
                }
            }
        });

        // C. Re-place rows after the stock clipping loop.
        XposedBridge.hookAllMethods(XposedHelpers.findClass("com.android.systemui.statusbar.NotificationShelf", cl),
                "updateState", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args.length != 2) return;
                        try {
                            place((View) param.thisObject, param.args[0]);
                        } catch (Throwable t) {
                            recordError(t);
                        }
                    }
                });

        // D. Content height = taller column.
        XposedBridge.hookAllMethods(XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.stack.NotificationStackSizeCalculator", cl),
                "computeHeight", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!measuredTwoCol || tripped || param.args.length < 2) return;
                        if (!(param.args[1] instanceof Integer) || (Integer) param.args[1] != -1) return;
                        try {
                            ViewGroup v = (ViewGroup) param.args[0];
                            Object algo = getObj(fAlgo, v, "mStackScrollAlgorithm");
                            float pad = getFloat(fPadBetween, algo, "mPaddingBetweenElements", 0f);
                            float seq = 0;
                            float[] col = new float[2];
                            for (int i = 0; i < v.getChildCount(); i++) {
                                View c = v.getChildAt(i);
                                if (!rowClass.isInstance(c) || c.getVisibility() == View.GONE) continue;
                                float h = (Integer) XposedHelpers.callMethod(c, "getIntrinsicHeight") + pad;
                                seq += h;
                                col[column(c)] += h;
                            }
                            float extra = seq - Math.max(col[0], col[1]);
                            float r = (Float) param.getResult() - extra;
                            if (extra > 0 && Float.isFinite(r) && r >= 0) param.setResult(r);
                        } catch (Throwable t) {
                            recordError(t);
                        }
                    }
                });

        // E. Hit-testing with x. ColorOS 17 signature: (float x, boolean requireMinHeight, boolean ignoreDecors, float y)
        XposedHelpers.findAndHookMethod(nssl, "getChildAtPosition", float.class, boolean.class, boolean.class, float.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!placed || !measuredTwoCol || tripped) return;
                        try {
                            param.setResult(childAt((ViewGroup) param.thisObject, (Float) param.args[0],
                                    (Float) param.args[3], (Boolean) param.args[1], (Boolean) param.args[2]));
                        } catch (Throwable t) {
                            recordError(t);
                        }
                    }
                });

        // F. Reset stale column translationX when a top-level row moves into a group container.
        //    ExpandableView.resetViewState copies getTranslationX() into mViewState.mXTranslation
        //    for attached children too, so a row auto-grouped from left/right column would keep
        //    +/-half relative to its summary row forever (overlapping the center or clipping off-side).
        XposedHelpers.findAndHookMethod(rowClass, "addChildNotification", rowClass, int.class, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.args[0] instanceof View) {
                    clearRowX((View) param.args[0]);
                }
            }
        });
        MainHook.log("two column hooks installed");
    }

    private static void initFields(ClassLoader cl, Class<?> nssl) {
        fSuppressMeasure = XposedHelpers.findFieldIfExists(nssl, "mSuppressChildrenMeasureAndLayout");
        fSidePad = XposedHelpers.findFieldIfExists(nssl, "mSidePaddings");
        fShelf = XposedHelpers.findFieldIfExists(nssl, "mShelf");
        fDismissTransX = XposedHelpers.findFieldIfExists(nssl, "mDismissUsingRowTranslationX");
        fIsExpanded = XposedHelpers.findFieldIfExists(nssl, "mIsExpanded");
        fAlgo = XposedHelpers.findFieldIfExists(nssl, "mStackScrollAlgorithm");
        fAmbientState = XposedHelpers.findFieldIfExists(nssl, "mAmbientState");
        fMinInteractH = XposedHelpers.findFieldIfExists(nssl, "mMinInteractionHeight");
        fTopHun = XposedHelpers.findFieldIfExists(nssl, "mTopHeadsUpRow");

        Class<?> algo = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.notification.stack.StackScrollAlgorithm", cl);
        if (algo != null) fPadBetween = XposedHelpers.findFieldIfExists(algo, "mPaddingBetweenElements");
        Class<?> ambient = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.notification.stack.AmbientState", cl);
        if (ambient != null) fStackY = XposedHelpers.findFieldIfExists(ambient, "mStackY");
        Class<?> algoState = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.notification.stack.StackScrollAlgorithm$StackScrollAlgorithmState", cl);
        if (algoState != null) fVisibleChildren = XposedHelpers.findFieldIfExists(algoState, "visibleChildren");

        Class<?> exp = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.notification.row.ExpandableView", cl);
        if (exp != null) {
            fViewState = XposedHelpers.findFieldIfExists(exp, "mViewState");
            fActualH = XposedHelpers.findFieldIfExists(exp, "mActualHeight");
            fClipTop = XposedHelpers.findFieldIfExists(exp, "mClipTopAmount");
            fClipBottom = XposedHelpers.findFieldIfExists(exp, "mClipBottomAmount");
        }
        fEntryAdapter = XposedHelpers.findFieldIfExists(rowClass, "mEntryAdapter");
        fIsSummary = XposedHelpers.findFieldIfExists(rowClass, "mIsSummaryWithChildren");
        fChildrenContainer = XposedHelpers.findFieldIfExists(rowClass, "mChildrenContainer");
        fIsHeadsUp = XposedHelpers.findFieldIfExists(rowClass, "mIsHeadsUp");
        fNotiParent = XposedHelpers.findFieldIfExists(rowClass, "mNotificationParent");
        fHunDisappear = XposedHelpers.findFieldIfExists(rowClass, "mHeadsupDisappearRunning");

        Class<?> childrenCont = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.notification.stack.NotificationChildrenContainer", cl);
        if (childrenCont != null) fAttachedChildren = XposedHelpers.findFieldIfExists(childrenCont, "mAttachedChildren");

        Class<?> expState = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.notification.stack.ExpandableViewState", cl);
        fVsX = XposedHelpers.findFieldIfExists(viewStateClass, "mXTranslation");
        fVsY = XposedHelpers.findFieldIfExists(viewStateClass, "mYTranslation");
        fVsHidden = XposedHelpers.findFieldIfExists(viewStateClass, "hidden");
        if (expState != null) {
            fVsInShelf = XposedHelpers.findFieldIfExists(expState, "inShelf");
            fVsClipTop = XposedHelpers.findFieldIfExists(expState, "clipTopAmount");
            fVsClipBottom = XposedHelpers.findFieldIfExists(expState, "clipBottomAmount");
        }
    }

    static boolean isMeasuredTwoCol() {
        return measuredTwoCol && !tripped;
    }

    static boolean isTwoColActive() {
        return measuredTwoCol && placed && !tripped;
    }

    static boolean want(View nssl) {
        if (tripped || !Prefs.twoColNoti() || !prop()) return false;
        if (nssl.getResources().getConfiguration().orientation != Configuration.ORIENTATION_LANDSCAPE) return false;
        if (!DualShade.panelOpen() || !DualShade.isDual()) return false;
        return nssl instanceof ViewGroup && hasBothColumns((ViewGroup) nssl);
    }

    private static boolean hasBothColumns(ViewGroup nssl) {
        boolean left = false, right = false;
        for (int i = 0; i < nssl.getChildCount(); i++) {
            View c = nssl.getChildAt(i);
            if (!rowClass.isInstance(c) || c.getVisibility() == View.GONE) continue;
            if (column(c) == 0) left = true;
            else right = true;
            if (left && right) return true;
        }
        return false;
    }

    private static boolean prop() {
        long now = SystemClock.uptimeMillis();
        if (now - propCheckedAt > 1000) {
            propCheckedAt = now;
            try {
                // On by default; `adb shell setprop debug.tabqp.twocol 0` is the kill switch.
                propOn = !"0".equals(XposedHelpers.callStaticMethod(Class.forName("android.os.SystemProperties"),
                        "get", "debug.tabqp.twocol", ""));
            } catch (Throwable t) {
                propOn = true;
            }
        }
        return propOn;
    }

    private static void recordError(Throwable t) {
        consecutiveErrors++;
        if (consecutiveErrors == 1 || consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
            MainHook.log("two column error (" + consecutiveErrors + "/" + MAX_CONSECUTIVE_ERRORS + "): " + t);
        }
        if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
            tripped = true;
        }
    }

    @SuppressWarnings("unchecked")
    static void place(View shelf, Object algoState) {
        if (!(shelf.getParent() instanceof ViewGroup)) return;
        ViewGroup nssl = (ViewGroup) shelf.getParent();
        boolean want = want(nssl);
        if (want != measuredTwoCol && !relayoutPosted) {
            relayoutPosted = true;
            nssl.post(nssl::requestLayout);
        }
        if (!measuredTwoCol) {
            placed = false;
            maxBottom = Float.NaN;
            consecutiveErrors = 0;
            if (xDirty) {
                xDirty = false;
                for (int i = 0; i < nssl.getChildCount(); i++) {
                    View child = nssl.getChildAt(i);
                    clearRowX(child);
                    resetGroupChildrenX(child);
                }
            }
            return;
        }
        if (getBool(fDismissTransX, nssl, "mDismissUsingRowTranslationX", false)
                || !getBool(fIsExpanded, nssl, "mIsExpanded", false)) {
            placed = false;
            return;
        }
        List<Object> vis = (List<Object>) getObj(fVisibleChildren, algoState, "visibleChildren");
        if (vis == null) {
            placed = false;
            return;
        }
        Object algo = getObj(fAlgo, nssl, "mStackScrollAlgorithm");
        float padY = getFloat(fPadBetween, algo, "mPaddingBetweenElements", 0f);
        List<View>[] cats = new List[CAT_COUNT];
        for (int i = 0; i < CAT_COUNT; i++) cats[i] = new ArrayList<>();
        float topNormal = Float.MAX_VALUE;
        float topAny = Float.MAX_VALUE;
        for (Object o : vis) {
            View v = (View) o;
            Object s = getObj(fViewState, v, "mViewState");
            if (s == null) continue;
            if (rowClass.isInstance(v)) {
                resetGroupChildrenX(v);
                float vy = getFloat(fVsY, s, "mYTranslation", Float.NaN);
                if (Float.isFinite(vy)) {
                    topAny = Math.min(topAny, vy);
                    if (!isPinned(v) && !isHeadsUpAnimatingAway(v)) {
                        topNormal = Math.min(topNormal, vy);
                    }
                }
                cats[category(v)].add(v);
            } else {
                // Section headers / footer hidden in two-column mode.
                setBool(fVsHidden, s, "hidden", true);
            }
        }
        float top = topNormal != Float.MAX_VALUE ? topNormal : topAny;
        if (top == Float.MAX_VALUE || !Float.isFinite(top)) {
            placed = false;
            return;
        }
        Object ambient = getObj(fAmbientState, nssl, "mAmbientState");
        float clipLine = getFloat(fStackY, ambient, "mStackY", Float.NaN);
        float half = (colW + gap) / 2f;
        float[] cur = {top, top};
        for (int cat = 0; cat < CAT_COUNT; cat++) {
            int c = cat < LEFT_CAT_LIMIT ? 0 : 1;
            float x = c == 0 ? -half : half;
            for (View v : cats[cat]) {
                Object s = getObj(fViewState, v, "mViewState");
                if (s == null) continue;
                float y = cur[c];
                if (!Float.isFinite(y)) continue;
                XposedHelpers.callMethod(s, "setXTranslation", x);
                XposedHelpers.callMethod(s, "setYTranslation", "TabQP.twocol", y);
                int h = (Integer) XposedHelpers.callMethod(v, "getIntrinsicHeight");
                int clip = Float.isFinite(clipLine) && y < clipLine ? (int) Math.ceil(clipLine - y) : 0;
                setBool(fVsHidden, s, "hidden", clip >= h);
                setBool(fVsInShelf, s, "inShelf", false);
                setInt(fVsClipTop, s, "clipTopAmount", Math.min(clip, h));
                setInt(fVsClipBottom, s, "clipBottomAmount", 0);
                cur[c] += h + padY;
            }
        }
        maxBottom = Math.max(cur[0], cur[1]) - padY;
        xDirty = true;
        placed = true;
        consecutiveErrors = 0;
    }

    static void resetForNonDual(ViewGroup nssl) {
        if (nssl == null) return;
        placed = false;
        measuredTwoCol = false;
        maxBottom = Float.NaN;
        xDirty = false;
        for (int i = 0; i < nssl.getChildCount(); i++) {
            View child = nssl.getChildAt(i);
            clearRowX(child);
            resetGroupChildrenX(child);
        }
        nssl.requestLayout();
    }

    private static void clearRowX(View v) {
        if (v == null) return;
        if (tagAnimTransX != 0 && viewStateClass != null) {
            try {
                XposedHelpers.callStaticMethod(viewStateClass, "abortAnimation", v, tagAnimTransX);
            } catch (Throwable ignored) {
            }
        }
        if (v.getTranslationX() != 0f) v.setTranslationX(0f);
        try {
            Object s = getObj(fViewState, v, "mViewState");
            if (s != null && getFloat(fVsX, s, "mXTranslation", 0f) != 0f) {
                XposedHelpers.callMethod(s, "setXTranslation", 0f);
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private static void resetGroupChildrenX(View row) {
        if (!rowClass.isInstance(row)) return;
        try {
            if (!getBool(fIsSummary, row, "mIsSummaryWithChildren", false)) return;
            Object container = getObj(fChildrenContainer, row, "mChildrenContainer");
            if (container == null) return;
            List<View> children = (List<View>) getObj(fAttachedChildren, container, "mAttachedChildren");
            if (children == null) return;
            for (int i = 0; i < children.size(); i++) {
                View child = children.get(i);
                if (child == null) continue;
                Object cs = getObj(fViewState, child, "mViewState");
                if (child.getTranslationX() != 0f
                        || (cs != null && getFloat(fVsX, cs, "mXTranslation", 0f) != 0f)) {
                    clearRowX(child);
                }
                resetGroupChildrenX(child);
            }
        } catch (Throwable ignored) {
        }
    }

    static boolean isPinned(View row) {
        try {
            return (Boolean) XposedHelpers.callMethod(row, "isPinned");
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean isHeadsUpAnimatingAway(View row) {
        return getBool(fHunDisappear, row, "mHeadsupDisappearRunning", false);
    }

    static int column(View row) {
        return category(row) < LEFT_CAT_LIMIT ? 0 : 1;
    }

    /**
     * Stock One UI / AOSP definitions:
     *  - Left:  LIVE (ongoing activity / live updates / colorized FGS), HIGHLIGHT (One UI AI
     *           highlights), CONV (non-silent people), ALERT (default / priority / heads-up).
     *  - Right: ONGOING (regular ongoing / progress), SILENT (insignificant / ambient / bundles /
     *           importance < default, including silent conversations as in AOSP).
     * A group follows its summary, as stock does.
     */
    static int category(View row) {
        return single(row);
    }

    static int single(View row) {
        Object a = getObj(fEntryAdapter, row, "mEntryAdapter");
        if (a == null) return ALERT;
        int bucket = intCall(a, "getSectionBucket", -1);
        // 1. Live activities (Now Bar / Ongoing Activity / Promoted Ongoing / RON / Colorized FGS) -> Left top
        if (bucket == 1003 || bucket == 3 || boolCall(a, "isOngoingActivity")
                || boolCall(a, "isPromotedOngoing") || boolCall(a, "isRON")) {
            return LIVE;
        }
        // 2. Notification Highlights (One UI AI importance filter) -> Left below live activities
        if (bucket == 1004 || boolCall(a, "isHighlightsStyle")) {
            return HIGHLIGHT;
        }
        // 3. Regular ongoing (non-live) -> Right top
        if (boolCall(a, "isProgressStyle") || sbnOngoing(a)) {
            return ONGOING;
        }
        // 4. Silent / insignificant / ambient / bundles (importance < default) -> Right below ongoing
        if (bucket == 6 || (bucket >= 10 && bucket <= 13)
                || boolCall(a, "isInsignificant") || boolCall(a, "isAmbient")) {
            return SILENT;
        }
        int imp = intCall(a, "getImportance", 3);
        if (imp >= 0 && imp < 3) return SILENT;
        // 5. Non-silent conversations -> Left
        if (bucket == 7 || bucket == 4 || intCall(a, "getPeopleNotificationType", 0) != 0) return CONV;
        // 6. Normal alerting notifications (HeadsUp 2, Favorite 1002, SemPriority 1009, Alerting 5, etc.) -> Left
        return ALERT;
    }

    private static boolean sbnOngoing(Object a) {
        try {
            Object sbn = XposedHelpers.callMethod(a, "getSbn");
            return sbn != null && (Boolean) XposedHelpers.callMethod(sbn, "isOngoing");
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean boolCall(Object o, String m) {
        try {
            Object r = XposedHelpers.callMethod(o, m);
            return r instanceof Boolean && (Boolean) r;
        } catch (Throwable t) {
            return false;
        }
    }

    private static int intCall(Object o, String m, int def) {
        try {
            Object r = XposedHelpers.callMethod(o, m);
            return r instanceof Integer ? (Integer) r : def;
        } catch (Throwable t) {
            return def;
        }
    }

    /** Stock getChildAtPosition with an x test against the child's own (translated) bounds. */
    static Object childAt(ViewGroup nssl, float x, float y, boolean requireMinHeight, boolean ignoreDecors) {
        int min = getInt(fMinInteractH, nssl, "mMinInteractionHeight", 0);
        boolean expanded = getBool(fIsExpanded, nssl, "mIsExpanded", false);
        Object topHun = getObj(fTopHun, nssl, "mTopHeadsUpRow");
        for (int i = 0; i < nssl.getChildCount(); i++) {
            View c = nssl.getChildAt(i);
            if (c.getVisibility() != View.VISIBLE) continue;
            if (ignoreDecors && decorClass.isInstance(c)) continue;
            float ty = c.getTranslationY();
            float top = Math.max(getInt(fClipTop, c, "mClipTopAmount", 0), 0) + ty;
            float bottom = getInt(fActualH, c, "mActualHeight", c.getHeight()) + ty
                    - Math.max(getInt(fClipBottom, c, "mClipBottomAmount", 0), 0);
            float left = c.getX(), right = left + c.getWidth();
            if ((bottom - top >= min || !requireMinHeight) && y >= top && y <= bottom && x >= left && x <= right) {
                if (!rowClass.isInstance(c)) return c;
                boolean hun = getBool(fIsHeadsUp, c, "mIsHeadsUp", false);
                Object parent = getObj(fNotiParent, c, "mNotificationParent");
                if (expanded || !hun || !isPinned(c) || topHun == c || (parent != null && parent == topHun)) {
                    return XposedHelpers.callMethod(c, "getViewAtPosition", y - ty);
                }
            }
        }
        return null;
    }

    private static Object getObj(Field f, Object obj, String fallback) {
        if (obj == null) return null;
        try {
            return f != null ? f.get(obj) : XposedHelpers.getObjectField(obj, fallback);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int getInt(Field f, Object obj, String fallback, int def) {
        if (obj == null) return def;
        try {
            return f != null ? f.getInt(obj) : XposedHelpers.getIntField(obj, fallback);
        } catch (Throwable t) {
            return def;
        }
    }

    private static void setInt(Field f, Object obj, String fallback, int v) {
        try {
            if (f != null) f.setInt(obj, v);
            else XposedHelpers.setIntField(obj, fallback, v);
        } catch (Throwable ignored) {
        }
    }

    private static float getFloat(Field f, Object obj, String fallback, float def) {
        if (obj == null) return def;
        try {
            return f != null ? f.getFloat(obj) : XposedHelpers.getFloatField(obj, fallback);
        } catch (Throwable t) {
            return def;
        }
    }

    private static boolean getBool(Field f, Object obj, String fallback, boolean def) {
        if (obj == null) return def;
        try {
            return f != null ? f.getBoolean(obj) : XposedHelpers.getBooleanField(obj, fallback);
        } catch (Throwable t) {
            return def;
        }
    }

    private static void setBool(Field f, Object obj, String fallback, boolean v) {
        try {
            if (f != null) f.setBoolean(obj, v);
            else XposedHelpers.setBooleanField(obj, fallback, v);
        } catch (Throwable ignored) {
        }
    }

    private static boolean hasMethod(Class<?> cls, String name) {
        for (java.lang.reflect.Method m : cls.getDeclaredMethods()) {
            if (name.equals(m.getName())) return true;
        }
        return false;
    }

    private TwoColumn() {}
}
