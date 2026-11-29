package studio.mbrew.lolagauges;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import studio.mbrew.lolagauges.obd.Gauge;

/**
 * Saved dashboard layouts, one for landscape and one for portrait. Until the user edits a
 * layout there is nothing saved and the screen uses an automatic grid.
 */
public final class DashStore {

    private static final String FILE = "lola_gauges";
    private static final List<DashItem>[] cache = newCache();
    private static boolean loaded;

    private DashStore() {
    }

    @SuppressWarnings("unchecked")
    private static List<DashItem>[] newCache() {
        return new List[2];
    }

    private static String prefKey(boolean landscape) {
        return landscape ? "layout_land" : "layout_port";
    }

    private static void ensureLoaded(Context c) {
        if (loaded) {
            return;
        }
        SharedPreferences sp = c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        cache[0] = parse(sp.getString(prefKey(false), null));
        cache[1] = parse(sp.getString(prefKey(true), null));
        loaded = true;
    }

    private static List<DashItem> parse(String json) {
        if (json == null) {
            return null;
        }
        try {
            JSONArray arr = new JSONArray(json);
            List<DashItem> out = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                DashItem item = new DashItem(o.getString("key"), (float) o.getDouble("x"),
                        (float) o.getDouble("y"), (float) o.getDouble("w"),
                        (float) o.getDouble("h"), o.optInt("style", 0),
                        o.optInt("color", GaugeRenderer.COLORS[0]));
                if (item.gauge != null) {
                    out.add(item);
                }
            }
            return out;
        } catch (JSONException e) {
            return null;
        }
    }

    /** The saved layout for this orientation (copies), or null if the user never edited it. */
    public static synchronized List<DashItem> load(Context c, boolean landscape) {
        ensureLoaded(c);
        List<DashItem> src = cache[landscape ? 1 : 0];
        if (src == null) {
            return null;
        }
        List<DashItem> out = new ArrayList<>();
        for (DashItem i : src) {
            out.add(i.copy());
        }
        return out;
    }

    public static synchronized void save(Context c, boolean landscape, List<DashItem> items) {
        ensureLoaded(c);
        List<DashItem> copy = new ArrayList<>();
        JSONArray arr = new JSONArray();
        try {
            for (DashItem i : items) {
                copy.add(i.copy());
                JSONObject o = new JSONObject();
                o.put("key", i.key);
                o.put("x", i.x);
                o.put("y", i.y);
                o.put("w", i.w);
                o.put("h", i.h);
                o.put("style", i.style);
                o.put("color", i.color);
                arr.put(o);
            }
        } catch (JSONException e) {
            return;
        }
        cache[landscape ? 1 : 0] = copy;
        c.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
                .putString(prefKey(landscape), arr.toString()).apply();
    }

    /** Forgets the saved layout so the automatic grid comes back. */
    public static synchronized void clear(Context c, boolean landscape) {
        ensureLoaded(c);
        cache[landscape ? 1 : 0] = null;
        c.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
                .remove(prefKey(landscape)).apply();
    }

    /** Gauge keys used by any saved layout. */
    public static synchronized Set<String> savedKeys(Context c) {
        ensureLoaded(c);
        Set<String> keys = new LinkedHashSet<>();
        for (List<DashItem> layout : cache) {
            if (layout != null) {
                for (DashItem i : layout) {
                    keys.add(i.key);
                }
            }
        }
        return keys;
    }

    /** True when both orientations have a saved layout. */
    public static synchronized boolean allSaved(Context c) {
        ensureLoaded(c);
        return cache[0] != null && cache[1] != null;
    }

    /** The colour the user gave a gauge, from whichever layout has it. */
    public static synchronized int colorFor(Context c, String key) {
        ensureLoaded(c);
        for (int o = 1; o >= 0; o--) {
            if (cache[o] != null) {
                for (DashItem i : cache[o]) {
                    if (i.key.equals(key)) {
                        return i.color;
                    }
                }
            }
        }
        return Prefs.themeColor(c);
    }

    /** Applies a colour and/or style (null = leave alone) to every gauge in every layout. */
    public static synchronized void restyleAll(Context c, Integer color, Integer style) {
        ensureLoaded(c);
        for (int o = 0; o < 2; o++) {
            if (cache[o] == null) {
                continue;
            }
            List<DashItem> items = new ArrayList<>();
            for (DashItem i : cache[o]) {
                DashItem copy = i.copy();
                if (color != null) {
                    copy.color = color;
                }
                if (style != null) {
                    copy.style = style;
                }
                items.add(copy);
            }
            save(c, o == 1, items);
        }
    }

    /** An even grid that fills the whole screen. */
    public static List<DashItem> autoLayout(List<Gauge> gauges, boolean landscape, int style,
            int color) {
        List<DashItem> out = new ArrayList<>();
        int n = gauges.size();
        if (n == 0) {
            return out;
        }
        int cols;
        if (landscape) {
            cols = n <= 3 ? n : (n + 1) / 2;
        } else {
            cols = n <= 3 ? 1 : 2;
        }
        int rows = (n + cols - 1) / cols;
        float cw = 1f / cols;
        float ch = 1f / rows;
        float m = 0.008f;
        for (int i = 0; i < n; i++) {
            out.add(new DashItem(gauges.get(i).key, (i % cols) * cw + m, (i / cols) * ch + m,
                    cw - 2 * m, ch - 2 * m, style, color));
        }
        return out;
    }
}
