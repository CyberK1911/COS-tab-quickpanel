package io.github.hyeokyoo.tabqp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.TimeUnit;

/**
 * Native One UI tablet-optimized settings screen for Tab Quick Panel.
 *
 * Uses a two-pane split layout on wide screens (>= 820dp: sticky hero + live miniature
 * preview on the left, grouped One UI preference cards on the right) and adapts cleanly
 * to a centered single column in portrait. Persists settings via LSPosed/Vector's
 * xposedsharedprefs (MODE_WORLD_READABLE with xposedsharedprefs=true).
 */
public final class SettingsActivity extends Activity {
    private static final int WIDE_THRESHOLD_DP = 820;

    private SharedPreferences prefs;
    private boolean moduleActive;
    private boolean pendingRestart;

    private DualShadePreviewView preview;
    private TextView restartBanner;
    private TextView restartBtn;

    private LinearLayout masterCard;
    private TextView masterLabel;
    private Switch masterSwitch;

    private RowHolder rowDualShade;
    private RowHolder rowFullBlur;
    private RowHolder rowTwoCol;
    private RowHolder rowTwoColHeaders;
    private RowHolder rowLand8Col;
    private RowHolder rowTileBox8Col;
    private RowHolder rowEnlargeUi;
    private RowHolder rowSafeMode;

    private boolean isNight;
    private int cBg, cCard, cCardStroke, cDivider, cTextPrimary, cTextSecondary, cAccent;
    private int cBadgeOkBg, cBadgeOkFg, cBadgeWarnBg, cBadgeWarnFg;
    private int cTrackOff, cThumbOn, cThumbOff;

    private static final class RowHolder {
        final View container;
        final TextView title;
        final TextView summary;
        final Switch toggle;

        RowHolder(View container, TextView title, TextView summary, Switch toggle) {
            this.container = container;
            this.title = title;
            this.summary = summary;
            this.toggle = toggle;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            pendingRestart = savedInstanceState.getBoolean("pending_restart", false);
        }
        initPrefs();
        initColors();
        buildContent();
        applySystemBars();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean("pending_restart", pendingRestart);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        initColors();
        buildContent();
        applySystemBars();
    }

