package io.github.hyeokyoo.tabqp;

import android.content.Context;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Expands ColorOS 17's tablet Quick Panel from 4 columns to 8 columns in landscape.
 *
 * Hooks CellCalculatorManager:
 *  - cellZoneWidth(): returns 8 * cellWidth in landscape (instead of 4 * cellWidth).
 *  - getGridInfo(isLandSplit, isPersonal): returns an 8-column SpanSize in landscape
 *    so both Personal (merged 2-col -> 4 wide slots) and Other Tiles (8 slots) use
 *    the full 8-column right-half card width.
 */
final class LandscapeArranger {
    static final String CELL_CALC = "com.oplus.systemui.plugins.qs.CellCalculatorManager";
    static final String SPAN_CACHE = "com.oplusos.systemui.common.model.SpanCache";
    static final String DATA_CONV = "com.oplus.systemui.plugins.qs.customize.data.algorithm.DataConvertorKt";
    static final String GRID_INFO = "com.oplus.systemui.plugins.qs.customize.data.model.GridInfoEntity";

    private static Field fCtx, fBaseCellSize, fPersonalRows, fNoPersonalRowsPort;
    private static volatile int lastCellZoneWidthPx;
    private static volatile Context lastCtx;
    private static final Set<Object> mergedGridInfos =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    static void install(ClassLoader cl) {
        Class<?> calc = XposedHelpers.findClass(CELL_CALC, cl);
        Class<?> spanCache = XposedHelpers.findClass(SPAN_CACHE, cl);
        Class<?> dataConv = XposedHelpers.findClassIfExists(DATA_CONV, cl);

        fCtx = XposedHelpers.findFieldIfExists(calc, "context");
        fBaseCellSize = XposedHelpers.findFieldIfExists(calc, "baseCellSize");
        fPersonalRows = XposedHelpers.findFieldIfExists(calc, "personalRowCount");
        fNoPersonalRowsPort = XposedHelpers.findFieldIfExists(calc, "noPersonalRowCountPort");

        XposedHelpers.findAndHookMethod(calc, "cellZoneWidth", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!Prefs.landscape8Col()) return;
                Context ctx = getContext(param.thisObject);
                if (!MainHook.isLandscape(ctx)) {
                    lastCellZoneWidthPx = (Integer) param.getResult();
                    return;
                }
                int fourCol = (Integer) param.getResult();
                int eightCol = fourCol * 2;
                int maxRightHalf = Math.round(ctx.getResources().getDisplayMetrics().widthPixels * 0.48f);
                int w = Math.min(eightCol, maxRightHalf);
                lastCellZoneWidthPx = w;
                param.setResult(w);
            }
        });

        XposedHelpers.findAndHookMethod(calc, "getGridInfo", boolean.class, boolean.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!Prefs.landscape8Col()) return;
                Context ctx = getContext(param.thisObject);
                if (!MainHook.isLandscape(ctx)) return;

                boolean isPersonal = (Boolean) param.args[1];
                try {
                    Object cache = XposedHelpers.getStaticObjectField(spanCache, "INSTANCE");
                    if (isPersonal) {
                        int rows = fPersonalRows != null ? fPersonalRows.getInt(param.thisObject) : 2;
                        Object span = XposedHelpers.callMethod(cache, "spanSize", 8, Math.max(1, rows));
                        if (dataConv != null) {
                            span = XposedHelpers.callStaticMethod(dataConv, "mergeTwoCols", span);
                        }
                        param.setResult(Collections.singletonList(span));
                    } else {
                        int rows = fNoPersonalRowsPort != null ? fNoPersonalRowsPort.getInt(param.thisObject) : 3;
                        Object span = XposedHelpers.callMethod(cache, "spanSize", 8, Math.max(2, rows));
                        param.setResult(Collections.singletonList(span));
                    }
                } catch (Throwable t) {
                    MainHook.log("getGridInfo 8-col error: " + t);
                }
            }
        });

        Class<?> gridInfoCls = XposedHelpers.findClassIfExists(GRID_INFO, cl);
        Class<?> dataConvCls = XposedHelpers.findClassIfExists(DATA_CONV, cl);
        if (dataConvCls != null && gridInfoCls != null) {
            XposedHelpers.findAndHookMethod(dataConvCls, "mergeTwoCols", gridInfoCls,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object merged = param.getResult();
                            if (merged != null) {
                                mergedGridInfos.add(merged);
                            }
                        }
                    });
        }
        if (gridInfoCls != null) {
            XposedHelpers.findAndHookConstructor(gridInfoCls, int.class, int.class, int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!Prefs.landscape8Col()) return;
                            if (!isLandscapeNow()) return;
                            int col = (Integer) param.args[1];
                            if (col == 4 && !isMergeTwoColsCaller()) {
                                param.args[1] = 8;
                            }
                        }
                    });
            XposedHelpers.findAndHookMethod(gridInfoCls, "getGridCol", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!Prefs.landscape8Col()) return;
                    if (!isLandscapeNow()) return;
                    Object res = param.getResult();
                    if (res instanceof Integer && (Integer) res == 4
                            && !mergedGridInfos.contains(param.thisObject)) {
                        param.setResult(8);
                    }
                }
            });
        }

        MainHook.log("ColorOS 17 8-column landscape arranger installed");
    }

    private static boolean isLandscapeNow() {
        Context ctx = lastCtx;
        if (ctx == null) {
            try {
                ctx = (Context) XposedHelpers.callStaticMethod(
                        XposedHelpers.findClass("android.app.ActivityThread", null),
                        "currentApplication");
            } catch (Throwable ignored) {}
        }
        return MainHook.isLandscape(ctx);
    }

    private static boolean isMergeTwoColsCaller() {
        for (StackTraceElement el : new Throwable().getStackTrace()) {
            if (DATA_CONV.equals(el.getClassName()) && "mergeTwoCols".equals(el.getMethodName())) {
                return true;
            }
        }
        return false;
    }

    static int qsPanelWidthPx(Context ctx) {
        if (lastCellZoneWidthPx > 0) return lastCellZoneWidthPx + DualShade.dp(ctx, 24f);
        return DualShade.dp(ctx, 360f);
    }

    private static Context getContext(Object calc) {
        if (fCtx == null || calc == null) return lastCtx;
        try {
            Context c = (Context) fCtx.get(calc);
            if (c != null) lastCtx = c;
            return c;
        } catch (Throwable t) {
            return lastCtx;
        }
    }
}
