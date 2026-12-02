package io.github.hyeokyoo.tabqp;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.PointF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * ColorOS 17 Dual Shade:
 * One pull from either side opens Notifications (left) and Quick Settings (right) together.
 *
 * ColorOS 17's OplusPanelViewPagerController normally switches between two mutually exclusive
 * pages (PageType.NOTIFICATION and PageType.QS) inside OplusPanelViewPager. When Dual Shade
 * is active (Separate mode ON, unlocked SHADE state):
 *  1. Horizontal page-switching is disabled.
 *  2. Opening Notifications also expands QS; opening QS also expands Notifications.
 *  3. Collapsing either side collapses the other.
 *  4. Neither panel is translated off-screen or faded to alpha 0 while open.
 *  5. NotificationStackScrollLayout is constrained to the left half (landscape) or remaining
 *     left width (portrait), while OplusQSRootView sits on the right half.
 *  6. Touch events inside OplusPanelViewPager are routed by X coordinate so both sides are
 *     independently interactive.
 */
final class DualShade {
    static final String PAGER = "com.oplus.systemui.separate.OplusPanelViewPager";
    static final String PAGER_CTRL = "com.oplus.systemui.separate.OplusPanelViewPagerController";
    static final String QS_MGR = "com.oplus.systemui.separate.OplusSeparateQSManager";
    static final String NPVC_EX = "com.oplus.systemui.shade.NotificationPanelViewControllerExImp";
    static final String NPVC = "com.android.systemui.shade.NotificationPanelViewController";
    static final String QS_ROOT_COMP = "com.oplus.systemui.plugins.qs.OplusQSRootViewComponent";

    private static volatile WeakReference<Object> pagerCtrlRef = new WeakReference<>(null);
    private static volatile WeakReference<Object> qsMgrRef = new WeakReference<>(null);
    private static volatile WeakReference<Object> npvcRef = new WeakReference<>(null);
    private static volatile WeakReference<View> notiViewRef = new WeakReference<>(null);
    private static volatile WeakReference<View> qsViewRef = new WeakReference<>(null);

    private static Field fNotiPanelView, fNpvc, fQsPanelView, fSepQsMgr;
    private static Field fPanelModeRepo, fKgStateCtrl, fKgShowing;
    private static Field fCurQsFrac, fCurNotiFrac, fFixedDuration;
    private static Field fPanelWidth, fHorizMargin;

    private static final ThreadLocal<Boolean> SYNCING = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> MIRRORING_TOUCH = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> BLOCK_ANTI_OVERLAP = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> BLOCKED_QS_COLLAPSE = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> BLOCKED_NOTI_COLLAPSE = new ThreadLocal<>();
    private static volatile boolean lastTouchLeft = true;
    private static volatile boolean mirroredDownSent = false;
    private static volatile long lastExpandAtMs = 0L;

