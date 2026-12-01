package io.github.hyeokyoo.tabqp;

import android.app.AndroidAppHelper;
import android.content.Context;
import android.graphics.Rect;
import android.view.WindowManager;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Replaces PanelItemStoreImpl.arrangeLandscapeTiles(), which turns the user's
 * portrait layout into the 8-column landscape layout used when no custom
 * landscape layout exists (QuickStar "landscape edit" off).
 *
 * Stock behaviour flattens bars to 3x1 (horizontal) and the tile box to 8x1.
 * Tablet layout:
 *   row 0      : wide buttons (2x1 each, 4 per row)
 *   next rows  : tile box 8xN
 *   last rows  : bars 1xM (vertical, stock size) | media 4xM | small tiles 2 cols
 *
 * Height follows the user's portrait layout: the landscape panel gets the same
 * physical height as the portrait one (capped at the screen bottom). The tile box
 * takes extra rows only up to what its tiles need (at 8 tiles per row); the rest
 * goes to the bottom block (taller sliders and media). Anything else is placed
 * first-fit. If the result loses items, the stock implementation runs instead.
 */
final class LandscapeArranger {
    static final String STORE =
            "com.android.systemui.samsung.quicksetting.ui.panel.PanelItemStoreImpl";
    static final String ITEM = "com.android.systemui.samsung.quicksetting.domain.model.QSPanelItem";
    static final int COLS = 8;
    static final int BOTTOM_MIN_ROWS = 3;
    static final int MEDIA_W = 4;
    static final int STOCK_BOX_COLS = 10; // stock landscape tile box columns
    static final int BOX_COLS = 8;        // 8 tiles per tile box row, larger tiles

    // Row pitch ratios matching QuickSettingTileGrid (portrait 0.917, landscape 1.05).
    static final float ROW_PORTRAIT_DP = 76f;
    static final float ROW_LANDSCAPE_DP = 86f;
    // Panel chrome above the first row (status bar gap + header) and below the last row.
    static final float CHROME_TOP_DP = 110f;
    static final float CHROME_BOTTOM_DP = 116f;

    private static Method copyMethod;
    private static Class<?>[] copyParamTypes;
    private static int copySpanWIdx = -1;
    private static int copyMaskIdx = -1;

