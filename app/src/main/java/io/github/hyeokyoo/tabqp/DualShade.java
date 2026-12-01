package io.github.hyeokyoo.tabqp;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.Region;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.Supplier;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * One pull shows notifications (left) and quick settings (right) together.
 *
 * Stock tablet "split quick panel" (SecPanelSplitHelper) shows one side at a time:
 * currentState 0 = QS, 1 = notifications (SHADE), 2 = sliding. There is no stock
 * side-by-side path (AOSP split shade is compiled out), so:
 *
 *  1. The real state is kept at SHADE, so the notification stack runs its native path
 *     (alpha, touch, empty-space tap, collapse).
 *  2. Every PanelTransitionStateChangeEvent tells QS-side listeners it is QS state, so
 *     the compose QS is drawn fully (alpha 1, slide fraction 0, no duplicate header).
 *  3. Visibility toggles that hide either side are undone.
 *  4. The stack is pinned to the left edge and QS (plus its blur card, detail and
 *     customizer, which follow qsTransitionX) to the right edge.
 *  5. The blur card is sized for QS only; notification cards sit on NotiCard's copy.
 *  6. The window touchable region includes the notification list.
 *
 * Dual mode = split enabled, status bar state SHADE (not lock screen), both orientations.
 * In portrait QS keeps its stock width and the notification list takes the rest.
 */
final class DualShade {
    static final String SPLIT = "com.android.systemui.shade.SecPanelSplitHelper";
    static final String POSITION = "com.android.systemui.shade.SecTabletHorizontalPanelPositionHelper";
    static final String EVENT = "com.android.systemui.shade.PanelTransitionStateChangeEvent";
    static final String POPOVER = "com.android.systemui.shade.PanelPopOverManager";
    static final String DEPENDENCY = "com.android.systemui.Dependency";
    static final String PICKER = "com.android.systemui.qs.SecQSPanelResourcePicker";

    private static volatile WeakReference<Object> splitRef = new WeakReference<>(null);
    /** Set while SecPanelSplitHelper.addListener() replays the state to a new listener. */
    private static final ThreadLocal<String> REGISTERING = new ThreadLocal<>();
    private static ClassLoader loader;
    private static Class<?> splitClass;
    private static volatile WeakReference<Object> containerRef = new WeakReference<>(null);
    private static volatile WeakReference<Object> posHelperRef = new WeakReference<>(null);
    private static volatile int lastBarState = -1;
    private static Method updateConstraintsMethod;

    private static Field fSplitEnabled, fPanelExpanded, fSbscDelegate;
    private static Field fComposeRoot, fShadeRoot, fQsFrame;

    private static volatile WeakReference<View> fullBlurRef = new WeakReference<>(null);
    private static volatile WeakReference<View> fullBlurRootRef = new WeakReference<>(null);
    private static volatile WeakReference<Object> stockBlurRef = new WeakReference<>(null);

