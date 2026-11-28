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

    public static void setAdapter(Context c, String address, String name) {
        sp(c).edit().putString("adapter_address", address).putString("adapter_name", name).apply();
    }

    /** Gauges the user switched off. Everything else is shown when the car supports it. */
    public static Set<String> hiddenGauges(Context c) {
        return new HashSet<>(sp(c).getStringSet("hidden", new HashSet<String>()));
    }

    public static void setHiddenGauges(Context c, Set<String> hidden) {
        sp(c).edit().putStringSet("hidden", new HashSet<>(hidden)).apply();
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
}
