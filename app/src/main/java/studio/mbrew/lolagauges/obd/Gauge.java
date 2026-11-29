package studio.mbrew.lolagauges.obd;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * One gauge the app can show. Values are stored internally in metric units and converted for
 * display. Most gauges map to a standard OBD-II mode 01 PID; a few are special (adapter battery
 * voltage, computed fuel economy).
 */
public final class Gauge {

    public enum Kind { PLAIN, TEMP, SPEED, PRESSURE, ECONOMY, DISTANCE }

    /** pid value for gauges that are not a mode 01 PID. */
    public static final int PID_NONE = -1;

    public static final String KEY_BATTERY = "batt";
    public static final String KEY_MPG = "mpg";
    public static final String KEY_ODOMETER = "A6";

    public final String key;
    public final int pid;
    public final String label;
    public final String unit;
    public final Kind kind;
    public final double min;
    public final double max;
    public final double warnLow;
    public final double warnHigh;
    public final int decimals;
    /** Fast gauges are polled every cycle; slow ones take turns. */
    public final boolean fast;

    private Gauge(String key, int pid, String label, String unit, Kind kind, double min,
            double max, double warnLow, double warnHigh, int decimals, boolean fast) {
        this.key = key;
        this.pid = pid;
        this.label = label;
        this.unit = unit;
        this.kind = kind;
        this.min = min;
        this.max = max;
        this.warnLow = warnLow;
        this.warnHigh = warnHigh;
        this.decimals = decimals;
        this.fast = fast;
    }

    private static final double NONE = Double.NaN;

    public static final List<Gauge> ALL;

    static {
        List<Gauge> g = new ArrayList<>();
        g.add(new Gauge(KEY_BATTERY, PID_NONE, "Battery", "V", Kind.PLAIN, 10, 16, 11.8, 15.2, 1, false));
        g.add(new Gauge("05", 0x05, "Coolant", "°C", Kind.TEMP, 40, 120, NONE, 108, 0, false));
        g.add(new Gauge("5C", 0x5C, "Oil temp", "°C", Kind.TEMP, 40, 150, NONE, 125, 0, false));
        g.add(new Gauge("0C", 0x0C, "RPM", "rpm", Kind.PLAIN, 0, 7000, NONE, 6500, 0, true));
        g.add(new Gauge("0D", 0x0D, "Speed", "km/h", Kind.SPEED, 0, 200, NONE, NONE, 0, true));
        g.add(new Gauge(KEY_MPG, PID_NONE, "Economy", "km/L", Kind.ECONOMY, 0, 25, NONE, NONE, 1, false));
        g.add(new Gauge("04", 0x04, "Engine load", "%", Kind.PLAIN, 0, 100, NONE, NONE, 0, true));
        g.add(new Gauge("11", 0x11, "Throttle", "%", Kind.PLAIN, 0, 100, NONE, NONE, 0, true));
        g.add(new Gauge("2F", 0x2F, "Fuel level", "%", Kind.PLAIN, 0, 100, 12, NONE, 0, false));
        g.add(new Gauge("0F", 0x0F, "Intake air", "°C", Kind.TEMP, -20, 80, NONE, NONE, 0, false));
        g.add(new Gauge("46", 0x46, "Outside air", "°C", Kind.TEMP, -30, 50, NONE, NONE, 0, false));
        g.add(new Gauge("42", 0x42, "ECU voltage", "V", Kind.PLAIN, 10, 16, 11.8, 15.2, 1, false));
        g.add(new Gauge("10", 0x10, "Air flow", "g/s", Kind.PLAIN, 0, 150, NONE, NONE, 1, true));
        g.add(new Gauge("0B", 0x0B, "Manifold", "kPa", Kind.PRESSURE, 0, 105, NONE, NONE, 0, false));
        g.add(new Gauge("0E", 0x0E, "Timing", "°", Kind.PLAIN, -10, 50, NONE, NONE, 1, false));
        g.add(new Gauge("06", 0x06, "Short trim", "%", Kind.PLAIN, -25, 25, -20, 20, 1, false));
        g.add(new Gauge("07", 0x07, "Long trim", "%", Kind.PLAIN, -25, 25, -20, 20, 1, false));
        g.add(new Gauge("5E", 0x5E, "Fuel rate", "L/h", Kind.PLAIN, 0, 30, NONE, NONE, 1, false));
        g.add(new Gauge("33", 0x33, "Barometer", "kPa", Kind.PRESSURE, 80, 105, NONE, NONE, 0, false));
        g.add(new Gauge("1F", 0x1F, "Run time", "min", Kind.PLAIN, 0, 120, NONE, NONE, 0, false));
        g.add(new Gauge(KEY_ODOMETER, 0xA6, "Odometer", "km", Kind.DISTANCE, 0, 400000, NONE,
                NONE, 0, false));
        ALL = Collections.unmodifiableList(g);
    }

