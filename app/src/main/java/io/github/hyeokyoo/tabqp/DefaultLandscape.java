package io.github.hyeokyoo.tabqp;

import android.app.AndroidAppHelper;
import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Seeds the landscape layout.
 *
 * Samsung keeps two stored layouts, gridTiles_PORTRAIT and gridTiles_LANDSCAPE. Stock
 * tablets only ever read the portrait one. When the landscape layout is first created
 * (landscape edit turned on, or a reset), Samsung asks
 * DefaultModelSpecificQsTileProvider.getDefaultTiles(LANDSCAPE) for a preset (a phone
 * layout from qp_default_layout.json) and pours the user's tiles into it.
 *
 * Here that preset is replaced by the user's own portrait layout, rearranged for the
 * 8-column grid by {@link LandscapeArranger#layout}. Nothing is hard-coded per button,
 * and the portrait layout is never written, so stock SystemUI (module not loaded, e.g.
 * after a reboot drops temporary root) keeps showing exactly the user's portrait layout.
 */
final class DefaultLandscape {
    static final String PROVIDER =
            "com.android.systemui.samsung.quicksetting.data.datasource.DefaultModelSpecificQsTileProvider";
    static final String GRID_TILE_DATA =
            "com.android.systemui.samsung.quicksetting.domain.model.GridTileData";
    private static final int MAX_PREF_BYTES = 2 * 1024 * 1024;

    static void install(ClassLoader cl) {
        Class<?> provider = XposedHelpers.findClass(PROVIDER, cl);
        Class<?> data = XposedHelpers.findClass(GRID_TILE_DATA, cl);
        XposedHelpers.findAndHookMethod(provider, "getDefaultTiles",
                XposedHelpers.findClass("com.android.systemui.samsung.quicksetting.ui.panel.ScreenType", cl),
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!"LANDSCAPE".equals(String.valueOf(param.args[0]))) return;
                        try {
                            List<Object> seeded = fromPortrait(data);
                            if (seeded != null) {
                                param.setResult(seeded);
                                MainHook.log("default landscape seeded from portrait: " + seeded.size() + " items");
                            }
                        } catch (Throwable t) {
                            MainHook.log("default landscape seed failed, stock preset kept: " + t);
                        }
                    }
                });
        MainHook.log("default landscape hook installed");
    }

    static List<Object> fromPortrait(Class<?> dataClass) throws Exception {
        String json = readStoredLayout("gridTiles_PORTRAIT");
        if (json == null) return null;
        JSONArray arr = new JSONArray(json);
        List<LandscapeArranger.Item> items = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            String type = o.getString("type");
            String spec = o.optString("spec", "");
            int tiles = 0;
            if ("QuickTileBox".equals(type)) {
                for (String s : spec.split(",")) if (!s.trim().isEmpty()) tiles++;
            }
            items.add(new LandscapeArranger.Item(o, type, o.getInt("spanX"), o.getInt("spanY"),
                    o.getInt("spanWidth"), o.getInt("spanHeight"), tiles));
        }
        if (items.isEmpty()) return null;
        List<LandscapeArranger.Placed> placed = LandscapeArranger.layout(items);
        if (placed == null) return null;
        List<Object> out = new ArrayList<>();
        for (LandscapeArranger.Placed p : placed) {
            JSONObject o = (JSONObject) p.item.ref;
            out.add(XposedHelpers.newInstance(dataClass, o.getString("type"), o.optString("spec", ""),
                    p.x, p.y, p.w, p.h));
        }
        return out;
    }

    // --- DataStore (androidx preferences protobuf) ---------------------------

    static int currentUser() {
        try {
            return (Integer) XposedHelpers.callStaticMethod(android.app.ActivityManager.class, "getCurrentUser");
        } catch (Throwable t) {
            return 0;
        }
    }

    static String readStoredLayout(String key) throws Exception {
        Context ctx = AndroidAppHelper.currentApplication();
        if (ctx == null) return null;
        File f = new File(ctx.getFilesDir(), "datastore/grid/USER" + currentUser()
                + "_compose_qs_grid_tile.preferences_pb");
        if (!f.isFile() || f.length() <= 0 || f.length() > MAX_PREF_BYTES) return null;
        byte[] b;
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > MAX_PREF_BYTES) return null;
            }
            b = bo.toByteArray();
        }
        // PreferenceMap { map<string, Value> preferences = 1; }  Value.string = 5
        int[] pos = {0};
        while (pos[0] < b.length) {
            int tag = (int) varint(b, pos, b.length);
            if (tag >>> 3 != 1 || (tag & 7) != 2) {
                skip(b, pos, tag & 7, b.length);
                continue;
            }
            int len = boundedLen(b, pos, b.length);
            int end = pos[0] + len;
            String k = null, v = null;
            while (pos[0] < end) {
                int t = (int) varint(b, pos, end);
                if ((t & 7) != 2) {
                    skip(b, pos, t & 7, end);
                    continue;
                }
                int l = boundedLen(b, pos, end);
                if (t >>> 3 == 1) {
                    k = new String(b, pos[0], l, StandardCharsets.UTF_8);
                    pos[0] += l;
                } else if (t >>> 3 == 2) {
                    int vend = pos[0] + l;
                    while (pos[0] < vend) {
                        int vt = (int) varint(b, pos, vend);
                        if (vt >>> 3 == 5 && (vt & 7) == 2) {
                            int sl = boundedLen(b, pos, vend);
                            v = new String(b, pos[0], sl, StandardCharsets.UTF_8);
                            pos[0] += sl;
                        } else {
                            skip(b, pos, vt & 7, vend);
                        }
                    }
                    pos[0] = vend;
                } else {
                    pos[0] += l;
                }
            }
            pos[0] = end;
            if (key.equals(k)) return v;
        }
        return null;
    }

    private static int boundedLen(byte[] b, int[] pos, int limit) {
        long raw = varint(b, pos, limit);
        if (raw < 0 || raw > limit - pos[0]) {
            throw new IllegalStateException("protobuf length out of bounds: " + raw);
        }
        return (int) raw;
    }

    static long varint(byte[] b, int[] pos, int limit) {
        long r = 0;
        int shift = 0;
        while (shift < 64) {
            if (pos[0] >= limit) throw new IllegalStateException("truncated varint");
            byte x = b[pos[0]++];
            r |= (long) (x & 0x7f) << shift;
            if ((x & 0x80) == 0) return r;
            shift += 7;
        }
        throw new IllegalStateException("malformed varint");
    }

    static void skip(byte[] b, int[] pos, int wire, int limit) {
        switch (wire) {
            case 0:
                varint(b, pos, limit);
                break;
            case 1:
                if (limit - pos[0] < 8) throw new IllegalStateException("truncated fixed64");
                pos[0] += 8;
                break;
            case 2:
                pos[0] += boundedLen(b, pos, limit);
                break;
            case 5:
                if (limit - pos[0] < 4) throw new IllegalStateException("truncated fixed32");
                pos[0] += 4;
                break;
            default:
                throw new IllegalStateException("wire " + wire);
        }
    }

    private DefaultLandscape() {}
}
