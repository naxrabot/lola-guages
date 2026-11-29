package studio.mbrew.lolagauges;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Saved settings. */
public final class Prefs {

    private static final String FILE = "lola_gauges";

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static String adapterAddress(Context c) {
        return sp(c).getString("adapter_address", null);
    }

    public static String adapterName(Context c) {
        return sp(c).getString("adapter_name", null);
    }

    /** True if the chosen adapter is reached over Bluetooth LE instead of classic Bluetooth. */
    public static boolean adapterBle(Context c) {
        return sp(c).getBoolean("adapter_ble", false);
    }

    public static void setAdapter(Context c, String address, String name, boolean ble) {
        sp(c).edit().putString("adapter_address", address).putString("adapter_name", name)
                .putBoolean("adapter_ble", ble).apply();
    }

    public static boolean imperial(Context c) {
        boolean byLocale = "US".equals(Locale.getDefault().getCountry());
        return sp(c).getBoolean("imperial", byLocale);
    }

    public static void setImperial(Context c, boolean imperial) {
        sp(c).edit().putBoolean("imperial", imperial).apply();
    }

    public static boolean demoMode(Context c) {
        return sp(c).getBoolean("demo", false);
    }

    public static void setDemoMode(Context c, boolean demo) {
        sp(c).edit().putBoolean("demo", demo).apply();
    }

    public static boolean hintShown(Context c) {
        return sp(c).getBoolean("hint_shown", false);
    }

    public static void setHintShown(Context c) {
        sp(c).edit().putBoolean("hint_shown", true).apply();
    }

    /** The colour used for new gauges and for the automatic grid. */
    public static int themeColor(Context c) {
        return sp(c).getInt("theme_color", GaugeRenderer.COLORS[0]);
    }

    public static void setThemeColor(Context c, int color) {
        sp(c).edit().putInt("theme_color", color).apply();
    }

    /** The style used for new gauges and for the automatic grid. */
    public static int themeStyle(Context c) {
        return sp(c).getInt("theme_style", GaugeRenderer.STYLE_RING);
    }

    public static void setThemeStyle(Context c, int style) {
        sp(c).edit().putInt("theme_style", style).apply();
    }

    /** The readings the car reported last time, so the layout is stable before connecting. */
    public static Set<Integer> supportedPids(Context c) {
        String raw = sp(c).getString("supported_pids", null);
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        Set<Integer> out = new HashSet<>();
        for (String part : raw.split(",")) {
            try {
                out.add(Integer.parseInt(part.trim()));
            } catch (NumberFormatException ignored) {
                // skip a damaged entry
            }
        }
        return out.isEmpty() ? null : out;
    }

    public static void setSupportedPids(Context c, Set<Integer> pids) {
        StringBuilder sb = new StringBuilder();
        for (Integer pid : pids) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(pid);
        }
        sp(c).edit().putString("supported_pids", sb.toString()).apply();
    }

    /** Index into Theme.ALL. */
    public static int theme(Context c) {
        return sp(c).getInt("theme", 0);
    }

    public static void setTheme(Context c, int index) {
        sp(c).edit().putInt("theme", index).apply();
    }
}