    public static Gauge byKey(String key) {
        for (Gauge g : ALL) {
            if (g.key.equals(key)) {
                return g;
            }
        }
        return null;
    }

    public boolean isPid() {
        return pid != PID_NONE;
    }

    /** The command sent to the adapter for this gauge, or null if it is computed. */
    public String command() {
        if (isPid()) {
            return String.format(Locale.US, "01%02X", pid);
        }
        return KEY_BATTERY.equals(key) ? "ATRV" : null;
    }

    /** Number of data bytes this PID returns. */
    public int dataBytes() {
        switch (pid) {
            case 0x0C:
            case 0x10:
            case 0x1F:
            case 0x42:
            case 0x5E:
                return 2;
            case 0xA6:
                return 4;
            default:
                return 1;
        }
    }

    /** Decodes the data bytes of a mode 01 response into a metric value. */
    public double decode(int[] d) {
        if (d == null || d.length < dataBytes()) {
            return Double.NaN;
        }
        int a = d[0];
        int b = d.length > 1 ? d[1] : 0;
        switch (pid) {
            case 0x04:
            case 0x11:
            case 0x2F:
                return a * 100.0 / 255.0;
            case 0x05:
            case 0x0F:
            case 0x46:
            case 0x5C:
                return a - 40.0;
            case 0x06:
            case 0x07:
                return (a - 128) * 100.0 / 128.0;
            case 0x0B:
            case 0x33:
            case 0x0D:
                return a;
            case 0x0C:
                return (256 * a + b) / 4.0;
            case 0x0E:
                return a / 2.0 - 64.0;
            case 0x10:
                return (256 * a + b) / 100.0;
            case 0x1F:
                return (256 * a + b) / 60.0;
            case 0x42:
                return (256 * a + b) / 1000.0;
            case 0x5E:
                return (256 * a + b) / 20.0;
            case 0xA6:
                return (a * 16777216.0 + b * 65536.0 + d[2] * 256.0 + d[3]) / 10.0;
            default:
                return Double.NaN;
        }
    }

    /** Fuel economy in km/L from speed (km/h) and mass air flow (g/s), gasoline at 14.7:1. */
    public static double economyKmPerL(double speedKmh, double mafGs) {
        if (Double.isNaN(speedKmh) || Double.isNaN(mafGs) || mafGs < 0.05) {
            return Double.NaN;
        }
        // 7.107 * km/h / (g/s) gives US mpg; 0.425144 converts mpg to km/L.
        // Capped at 99.9 mpg so coasting with the fuel cut does not show a silly number.
        return Math.min(99.9, 7.107 * speedKmh / mafGs) * 0.425144;
    }

    // ---- display helpers -------------------------------------------------------------------

    /** Converts a metric value to the display unit system. */
    public double toDisplay(double metric, boolean imperial) {
        if (!imperial || Double.isNaN(metric)) {
            return metric;
        }
        switch (kind) {
            case TEMP:
                return metric * 9.0 / 5.0 + 32.0;
            case SPEED:
            case DISTANCE:
                return metric * 0.621371;
            case PRESSURE:
                return metric * 0.145038;
            case ECONOMY:
                return metric / 0.425144;
            default:
                return metric;
        }
    }

    public String displayUnit(boolean imperial) {
        if (!imperial) {
            return unit;
        }
        switch (kind) {
            case TEMP:
                return "°F";
            case SPEED:
                return "mph";
            case DISTANCE:
                return "mi";
            case PRESSURE:
                return "psi";
            case ECONOMY:
                return "mpg";
            default:
                return unit;
        }
    }

    public String format(double metric, boolean imperial) {
        if (Double.isNaN(metric)) {
            return "--";
        }
        double v = toDisplay(metric, imperial);
        int dec = (kind == Kind.PRESSURE && imperial) ? 1 : decimals;
        return String.format(Locale.US, "%." + dec + "f", v);
    }

    /** Position of the value on the dial, 0..1. */
    public float fraction(double metric) {
        if (Double.isNaN(metric)) {
            return 0f;
        }
        double f = (metric - min) / (max - min);
        return (float) Math.max(0, Math.min(1, f));
    }

    public boolean isWarning(double metric) {
        if (Double.isNaN(metric)) {
            return false;
        }
        return (!Double.isNaN(warnLow) && metric < warnLow)
                || (!Double.isNaN(warnHigh) && metric > warnHigh);
    }
}
