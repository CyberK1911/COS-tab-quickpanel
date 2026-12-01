package io.github.hyeokyoo.tabqp;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Dual shade, notification side: the notification list sits on its own blur card
 * identical to the QS card, with the clock + date at its top-left and
 * "notification settings" / "clear all" at its top-right. The QS header keeps only its
 * buttons. The card is a copy of Samsung's own pop-over blur layout; the buttons call the
 * stock footer buttons, whose row is hidden while the dual shade is shown.
 */
final class NotiCard {
    static final float HEADER_DP = 92f;        // card top -> first notification
    static final float COL_HEADER_DP = 22f;    // optional extra height for 2-column category titles
    static final float COL_HEADER_TOP_DP = 82f;
    static final float CARD_PAD_DP = 24f;      // card edge -> notification rows / header
    static final float PAD_TOP_DP = 20f;
    static final float PAD_BOTTOM_DP = 22f;
    static final float MIN_LIST_DP = 64f;      // card height with no notifications below header
    static final float CLOCK_SP = 40f;
    static final float DATE_SP = 18f;
    static final float COL_LABEL_SP = 13f;

    private static WeakReference<Object> popOverRef = new WeakReference<>(null);
    private static WeakReference<ViewGroup> nsslRef = new WeakReference<>(null);
    private static WeakReference<View> cardRootRef = new WeakReference<>(null);
    private static WeakReference<View> cardRef = new WeakReference<>(null);
    private static WeakReference<View> cardBlurRef = new WeakReference<>(null);
    private static WeakReference<View> cardBgRef = new WeakReference<>(null);
    private static WeakReference<View> largeShadowRef = new WeakReference<>(null);
    private static WeakReference<View> smallShadowRef = new WeakReference<>(null);
    private static WeakReference<FrameLayout> headerRef = new WeakReference<>(null);
    private static WeakReference<TextView> clockRef = new WeakReference<>(null);
    private static WeakReference<TextView> dateRef = new WeakReference<>(null);
    private static WeakReference<TextView> settingsRef = new WeakReference<>(null);
    private static WeakReference<TextView> clearRef = new WeakReference<>(null);
    private static WeakReference<LinearLayout> colHeaderRef = new WeakReference<>(null);
    private static WeakReference<TextView> leftColLabelRef = new WeakReference<>(null);
    private static WeakReference<TextView> rightColLabelRef = new WeakReference<>(null);
    private static WeakReference<TextView> stockClockRef = new WeakReference<>(null);
    private static WeakReference<TextView> stockDateRef = new WeakReference<>(null);

    private static float alpha;
    private static boolean footerHidden;
    private static boolean hierarchyMismatchLogged;
    private static long lastSyncErrLogAt;
    private static int lastClockColor = 0;
    private static int lastDateColor = 0;

    // Cached resource IDs (0 = unresolved, -1 = not found)
    private static int idLargeShadowColor, idSmallShadowColor, idHeaderTintColor;
    private static int idShelfTextArea, idNotiSetting, idClearAll;

    // Cached reflected fields for hot paths
    private static Field fPopBlurTopMargin, fPopLargeShadow, fPopSmallShadow;
    private static Field fPopLargeDist, fPopSmallDist, fPopBlur, fPopBg;
    private static Field fShadowInset, fShadowExpanded, fShadowEnabled, fShadowDls;
    private static Field fShadowDx, fShadowColor;
    private static Field fBlurBlocked, fBlurDls;
    private static Field fNsslShelf, fNsslSidePad;
    private static Field fRowActualH, fRowClipBottom;

    static View cardRoot() {
        return cardRootRef.get();
    }