    static void install(ClassLoader cl) {
        // The landscape tile box shows 10 tiles per row (its spanSize). Show 8 per row so the
        // tiles grow to fill the width; the row count is left as the layout set it.
        if (Prefs.tileBox8Col()) {
            try {
                for (Method m : XposedHelpers.findClass(
                        "com.android.systemui.samsung.quicksetting.ui.tilebox.QuickTileBoxGridKt", cl).getDeclaredMethods()) {
                    if (!m.getName().contains("QuickTileBoxGrid")) continue;
                    Class<?>[] p = m.getParameterTypes();
                    final int spanIdx = findSpanSizeParam(p);
                    if (spanIdx < 0) continue;
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            long span = (Long) param.args[spanIdx];
                            if ((int) (span >> 32) == STOCK_BOX_COLS) {
                                param.args[spanIdx] = ((long) BOX_COLS << 32) | (span & 0xFFFFFFFFL);
                            }
                        }
                    });
                    MainHook.log("tile box columns hook on " + m.getName() + " arg[" + spanIdx + "]");
                }
            } catch (Throwable t) {
                MainHook.log("tile box columns hook failed: " + t);
            }
        }

        Class<?> store = XposedHelpers.findClass(STORE, cl);
        Class<?> item = XposedHelpers.findClass(ITEM, cl);
        resolveCopyMethod(item);
        if (copyMethod == null) throw new IllegalStateException("QSPanelItem.copy$default not found");
        XposedHelpers.findAndHookMethod(store, "arrangeLandscapeTiles", new XC_MethodReplacement() {
            @Override
            protected Object replaceHookedMethod(MethodHookParam param) throws Throwable {
                Object self = param.thisObject;
                try {
                    if (arrange(self)) return null;
                } catch (Throwable t) {
                    MainHook.log("arrange error, using stock: " + t);
                }
                return XposedBridge.invokeOriginalMethod(param.method, self, param.args);
            }
        });
        MainHook.log("landscape arranger installed");
    }

    private static int findSpanSizeParam(Class<?>[] p) {
        if (p.length >= 3 && p[2] == long.class) return 2;
        for (int i = 0; i < p.length; i++) {
            if (p[i] == long.class) return i;
        }
        return -1;
    }

    /**
     * Resolves QSPanelItem.copy-...$default dynamically so updates that add/remove fields
     * or strip unused default parameters do not break reflection.
     */
    private static void resolveCopyMethod(Class<?> itemClass) {
        for (Method m : itemClass.getDeclaredMethods()) {
            if (!m.getName().startsWith("copy-") || !m.getName().endsWith("$default")) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length < 5 || p[0] != itemClass) continue;
            int spanW = -1;
            for (int i = 1; i + 2 < p.length; i++) {
                if (p[i] == int.class && p[i + 1] == int.class && p[i + 2] == long.class) {
                    spanW = i;
                    break;
                }
            }
            int mask = -1;
            for (int i = p.length - 1; i > spanW + 2; i--) {
                if (p[i] == int.class) {
                    mask = i;
                    break;
                }
            }
            if (spanW >= 1 && mask > spanW + 2) {
                m.setAccessible(true);
                copyMethod = m;
                copyParamTypes = p;
                copySpanWIdx = spanW;
                copyMaskIdx = mask;
                return;
            }
        }
    }

    // --- item helpers --------------------------------------------------------

    static String type(Object it) {
        return (String) XposedHelpers.callMethod(XposedHelpers.getObjectField(it, "gridTileItem"), "getType");
    }

    static boolean isBox(Object it) {
        return "QuickTileBox".equals(type(it));
    }

    static int w(Object it) { return XposedHelpers.getIntField(it, "spanWidth"); }
    static int h(Object it) { return XposedHelpers.getIntField(it, "spanHeight"); }
    static long off(Object it) { return XposedHelpers.getLongField(it, "spanOffset"); }
    static int x(Object it) { return (int) (off(it) >> 32); }
    static int y(Object it) { return (int) off(it); }

    static boolean isBar(String t) {
        return "BrightBar".equals(t) || "VolumeBar".equals(t)
                || "BrightBarWithTile".equals(t) || "VolumeBarWithTile".equals(t);
    }

    static Object place(Object it, int px, int py, int pw, int ph) throws Exception {
        long offset = ((long) px << 32) | (py & 0xffffffffL);
        Object[] args = new Object[copyParamTypes.length];
        args[0] = it;
        for (int i = 1; i < copyParamTypes.length; i++) {
            Class<?> t = copyParamTypes[i];
            if (t == int.class) args[i] = 0;
            else if (t == long.class) args[i] = 0L;
            else if (t == float.class) args[i] = 0f;
            else if (t == double.class) args[i] = 0d;
            else if (t == boolean.class) args[i] = false;
            else if (t == short.class) args[i] = (short) 0;
            else if (t == byte.class) args[i] = (byte) 0;
            else if (t == char.class) args[i] = (char) 0;
        }
        args[copySpanWIdx] = pw;
        args[copySpanWIdx + 1] = ph;
        args[copySpanWIdx + 2] = offset;
        // Set all default-copy bits except spanWidth (bit 1), spanHeight (bit 2), spanOffset (bit 3).
        // Using ~14 instead of a fixed field count (e.g. 0x3fff) keeps every extra field Samsung adds.
        args[copyMaskIdx] = ~(2 | 4 | 8);
        return copyMethod.invoke(null, args);
    }

    // --- packing -------------------------------------------------------------

    static final class Grid {
        final List<boolean[]> rows = new ArrayList<>();

        boolean free(int px, int py, int pw, int ph) {
            if (px < 0 || px + pw > COLS) return false;
            for (int r = py; r < py + ph; r++) {
                if (r < rows.size()) {
                    boolean[] row = rows.get(r);
                    for (int c = px; c < px + pw; c++) if (row[c]) return false;
                }
            }
            return true;
        }

        void take(int px, int py, int pw, int ph) {
            while (rows.size() < py + ph) rows.add(new boolean[COLS]);
            for (int r = py; r < py + ph; r++) for (int c = px; c < px + pw; c++) rows.get(r)[c] = true;
        }

        int[] firstFit(int pw, int ph) {
            for (int r = 0; ; r++) for (int c = 0; c + pw <= COLS; c++) if (free(c, r, pw, ph)) return new int[]{c, r};
        }

        int height() { return rows.size(); }
    }

    static int boxTileCount(Object it) {
        Object tiles = XposedHelpers.getObjectField(XposedHelpers.getObjectField(it, "gridTileItem"), "tiles");
        return tiles == null ? 0 : ((List<?>) tiles).size();
    }

    /** Rows the landscape grid should span, from the portrait layout's height. */
    static int targetRows(int portraitRows, int minRows) {
        Context ctx = AndroidAppHelper.currentApplication();
        if (ctx == null) return minRows;
        float d = ctx.getResources().getDisplayMetrics().density;
        Rect b = ctx.getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
        int screenH = Math.min(b.width(), b.height()); // landscape height
        float rowP = ROW_PORTRAIT_DP * d;
        float rowL = ROW_LANDSCAPE_DP * d;
        int maxRows = (int) Math.floor((screenH - (CHROME_TOP_DP + CHROME_BOTTOM_DP) * d) / rowL);
        int want = Math.round(portraitRows * rowP / rowL);
        int rows = Math.max(minRows, Math.min(want, maxRows));
        MainHook.log("rows: portrait=" + portraitRows + " rowP=" + rowP + " rowL=" + rowL
                + " max=" + maxRows + " want=" + want + " -> " + rows);
        return rows;
    }

    /** Model-neutral view of one panel item (UI QSPanelItem or stored GridTileData). */
    static final class Item {
        final Object ref;
        final String type;
        final int x, y, w, h, tiles;

        Item(Object ref, String type, int x, int y, int w, int h, int tiles) {
            this.ref = ref; this.type = type; this.x = x; this.y = y; this.w = w; this.h = h; this.tiles = tiles;
        }

        boolean isBox() { return "QuickTileBox".equals(type); }
    }

    static final class Placed {
        final Item item;
        final int x, y, w, h;

        Placed(Item item, int x, int y, int w, int h) {
            this.item = item; this.x = x; this.y = y; this.w = w; this.h = h;
        }
    }

    /**
     * Lays the portrait items out on the 8-column landscape grid. Empty tile boxes are
     * dropped (like stock). Returns null if any item could not be placed.
     */
    static List<Placed> layout(List<Item> src) {
        List<Item> sorted = new ArrayList<>(src);
        sorted.sort(Comparator.<Item>comparingInt(i -> i.y).thenComparingInt(i -> i.x));

        List<Item> wide = new ArrayList<>(), boxes = new ArrayList<>(), bars = new ArrayList<>(),
                small = new ArrayList<>(), rest = new ArrayList<>();
        Item media = null;
        int dropped = 0;
        for (Item it : sorted) {
            if (it.isBox()) {
                if (it.tiles == 0) dropped++; else boxes.add(it);
            } else if (isBar(it.type)) {
                bars.add(it);
            } else if ("MediaPlayer".equals(it.type) && media == null) {
                media = it;
            } else if (it.h == 1 && it.w >= 2) {
                wide.add(it);
            } else if (it.h == 1 && it.w == 1) {
                small.add(it);
            } else {
                rest.add(it);
            }
        }

        int portraitRows = 0;
        for (Item it : src) portraitRows = Math.max(portraitRows, it.y + it.h);
        int wideRows = (int) Math.ceil(wide.size() / 4.0); // 2x1 buttons, 4 per row
        boolean hasBottom = !bars.isEmpty() || media != null || !small.isEmpty();
        int bottomMin = hasBottom ? BOTTOM_MIN_ROWS : 0;
        int total = targetRows(portraitRows, wideRows + boxes.size() + bottomMin);
        int boxBudget = total - wideRows - bottomMin;
        int[] boxRows = new int[boxes.size()];
        int used = 0;
        int boxCols = Prefs.tileBox8Col() ? BOX_COLS : STOCK_BOX_COLS;
        for (int i = 0; i < boxes.size(); i++) {
            int need = Math.max(1, (int) Math.ceil(boxes.get(i).tiles / (double) boxCols));
            int left = boxBudget - used - (boxes.size() - 1 - i);
            boxRows[i] = Math.max(1, hasBottom ? Math.min(need, left) : left);
            used += boxRows[i];
        }
        final int bottomRows = hasBottom ? Math.max(BOTTOM_MIN_ROWS, total - wideRows - used) : 0;

        Grid g = new Grid();
        List<Placed> out = new ArrayList<>();
        for (Item it : wide) {
            int iw = Math.min(it.w, COLS);
            int[] p = g.firstFit(iw, 1);
            g.take(p[0], p[1], iw, 1);
            out.add(new Placed(it, p[0], p[1], iw, 1));
        }
        for (int i = 0; i < boxes.size(); i++) {
            int py = g.height();
            g.take(0, py, COLS, boxRows[i]);
            out.add(new Placed(boxes.get(i), 0, py, COLS, boxRows[i]));
        }
        int by = g.height();
        int cx = 0;
        for (Item it : bars) {
            if (cx >= COLS) { rest.add(it); continue; }
            g.take(cx, by, 1, bottomRows);
            out.add(new Placed(it, cx, by, 1, bottomRows));
            cx++;
        }
        if (media != null) {
            if (cx + MEDIA_W <= COLS) {
                g.take(cx, by, MEDIA_W, bottomRows);
                out.add(new Placed(media, cx, by, MEDIA_W, bottomRows));
                cx += MEDIA_W;
            } else {
                rest.add(media);
            }
        }
        List<Item> overflow = new ArrayList<>();
        for (Item it : small) {
            int[] p = null;
            search:
            for (int r = by; r < by + bottomRows; r++)
                for (int c = cx; c < COLS; c++)
                    if (g.free(c, r, 1, 1)) { p = new int[]{c, r}; break search; }
            if (p == null) { overflow.add(it); continue; }
            g.take(p[0], p[1], 1, 1);
            out.add(new Placed(it, p[0], p[1], 1, 1));
        }
        rest.addAll(0, overflow);
        for (Item it : rest) {
            boolean bar = isBar(it.type);
            int iw = bar ? 1 : Math.min(it.w, COLS);
            int ih = bar ? Math.max(bottomRows, BOTTOM_MIN_ROWS) : it.h;
            if ("MediaPlayer".equals(it.type)) { iw = MEDIA_W; ih = Math.max(bottomRows, BOTTOM_MIN_ROWS); }
            int[] p = g.firstFit(iw, ih);
            g.take(p[0], p[1], iw, ih);
            out.add(new Placed(it, p[0], p[1], iw, ih));
        }
        if (out.size() + dropped != src.size()) {
            MainHook.log("layout size mismatch " + out.size() + "+" + dropped + " vs " + src.size());
            return null;
        }
        MainHook.log("layout " + src.size() + " items, rows=" + g.height());
        return out;
    }

    /** UI path: stock arrangeLandscapeTiles() replacement (used when landscape edit is off). */
    @SuppressWarnings("unchecked")
    static boolean arrange(Object self) throws Exception {
        Object portraitFlow = XposedHelpers.getObjectField(self, "portraitPanelItems");
        List<Object> src = (List<Object>) XposedHelpers.callMethod(portraitFlow, "getValue");
        if (src == null || src.isEmpty()) return false; // let stock handle the empty case

        List<Item> items = new ArrayList<>();
        for (Object it : src) {
            items.add(new Item(it, type(it), x(it), y(it), w(it), h(it), isBox(it) ? boxTileCount(it) : 0));
        }
        List<Placed> placed = layout(items);
        if (placed == null) return false;
        List<Object> out = new ArrayList<>();
        for (Placed p : placed) out.add(place(p.item.ref, p.x, p.y, p.w, p.h));
        boolean failed = out.size() != src.size();

        XposedHelpers.setObjectField(self, "lastArrangeSourcePortrait", src);
        XposedHelpers.setObjectField(self, "lastArrangeResult", out);
        XposedHelpers.callMethod(XposedHelpers.getObjectField(self, "_arrangementForLandscapeFailed"),
                "setValue", failed);
        XposedHelpers.callMethod(XposedHelpers.getObjectField(self, "_portraitArrangementPanelItems"),
                "setValue", out);
        return true;
    }

    private LandscapeArranger() {}
}