    static void install(ClassLoader cl) {
        Class<?> pagerCtrl = XposedHelpers.findClass(PAGER_CTRL, cl);
        Class<?> pager = XposedHelpers.findClass(PAGER, cl);
        Class<?> qsMgr = XposedHelpers.findClass(QS_MGR, cl);
        Class<?> npvcEx = XposedHelpers.findClass(NPVC_EX, cl);
        Class<?> npvc = XposedHelpers.findClass(NPVC, cl);

        initFields(pagerCtrl, npvc, npvcEx, cl);

        // 1. Capture references on init and loadQSPanelView
        XposedHelpers.findAndHookMethod(pagerCtrl, "onInit", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object ctrl = param.thisObject;
                pagerCtrlRef = new WeakReference<>(ctrl);
                captureCtrlRefs(ctrl);
                if (isDual()) resetTranslations();
            }
        });

        XposedHelpers.findAndHookMethod(pagerCtrl, "loadQSPanelView", boolean.class, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object ctrl = param.thisObject;
                pagerCtrlRef = new WeakReference<>(ctrl);
                captureCtrlRefs(ctrl);
            }
        });

        // 2. Disable horizontal page switching when Dual Shade is active
        XposedHelpers.findAndHookMethod(pagerCtrl, "isInScrollXHotZone", PointF.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (isDual()) param.setResult(false);
            }
        });

        XposedHelpers.findAndHookMethod(pagerCtrl, "canSlideHToQSOnStatusBar", PointF.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (isDual()) param.setResult(false);
            }
        });

        // 3. Reload prefs on pull & keep both panels visible at translationX=0, alpha=1
        XposedHelpers.findAndHookMethod(pagerCtrl, "setTranslationXForScrollX", float.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!isDual()) return;
                resetTranslations();
                param.setResult(null);
            }
        });

        XposedHelpers.findAndHookMethod(pagerCtrl, "resetHorizontalTranslationView", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (isDual()) resetTranslations();
            }
        });

        XposedHelpers.findAndHookMethod(pagerCtrl, "updateNotificationPanelAlpha",
                View.class, float.class, String.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (isDual() && panelOpen() && !isQsClosing()) {
                            param.args[1] = 1.0f;
                        }
                    }
                });

        XposedHelpers.findAndHookMethod(pagerCtrl, "setAlphaForScrollY",
                float.class, float.class, View.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (isDual() && panelOpen() && !isQsClosing()) {
                            View target = (View) param.args[2];
                            if (target != null) {
                                target.setAlpha(1.0f);
                                target.setVisibility(View.VISIBLE);
                            }
                            param.setResult(null);
                        }
                    }
                });

        // 4. Simultaneous Expand: Notifications <-> QS (and block ColorOS anti-overlap collapses)
        XposedHelpers.findAndHookMethod(pagerCtrl, "notifyNTEndMotionEvent",
                float.class, boolean.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        Prefs.forceReload();
                        if (isDual() && ((Boolean) param.args[1] || (Float) param.args[0] > 0.1f)) {
                            BLOCK_ANTI_OVERLAP.set(true);
                        }
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        BLOCK_ANTI_OVERLAP.remove();
                        if (!isDual()) return;
                        boolean expand = (Boolean) param.args[1];
                        if (expand) {
                            lastExpandAtMs = android.os.SystemClock.uptimeMillis();
                            ensureQsExpanded();
                        } else if ((isTargetPage("NOTIFICATION") || lastTouchLeft)
                                && android.os.SystemClock.uptimeMillis() - lastExpandAtMs > 500L) {
                            ensureQsCollapsed();
                        }
                    }
                });

        XposedHelpers.findAndHookMethod(pagerCtrl, "notifySeparateQSEndMotionEvent",
                float.class, boolean.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        Prefs.forceReload();
                        if (isDual() && ((Boolean) param.args[1] || (Float) param.args[0] > 0.1f)) {
                            BLOCK_ANTI_OVERLAP.set(true);
                        }
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        BLOCK_ANTI_OVERLAP.remove();
                        if (!isDual()) return;
                        boolean expand = (Boolean) param.args[1];
                        if (expand) {
                            lastExpandAtMs = android.os.SystemClock.uptimeMillis();
                            ensureNotiExpanded();
                        } else if ((isTargetPage("QS") || !lastTouchLeft)
                                && android.os.SystemClock.uptimeMillis() - lastExpandAtMs > 500L) {
                            ensureNotiCollapsed();
                        }
                    }
                });

        XposedHelpers.findAndHookMethod(qsMgr, "expandQSPanel", boolean.class, boolean.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                qsMgrRef = new WeakReference<>(param.thisObject);
                Prefs.forceReload();
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!isDual() || Boolean.TRUE.equals(SYNCING.get())) return;
                ensureNotiExpanded();
            }
        });

        XposedBridge.hookAllMethods(qsMgr, "collapseQSPanel", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                BLOCKED_QS_COLLAPSE.remove();
                if (!isDual() || Boolean.TRUE.equals(SYNCING.get())) return;
                // Block ColorOS anti-overlap instant collapse (animate=false, instant=true)
                if (Boolean.TRUE.equals(BLOCK_ANTI_OVERLAP.get())) {
                    BLOCKED_QS_COLLAPSE.set(true);
                    param.setResult(null);
                    return;
                }
                if (param.args.length >= 2 && Boolean.FALSE.equals(param.args[0]) && Boolean.TRUE.equals(param.args[1])) {
                    // Check if called from OplusPanelViewPagerController (avoid overlap)
                    for (StackTraceElement el : new Throwable().getStackTrace()) {
                        if (PAGER_CTRL.equals(el.getClassName()) && !"onScreenTurnedOff".equals(el.getMethodName())) {
                            BLOCKED_QS_COLLAPSE.set(true);
                            param.setResult(null);
                            return;
                        }
                    }
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(BLOCKED_QS_COLLAPSE.get())) {
                    BLOCKED_QS_COLLAPSE.remove();
                    return;
                }
                if (!isDual() || Boolean.TRUE.equals(SYNCING.get())) return;
                ensureNotiCollapsed();
            }
        });

        XposedBridge.hookAllMethods(npvc, "collapse", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!isDual() || Boolean.TRUE.equals(SYNCING.get())) return;
                ensureQsCollapsed();
            }
        });

        XposedBridge.hookAllMethods(npvc, "collapseNotifPanelWithoutAnimate", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                BLOCKED_NOTI_COLLAPSE.remove();
                if (!isDual() || Boolean.TRUE.equals(SYNCING.get())) return;
                if (Boolean.TRUE.equals(BLOCK_ANTI_OVERLAP.get())) {
                    BLOCKED_NOTI_COLLAPSE.set(true);
                    param.setResult(null);
                    return;
                }
                for (StackTraceElement el : new Throwable().getStackTrace()) {
                    if (PAGER_CTRL.equals(el.getClassName()) && !"onScreenTurnedOff".equals(el.getMethodName())) {
                        BLOCKED_NOTI_COLLAPSE.set(true);
                        param.setResult(null);
                        return;
                    }
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(BLOCKED_NOTI_COLLAPSE.get())) {
                    BLOCKED_NOTI_COLLAPSE.remove();
                    return;
                }
                if (!isDual() || Boolean.TRUE.equals(SYNCING.get())) return;
                ensureQsCollapsed();
            }
        });

        XposedBridge.hookAllMethods(npvc, "fling", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!isDual() || Boolean.TRUE.equals(SYNCING.get())) return;
                // fling(vel, reason, target, expand, ...) -> when target == 0f (collapsing), collapse QS too
                // Only propagate if Notifications is the active/settled side (prevents mirrored pull-down snap-back from closing QS)
                if (param.args.length >= 4 && param.args[2] instanceof Float && ((Float) param.args[2]) <= 0f) {
                    if ((isTargetPage("NOTIFICATION") || lastTouchLeft)
                            && android.os.SystemClock.uptimeMillis() - lastExpandAtMs > 500L) {
                        ensureQsCollapsed();
                    }
                }
            }
        });

        Class<?> qsRootComp = XposedHelpers.findClassIfExists(QS_ROOT_COMP, cl);
        if (qsRootComp != null) {
            XposedBridge.hookAllMethods(qsRootComp, "collapseQSPanelInner", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!isDual() || Boolean.TRUE.equals(SYNCING.get()) || Boolean.TRUE.equals(BLOCK_ANTI_OVERLAP.get())) return;
                    if ((isTargetPage("QS") || !lastTouchLeft)
                            && android.os.SystemClock.uptimeMillis() - lastExpandAtMs > 500L) {
                        ensureNotiCollapsed();
                    }
                }
            });
            XposedBridge.hookAllMethods(qsRootComp, "collapseQSPanel", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!isDual() || Boolean.TRUE.equals(SYNCING.get()) || Boolean.TRUE.equals(BLOCK_ANTI_OVERLAP.get())) return;
                    if ((isTargetPage("QS") || !lastTouchLeft)
                            && android.os.SystemClock.uptimeMillis() - lastExpandAtMs > 500L) {
                        ensureNotiCollapsed();
                    }
                }
            });
        }

        // 5. Route touch events in OplusPanelViewPager by X position when both are open,
        //    and mirror TouchHandler.onTouchEvent to BOTH panels so one swipe pulls both up & down.
        XposedHelpers.findAndHookMethod(pager, "dispatchTouchEvent", MotionEvent.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!isDual() || !panelOpen()) return;
                ViewGroup vp = (ViewGroup) param.thisObject;
                MotionEvent ev = (MotionEvent) param.args[0];
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    int w = vp.getWidth();
                    if (w > 0) {
                        int splitX = splitX(vp.getContext(), w);
                        lastTouchLeft = ev.getX() < splitX;
                        View target = lastTouchLeft ? notiViewRef.get() : qsViewRef.get();
                        if (target != null && target.getParent() == vp
                                && vp.indexOfChild(target) != vp.getChildCount() - 1) {
                            target.bringToFront();
                        }
                    }
                }
            }
        });

        Class<?> pagerTouch = XposedHelpers.findClassIfExists(PAGER_CTRL + "$TouchHandler", cl);
        if (pagerTouch != null) {
            XposedHelpers.findAndHookMethod(pagerTouch, "onTouchEvent", MotionEvent.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!isDual() || Boolean.TRUE.equals(MIRRORING_TOUCH.get())) return;
                    MotionEvent ev = (MotionEvent) param.args[0];
                    if (ev == null) return;
                    int action = ev.getActionMasked();
                    Object ctrl = pagerCtrlRef.get();
                    if (ctrl == null) return;
                    try {
                        Object targetPage = XposedHelpers.getObjectField(ctrl, "targetPage");
                        if (targetPage == null) return;
                        String pageName = targetPage.toString();
                        boolean isNoti = "NOTIFICATION".equals(pageName);
                        boolean isQs = "QS".equals(pageName);
                        if (!isNoti && !isQs) return;

                        if (action == MotionEvent.ACTION_DOWN) {
                            mirroredDownSent = true;
                        } else if (!mirroredDownSent && action == MotionEvent.ACTION_MOVE) {
                            MotionEvent down = MotionEvent.obtain(ev);
                            down.setAction(MotionEvent.ACTION_DOWN);
                            dispatchToOtherPanel(isNoti, down);
                            down.recycle();
                            mirroredDownSent = true;
                        }

                        dispatchToOtherPanel(isNoti, ev);

                        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                            mirroredDownSent = false;
                        } else if (!isQsClosing()) {
                            resetTranslations();
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        // 6. Left-side Notification width & constraints (pin SharedNotificationContainer to left)
        XposedHelpers.findAndHookMethod(npvcEx, "getPanelWidth", Context.class, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!isDual()) return;
                Context ctx = (Context) param.args[0];
                if (ctx == null) return;
                int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
                int stockW = (Integer) param.getResult();
                param.setResult(notiCardWidth(ctx, screenW, stockW));
            }
        });

        XposedBridge.hookAllMethods(npvcEx, "setNotificationsConstraints", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!isDual() || param.args.length == 0 || param.args[0] == null) return;
                try {
                    Object cs = param.args[0];
                    Context ctx = getNpvcExContext(param.thisObject);
                    if (ctx == null) return;
                    int sncId = ctx.getResources().getIdentifier(
                            "shared_notification_container", "id", MainHook.SYSTEMUI);
                    if (sncId == 0) sncId = 0x7f0a0d4a;
                    int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
                    int margin = dp(ctx, 16f);
                    int targetW = notiCardWidth(ctx, screenW, screenW / 2);
                    if (fPanelWidth != null) fPanelWidth.setInt(param.thisObject, targetW);
                    // ConstraintSet: clear END(7), connect START(6) to PARENT(0), set width
                    XposedHelpers.callMethod(cs, "clear", sncId, 7);
                    XposedHelpers.callMethod(cs, "connect", sncId, 6, 0, 6);
                    XposedHelpers.callMethod(cs, "setMargin", sncId, 6, margin);
                    XposedHelpers.callMethod(cs, "setMargin", sncId, 7, 0);
                    XposedHelpers.callMethod(cs, "constrainWidth", sncId, targetW);
                } catch (Throwable t) {
                    MainHook.log("setNotificationsConstraints error: " + t);
                }
            }
        });

        XposedBridge.hookAllMethods(npvcEx, "setQsMargin", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!isDual() || param.args.length < 2 || param.args[0] == null) return;
                try {
                    Object cs = param.args[0];
                    int qsFrameId = (Integer) param.args[1];
                    Context ctx = getNpvcExContext(param.thisObject);
                    if (ctx == null) return;
                    int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
                    int margin = dp(ctx, 16f);
                    int targetW = notiCardWidth(ctx, screenW, screenW / 2);
                    XposedHelpers.callMethod(cs, "clear", qsFrameId, 7);
                    XposedHelpers.callMethod(cs, "connect", qsFrameId, 6, 0, 6);
                    XposedHelpers.callMethod(cs, "setMargin", qsFrameId, 6, margin);
                    XposedHelpers.callMethod(cs, "setMargin", qsFrameId, 7, 0);
                    XposedHelpers.callMethod(cs, "constrainWidth", qsFrameId, targetW);
                } catch (Throwable t) {
                    MainHook.log("setQsMargin error: " + t);
                }
            }
        });

        // 7. Keep QS RootView's TouchHandler from collapsing when touching inside the left notification half
        Class<?> qsRootTouch = XposedHelpers.findClassIfExists(QS_ROOT_COMP + "$TouchHandler", cl);
        if (qsRootTouch != null) {
            XposedBridge.hookAllMethods(qsRootTouch, "onTouch", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!isDual() || !panelOpen()) return;
                    if (lastTouchLeft && param.args.length >= 2 && param.args[1] instanceof MotionEvent) {
                        MotionEvent ev = (MotionEvent) param.args[1];
                        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                            param.setResult(false);
                        }
                    }
                }
            });
        }

        MainHook.log("ColorOS 17 DualShade hooks installed");
    }

    private static void initFields(Class<?> pagerCtrl, Class<?> npvc, Class<?> npvcEx, ClassLoader cl) {
        fNotiPanelView = XposedHelpers.findFieldIfExists(pagerCtrl, "notificationPanelView");
        fNpvc = XposedHelpers.findFieldIfExists(pagerCtrl, "notificationPanelViewController");
        fQsPanelView = XposedHelpers.findFieldIfExists(pagerCtrl, "qsPanelView");
        fSepQsMgr = XposedHelpers.findFieldIfExists(pagerCtrl, "separateQSManager");
        fPanelModeRepo = XposedHelpers.findFieldIfExists(pagerCtrl, "panelModeRepository");
        fKgStateCtrl = XposedHelpers.findFieldIfExists(pagerCtrl, "keyguardStateController");
        fCurQsFrac = XposedHelpers.findFieldIfExists(pagerCtrl, "currentQsFraction");
        fCurNotiFrac = XposedHelpers.findFieldIfExists(pagerCtrl, "currentNotifyFraction");
        fFixedDuration = XposedHelpers.findFieldIfExists(npvc, "mFixedDuration");
        fPanelWidth = XposedHelpers.findFieldIfExists(npvcEx, "panelWidth");
        fHorizMargin = XposedHelpers.findFieldIfExists(npvcEx, "horizontalMarginStackLayout");

        Class<?> kgImpl = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.policy.KeyguardStateControllerImpl", cl);
        if (kgImpl != null) {
            fKgShowing = XposedHelpers.findFieldIfExists(kgImpl, "mShowing");
        }
    }

    private static void captureCtrlRefs(Object ctrl) {
        try {
            if (fNotiPanelView != null) {
                View nv = (View) fNotiPanelView.get(ctrl);
                if (nv != null) notiViewRef = new WeakReference<>(nv);
            }
            if (fQsPanelView != null) {
                View qv = (View) fQsPanelView.get(ctrl);
                if (qv != null) qsViewRef = new WeakReference<>(qv);
            }
            if (fNpvc != null) {
                Object npvc = fNpvc.get(ctrl);
                if (npvc != null) npvcRef = new WeakReference<>(npvc);
            }
            if (fSepQsMgr != null) {
                Object qm = fSepQsMgr.get(ctrl);
                if (qm != null) qsMgrRef = new WeakReference<>(qm);
            }
        } catch (Throwable ignored) {
        }
    }

    static boolean isDual() {
        if (!Prefs.dualShade()) return false;
        Object ctrl = pagerCtrlRef.get();
        if (ctrl == null) return false;
        try {
            if (fKgStateCtrl != null && fKgShowing != null) {
                Object kg = fKgStateCtrl.get(ctrl);
                if (kg != null && fKgShowing.getBoolean(kg)) return false;
            }
            if (fPanelModeRepo != null) {
                Object repo = fPanelModeRepo.get(ctrl);
                if (repo != null) {
                    Object res = XposedHelpers.callMethod(repo, "resolveSeparateMode");
                    if (Boolean.FALSE.equals(res)) return false;
                }
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    static boolean panelOpen() {
        Object ctrl = pagerCtrlRef.get();
        if (ctrl != null) {
            try {
                float qf = fCurQsFrac != null ? fCurQsFrac.getFloat(ctrl) : 0f;
                float nf = fCurNotiFrac != null ? fCurNotiFrac.getFloat(ctrl) : 0f;
                if (qf > 0.01f || nf > 0.01f) return true;
            } catch (Throwable ignored) {
            }
        }
        Object qm = qsMgrRef.get();
        if (qm != null) {
            try {
                if (!((Boolean) XposedHelpers.callMethod(qm, "isFullyCollapsed"))) return true;
            } catch (Throwable ignored) {
            }
        }
        Object npvc = npvcRef.get();
        if (npvc != null) {
            try {
                if (!((Boolean) XposedHelpers.callMethod(npvc, "isFullyCollapsed"))) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    static int splitX(Context ctx, int screenW) {
        if (MainHook.isLandscape(ctx)) {
            return screenW / 2;
        }
        int qsW = LandscapeArranger.qsPanelWidthPx(ctx);
        return Math.max(screenW / 3, screenW - qsW);
    }

    static int notiCardWidth(Context ctx, int screenW, int stockW) {
        int margin = dp(ctx, 20f);
        if (MainHook.isLandscape(ctx)) {
            return Math.max(dp(ctx, 320f), (screenW / 2) - margin);
        }
        int leftSpace = splitX(ctx, screenW) - margin;
        return Math.max(dp(ctx, 280f), Math.min(stockW > 0 ? stockW : leftSpace, leftSpace));
    }

    private static void dispatchToOtherPanel(boolean primaryIsNoti, MotionEvent ev) {
        MIRRORING_TOUCH.set(true);
        MotionEvent clone = MotionEvent.obtain(ev);
        try {
            if (primaryIsNoti) {
                View qv = qsViewRef.get();
                if (qv != null) {
                    if (qv.getVisibility() != View.VISIBLE) qv.setVisibility(View.VISIBLE);
                    if (qv.getAlpha() != 1f) qv.setAlpha(1f);
                    if (qv.getTranslationX() != 0f) qv.setTranslationX(0f);
                    int w = qv.getContext().getResources().getDisplayMetrics().widthPixels;
                    clone.offsetLocation(w * 0.75f - ev.getX(), 0f);
                }
                Object qm = qsMgrRef.get();
                if (qm != null) {
                    XposedHelpers.callMethod(qm, "dispatchTouchEvent", clone);
                }
            } else {
                View nv = notiViewRef.get();
                if (nv != null) {
                    if (nv.getVisibility() != View.VISIBLE) nv.setVisibility(View.VISIBLE);
                    if (nv.getAlpha() != 1f) nv.setAlpha(1f);
                    if (nv.getTranslationX() != 0f) nv.setTranslationX(0f);
                    int w = nv.getContext().getResources().getDisplayMetrics().widthPixels;
                    clone.offsetLocation(w * 0.25f - ev.getX(), 0f);
                    nv.dispatchTouchEvent(clone);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            clone.recycle();
            MIRRORING_TOUCH.remove();
        }
    }

    private static boolean isTargetPage(String name) {
        Object ctrl = pagerCtrlRef.get();
        if (ctrl == null) return false;
        try {
            Object tp = XposedHelpers.getObjectField(ctrl, "targetPage");
            return tp != null && name.equals(tp.toString());
        } catch (Throwable t) {
            return false;
        }
    }

    private static float qsFraction() {
        Object ctrl = pagerCtrlRef.get();
        if (ctrl == null || fCurQsFrac == null) return 0f;
        try {
            return fCurQsFrac.getFloat(ctrl);
        } catch (Throwable t) {
            return 0f;
        }
    }

    private static float notiFraction() {
        Object ctrl = pagerCtrlRef.get();
        if (ctrl == null || fCurNotiFrac == null) return 0f;
        try {
            return fCurNotiFrac.getFloat(ctrl);
        } catch (Throwable t) {
            return 0f;
        }
    }

    private static boolean isQsClosing() {
        Object qm = qsMgrRef.get();
        if (qm == null) return false;
        try {
            return Boolean.TRUE.equals(XposedHelpers.callMethod(qm, "isClosing"))
                    || Boolean.TRUE.equals(XposedHelpers.callMethod(qm, "isFullyCollapsed"));
        } catch (Throwable t) {
            return false;
        }
    }

    private static void resetTranslations() {
        View nv = notiViewRef.get();
        if (nv != null) {
            if (nv.getTranslationX() != 0f) nv.setTranslationX(0f);
            if (!isQsClosing()) {
                if (nv.getAlpha() != 1f) nv.setAlpha(1f);
                if (nv.getVisibility() != View.VISIBLE) nv.setVisibility(View.VISIBLE);
            }
            pinNotiContainerLeft(nv);
        }
        View qv = qsViewRef.get();
        if (qv != null) {
            if (qv.getTranslationX() != 0f) qv.setTranslationX(0f);
            if (!isQsClosing()) {
                if (qv.getAlpha() != 1f) qv.setAlpha(1f);
                if (qv.getVisibility() != View.VISIBLE) qv.setVisibility(View.VISIBLE);
            }
        }
    }

    private static void pinNotiContainerLeft(View nv) {
        if (!(nv instanceof ViewGroup)) return;
        Context ctx = nv.getContext();
        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        int margin = dp(ctx, 16f);
        int targetW = notiCardWidth(ctx, screenW, screenW / 2);

        int sncId = ctx.getResources().getIdentifier(
                "shared_notification_container", "id", MainHook.SYSTEMUI);
        if (sncId == 0) sncId = 0x7f0a0d4a;
        pinChildLeft(nv.findViewById(sncId), margin, targetW);

        int qsFrameId = ctx.getResources().getIdentifier(
                "qs_frame", "id", MainHook.SYSTEMUI);
        if (qsFrameId == 0) qsFrameId = 0x7f0a0ba4;
        pinChildLeft(nv.findViewById(qsFrameId), margin, targetW);
    }

    private static void pinChildLeft(View v, int margin, int targetW) {
        if (v == null) return;
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp == null) return;
        boolean changed = false;
        if (lp.width != targetW) {
            lp.width = targetW;
            changed = true;
        }
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
            if (mlp.getMarginStart() != margin) {
                mlp.setMarginStart(margin);
                changed = true;
            }
            if (mlp.getMarginEnd() != 0) {
                mlp.setMarginEnd(0);
                changed = true;
            }
        }
        try {
            Field fEndToEnd = XposedHelpers.findFieldIfExists(lp.getClass(), "endToEnd");
            Field fStartToStart = XposedHelpers.findFieldIfExists(lp.getClass(), "startToStart");
            Field fBias = XposedHelpers.findFieldIfExists(lp.getClass(), "horizontalBias");
            if (fEndToEnd != null && fEndToEnd.getInt(lp) != -1) {
                fEndToEnd.setInt(lp, -1);
                changed = true;
            }
            if (fStartToStart != null && fStartToStart.getInt(lp) != 0) {
                fStartToStart.setInt(lp, 0);
                changed = true;
            }
            if (fBias != null && fBias.getFloat(lp) != 0f) {
                fBias.setFloat(lp, 0f);
                changed = true;
            }
        } catch (Throwable ignored) {
        }
        if (changed) {
            v.setLayoutParams(lp);
        }
    }

    private static Context getNpvcExContext(Object npvcEx) {
        View nv = notiViewRef.get();
        if (nv != null) return nv.getContext();
        try {
            return (Context) XposedHelpers.getObjectField(npvcEx, "context");
        } catch (Throwable t) {
            return null;
        }
    }

    private static void ensureQsExpanded() {
        Object qm = qsMgrRef.get();
        if (qm == null) return;
        try {
            if (Boolean.TRUE.equals(XposedHelpers.callMethod(qm, "isFullyCollapsed"))) {
                SYNCING.set(true);
                try {
                    XposedHelpers.callMethod(qm, "expandQSPanel", true, false);
                } finally {
                    SYNCING.remove();
                }
            }
            resetTranslations();
        } catch (Throwable t) {
            MainHook.log("ensureQsExpanded error: " + t);
        }
    }

    private static void ensureQsCollapsed() {
        Object qm = qsMgrRef.get();
        if (qm == null) return;
        try {
            if (!Boolean.TRUE.equals(XposedHelpers.callMethod(qm, "isFullyCollapsed"))) {
                SYNCING.set(true);
                try {
                    XposedHelpers.callMethod(qm, "collapseQSPanel", true, false, false, null);
                } finally {
                    SYNCING.remove();
                }
            }
        } catch (Throwable t) {
            MainHook.log("ensureQsCollapsed error: " + t);
        }
    }

    private static void ensureNotiExpanded() {
        Object npvc = npvcRef.get();
        if (npvc == null) return;
        try {
            if (Boolean.TRUE.equals(XposedHelpers.callMethod(npvc, "isFullyCollapsed"))) {
                SYNCING.set(true);
                try {
                    if (fFixedDuration != null) fFixedDuration.setInt(npvc, 0);
                    XposedHelpers.callMethod(npvc, "notifyExpandingStarted");
                    XposedHelpers.callMethod(npvc, "fling", 0f, "DualShadeExpand", 1.0f, true, false);
                    if (fFixedDuration != null) fFixedDuration.setInt(npvc, -1);
                } finally {
                    SYNCING.remove();
                }
            }
            resetTranslations();
        } catch (Throwable t) {
            MainHook.log("ensureNotiExpanded error: " + t);
        }
    }

    private static void ensureNotiCollapsed() {
        Object npvc = npvcRef.get();
        if (npvc == null) return;
        try {
            if (!Boolean.TRUE.equals(XposedHelpers.callMethod(npvc, "isFullyCollapsed"))) {
                SYNCING.set(true);
                try {
                    XposedHelpers.callMethod(npvc, "collapse", false, 1.0f, "DualShadeCollapse");
                } finally {
                    SYNCING.remove();
                }
            }
        } catch (Throwable t) {
            MainHook.log("ensureNotiCollapsed error: " + t);
        }
    }

    private static int getInt(Field f, Object obj, int def) {
        if (f == null || obj == null) return def;
        try {
            return f.getInt(obj);
        } catch (Throwable t) {
            return def;
        }
    }

    static int dp(Context ctx, float dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }
}