    @SuppressWarnings("deprecation")
    private void initPrefs() {
        try {
            prefs = getSharedPreferences(Prefs.NAME, Context.MODE_WORLD_READABLE);
            moduleActive = true;
        } catch (Throwable e) {
            // Module not activated in LSPosed/Vector yet; allow browsing/editing locally.
            prefs = getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE);
            moduleActive = false;
        }
    }

    private void initColors() {
        isNight = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        cBg = isNight ? 0xFF010101 : 0xFFF6F6F8;
        cCard = isNight ? 0xFF17171A : 0xFFFFFFFF;
        cCardStroke = isNight ? 0xFF242429 : 0xFFEAEAEF;
        cDivider = isNight ? 0xFF28282E : 0xFFECECF0;
        cTextPrimary = isNight ? 0xFFFAFAFC : 0xFF0A0A0D;
        cTextSecondary = isNight ? 0xFF9898A0 : 0xFF63636B;
        cAccent = isNight ? 0xFF4C8DFF : 0xFF387AFF;
        cBadgeOkBg = isNight ? 0x264C8DFF : 0x1A387AFF;
        cBadgeOkFg = isNight ? 0xFF7FB0FF : 0xFF2264E5;
        cBadgeWarnBg = isNight ? 0x2BF59E0B : 0x22F59E0B;
        cBadgeWarnFg = isNight ? 0xFFFBBF24 : 0xFFB45309;
        cTrackOff = isNight ? 0xFF3A3A42 : 0xFFD2D2DA;
        cThumbOn = 0xFFFFFFFF;
        cThumbOff = isNight ? 0xFFDCDCE2 : 0xFFFFFFFF;
    }

    /** Must run after setContentView() so PhoneWindow's DecorView is already installed. */
    private void applySystemBars() {
        try {
            Window w = getWindow();
            w.setDecorFitsSystemWindows(false);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            WindowInsetsController ctrl = w.getInsetsController();
            if (ctrl != null) {
                int lightFlags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ctrl.setSystemBarsAppearance(isNight ? 0 : lightFlags, lightFlags);
            }
        } catch (Throwable ignored) {
        }
    }

    private void buildContent() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(cBg);

        int swDp = getResources().getConfiguration().screenWidthDp;
        boolean wide = swDp >= WIDE_THRESHOLD_DP;

        View body = wide ? buildTwoPane() : buildSinglePane();
        root.addView(body, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets sys = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
            return insets;
        });

        setContentView(root);
        syncUiState();
    }

    private View buildTwoPane() {
        FrameLayout outer = new FrameLayout(this);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int padH = dp(28);
        int padV = dp(20);
        row.setPadding(padH, padV, padH, padV);

        // Left sticky pane: Hero + Live Preview + Status
        ScrollView leftScroll = new ScrollView(this);
        leftScroll.setVerticalScrollBarEnabled(false);
        leftScroll.setClipToPadding(false);
        LinearLayout leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftCol.addView(buildHeroHeader());
        leftCol.addView(spacer(16));
        leftCol.addView(buildPreviewCard());
        leftCol.addView(spacer(14));
        leftCol.addView(buildStatusCard());
        leftScroll.addView(leftCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(dp(400), ViewGroup.LayoutParams.MATCH_PARENT);
        leftLp.rightMargin = dp(24);
        row.addView(leftScroll, leftLp);

        // Right scrollable pane: Grouped One UI Settings Cards
        ScrollView rightScroll = new ScrollView(this);
        rightScroll.setVerticalScrollBarEnabled(false);
        rightScroll.setClipToPadding(false);
        LinearLayout rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setPadding(0, dp(4), 0, dp(24));
        addPreferenceSections(rightCol);
        rightScroll.addView(rightCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        row.addView(rightScroll, rightLp);

        int maxW = dp(1240);
        int availW = getResources().getDisplayMetrics().widthPixels;
        FrameLayout.LayoutParams rowLp = new FrameLayout.LayoutParams(
                Math.min(availW, maxW), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL);
        outer.addView(row, rowLp);
        return outer;
    }

    private View buildSinglePane() {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);

        FrameLayout center = new FrameLayout(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(16), dp(20), dp(28));

        col.addView(buildHeroHeader());
        col.addView(spacer(14));
        col.addView(buildPreviewCard());
        col.addView(spacer(14));
        col.addView(buildStatusCard());
        col.addView(spacer(18));
        addPreferenceSections(col);

        int maxW = dp(640);
        int availW = getResources().getDisplayMetrics().widthPixels;
        center.addView(col, new FrameLayout.LayoutParams(
                Math.min(availW, maxW), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        scroll.addView(center, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private View buildHeroHeader() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(4), dp(4), dp(4), dp(2));

        // Miniature dual-card icon badge
        View badge = buildAppBadge();
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(48), dp(48));
        blp.rightMargin = dp(14);
        box.addView(badge, blp);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleLine = new LinearLayout(this);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextColor(cTextPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f);
        title.setTypeface(secTypeface(700));
        titleLine.addView(title);

        TextView ver = new TextView(this);
        ver.setText("v" + versionName());
        ver.setTextColor(cBadgeOkFg);
        ver.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        ver.setTypeface(secTypeface(600));
        ver.setPadding(dp(8), dp(3), dp(8), dp(3));
        ver.setBackground(pillDrawable(cBadgeOkBg, 100));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.leftMargin = dp(8);
        titleLine.addView(ver, vlp);

        TextView sub = new TextView(this);
        sub.setText(R.string.settings_subtitle);
        sub.setTextColor(cTextSecondary);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        sub.setTypeface(secTypeface(400));
        sub.setPadding(0, dp(2), 0, 0);

        titles.addView(titleLine);
        titles.addView(sub);
        box.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return box;
    }

    private View buildAppBadge() {
        FrameLayout f = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF387AFF, 0xFF6B5CE7});
        bg.setCornerRadius(dp(15));
        f.setBackground(bg);

        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.HORIZONTAL);
        cards.setGravity(Gravity.CENTER);
        cards.setPadding(dp(8), dp(11), dp(8), dp(11));

        View left = new View(this);
        left.setBackground(pillDrawable(0xCCFFFFFF, 4));
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, dp(16), 1f);
        l1.rightMargin = dp(4);
        l1.gravity = Gravity.TOP;
        cards.addView(left, l1);

        View right = new View(this);
        right.setBackground(pillDrawable(0xFFFFFFFF, 4));
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, dp(24), 1f);
        l2.gravity = Gravity.TOP;
        cards.addView(right, l2);

        f.addView(cards, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return f;
    }

    private View buildPreviewCard() {
        LinearLayout card = makeCard();
        card.setPadding(dp(14), dp(14), dp(14), dp(14));

        LinearLayout capRow = new LinearLayout(this);
        capRow.setOrientation(LinearLayout.HORIZONTAL);
        capRow.setGravity(Gravity.CENTER_VERTICAL);
        capRow.setPadding(dp(4), 0, dp(4), dp(10));

        TextView cap = new TextView(this);
        cap.setText(R.string.preview_title);
        cap.setTextColor(cTextPrimary);
        cap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        cap.setTypeface(secTypeface(600));
        capRow.addView(cap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView hint = new TextView(this);
        hint.setText(R.string.preview_ratio);
        hint.setTextColor(cTextSecondary);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        hint.setTypeface(secTypeface(400));
        capRow.addView(hint);

        preview = new DualShadePreviewView(this);
        card.addView(capRow);
        card.addView(preview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private View buildStatusCard() {
        LinearLayout card = makeCard();
        card.setPadding(dp(18), dp(16), dp(18), dp(16));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        View dot = new View(this);
        dot.setBackground(pillDrawable(moduleActive ? cBadgeOkFg : cBadgeWarnFg, 100));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(9), dp(9));
        dlp.rightMargin = dp(10);
        top.addView(dot, dlp);

        TextView statusTitle = new TextView(this);
        statusTitle.setText(moduleActive ? R.string.status_active_title : R.string.status_inactive_title);
        statusTitle.setTextColor(moduleActive ? cBadgeOkFg : cBadgeWarnFg);
        statusTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        statusTitle.setTypeface(secTypeface(600));
        top.addView(statusTitle);

        TextView desc = new TextView(this);
        desc.setText(moduleActive ? R.string.status_active_desc : R.string.status_inactive_desc);
        desc.setTextColor(cTextSecondary);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        desc.setTypeface(secTypeface(400));
        desc.setLineSpacing(dp(2), 1f);
        desc.setPadding(0, dp(6), 0, 0);

        restartBanner = new TextView(this);
        restartBanner.setText(R.string.restart_needed_banner);
        restartBanner.setTextColor(cBadgeOkFg);
        restartBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        restartBanner.setTypeface(secTypeface(500));
        restartBanner.setPadding(dp(12), dp(9), dp(12), dp(9));
        restartBanner.setBackground(pillDrawable(cBadgeOkBg, 12));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(12);
        restartBanner.setLayoutParams(rlp);
        restartBanner.setVisibility(pendingRestart ? View.VISIBLE : View.GONE);

        restartBtn = new TextView(this);
        restartBtn.setText(R.string.action_restart_systemui);
        restartBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        restartBtn.setTypeface(secTypeface(600));
        restartBtn.setGravity(Gravity.CENTER);
        restartBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        restartBtn.setClickable(true);
        restartBtn.setFocusable(true);
        restartBtn.setOnClickListener(v -> confirmRestartSystemUi());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(12);
        restartBtn.setLayoutParams(btnLp);

        card.addView(top);
        card.addView(desc);
        card.addView(restartBanner);
        card.addView(restartBtn);
        return card;
    }

    private View buildMasterSwitchCard() {
        masterCard = new LinearLayout(this);
        masterCard.setOrientation(LinearLayout.HORIZONTAL);
        masterCard.setGravity(Gravity.CENTER_VERTICAL);
        masterCard.setPadding(dp(22), dp(18), dp(20), dp(18));
        masterCard.setMinimumHeight(dp(64));
        masterCard.setClickable(true);
        masterCard.setFocusable(true);

        masterLabel = new TextView(this);
        masterLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        masterLabel.setTypeface(secTypeface(600));
        masterCard.addView(masterLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        masterSwitch = createOneUiSwitch();
        masterSwitch.setChecked(prefs.getBoolean(Prefs.KEY_ENABLED, Prefs.DEF_ENABLED));
        masterSwitch.setClickable(false);
        masterSwitch.setFocusable(false);
        masterCard.addView(masterSwitch, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        masterCard.setOnClickListener(v -> {
            boolean next = !masterSwitch.isChecked();
            masterSwitch.setChecked(next);
            prefs.edit().putBoolean(Prefs.KEY_ENABLED, next).commit();
            pendingRestart = true;
            syncUiState();
        });
        return masterCard;
    }

    private void addPreferenceSections(LinearLayout parent) {
        // One UI Master Switch Banner
        parent.addView(buildMasterSwitchCard());
        parent.addView(spacer(18));

        // Section 1: Dual Shade & Visuals
        parent.addView(sectionHeader(R.string.sec_layout));
        LinearLayout c1 = makeCard();
        rowDualShade = addSwitchRow(c1, Prefs.KEY_DUAL_SHADE, Prefs.DEF_DUAL_SHADE,
                R.string.pref_dual_shade_title, R.string.pref_dual_shade_desc, false);
        c1.addView(divider());
        rowFullBlur = addSwitchRow(c1, Prefs.KEY_FULL_BLUR, Prefs.DEF_FULL_BLUR,
                R.string.pref_full_blur_title, R.string.pref_full_blur_desc, false);
        parent.addView(c1);
        parent.addView(spacer(18));

        // Section 2: Notifications
        parent.addView(sectionHeader(R.string.sec_notifications));
        LinearLayout c2 = makeCard();
        rowTwoCol = addSwitchRow(c2, Prefs.KEY_TWO_COL_NOTI, Prefs.DEF_TWO_COL_NOTI,
                R.string.pref_two_col_title, R.string.pref_two_col_desc, false);
        c2.addView(divider());
        rowTwoColHeaders = addSwitchRow(c2, Prefs.KEY_TWO_COL_HEADERS, Prefs.DEF_TWO_COL_HEADERS,
                R.string.pref_two_col_headers_title, R.string.pref_two_col_headers_desc, false);
        parent.addView(c2);
        parent.addView(spacer(18));

        // Section 3: Quick Settings Panel (requires SystemUI restart)
        parent.addView(sectionHeader(R.string.sec_quick_panel));
        LinearLayout c3 = makeCard();
        rowLand8Col = addSwitchRow(c3, Prefs.KEY_LANDSCAPE_8COL, Prefs.DEF_LANDSCAPE_8COL,
                R.string.pref_land_8col_title, R.string.pref_land_8col_desc, true);
        c3.addView(divider());
        rowTileBox8Col = addSwitchRow(c3, Prefs.KEY_TILE_BOX_8COL, Prefs.DEF_TILE_BOX_8COL,
                R.string.pref_tilebox_8col_title, R.string.pref_tilebox_8col_desc, true);
        c3.addView(divider());
        rowEnlargeUi = addSwitchRow(c3, Prefs.KEY_ENLARGE_UI, Prefs.DEF_ENLARGE_UI,
                R.string.pref_enlarge_ui_title, R.string.pref_enlarge_ui_desc, true);
        parent.addView(c3);
        parent.addView(spacer(18));

        // Section 4: Reliability & About
        parent.addView(sectionHeader(R.string.sec_safety));
        LinearLayout c4 = makeCard();
        rowSafeMode = addSwitchRow(c4, Prefs.KEY_SAFE_MODE_GUARD, Prefs.DEF_SAFE_MODE_GUARD,
                R.string.pref_safe_mode_title, R.string.pref_safe_mode_desc, true);
        c4.addView(divider());
        addActionRow(c4, R.string.pref_reset_title, R.string.pref_reset_desc, cAccent, this::confirmReset);
        c4.addView(divider());
        addInfoRow(c4, R.string.pref_compat_title, R.string.pref_compat_desc);
        parent.addView(c4);
    }

    private TextView sectionHeader(int resId) {
        TextView tv = new TextView(this);
        tv.setText(resId);
        tv.setTextColor(cTextSecondary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setTypeface(secTypeface(600));
        tv.setPadding(dp(18), dp(2), dp(18), dp(8));
        return tv;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cCard);
        bg.setCornerRadius(dp(24));
        bg.setStroke(dp(0.7f), cCardStroke);
        card.setBackground(bg);
        card.setClipToOutline(true);
        return card;
    }

    private View divider() {
        View d = new View(this);
        d.setBackgroundColor(cDivider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f)));
        lp.leftMargin = dp(20);
        lp.rightMargin = dp(20);
        d.setLayoutParams(lp);
        return d;
    }

    private RowHolder addSwitchRow(LinearLayout card, String key, boolean def,
                                   int titleRes, int summaryRes, boolean needsRestart) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(20), dp(15), dp(18), dp(15));
        row.setMinimumHeight(dp(64));
        applyRipple(row);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText(titleRes);
        title.setTextColor(cTextPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTypeface(secTypeface(500));
        titleRow.addView(title);

        TextView tag = new TextView(this);
        tag.setText(needsRestart ? R.string.badge_restart : R.string.badge_live);
        tag.setTextColor(needsRestart ? cTextSecondary : cBadgeOkFg);
        tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tag.setTypeface(secTypeface(600));
        tag.setPadding(dp(6), dp(2), dp(6), dp(2));
        tag.setBackground(pillDrawable(needsRestart ? (isNight ? 0x22FFFFFF : 0x12000000) : cBadgeOkBg, 100));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(8);
        titleRow.addView(tag, tlp);

        TextView summary = new TextView(this);
        summary.setText(summaryRes);
        summary.setTextColor(cTextSecondary);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        summary.setTypeface(secTypeface(400));
        summary.setLineSpacing(dp(2), 1f);
        summary.setPadding(0, dp(3), dp(14), 0);

        textCol.addView(titleRow);
        textCol.addView(summary);
        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = createOneUiSwitch();
        sw.setChecked(prefs.getBoolean(key, def));
        sw.setClickable(false);
        sw.setFocusable(false);
        row.addView(sw, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        row.setOnClickListener(v -> {
            if (!row.isEnabled()) return;
            boolean next = !sw.isChecked();
            sw.setChecked(next);
            prefs.edit().putBoolean(key, next).commit();
            if (needsRestart) {
                pendingRestart = true;
                if (restartBanner != null) restartBanner.setVisibility(View.VISIBLE);
            }
            syncUiState();
        });

        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return new RowHolder(row, title, summary, sw);
    }

    private void addActionRow(LinearLayout card, int titleRes, int summaryRes, int titleColor, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(20), dp(15), dp(20), dp(15));
        row.setMinimumHeight(dp(60));
        applyRipple(row);

        TextView title = new TextView(this);
        title.setText(titleRes);
        title.setTextColor(titleColor);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTypeface(secTypeface(500));

        TextView summary = new TextView(this);
        summary.setText(summaryRes);
        summary.setTextColor(cTextSecondary);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        summary.setTypeface(secTypeface(400));
        summary.setPadding(0, dp(3), 0, 0);

        row.addView(title);
        row.addView(summary);
        row.setOnClickListener(v -> onClick.run());
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addInfoRow(LinearLayout card, int titleRes, int summaryRes) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(20), dp(14), dp(20), dp(16));

        TextView title = new TextView(this);
        title.setText(titleRes);
        title.setTextColor(cTextPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        title.setTypeface(secTypeface(500));

        TextView summary = new TextView(this);
        summary.setText(summaryRes);
        summary.setTextColor(cTextSecondary);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        summary.setTypeface(secTypeface(400));
        summary.setLineSpacing(dp(2), 1f);
        summary.setPadding(0, dp(3), 0, 0);

        row.addView(title);
        row.addView(summary);
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void syncUiState() {
        boolean enabled = prefs.getBoolean(Prefs.KEY_ENABLED, Prefs.DEF_ENABLED);
        boolean dual = prefs.getBoolean(Prefs.KEY_DUAL_SHADE, Prefs.DEF_DUAL_SHADE);
        boolean fullBlur = prefs.getBoolean(Prefs.KEY_FULL_BLUR, Prefs.DEF_FULL_BLUR);
        boolean twoCol = prefs.getBoolean(Prefs.KEY_TWO_COL_NOTI, Prefs.DEF_TWO_COL_NOTI);
        boolean twoColHeaders = prefs.getBoolean(Prefs.KEY_TWO_COL_HEADERS, Prefs.DEF_TWO_COL_HEADERS);
        boolean land8 = prefs.getBoolean(Prefs.KEY_LANDSCAPE_8COL, Prefs.DEF_LANDSCAPE_8COL);
        boolean box8 = prefs.getBoolean(Prefs.KEY_TILE_BOX_8COL, Prefs.DEF_TILE_BOX_8COL);
        boolean enlarge = prefs.getBoolean(Prefs.KEY_ENLARGE_UI, Prefs.DEF_ENLARGE_UI);
        boolean safe = prefs.getBoolean(Prefs.KEY_SAFE_MODE_GUARD, Prefs.DEF_SAFE_MODE_GUARD);

        if (masterSwitch != null && masterSwitch.isChecked() != enabled) {
            masterSwitch.setChecked(enabled);
        }
        if (masterLabel != null) {
            masterLabel.setText(enabled ? R.string.master_switch_on : R.string.master_switch_off);
            masterLabel.setTextColor(enabled ? cAccent : cTextSecondary);
        }
        if (masterCard != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(24));
            bg.setColor(enabled ? (isNight ? 0xFF1A253A : 0xFFEAF1FF) : cCard);
            bg.setStroke(dp(0.8f), enabled ? (isNight ? 0x444C8DFF : 0x33387AFF) : cCardStroke);
            masterCard.setBackground(bg);
        }
        if (restartBanner != null) {
            restartBanner.setVisibility(pendingRestart ? View.VISIBLE : View.GONE);
        }
        if (restartBtn != null) {
            if (pendingRestart) {
                restartBtn.setTextColor(0xFFFFFFFF);
                restartBtn.setBackground(pillDrawable(cAccent, 14));
            } else {
                restartBtn.setTextColor(cTextPrimary);
                restartBtn.setBackground(pillDrawable(isNight ? 0xFF26262C : 0xFFEEEEF3, 14));
            }
        }

        setRowChecked(rowDualShade, dual);
        setRowChecked(rowFullBlur, fullBlur);
        setRowChecked(rowTwoCol, twoCol);
        setRowChecked(rowTwoColHeaders, twoColHeaders);
        setRowChecked(rowLand8Col, land8);
        setRowChecked(rowTileBox8Col, box8);
        setRowChecked(rowEnlargeUi, enlarge);
        setRowChecked(rowSafeMode, safe);

        setRowEnabled(rowDualShade, enabled);
        setRowEnabled(rowFullBlur, enabled && dual);
        setRowEnabled(rowTwoCol, enabled && dual);
        setRowEnabled(rowTwoColHeaders, enabled && dual && twoCol);
        setRowEnabled(rowLand8Col, enabled);
        setRowEnabled(rowTileBox8Col, enabled && land8);
        setRowEnabled(rowEnlargeUi, enabled);
        setRowEnabled(rowSafeMode, enabled);

        if (preview != null) {
            preview.updateState(
                    enabled && dual,
                    enabled && fullBlur,
                    enabled && twoCol,
                    enabled && twoColHeaders,
                    enabled && land8,
                    enabled && box8,
                    enabled && enlarge);
        }
    }

    private void setRowChecked(RowHolder h, boolean checked) {
        if (h != null && h.toggle.isChecked() != checked) {
            h.toggle.setChecked(checked);
        }
    }

    private void setRowEnabled(RowHolder h, boolean enabled) {
        if (h == null) return;
        h.container.setEnabled(enabled);
        h.container.setAlpha(enabled ? 1f : 0.42f);
    }

    private void confirmRestartSystemUi() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.restart_confirm_title)
                .setMessage(R.string.restart_confirm_msg)
                .setPositiveButton(R.string.action_restart_now, (d, w) -> restartSystemUi())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void restartSystemUi() {
        Toast.makeText(this, R.string.toast_restarting_systemui, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            boolean ok = false;
            try {
                Process p = new ProcessBuilder(
                        "su", "-c", "killall com.android.systemui || kill $(pidof com.android.systemui)")
                        .redirectErrorStream(true)
                        .start();
                ok = p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0;
            } catch (Throwable ignored) {
            }
            boolean success = ok;
            runOnUiThread(() -> {
                if (success) {
                    pendingRestart = false;
                    syncUiState();
                } else {
                    Toast.makeText(this, R.string.toast_restart_failed, Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_reset_title)
                .setMessage(R.string.pref_reset_confirm)
                .setPositiveButton(R.string.action_reset, (d, w) -> {
                    prefs.edit()
                            .putBoolean(Prefs.KEY_ENABLED, Prefs.DEF_ENABLED)
                            .putBoolean(Prefs.KEY_DUAL_SHADE, Prefs.DEF_DUAL_SHADE)
                            .putBoolean(Prefs.KEY_FULL_BLUR, Prefs.DEF_FULL_BLUR)
                            .putBoolean(Prefs.KEY_TWO_COL_NOTI, Prefs.DEF_TWO_COL_NOTI)
                            .putBoolean(Prefs.KEY_TWO_COL_HEADERS, Prefs.DEF_TWO_COL_HEADERS)
                            .putBoolean(Prefs.KEY_LANDSCAPE_8COL, Prefs.DEF_LANDSCAPE_8COL)
                            .putBoolean(Prefs.KEY_TILE_BOX_8COL, Prefs.DEF_TILE_BOX_8COL)
                            .putBoolean(Prefs.KEY_ENLARGE_UI, Prefs.DEF_ENLARGE_UI)
                            .putBoolean(Prefs.KEY_SAFE_MODE_GUARD, Prefs.DEF_SAFE_MODE_GUARD)
                            .commit();
                    pendingRestart = true;
                    if (restartBanner != null) restartBanner.setVisibility(View.VISIBLE);
                    syncUiState();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private Switch createOneUiSwitch() {
        Switch sw = new Switch(this);
        sw.setShowText(false);
        sw.setMinWidth(0);

        StateListDrawable track = new StateListDrawable();
        GradientDrawable trackOn = new GradientDrawable();
        trackOn.setShape(GradientDrawable.RECTANGLE);
        trackOn.setSize(dp(46), dp(26));
        trackOn.setCornerRadius(dp(13));
        trackOn.setColor(cAccent);

        GradientDrawable trackOff = new GradientDrawable();
        trackOff.setShape(GradientDrawable.RECTANGLE);
        trackOff.setSize(dp(46), dp(26));
        trackOff.setCornerRadius(dp(13));
        trackOff.setColor(cTrackOff);

        track.addState(new int[]{android.R.attr.state_checked}, trackOn);
        track.addState(new int[]{}, trackOff);

        StateListDrawable thumb = new StateListDrawable();
        GradientDrawable thumbOn = new GradientDrawable();
        thumbOn.setShape(GradientDrawable.OVAL);
        thumbOn.setSize(dp(22), dp(22));
        thumbOn.setColor(cThumbOn);
        thumbOn.setStroke(dp(2), cAccent);

        GradientDrawable thumbOff = new GradientDrawable();
        thumbOff.setShape(GradientDrawable.OVAL);
        thumbOff.setSize(dp(22), dp(22));
        thumbOff.setColor(cThumbOff);
        thumbOff.setStroke(dp(2), cTrackOff);

        thumb.addState(new int[]{android.R.attr.state_checked}, thumbOn);
        thumb.addState(new int[]{}, thumbOff);

        sw.setTrackDrawable(track);
        sw.setThumbDrawable(thumb);
        sw.setSwitchMinWidth(dp(46));
        return sw;
    }

    private void applyRipple(View v) {
        TypedValue out = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, out, true)) {
            v.setBackgroundResource(out.resourceId);
        }
        v.setClickable(true);
        v.setFocusable(true);
    }

    private GradientDrawable pillDrawable(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private View spacer(float heightDp) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp)));
        return v;
    }

    private Typeface secTypeface(int weight) {
        return Typeface.create(Typeface.create("sec", Typeface.NORMAL), weight, false);
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "0.1.0";
        }
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