    static void install(ClassLoader cl) {
        loader = cl;
        Class<?> split = XposedHelpers.findClass(SPLIT, cl);
        splitClass = split;
        fSplitEnabled = XposedHelpers.findFieldIfExists(split, "isEnabled");
        fPanelExpanded = XposedHelpers.findFieldIfExists(split, "panelExpanded");
        fSbscDelegate = XposedHelpers.findFieldIfExists(split, "statusBarStateController$delegate");
        fComposeRoot = XposedHelpers.findFieldIfExists(split, "composeRoot");
        fShadeRoot = XposedHelpers.findFieldIfExists(split, "shadeRootView");
        fQsFrame = XposedHelpers.findFieldIfExists(split, "qsFrame");

        XposedBridge.hookAllConstructors(split, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                splitRef = new WeakReference<>(param.thisObject);
            }
        });

        // 1. Keep the real state at SHADE.
        XposedHelpers.findAndHookMethod(split, "updateState", int.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                splitRef = new WeakReference<>(param.thisObject);
                int s = (Integer) param.args[0];
                if ((s == 0 || s == 2) && isDual()) param.args[0] = 1;
            }
        });

        // 2. QS-side listeners see QS state, but only while the panel is open. During
        //    start-up addListener() replays the state to NotificationPanelViewController
        //    while it is still being constructed; a QS state there makes it look itself up
        //    again and SystemUI crashes. So never spoof during registration or while closed.
        XposedHelpers.findAndHookConstructor(EVENT, cl, boolean.class, float.class, int.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if ((Integer) param.args[2] != 1 || REGISTERING.get() != null) return;
                        if (panelOpen() && isDual()) param.args[2] = 0;
                    }
                });
        XposedHelpers.findAndHookMethod(split, "addListener",
                XposedHelpers.findClass("com.android.systemui.shade.PanelTransitionStateListener", cl),
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        Object l = param.args[0];
                        REGISTERING.set(l == null ? "" : l.getClass().getName());
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        REGISTERING.set(null);
                    }
                });
        // When the panel starts opening, synchronously reload live prefs before the first
        // visible frame so instant toggles apply with zero lag or visual glitch.
        XposedBridge.hookAllMethods(split, "onPanelExpansionChanged", new XC_MethodHook() {
            boolean wasOpen;
            boolean lastDualPref = Prefs.DEF_DUAL_SHADE;
            boolean lastTwoColPref = Prefs.DEF_TWO_COL_NOTI;
            boolean lastHeadersPref = Prefs.DEF_TWO_COL_HEADERS;

            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (wasOpen) return;
                Prefs.forceReload();
                boolean curDual = Prefs.dualShade();
                boolean curTwoCol = Prefs.twoColNoti();
                boolean curHeaders = Prefs.twoColHeaders();
                if (curDual != lastDualPref || curTwoCol != lastTwoColPref || curHeaders != lastHeadersPref) {
                    boolean dualChanged = curDual != lastDualPref;
                    lastDualPref = curDual;
                    lastTwoColPref = curTwoCol;
                    lastHeadersPref = curHeaders;
                    applyLivePrefChange(dualChanged, curDual);
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object self = param.thisObject;
                splitRef = new WeakReference<>(self);
                boolean open = panelOpen();
                if (open && !wasOpen) {
                    if (isDual()) {
                        try {
                            XposedHelpers.callMethod(self, "setDraggedFraction",
                                    XposedHelpers.getFloatField(self, "draggedFraction"));
                            XposedHelpers.callMethod(self, "updatePanelVisibility");
                            Object helper = posHelperRef.get();
                            if (helper != null) pin(helper);
                        } catch (Throwable t) {
                            MainHook.log("dual reopen error: " + t);
                        }
                    } else {
                        // Lockscreen (SHADE_LOCKED) or Dual Shade OFF: ensure unspoofed state
                        // is dispatched so Compose QS does not stay visible over notifications.
                        try {
                            XposedHelpers.callMethod(self, "setDraggedFraction",
                                    XposedHelpers.getFloatField(self, "draggedFraction"));
                            XposedHelpers.callMethod(self, "updatePanelVisibility");
                        } catch (Throwable t) {
                            MainHook.log("non-dual reopen error: " + t);
                        }
                    }
                }
                wasOpen = open;
            }
        });

        // 3. Undo hiding.
        XC_MethodHook bothVisible = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object self = param.thisObject;
                splitRef = new WeakReference<>(self);
                if (!isDual()) return;
                show(getObj(fComposeRoot, self, "composeRoot"));
                show(getObj(fShadeRoot, self, "shadeRootView"));
                show(getObj(fQsFrame, self, "qsFrame"));
            }
        };
        XposedHelpers.findAndHookMethod(split, "updatePanelVisibility", bothVisible);
        XposedHelpers.findAndHookMethod(split, "updateTransitionVisibility", int.class, bothVisible);
        XposedHelpers.findAndHookMethod(split, "onStatePostChange", bothVisible);

        // 7. Re-dispatch the state on rotation so non-dual modes do not keep the spoofed one,
        //    and re-apply NSSL width constraints + pinning in dual mode (Portrait <-> Landscape).
        XposedHelpers.findAndHookMethod(split, "onConfigChanged", Configuration.class, new XC_MethodHook() {
            int lastOrientation = -1;

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                int o = ((Configuration) param.args[0]).orientation;
                if (o == lastOrientation) return;
                lastOrientation = o;
                if (isDual()) {
                    Object c = containerRef.get();
                    if (c != null) {
                        try {
                            View v = (View) XposedHelpers.getObjectField(c, "mView");
                            if (v != null) v.post(() -> {
                                try {
                                    if (updateConstraintsMethod != null) updateConstraintsMethod.invoke(c);
                                    Object helper = posHelperRef.get();
                                    if (helper != null) pin(helper);
                                } catch (Throwable t) {
                                    MainHook.log("dual rotate repin error: " + t);
                                }
                            });
                        } catch (Throwable ignored) {
                        }
                    }
                    return;
                }
                Object self = param.thisObject;
                try {
                    XposedHelpers.callMethod(self, "setDraggedFraction",
                            XposedHelpers.getFloatField(self, "draggedFraction"));
                    XposedHelpers.callMethod(self, "updatePanelVisibility");
                } catch (Throwable t) {
                    MainHook.log("dual config error: " + t);
                }
            }
        });

        // 7b. The QS animator starts each pull from the last state it was told. If that was
        //     an unspoofed SHADE (sent while the panel was closed), the pull animates QS away.
        XposedBridge.hookAllMethods(XposedHelpers.findClass("com.android.systemui.qs.animator.PanelTransitionAnimator", cl),
                "slide", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (XposedHelpers.getIntField(param.thisObject, "panelTransitionState") == 1 && isDual()) {
                            XposedHelpers.setIntField(param.thisObject, "panelTransitionState", 0);
                        }
                    }
                });

        // 4. Pin positions (and prevent stale spoofed isQsSTATE=0 from shifting lockscreen right).
        Class<?> pos = XposedHelpers.findClass(POSITION, cl);
        XposedHelpers.findAndHookMethod(pos, "updateResources", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                posHelperRef = new WeakReference<>(param.thisObject);
                if (!isDual()) return;
                try {
                    pin(param.thisObject);
                } catch (Throwable t) {
                    MainHook.log("updateResources pin error: " + t);
                }
            }
        });
        XposedHelpers.findAndHookMethod(pos, "setHorizontalPanelTranslation", float.class, boolean.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        posHelperRef = new WeakReference<>(param.thisObject);
                        if (!isDual() && statusBarState() != 0) {
                            try {
                                if (XposedHelpers.getIntField(param.thisObject, "isQsSTATE") == 0) {
                                    XposedHelpers.setIntField(param.thisObject, "isQsSTATE", 1);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            pin(param.thisObject);
                        } catch (Throwable t) {
                            MainHook.log("pin error: " + t);
                        }
                    }
                });

        // 5. Blur card behind QS only.
        Class<?> pop = XposedHelpers.findClass(POPOVER, cl);
        XposedHelpers.findAndHookMethod(pop, "getPopOverWidth", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!isDual()) return;
                Context ctx = (Context) XposedHelpers.getObjectField(param.thisObject, "context");
                param.setResult(XposedHelpers.callMethod(targetPicker(), "getPopOverWidth", ctx, false));
            }
        });
        XposedHelpers.findAndHookMethod(pop, "getPopOverHeight", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!isDual()) return;
                param.setResult(XposedHelpers.callMethod(param.thisObject, "getQSPopOverHeight"));
            }
        });

        // 6. Make the notification list touchable.
        XposedHelpers.findAndHookMethod(pop, "setTouchableArea", "android.view.ViewTreeObserver$InternalInsetsInfo",
                int.class, int.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            if (!isDual()) return;
                            Region r = (Region) XposedHelpers.getObjectField(param.args[0], "touchableRegion");
                            Object splitObj = splitRef.get();
                            View nssl = splitObj == null ? null : (View) getObj(fShadeRoot, splitObj, "shadeRootView");
                            View blur = (View) XposedHelpers.getObjectField(param.thisObject, "blurView");
                            union(r, nssl);
                            union(r, blur);
                        } catch (Throwable t) {
                            MainHook.log("touchable error: " + t);
                        }
                    }
                });

        // 9. Lock screen keeps the stock notification width: re-apply container constraints
        //    (which read getNSSLWidth) whenever the status bar state changes.
        try {
            Class<?> containerCls = XposedHelpers.findClass(
                    "com.android.systemui.shade.NotificationsQSContainerController", cl);
            updateConstraintsMethod = resolveUpdateConstraints(containerCls);
            if (updateConstraintsMethod != null) {
                // Stock updateConstraints$1 sizes BOTH qs_frame and NSSL via getNSSLWidth().
                // On lockscreen or with dual shade off, getNSSLWidth() stays stock narrow (~495dp),
                // which would crush our 8-column landscape QS inside qs_frame. Keep qs_frame at
                // getPanelWidth() in landscape whenever 8-col QS is active.
                XposedBridge.hookMethod(updateConstraintsMethod, new XC_MethodHook() {
                    private int idQsFrame;

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            View container = (View) XposedHelpers.getObjectField(param.thisObject, "mView");
                            if (container == null) return;
                            Context ctx = container.getContext();
                            if (!MainHook.isLandscape(ctx)) return;
                            if (!Prefs.dualShade() && !Prefs.landscape8Col()) return;
                            if (idQsFrame == 0) {
                                idQsFrame = ctx.getResources().getIdentifier("qs_frame", "id", ctx.getPackageName());
                            }
                            if (idQsFrame == 0) return;
                            View qsFrame = container.findViewById(idQsFrame);
                            if (qsFrame == null) return;
                            int targetW = (Integer) XposedHelpers.callMethod(targetPicker(), "getPanelWidth", ctx);
                            ViewGroup.LayoutParams lp = qsFrame.getLayoutParams();
                            if (lp != null && lp.width != targetW) {
                                lp.width = targetW;
                                qsFrame.setLayoutParams(lp);
                            }
                        } catch (Throwable t) {
                            MainHook.log("qs_frame width sync error: " + t);
                        }
                    }
                });
            }
            XposedBridge.hookAllConstructors(containerCls, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    containerRef = new WeakReference<>(param.thisObject);
                }
            });
            XposedHelpers.findAndHookMethod("com.android.systemui.statusbar.StatusBarStateControllerImpl", cl,
                    "setState", int.class, boolean.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            int s = (Integer) param.args[0];
                            if (s == lastBarState) return;
                            lastBarState = s;
                            Object c = containerRef.get();
                            if (c == null) return;
                            try {
                                View v = (View) XposedHelpers.getObjectField(c, "mView");
                                if (v != null) v.post(() -> {
                                    if (s == 1 || s == 2) {
                                        resetForKeyguard();
                                    }
                                    if (updateConstraintsMethod != null) {
                                        try {
                                            updateConstraintsMethod.invoke(c);
                                        } catch (Throwable t) {
                                            MainHook.log("updateConstraints error: " + t);
                                        }
                                    }
                                });
                            } catch (Throwable t) {
                                MainHook.log("state constraints error: " + t);
                            }
                        }
                    });
        } catch (Throwable t) {
            MainHook.log("lock screen width hook failed: " + t);
        }

        // 8. Unified PanelPopOverManager.initView hook: guarantees deterministic Z-order
        //    fullBlur (bottom) < notiCard (middle) < stockRoot (top) on every initView call.
        XposedHelpers.findAndHookMethod(pop, "initView", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    addFullBlur(param.thisObject);
                } catch (Throwable t) {
                    MainHook.log("full blur error: " + t);
                }
                try {
                    NotiCard.attach(param.thisObject);
                } catch (Throwable t) {
                    MainHook.log("noti card error: " + t);
                }
            }
        });
        Class<?> blurCls = XposedHelpers.findClass("com.android.systemui.blur.SecQSNewBlurView", cl);
        XposedHelpers.findAndHookMethod(blurCls, "getSemBlurInfoBuilder", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.thisObject != fullBlurRef.get()) return;
                Object builder = param.getResult();
                if (builder != null) {
                    try {
                        XposedHelpers.callMethod(builder, "setBackgroundCornerRadius", 0.0f);
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
        XposedHelpers.findAndHookMethod(blurCls, "setAlpha", float.class,
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        View full = fullBlurRef.get();
                        if (param.thisObject == full || param.thisObject != stockBlurRef.get()) return;
                        float a = ((View) param.thisObject).getAlpha();
                        if (full != null) full.setAlpha(isDual() && Prefs.fullBlur() ? a : 0f);
                        NotiCard.setAlpha(a);
                    }
                });
        try {
            NotiCard.install(cl);
        } catch (Throwable t) {
            MainHook.log("NotiCard failed: " + t);
        }
        MainHook.log("dual shade hooks installed");
    }

    private static Method resolveUpdateConstraints(Class<?> containerCls) {
        Method fallback = null;
        for (Method m : containerCls.getDeclaredMethods()) {
            if (m.getParameterCount() != 0) continue;
            String n = m.getName();
            if (n.equals("updateConstraints") || n.startsWith("updateConstraints$")) {
                m.setAccessible(true);
                return m;
            }
            if (n.equals("updateHeaderMarginsAndConstraints")) {
                m.setAccessible(true);
                fallback = m;
            }
        }
        return fallback;
    }

    static void addFullBlur(Object popOver) {
        View panel = (View) XposedHelpers.getObjectField(popOver, "mView");
        Object stockBlur = XposedHelpers.getObjectField(popOver, "blur");
        if (panel == null || stockBlur == null) return;
        stockBlurRef = new WeakReference<>(stockBlur);
        Context ctx = panel.getContext();
        android.content.res.Resources res = ctx.getResources();
        String pkg = ctx.getPackageName();
        View stockRoot = panel.findViewById(res.getIdentifier("sec_qs_new_blur_view", "id", pkg));
        if (stockRoot == null || !(stockRoot.getParent() instanceof ViewGroup)) return;
        ViewGroup parent = (ViewGroup) stockRoot.getParent();
        View old = fullBlurRootRef.get();
        if (old != null) {
            if (old.getParent() == parent) return;
            if (old.getParent() instanceof ViewGroup) ((ViewGroup) old.getParent()).removeView(old);
        }
        View root = LayoutInflater.from(ctx)
                .inflate(res.getIdentifier("sec_qs_new_blur_view", "layout", pkg), parent, false);
        View card = root.findViewById(res.getIdentifier("qs_new_blur_view", "id", pkg));
        View blur = root.findViewById(res.getIdentifier("qs_new_blur", "id", pkg));
        View grad = root.findViewById(res.getIdentifier("qs_blur_gradient", "id", pkg));
        if (card == null || blur == null) return;
        if (grad != null) {
            grad.setVisibility(View.GONE);
            try {
                XposedHelpers.setObjectField(blur, "imageView", null);
            } catch (Throwable ignored) {
            }
        }
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
        lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
        lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
        lp.topMargin = 0;
        card.setLayoutParams(lp);
        blur.setVisibility(View.VISIBLE);
        blur.setAlpha(0f);
        // Stock code finds its views by id from the panel root; ours must never be found.
        clearIds(root);
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        int at = parent.indexOfChild(stockRoot);
        View notiCard = NotiCard.cardRoot();
        if (notiCard != null && notiCard.getParent() == parent) at = Math.min(at, parent.indexOfChild(notiCard));
        parent.addView(root, at);
        fullBlurRootRef = new WeakReference<>(root);
        fullBlurRef = new WeakReference<>(blur);
        // Re-apply SemBlurInfo now that fullBlurRef is set so cornerRadius becomes 0 (edge-to-edge).
        try {
            Object builder = XposedHelpers.callMethod(blur, "getSemBlurInfoBuilder");
            if (builder != null) {
                XposedHelpers.callMethod(blur, "semSetBlurInfo", XposedHelpers.callMethod(builder, "build"));
            }
        } catch (Throwable ignored) {
        }
        MainHook.log("full blur added");
    }

    static void clearIds(View v) {
        v.setId(View.NO_ID);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) clearIds(g.getChildAt(i));
        }
    }

    // --- helpers -------------------------------------------------------------

    static boolean panelOpen() {
        Object split = splitRef.get();
        if (split == null) return false;
        try {
            return fPanelExpanded != null ? fPanelExpanded.getBoolean(split)
                    : XposedHelpers.getBooleanField(split, "panelExpanded");
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean isDual() {
        try {
            if (!Prefs.dualShade()) return false;
            if (splitClass == null) splitClass = XposedHelpers.findClass(SPLIT, loader);
            boolean enabled = fSplitEnabled != null ? fSplitEnabled.getBoolean(null)
                    : XposedHelpers.getStaticBooleanField(splitClass, "isEnabled");
            if (!enabled) return false;
            Object split = splitRef.get();
            if (split == null) return false;
            // Never instantiate anything from here (this runs during SystemUI start-up):
            // use the split helper's own lazy only once it has been initialized.
            Object lazy = getObj(fSbscDelegate, split, "statusBarStateController$delegate");
            if (lazy == null || !(Boolean) XposedHelpers.callMethod(lazy, "isInitialized")) return false;
            Object sbsc = XposedHelpers.callMethod(lazy, "getValue");
            return sbsc != null && (Integer) XposedHelpers.callMethod(sbsc, "getState") == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** StatusBarState (0 shade, 1 keyguard, 2 shade locked), or -1 if not known yet. */
    static int statusBarState() {
        try {
            Object split = splitRef.get();
            if (split == null) return -1;
            Object lazy = getObj(fSbscDelegate, split, "statusBarStateController$delegate");
            if (lazy == null || !(Boolean) XposedHelpers.callMethod(lazy, "isInitialized")) return -1;
            Object sbsc = XposedHelpers.callMethod(lazy, "getValue");
            return sbsc == null ? -1 : (Integer) XposedHelpers.callMethod(sbsc, "getState");
        } catch (Throwable t) {
            return -1;
        }
    }

    static Object dependency(String className) {
        Object dep = XposedHelpers.getStaticObjectField(XposedHelpers.findClass(DEPENDENCY, loader), "sDependency");
        return XposedHelpers.callMethod(dep, "getDependencyInner", XposedHelpers.findClass(className, loader));
    }

    static Object targetPicker() {
        Object picker = dependency(PICKER);
        return XposedHelpers.callMethod(XposedHelpers.getObjectField(picker, "resourcePickHelper"), "getTargetPicker");
    }

    /** Applies live preference transitions cleanly right before the shade opens. */
    private static void applyLivePrefChange(boolean dualChanged, boolean curDual) {
        try {
            if (dualChanged && !curDual) {
                resetForKeyguard();
                View full = fullBlurRef.get();
                if (full != null) full.setAlpha(0f);
                NotiCard.setAlpha(0f);
            }
            Object c = containerRef.get();
            if (c != null && updateConstraintsMethod != null) {
                updateConstraintsMethod.invoke(c);
            }
            Object split = splitRef.get();
            if (split != null) {
                Object shade = getObj(fShadeRoot, split, "shadeRootView");
                if (shade instanceof ViewGroup) {
                    ViewGroup nssl = (ViewGroup) shade;
                    if (!Prefs.twoColNoti() || !curDual) {
                        TwoColumn.resetForNonDual(nssl);
                    } else {
                        nssl.requestLayout();
                    }
                }
            }
        } catch (Throwable t) {
            MainHook.log("applyLivePrefChange error: " + t);
        }
    }

    /**
     * Resets dual-shade horizontal offsets and re-dispatches the real unspoofed split state
     * when entering Keyguard or disabling dual shade, so lockscreen notifications stay centered
     * and Compose QS is hidden instead of overlapping the notification popover.
     */
    private static void resetForKeyguard() {
        try {
            View full = fullBlurRef.get();
            if (full != null) full.setAlpha(0f);
            NotiCard.setAlpha(0f);

            Object pos = posHelperRef.get();
            if (pos != null) {
                if (XposedHelpers.getIntField(pos, "isQsSTATE") == 0) {
                    XposedHelpers.setIntField(pos, "isQsSTATE", 1);
                }
                XposedHelpers.callMethod(pos, "resetHorizontalPanelPosition", true);
            }
            Object split = splitRef.get();
            if (split != null) {
                Object shade = getObj(fShadeRoot, split, "shadeRootView");
                if (shade instanceof ViewGroup) {
                    ViewGroup nssl = (ViewGroup) shade;
                    if (nssl.getTranslationX() != 0f) {
                        XposedHelpers.setFloatField(nssl, "mPreviousTranslationX", 0f);
                        nssl.setTranslationX(0f);
                    }
                    TwoColumn.resetForNonDual(nssl);
                }
                Object qf = getObj(fQsFrame, split, "qsFrame");
                if (qf instanceof View && ((View) qf).getTranslationX() != 0f) {
                    ((View) qf).setTranslationX(0f);
                }
                try {
                    XposedHelpers.setFloatField(targetPicker(), "qsTransitionX", 0f);
                } catch (Throwable ignored) {
                }
                // Re-dispatch unspoofed SHADE/QS state to all listeners (Compose QS, animator,
                // NPVC) and apply stock panel visibility so composeRoot hides in SHADE state.
                XposedHelpers.callMethod(split, "setDraggedFraction",
                        XposedHelpers.getFloatField(split, "draggedFraction"));
                XposedHelpers.callMethod(split, "updatePanelVisibility");
                int curState = XposedHelpers.getIntField(split, "currentState");
                if (curState == 0 || curState == 1) {
                    XposedHelpers.callMethod(split, "updateTransitionVisibility", curState);
                }
            }
        } catch (Throwable t) {
            MainHook.log("keyguard reset error: " + t);
        }
    }

    @SuppressWarnings("unchecked")
    static void pin(Object helper) {
        if (!isDual() || helper == null) return;
        Object nsslController = XposedHelpers.getObjectField(helper, "notificationStackScrollLayoutController");
        View nssl = (View) XposedHelpers.getObjectField(nsslController, "mView");
        View qsFrame = ((Supplier<View>) XposedHelpers.getObjectField(helper, "qsFrameLayoutSupplier")).get();
        applyPinnedPositions(nssl, qsFrame, null);
    }

    /**
     * Computes exact left/right dual-shade coordinates directly from live screen/parent width
     * so Portrait mode (where stock's displayCenter >= nsslCenter * 1.3 gate collapses rightMost
     * to displayCenter) and post-rotation layout passes never drift or overlap.
     */
    static void ensurePinned(View nssl, Object popOver) {
        if (!isDual() || nssl == null) return;
        View qsFrame = null;
        Object split = splitRef.get();
        if (split != null) {
            Object qf = getObj(fQsFrame, split, "qsFrame");
            if (qf instanceof View) qsFrame = (View) qf;
        }
        applyPinnedPositions(nssl, qsFrame, popOver);
    }

    private static void applyPinnedPositions(View nssl, View qsFrame, Object popOver) {
        if (nssl == null) return;
        Context ctx = nssl.getContext();
        Object picker = targetPicker();
        int margin = (Integer) XposedHelpers.callMethod(picker, "getPopOverMargin", ctx);
        int displayW = ctx.getResources().getDisplayMetrics().widthPixels;
        if (nssl.getParent() instanceof View) {
            int pw = ((View) nssl.getParent()).getWidth();
            if (pw > 0) displayW = pw;
        }
        int qsCardW = (Integer) XposedHelpers.callMethod(picker, "getPopOverWidth", ctx, false);
        float qsX = (displayW - qsCardW) / 2.0f - margin;
        float nsslX = NotiCard.nsslTranslationX(nssl, margin);

        if (Math.abs(nssl.getTranslationX() - nsslX) > 0.5f) {
            XposedHelpers.setFloatField(nssl, "mPreviousTranslationX", nsslX);
            nssl.setTranslationX(nsslX);
        }
        if (qsFrame != null && Math.abs(qsFrame.getTranslationX() - qsX) > 0.5f) {
            qsFrame.setTranslationX(qsX);
        }
        float curPickerX = XposedHelpers.getFloatField(picker, "qsTransitionX");
        if (Math.abs(curPickerX - qsX) > 0.5f) {
            XposedHelpers.setFloatField(picker, "qsTransitionX", qsX);
        }
        if (popOver != null) {
            syncPopOverX(popOver, "blurView", qsX);
            syncPopOverX(popOver, "largeShadowView", qsX);
            syncPopOverX(popOver, "smallShadowView", qsX);
        }
    }

    private static void syncPopOverX(Object popOver, String field, float targetX) {
        try {
            Object v = XposedHelpers.getObjectField(popOver, field);
            if (v instanceof View && Math.abs(((View) v).getTranslationX() - targetX) > 0.5f) {
                ((View) v).setTranslationX(targetX);
            }
        } catch (Throwable ignored) {
        }
    }

    static void union(Region r, View v) {
        if (v == null || v.getVisibility() != View.VISIBLE || v.getWidth() == 0) return;
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        r.union(new Rect(loc[0], loc[1], loc[0] + v.getWidth(), loc[1] + v.getHeight()));
    }

    static void show(Object v) {
        if (v instanceof View && ((View) v).getVisibility() != View.VISIBLE) {
            ((View) v).setVisibility(View.VISIBLE);
        }
    }

    private static Object getObj(Field f, Object obj, String fallback) {
        if (obj == null) return null;
        try {
            return f != null ? f.get(obj) : XposedHelpers.getObjectField(obj, fallback);
        } catch (Throwable t) {
            return null;
        }
    }

    private DualShade() {}
}
