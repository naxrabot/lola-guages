package studio.mbrew.lolagauges.obd;

import java.util.ArrayDeque;

/**
 * Watches the 12 V battery through one engine start: the voltage at rest, the lowest dip while
 * cranking, and the charging voltage once running. Uses only the adapter's own voltage reading
 * and engine speed, so nothing extra is asked of the car.
 */
public final class BatteryHealth {

    /** Volts with the engine off, just before the last start. */
    public double resting = Double.NaN;
    /** Lowest volts seen while the starter was turning. */
    public double crankMin = Double.NaN;
    /** Highest volts seen with the engine running. */
    public double chargeMax = Double.NaN;
    /** Latest volts with the engine running. */
    public double chargeNow = Double.NaN;

    /** True if the app was watching when the engine was last started. */
    public volatile boolean startObserved;

    private final ArrayDeque<double[]> recentOff = new ArrayDeque<>();
    private boolean engineOn;
    private long runSince;
    private long crankUntil;

    /**
     * @param t     steadily increasing clock, milliseconds
     * @param volts battery voltage
     * @param rpm   engine speed, or NaN if the engine computer is not answering
     * @return true if one of the summary numbers changed
     */
    public synchronized boolean update(long t, double volts, double rpm) {
        if (Double.isNaN(volts)) {
            return false;
        }
        boolean off = Double.isNaN(rpm) || rpm < 50;
        if (off) {
            engineOn = false;
            recentOff.addLast(new double[] {t, volts});
            while (!recentOff.isEmpty() && t - recentOff.peekFirst()[0] > 15000) {
                recentOff.removeFirst();
            }
            boolean changed = Double.isNaN(resting) || Math.abs(resting - volts) >= 0.05;
            resting = volts;
            return changed;
        }
        if (!engineOn) {
            // The engine just started. Rest voltage is what it was a few seconds before the
            // starter pulled it down; the dip is the lowest of the last few readings.
            engineOn = true;
            runSince = t;
            crankUntil = t + 2500;
            double rest = Double.NaN;
            double oldest = Double.NaN;
            double dip = volts;
            for (double[] s : recentOff) { // oldest first
                if (Double.isNaN(oldest)) {
                    oldest = s[1];
                }
                if (t - s[0] >= 3000) {
                    rest = s[1];
                }
                if (t - s[0] <= 4000) {
                    dip = Math.min(dip, s[1]);
                }
            }
            if (Double.isNaN(rest)) {
                rest = oldest;
            }
            if (!Double.isNaN(rest)) {
                resting = rest;
            }
            // If the app connected with the engine already running there is nothing to go on.
            startObserved = !recentOff.isEmpty();
            crankMin = startObserved ? dip : Double.NaN;
            chargeMax = Double.NaN;
            chargeNow = Double.NaN;
            recentOff.clear();
            return true;
        }
        boolean changed = false;
        if (t < crankUntil && volts < crankMin) {
            crankMin = volts;
            changed = true;
        }
        if (t - runSince > 20000 && rpm > 400) {
            chargeNow = volts;
            if (Double.isNaN(chargeMax) || volts > chargeMax + 0.02) {
                chargeMax = Double.isNaN(chargeMax) ? volts : Math.max(chargeMax, volts);
                changed = true;
            }
        }
        return changed;
    }

    public static String restingVerdict(double v) {
        if (Double.isNaN(v)) {
            return "Not measured yet";
        }
        if (v >= 12.4) {
            return "Good";
        }
        if (v >= 12.2) {
            return "Fair — partly discharged";
        }
        return "Low — charge or test the battery";
    }

    public static String crankVerdict(double v) {
        if (Double.isNaN(v)) {
            return "Not measured yet";
        }
        if (v >= 10.0) {
            return "Strong";
        }
        if (v >= 9.6) {
            return "OK";
        }
        return "Weak — battery struggles under load";
    }

    public static String chargeVerdict(double max) {
        if (Double.isNaN(max)) {
            return "Not measured yet";
        }
        if (max > 15.1) {
            return "Too high — have the charging system checked";
        }
        if (max >= 13.5) {
            return "Charging normally";
        }
        return "Low so far — keep driving; check if it never passes 13.5 V";
    }
}
