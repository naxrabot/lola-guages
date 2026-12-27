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

    // ---- performance bests: 0 = 0-60 mph, 1 = quarter mile, 2 = 60-0 braking ----------------

    public static double perfBest(Context c, int which) {
        float v = sp(c).getFloat("perf_best_" + which, Float.NaN);
        return Float.isNaN(v) ? Double.NaN : v;
    }

    public static void setPerfBests(Context c, double best60, double quarter, double brake) {
        sp(c).edit().putFloat("perf_best_0", (float) best60)
                .putFloat("perf_best_1", (float) quarter)
                .putFloat("perf_best_2", (float) brake).apply();
    }

    // ---- odometer ---------------------------------------------------------------------------

    /** The odometer as last read from the car, or NaN if this car does not report it. */
    public static double carOdometerKm(Context c) {
        float v = sp(c).getFloat("odo_car_km", Float.NaN);
        return Float.isNaN(v) ? Double.NaN : v;
    }

    public static void setCarOdometerKm(Context c, double km) {
        double before = carOdometerKm(c);
        if (!Double.isNaN(before) && Math.abs(before - km) < 0.5) {
            return; // nothing worth saving
        }
        if (Double.isNaN(before)) {
            // First real reading: move the service records from the estimate onto it.
            double shift = km - odometerKm(c);
            java.util.List<Maintenance.Item> items = Maintenance.decode(maintenance(c));
            for (Maintenance.Item i : items) {
                i.doneKm += shift;
            }
            if (!items.isEmpty()) {
                setMaintenance(c, Maintenance.encode(items));
            }
        }
        sp(c).edit().putFloat("odo_car_km", (float) km).apply();
    }

    /** Distance added up from the speed reading while connected. */
    public static void addTrackedKm(Context c, double km) {
        sp(c).edit().putFloat("odo_tracked_km", sp(c).getFloat("odo_tracked_km", 0f) + (float) km)
                .apply();
    }

    /** Typed in by the user for cars that do not report an odometer. */
    public static void setManualOdometerKm(Context c, double km) {
        double shift = km - odometerKm(c);
        java.util.List<Maintenance.Item> items = Maintenance.decode(maintenance(c));
        for (Maintenance.Item i : items) {
            i.doneKm += shift; // keep "distance since last done" the same
        }
        if (!items.isEmpty()) {
            setMaintenance(c, Maintenance.encode(items));
        }
        sp(c).edit().putFloat("odo_manual_km", (float) km).putFloat("odo_tracked_km", 0f).apply();
    }

    public static boolean odometerFromCar(Context c) {
        return !Double.isNaN(carOdometerKm(c));
    }

    /** Best available odometer: the car's own, else the typed-in value plus tracked distance. */
    public static double odometerKm(Context c) {
        double car = carOdometerKm(c);
        if (!Double.isNaN(car)) {
            return car;
        }
        return sp(c).getFloat("odo_manual_km", 0f) + sp(c).getFloat("odo_tracked_km", 0f);
    }

    // ---- service reminders -------------------------------------------------------------------

    public static String maintenance(Context c) {
        return sp(c).getString("maintenance", null);
    }

    public static void setMaintenance(Context c, String encoded) {
        sp(c).edit().putString("maintenance", encoded).apply();
    }

    public static String lastReminderDay(Context c) {
        return sp(c).getString("reminder_day", "");
    }

    public static void setLastReminderDay(Context c, String day) {
        sp(c).edit().putString("reminder_day", day).apply();
    }

    // ---- battery history: one line per day, "yyyy-MM-dd|rest|crank|charge" ------------------

    public static String batteryHistory(Context c) {
        return sp(c).getString("battery_history", "");
    }

    public static void saveBatteryToday(Context c, double rest, double crank, double charge) {
        String day = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .format(new java.util.Date());
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (String line : batteryHistory(c).split("\n")) {
            if (!line.isEmpty() && !line.startsWith(day + "|")) {
                lines.add(line);
            }
        }
        lines.add(day + "|" + rest + "|" + crank + "|" + charge);
        while (lines.size() > 60) {
            lines.remove(0);
        }
        sp(c).edit().putString("battery_history", String.join("\n", lines)).apply();
    }

    // ---- health check ------------------------------------------------------------------------

    public static String healthLog(Context c) {
        return sp(c).getString("health_log", null);
    }

    public static void setHealthLog(Context c, String encoded) {
        sp(c).edit().putString("health_log", encoded).apply();
    }

    /** The findings the user has already been notified about, comma separated. */
    public static String healthNotified(Context c) {
        return sp(c).getString("health_notified", "");
    }

    public static void setHealthNotified(Context c, String ids) {
        sp(c).edit().putString("health_notified", ids).apply();
    }
}