    static void install(ClassLoader cl) {
        initFields(cl);

        // Notifications start below the card header.
        XposedHelpers.findAndHookMethod("com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout",
                cl, "getTopPadding", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object pop = popOverRef.get();
                        if (pop == null || !DualShade.isDual()) return;
                        View v = (View) param.thisObject;
                        float headerDp = HEADER_DP
                                + (Prefs.twoColHeaders() && TwoColumn.isMeasuredTwoCol() ? COL_HEADER_DP : 0f);
                        int top = getInt(fPopBlurTopMargin, pop, "blurViewTopMargin", 0)
                                + dp(v.getContext(), headerDp);
                        if ((Integer) param.getResult() < top) param.setResult(top);
                    }
                });

        // Mirror the stock QS header clock and date (keeps the user's format, seconds etc.).
        XposedHelpers.findAndHookMethod("com.android.systemui.statusbar.policy.QSClockPanelView", cl,
                "notifyTimeChanged", "com.android.systemui.statusbar.policy.QSClockBellSound", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        stockClockRef = new WeakReference<>((TextView) param.thisObject);
                        syncSafe();
                    }
                });
        XposedHelpers.findAndHookMethod("com.android.systemui.statusbar.policy.QSDate", cl,
                "notifyTimeChanged", "com.android.systemui.statusbar.policy.QSClockBellSound", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!param.thisObject.getClass().getName().endsWith("QSShortenDatePanelView")) return;
                        stockDateRef = new WeakReference<>((TextView) param.thisObject);
                        syncSafe();
                    }
                });
        // The header clock/date are TextViews inside the compose header; grab them here too.
        XposedBridge.hookAllMethods(XposedHelpers.findClass(
                "com.android.systemui.samsung.quicksetting.ui.panel.SecQuickSettingHeaderKt", cl),
                "HeaderContainer$applyStyle", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!(param.args[0] instanceof TextView)) return;
                        TextView tv = (TextView) param.args[0];
                        String n = tv.getClass().getName();
                        if (n.contains("Date")) stockDateRef = new WeakReference<>(tv);
                        else if (n.contains("Clock")) stockClockRef = new WeakReference<>(tv);
                        syncSafe();
                    }
                });
        MainHook.log("noti card hooks installed");
    }

    private static void initFields(ClassLoader cl) {
        Class<?> pop = XposedHelpers.findClassIfExists(DualShade.POPOVER, cl);
        if (pop != null) {
            fPopBlurTopMargin = findField(pop, "blurViewTopMargin");
            fPopLargeShadow = findField(pop, "largeShadowView");
            fPopSmallShadow = findField(pop, "smallShadowView");
            fPopLargeDist = findField(pop, "largeShadowViewDistanceFromBlur");
            fPopSmallDist = findField(pop, "smallShadowViewDistanceFromBlur");
            fPopBlur = findField(pop, "blur");
            fPopBg = findField(pop, "background");
        }
        Class<?> shadow = XposedHelpers.findClassIfExists("com.android.systemui.blur.SecQSBlurShadowView", cl);
        if (shadow != null) {
            fShadowInset = findField(shadow, "contentInset");
            fShadowExpanded = findField(shadow, "panelExpanded");
            fShadowEnabled = findField(shadow, "enabled");
            fShadowDls = findField(shadow, "isDlsMode");
            fShadowDx = findField(shadow, "dx");
            fShadowColor = findField(shadow, "color");
        }
        Class<?> blur = XposedHelpers.findClassIfExists("com.android.systemui.blur.SecQSNewBlurView", cl);
        if (blur != null) {
            fBlurBlocked = findField(blur, "isBlurBlocked");
            fBlurDls = findField(blur, "isDlsMode");
        }
        Class<?> nssl = XposedHelpers.findClassIfExists(TwoColumn.NSSL, cl);
        if (nssl != null) {
            fNsslShelf = findField(nssl, "mShelf");
            fNsslSidePad = findField(nssl, "mSidePaddings");
        }
        Class<?> exp = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.notification.row.ExpandableView", cl);
        if (exp != null) {
            fRowActualH = findField(exp, "mActualHeight");
            fRowClipBottom = findField(exp, "mClipBottomAmount");
        }
    }

    /** Called with the stock QS blur alpha (tracks the panel expansion). */
    static void setAlpha(float a) {
        alpha = a;
        boolean dual = DualShade.isDual();
        View blur = cardBlurRef.get();
        if (blur != null) blur.setAlpha(dual ? a : 0f);
        View header = headerRef.get();
        if (header != null) {
            header.setAlpha(dual ? a : 0f);
            int vis = dual && a > 0f ? View.VISIBLE : View.GONE;
            if (header.getVisibility() != vis) header.setVisibility(vis);
        }
        syncSafe();
    }

    /**
     * Attaches the notification card directly below the stock QS blur card (and above
     * DualShade's full-screen blur). Called from DualShade's unified PanelPopOverManager.initView hook.
     */
    static void attach(Object popOver) {
        View panel = (View) XposedHelpers.getObjectField(popOver, "mView");
        Object nsslController = XposedHelpers.getObjectField(popOver, "notificationStackScrollLayoutController");
        if (panel == null || nsslController == null) return;
        ViewGroup nssl = (ViewGroup) XposedHelpers.getObjectField(nsslController, "mView");
        if (nssl == null || !(nssl.getParent() instanceof ViewGroup)) return;
        popOverRef = new WeakReference<>(popOver);
        ViewGroup parent = (ViewGroup) nssl.getParent();
        Context ctx = panel.getContext();
        Resources res = ctx.getResources();
        String pkg = ctx.getPackageName();
        View stockRoot = panel.findViewById(res.getIdentifier("sec_qs_new_blur_view", "id", pkg));
        if (stockRoot == null) return; // transient before blur view is attached
        if (stockRoot.getParent() != parent) {
            if (!hierarchyMismatchLogged) {
                hierarchyMismatchLogged = true;
                MainHook.log("noti card: unexpected hierarchy stockParent="
                        + stockRoot.getParent() + " nsslParent=" + parent);
            }
            return;
        }
        View oldCard = cardRootRef.get();
        if (oldCard != null && oldCard.getParent() == parent && nsslRef.get() == nssl) return;
        detach(cardRootRef.get());
        detach(headerRef.get());

        // Card: a copy of the stock blur card, placed right under the stock QS card (above fullBlur).
        View root = LayoutInflater.from(ctx).inflate(res.getIdentifier("sec_qs_new_blur_view", "layout", pkg), parent, false);
        View card = root.findViewById(res.getIdentifier("qs_new_blur_view", "id", pkg));
        View blur = root.findViewById(res.getIdentifier("qs_new_blur", "id", pkg));
        View cardBg = root.findViewById(res.getIdentifier("qs_new_blur_background", "id", pkg));
        if (card == null || blur == null) return;
        blur.setVisibility(View.VISIBLE);
        blur.setAlpha(0f);

        // Same two shadow layers as the stock QS card (its crisp edge/depth).
        // SecPanelBackgroundBinder mutates the shared R.drawable.qs_blur_drawable ConstantState
        // in place without calling .mutate(), so shadow views inflated after boot receive an
        // opaque dark background. Clearing the background removes that black box, and
        // setWillNotDraw(false) re-enables SecQSBlurShadowView.onDraw() on FrameLayout.
        View large = root.findViewById(res.getIdentifier("qs_large_shadow_view", "id", pkg));
        View small = root.findViewById(res.getIdentifier("qs_small_shadow_view", "id", pkg));
        try {
            int largeCol = colorRes(ctx, idLargeShadowColor != 0 ? idLargeShadowColor
                    : (idLargeShadowColor = resId(ctx, "qs_large_shadow_color", "color")), 0x1A000000);
            int smallCol = colorRes(ctx, idSmallShadowColor != 0 ? idSmallShadowColor
                    : (idSmallShadowColor = resId(ctx, "qs_small_shadow_color", "color")), 0x1A000000);
            if (large != null) {
                large.setBackground(null);
                large.setWillNotDraw(false);
                XposedHelpers.callMethod(large, "setShadowLayer", 60.0f, 0f, 15.0f, largeCol);
                large.setVisibility(View.VISIBLE);
                large.setAlpha(0f);
            }
            if (small != null) {
                small.setBackground(null);
                small.setWillNotDraw(false);
                XposedHelpers.callMethod(small, "setShadowLayer", 10.0f, 0f, 2.0f, smallCol);
                small.setVisibility(View.VISIBLE);
                small.setAlpha(0f);
            }
        } catch (Throwable t) {
            MainHook.log("noti card shadow error: " + t);
            large = small = null;
        }
        DualShade.clearIds(root);
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        parent.addView(root, parent.indexOfChild(stockRoot));

        // Header: above the notification list so its buttons get touches first.
        FrameLayout header = buildHeader(ctx);
        parent.addView(header, parent.indexOfChild(nssl) + 1,
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        header.setVisibility(View.GONE);

        nsslRef = new WeakReference<>(nssl);
        cardRootRef = new WeakReference<>(root);
        cardRef = new WeakReference<>(card);
        cardBlurRef = new WeakReference<>(blur);
        cardBgRef = new WeakReference<>(cardBg);
        largeShadowRef = new WeakReference<>(large);
        smallShadowRef = new WeakReference<>(small);
        headerRef = new WeakReference<>(header);
        lastClockColor = 0;
        lastDateColor = 0;
        nssl.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                syncSafe();
                return true;
            }
        });
        MainHook.log("noti card added");
    }

    private static FrameLayout buildHeader(Context ctx) {
        FrameLayout header = new FrameLayout(ctx);
        header.setClipChildren(false);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(true);

        Typeface sec = Typeface.create("sec", Typeface.NORMAL);
        TextView clock = new TextView(ctx);
        clock.setTypeface(Typeface.create(sec, 600, false));
        clock.setTextSize(TypedValue.COMPLEX_UNIT_DIP, CLOCK_SP);
        clock.setIncludeFontPadding(false);
        clock.setSingleLine(true);
        TextView date = new TextView(ctx);
        date.setTypeface(Typeface.create(sec, 400, false));
        date.setTextSize(TypedValue.COMPLEX_UNIT_DIP, DATE_SP);
        date.setSingleLine(true);
        date.setPadding(dp(ctx, 10), 0, 0, 0);
        LinearLayout time = new LinearLayout(ctx);
        time.setOrientation(LinearLayout.HORIZONTAL);
        time.setBaselineAligned(true);
        time.addView(clock);
        time.addView(date);
        row.addView(time, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView settings = pill(ctx, label(ctx, "notification_settings", "Notification settings"));
        TextView clear = pill(ctx, label(ctx, "clear_all_notifications_text", "Clear all"));
        settings.setOnClickListener(v -> clickFooter("noti_setting"));
        clear.setOnClickListener(v -> clickFooter("clear_all"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(ctx, 8);
        row.addView(settings, lp);
        row.addView(clear, new LinearLayout.LayoutParams(lp));
        header.addView(row, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout colHeader = new LinearLayout(ctx);
        colHeader.setOrientation(LinearLayout.HORIZONTAL);
        colHeader.setClickable(false);
        colHeader.setFocusable(false);
        boolean ko = isKorean(ctx);
        TextView leftLabel = colLabel(ctx, ko ? "주요 · 일반" : "Priority & alerts");
        TextView rightLabel = colLabel(ctx, ko ? "진행 중 · 기타" : "Ongoing & silent");
        colHeader.addView(leftLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT));
        colHeader.addView(rightLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT));
        colHeader.setVisibility(View.GONE);
        header.addView(colHeader, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT));

        clockRef = new WeakReference<>(clock);
        dateRef = new WeakReference<>(date);
        settingsRef = new WeakReference<>(settings);
        clearRef = new WeakReference<>(clear);
        colHeaderRef = new WeakReference<>(colHeader);
        leftColLabelRef = new WeakReference<>(leftLabel);
        rightColLabelRef = new WeakReference<>(rightLabel);
        syncColors(ctx, stockClockRef.get(), stockDateRef.get());
        return header;
    }

    private static boolean isKorean(Context ctx) {
        try {
            return "ko".equals(ctx.getResources().getConfiguration().getLocales().get(0).getLanguage());
        } catch (Throwable t) {
            return false;
        }
    }

    private static TextView colLabel(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTypeface(Typeface.create(Typeface.create("sec", Typeface.NORMAL), 500, false));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, COL_LABEL_SP);
        tv.setSingleLine(true);
        tv.setIncludeFontPadding(false);
        tv.setPadding(dp(ctx, 12), 0, 0, 0);
        tv.setClickable(false);
        tv.setFocusable(false);
        return tv;
    }

    private static TextView pill(Context ctx, String text) {
        TextView b = new TextView(ctx);
        b.setText(text);
        b.setTypeface(Typeface.create(Typeface.create("sec", Typeface.NORMAL), 500, false));
        b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
        b.setSingleLine(true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(ctx, 18), dp(ctx, 9), dp(ctx, 18), dp(ctx, 9));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    /**
     * Mirrors the stock QS header foreground colors so day, night, and Theme Park
     * themes stay consistent between the left notification header and right QS header.
     */
    private static void syncColors(Context ctx, TextView stockClock, TextView stockDate) {
        int fallbackFg = colorRes(ctx, idHeaderTintColor != 0 ? idHeaderTintColor
                : (idHeaderTintColor = resId(ctx, "sec_qs_header_tint_color", "color")), Color.WHITE);
        int fg = stockClock != null ? stockClock.getCurrentTextColor() : fallbackFg;
        if (Color.alpha(fg) == 0) fg = fallbackFg;
        int dateFg = stockDate != null ? stockDate.getCurrentTextColor() : withAlpha(fg, 0.8f);
        if (Color.alpha(dateFg) == 0) dateFg = withAlpha(fg, 0.8f);
        if (fg == lastClockColor && dateFg == lastDateColor) return;
        lastClockColor = fg;
        lastDateColor = dateFg;

        TextView clock = clockRef.get(), date = dateRef.get();
        if (clock != null) clock.setTextColor(fg);
        if (date != null) date.setTextColor(dateFg);
        int colFg = withAlpha(fg, 0.72f);
        TextView leftCol = leftColLabelRef.get(), rightCol = rightColLabelRef.get();
        if (leftCol != null) leftCol.setTextColor(colFg);
        if (rightCol != null) rightCol.setTextColor(colFg);

        int pillBg = Color.luminance(fg) > 0.5f ? 0x24FFFFFF : 0x14000000;
        for (TextView b : new TextView[]{settingsRef.get(), clearRef.get()}) {
            if (b == null) continue;
            b.setTextColor(fg);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(ctx, 100));
            bg.setColor(pillBg);
            b.setBackground(bg);
        }
    }

    private static int withAlpha(int color, float factor) {
        int a = Math.max(0, Math.min(255, Math.round(Color.alpha(color) * factor)));
        return (color & 0x00FFFFFF) | (a << 24);
    }

    private static String label(Context ctx, String name, String fallback) {
        try {
            int id = ctx.getResources().getIdentifier(name, "string", ctx.getPackageName());
            if (id != 0) return ctx.getString(id);
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    /** The shelf holds the stock "notification settings" / "clear all" row on One UI. */
    private static View shelf() {
        ViewGroup nssl = nsslRef.get();
        return nssl == null ? null : (View) getObj(fNsslShelf, nssl, "mShelf");
    }

    private static View shelfChild(String name, int cachedId) {
        View shelf = shelf();
        if (shelf == null) return null;
        int rid = cachedId > 0 ? cachedId : resId(shelf.getContext(), name, "id");
        return rid <= 0 ? null : shelf.findViewById(rid);
    }

    private static void clickFooter(String id) {
        try {
            int cid = "noti_setting".equals(id) ? idNotiSetting : idClearAll;
            View b = shelfChild(id, cid);
            if (b != null) b.performClick();
        } catch (Throwable t) {
            MainHook.log("footer click error: " + t);
        }
    }

    private static void syncSafe() {
        try {
            sync();
        } catch (Throwable t) {
            long now = SystemClock.uptimeMillis();
            if (now - lastSyncErrLogAt > 5000) {
                lastSyncErrLogAt = now;
                MainHook.log("noti card sync error: " + t);
            }
        }
    }

    /** Keeps card, shadows, header, footer and the QS header clock in step with the panel. */
    static void sync() {
        boolean dual = DualShade.isDual();
        TextView stockClock = stockClockRef.get(), stockDate = stockDateRef.get();
        float stockAlpha = dual ? 0f : 1f;
        if (stockClock != null && stockClock.getAlpha() != stockAlpha) stockClock.setAlpha(stockAlpha);
        if (stockDate != null && stockDate.getAlpha() != stockAlpha) stockDate.setAlpha(stockAlpha);
        TextView clock = clockRef.get(), date = dateRef.get();
        if (clock != null && stockClock != null && !clock.getText().toString().equals(stockClock.getText().toString())) {
            clock.setText(stockClock.getText());
        }
        if (date != null && stockDate != null && !date.getText().toString().equals(stockDate.getText().toString())) {
            date.setText(stockDate.getText());
        }

        ViewGroup nssl = nsslRef.get();
        Object pop = popOverRef.get();
        if (nssl == null || pop == null) return;
        hideFooter(dual);
        if (!dual) {
            hideView(cardBlurRef.get());
            hideView(largeShadowRef.get());
            hideView(smallShadowRef.get());
            hideView(cardBgRef.get());
            View h = headerRef.get();
            if (h != null && h.getVisibility() != View.GONE) {
                h.setAlpha(0f);
                h.setVisibility(View.GONE);
            }
            return;
        }
        Context ctx = nssl.getContext();
        syncColors(ctx, stockClock, stockDate);

        View card = cardRef.get();
        FrameLayout header = headerRef.get();
        if (card == null || header == null) return;
        ViewGroup parent = (ViewGroup) nssl.getParent();
        if (parent == null) return;
        DualShade.ensurePinned(nssl, pop);

        int top = getInt(fPopBlurTopMargin, pop, "blurViewTopMargin", 0);
        int side = sidePadding(nssl);
        int pad = dp(ctx, CARD_PAD_DP);
        int width = nssl.getWidth() - 2 * side + 2 * pad;
        if (width <= 0) return;
        float left = nssl.getLeft() + nssl.getTranslationX() + side - pad;
        float tx = left + width / 2f - parent.getWidth() / 2f;
        int bottom = contentBottom(nssl);
        int minBottom = top + dp(ctx, HEADER_DP + MIN_LIST_DP);
        int maxBottom = parent.getHeight() - dp(ctx, 24);
        int cardBottom = Math.max(minBottom, Math.min(maxBottom, bottom + dp(ctx, PAD_BOTTOM_DP)));
        int height = Math.max(0, cardBottom - top);

        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
        if (lp.width != width || lp.height != height || lp.topMargin != top) {
            lp.width = width;
            lp.height = height;
            lp.topMargin = top;
            card.setLayoutParams(lp);
        }
        if (card.getTranslationX() != tx) card.setTranslationX(tx);

        // Mirror blur block flags & reduce-transparency fallback background from stock card.
        mirrorBlurState(cardBlurRef.get(), getObj(fPopBlur, pop, "blur"));
        mirrorBackground(cardBgRef.get(), getObj(fPopBg, pop, "background"));

        // Mirror stock drop shadows with symmetric horizontal offset for left card.
        int span = parent.getWidth() - width;
        float largeDx = span == 0 ? 0f : (tx * -4.0f) / span;
        int largeColor = colorRes(ctx, idLargeShadowColor != 0 ? idLargeShadowColor
                : (idLargeShadowColor = resId(ctx, "qs_large_shadow_color", "color")), 0x1A000000);
        int smallColor = colorRes(ctx, idSmallShadowColor != 0 ? idSmallShadowColor
                : (idSmallShadowColor = resId(ctx, "qs_small_shadow_color", "color")), 0x1A000000);

        shadow(largeShadowRef.get(), getObj(fPopLargeShadow, pop, "largeShadowView"),
                getInt(fPopLargeDist, pop, "largeShadowViewDistanceFromBlur", 0),
                width, height, top, tx, 60.0f, largeDx, 15.0f, largeColor);
        shadow(smallShadowRef.get(), getObj(fPopSmallShadow, pop, "smallShadowView"),
                getInt(fPopSmallDist, pop, "smallShadowViewDistanceFromBlur", 0),
                width, height, top, tx, 10.0f, 0f, 2.0f, smallColor);

        View row = header.getChildAt(0);
        FrameLayout.LayoutParams hp = (FrameLayout.LayoutParams) row.getLayoutParams();
        int rowW = width - 2 * pad;
        if (rowW <= 0) return;
        int rowLeft = Math.round(left) + pad;
        int rowTop = top + dp(ctx, PAD_TOP_DP);
        if (hp.width != rowW || hp.leftMargin != rowLeft || hp.topMargin != rowTop) {
            hp.width = rowW;
            hp.leftMargin = rowLeft;
            hp.topMargin = rowTop;
            row.setLayoutParams(hp);
        }
        syncColHeader(ctx, rowLeft, rowW, top);
        mirrorButtons();
    }

    private static void syncColHeader(Context ctx, int rowLeft, int rowW, int cardTop) {
        LinearLayout colHeader = colHeaderRef.get();
        if (colHeader == null) return;
        boolean show = Prefs.twoColHeaders() && TwoColumn.isTwoColActive() && TwoColumn.colW > 0 && alpha > 0f;
        int vis = show ? View.VISIBLE : View.GONE;
        if (colHeader.getVisibility() != vis) colHeader.setVisibility(vis);
        if (!show) return;
        FrameLayout.LayoutParams cp = (FrameLayout.LayoutParams) colHeader.getLayoutParams();
        int colTop = cardTop + dp(ctx, COL_HEADER_TOP_DP);
        if (cp.width != rowW || cp.leftMargin != rowLeft || cp.topMargin != colTop) {
            cp.width = rowW;
            cp.leftMargin = rowLeft;
            cp.topMargin = colTop;
            colHeader.setLayoutParams(cp);
        }
        int cw = TwoColumn.colW;
        int g = TwoColumn.gap;
        TextView leftTv = leftColLabelRef.get(), rightTv = rightColLabelRef.get();
        if (leftTv != null) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) leftTv.getLayoutParams();
            if (lp.width != cw || lp.rightMargin != g) {
                lp.width = cw;
                lp.rightMargin = g;
                leftTv.setLayoutParams(lp);
            }
        }
        if (rightTv != null) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) rightTv.getLayoutParams();
            if (lp.width != cw) {
                lp.width = cw;
                rightTv.setLayoutParams(lp);
            }
        }
    }

    private static void hideView(View v) {
        if (v != null && v.getAlpha() != 0f) v.setAlpha(0f);
    }

    private static void mirrorBlurState(View mine, Object stock) {
        if (mine == null || stock == null) return;
        try {
            boolean blocked = getBool(fBlurBlocked, stock, "isBlurBlocked", false);
            if (getBool(fBlurBlocked, mine, "isBlurBlocked", false) != blocked) {
                setBool(fBlurBlocked, mine, "isBlurBlocked", blocked);
            }
            boolean dls = getBool(fBlurDls, stock, "isDlsMode", false);
            if (getBool(fBlurDls, mine, "isDlsMode", false) != dls) {
                setBool(fBlurDls, mine, "isDlsMode", dls);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void mirrorBackground(View mine, Object stockObj) {
        if (mine == null || !(stockObj instanceof View)) return;
        View stock = (View) stockObj;
        int vis = stock.getVisibility();
        if (mine.getVisibility() != vis) mine.setVisibility(vis);
        float a = vis == View.VISIBLE ? stock.getAlpha() : 0f;
        if (mine.getAlpha() != a) mine.setAlpha(a);
        if (vis == View.VISIBLE && a > 0f) {
            Drawable sb = stock.getBackground();
            if (sb != null && sb.getConstantState() != null && mine.getBackground() == null) {
                mine.setBackground(sb.getConstantState().newDrawable(mine.getResources()));
            }
        }
    }

    /** Mirrors PanelPopOverManager.setShadowArea for our card; alpha follows the stock shadow. */
    private static void shadow(View mine, Object stock, int dist, int width, int height,
                               int top, float tx, float radius, float dx, float dy, int color) {
        if (mine == null) return;
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) mine.getLayoutParams();
        int w = width + 2 * dist, h = height + 2 * dist, t = top - dist;
        if (lp.width != w || lp.height != h || lp.topMargin != t) {
            lp.width = w;
            lp.height = h;
            lp.topMargin = t;
            mine.setLayoutParams(lp);
        }
        if (mine.getTranslationX() != tx) mine.setTranslationX(tx);
        if (mine.getBackground() != null) mine.setBackground(null);
        if (mine.willNotDraw()) mine.setWillNotDraw(false);

        boolean dirty = false;
        try {
            if (getFloat(fShadowInset, mine, "contentInset", -1f) != dist) {
                setFloat(fShadowInset, mine, "contentInset", dist);
                dirty = true;
            }
            if (getFloat(fShadowDx, mine, "dx", Float.NaN) != dx
                    || getInt(fShadowColor, mine, "color", 0) != color) {
                XposedHelpers.callMethod(mine, "setShadowLayer", radius, dx, dy, color);
                dirty = true;
            }
            if (stock != null) {
                boolean exp = getBool(fShadowExpanded, stock, "panelExpanded", true);
                if (getBool(fShadowExpanded, mine, "panelExpanded", false) != exp) {
                    setBool(fShadowExpanded, mine, "panelExpanded", exp);
                    dirty = true;
                }
                boolean en = getBool(fShadowEnabled, stock, "enabled", true);
                if (getBool(fShadowEnabled, mine, "enabled", false) != en) {
                    setBool(fShadowEnabled, mine, "enabled", en);
                    dirty = true;
                }
                boolean dls = getBool(fShadowDls, stock, "isDlsMode", false);
                if (getBool(fShadowDls, mine, "isDlsMode", false) != dls) {
                    setBool(fShadowDls, mine, "isDlsMode", dls);
                    dirty = true;
                }
            }
        } catch (Throwable ignored) {
        }
        float a = stock instanceof View && ((View) stock).getVisibility() == View.VISIBLE
                ? ((View) stock).getAlpha() : 0f;
        // SecQSBlurShadowView pushes (radius * alpha, dx, dy, color) to Paint inside setAlpha(),
        // so re-invoke setAlpha() whenever layer properties or flags changed as well.
        if (dirty || mine.getAlpha() != a) {
            mine.setAlpha(a);
        }
    }

    private static int contentBottom(ViewGroup nssl) {
        float two = TwoColumn.maxBottom;
        if (TwoColumn.placed && Float.isFinite(two)) {
            return Math.round(nssl.getTop() + nssl.getTranslationY() + two);
        }
        float max = 0, lowestTop = -1;
        for (int i = 0; i < nssl.getChildCount(); i++) {
            View c = nssl.getChildAt(i);
            if (c.getVisibility() != View.VISIBLE || c.getAlpha() == 0f) continue;
            String n = c.getClass().getName();
            if (n.endsWith("NotificationShelf") || n.endsWith("FooterView")) continue;
            int h;
            try {
                h = getInt(fRowActualH, c, "mActualHeight", c.getHeight())
                        - Math.max(0, getInt(fRowClipBottom, c, "mClipBottomAmount", 0));
            } catch (Throwable t) {
                h = c.getHeight();
            }
            if (h <= 0) continue;
            // Rows overlap the one above (a group's height runs under the next row), so the
            // visible end is the bottom of the lowest-placed row, not the largest bottom.
            float y = c.getTranslationY();
            if (y >= lowestTop) {
                lowestTop = y;
                max = y + h;
            }
        }
        return Math.round(nssl.getTop() + nssl.getTranslationY() + max);
    }

    private static void hideFooter(boolean dual) {
        try {
            if (idShelfTextArea == 0) {
                View s = shelf();
                if (s != null) idShelfTextArea = resId(s.getContext(), "notification_shelf_text_area", "id");
            }
            View area = shelfChild("notification_shelf_text_area", idShelfTextArea);
            if (area == null) return;
            if (dual) {
                if (area.getVisibility() == View.VISIBLE) area.setVisibility(View.INVISIBLE);
                footerHidden = true;
            } else if (footerHidden) {
                area.setVisibility(View.VISIBLE);
                footerHidden = false;
            }
        } catch (Throwable ignored) {
        }
    }

    private static void mirrorButtons() {
        try {
            View s = shelf();
            if (s != null) {
                if (idNotiSetting == 0) idNotiSetting = resId(s.getContext(), "noti_setting", "id");
                if (idClearAll == 0) idClearAll = resId(s.getContext(), "clear_all", "id");
            }
            mirror(settingsRef.get(), shelfChild("noti_setting", idNotiSetting));
            mirror(clearRef.get(), shelfChild("clear_all", idClearAll));
        } catch (Throwable ignored) {
        }
    }

    private static void mirror(TextView mine, View stock) {
        if (mine == null) return;
        boolean shown = stock != null && stock.getVisibility() == View.VISIBLE
                && (!(stock.getParent() instanceof View) || ((View) stock.getParent()).getVisibility() == View.VISIBLE);
        int vis = shown ? View.VISIBLE : View.GONE;
        if (stock instanceof TextView) {
            CharSequence t = ((TextView) stock).getText();
            if (t != null && t.length() > 0 && !t.toString().equals(mine.getText().toString())) mine.setText(t);
        }
        if (mine.getVisibility() != vis) mine.setVisibility(vis);
    }

    static int sidePadding(View nssl) {
        return getInt(fNsslSidePad, nssl, "mSidePaddings", 0);
    }

    /** NSSL x so that the card's left edge sits at the pop-over margin, like the QS card's right edge. */
    static float nsslTranslationX(View nssl, int margin) {
        int target = margin + dp(nssl.getContext(), CARD_PAD_DP) - sidePadding(nssl);
        return target - nssl.getLeft();
    }

    private static void detach(View v) {
        if (v != null && v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
    }

    static int dp(Context ctx, float dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    private static int resId(Context ctx, String name, String defType) {
        int id = ctx.getResources().getIdentifier(name, defType, ctx.getPackageName());
        return id != 0 ? id : -1;
    }

    private static int colorRes(Context ctx, int id, int fallback) {
        if (id <= 0) return fallback;
        try {
            return ctx.getColor(id);
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static Field findField(Class<?> cls, String name) {
        return XposedHelpers.findFieldIfExists(cls, name);
    }

    private static Object getObj(Field f, Object obj, String fallbackName) {
        if (obj == null) return null;
        try {
            return f != null ? f.get(obj) : XposedHelpers.getObjectField(obj, fallbackName);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int getInt(Field f, Object obj, String fallbackName, int def) {
        if (obj == null) return def;
        try {
            return f != null ? f.getInt(obj) : XposedHelpers.getIntField(obj, fallbackName);
        } catch (Throwable t) {
            return def;
        }
    }

    private static float getFloat(Field f, Object obj, String fallbackName, float def) {
        if (obj == null) return def;
        try {
            return f != null ? f.getFloat(obj) : XposedHelpers.getFloatField(obj, fallbackName);
        } catch (Throwable t) {
            return def;
        }
    }

    private static void setFloat(Field f, Object obj, String fallbackName, float v) {
        try {
            if (f != null) f.setFloat(obj, v);
            else XposedHelpers.setFloatField(obj, fallbackName, v);
        } catch (Throwable ignored) {
        }
    }

    private static boolean getBool(Field f, Object obj, String fallbackName, boolean def) {
        if (obj == null) return def;
        try {
            return f != null ? f.getBoolean(obj) : XposedHelpers.getBooleanField(obj, fallbackName);
        } catch (Throwable t) {
            return def;
        }
    }

    private static void setBool(Field f, Object obj, String fallbackName, boolean v) {
        try {
            if (f != null) f.setBoolean(obj, v);
            else XposedHelpers.setBooleanField(obj, fallbackName, v);
        } catch (Throwable ignored) {
        }
    }

    private NotiCard() {}
}
