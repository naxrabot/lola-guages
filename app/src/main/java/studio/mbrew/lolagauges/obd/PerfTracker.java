package studio.mbrew.lolagauges.obd;

/**
 * Acceleration and braking timers worked out from the car's own speed reading. Nothing is
 * sent to the car for this; it only watches the speed values that are already being read.
 *
 * Accuracy is limited by how often the adapter delivers speed (and the car reports whole
 * km/h), so treat times as good to a few tenths of a second, not as drag-strip timing.
 */
public final class PerfTracker {

    public static final double KMH_30MPH = 48.2803;
    public static final double KMH_60MPH = 96.5606;
    public static final double KMH_100 = 100.0;
    public static final double EIGHTH_MILE_M = 201.168;
    public static final double QUARTER_MILE_M = 402.336;

    /** One standing-start run. Times are seconds; NaN means that mark was not reached. */
    public static final class Run {
        public double to30 = Double.NaN;
        public double to60 = Double.NaN;
        public double to100 = Double.NaN;
        public double eighth = Double.NaN;
        public double quarter = Double.NaN;
        public double trapKmh = Double.NaN;
        public double peakKmh;
        public long when;
    }

    private Run live;
    private Run last;
    private double best60 = Double.NaN;
    private double bestQuarter = Double.NaN;
    private double bestBrake = Double.NaN;
    private double lastBrakeTime = Double.NaN;
    private double lastBrakeDist = Double.NaN;

    private long lastT = -1;
    private double lastV = Double.NaN;
    private long stoppedSince = -1;
    private boolean running;
    private double t0;
    private double dist;
    private boolean braking;
    private double brakeStart;
    private double brakeDist;

    public synchronized void setBests(double best60, double bestQuarter, double bestBrake) {
        this.best60 = best60;
        this.bestQuarter = bestQuarter;
        this.bestBrake = bestBrake;
    }

    public synchronized void clearBests() {
        best60 = Double.NaN;
        bestQuarter = Double.NaN;
        bestBrake = Double.NaN;
        last = null;
        lastBrakeTime = Double.NaN;
        lastBrakeDist = Double.NaN;
    }

    public synchronized Run lastRun() {
        return last;
    }

    /** True while a standing-start run is being timed. */
    public synchronized boolean isTiming() {
        return running;
    }

    /** True when the car is stopped and the next pull-away will be timed. */
    public synchronized boolean isArmed() {
        return !running && stoppedSince >= 0 && lastT - stoppedSince >= 500;
    }

    public synchronized double best60() {
        return best60;
    }

    public synchronized double bestQuarter() {
        return bestQuarter;
    }

    public synchronized double bestBrake() {
        return bestBrake;
    }

    public synchronized double lastBrakeTime() {
        return lastBrakeTime;
    }

    public synchronized double lastBrakeDistance() {
        return lastBrakeDist;
    }

    private static double better(double best, double candidate) {
        if (Double.isNaN(candidate)) {
            return best;
        }
        return Double.isNaN(best) ? candidate : Math.min(best, candidate);
    }

    /**
     * Feeds one speed sample.
     *
     * @param t   a steadily increasing clock in milliseconds
     * @param kmh speed in km/h
     * @return true if a run or braking result was just completed
     */
    public synchronized boolean onSpeed(long t, double kmh) {
        if (Double.isNaN(kmh)) {
            return false;
        }
        if (lastT < 0 || t <= lastT || t - lastT > 3000) {
            // First sample, or a gap too long to trust: start over.
            running = false;
            braking = false;
            live = null;
            lastT = t;
            lastV = kmh;
            stoppedSince = kmh <= 0.5 ? t : -1;
            return false;
        }
        boolean finished = false;
        double dt = (t - lastT) / 1000.0;

        if (!running && lastV <= 0.5 && kmh > 0.5 && stoppedSince >= 0
                && lastT - stoppedSince >= 500) {
            // Pulled away from a stop. The true start is somewhere between the two samples.
            running = true;
            t0 = (lastT + t) / 2.0;
            dist = 0;
            live = new Run();
            live.when = System.currentTimeMillis();
        }
        if (running) {
            double seg = (lastV + kmh) / 2.0 / 3.6 * dt;
            double before = dist;
            dist += seg;
            live.peakKmh = Math.max(live.peakKmh, kmh);
            live.to30 = cross(live.to30, KMH_30MPH, t, kmh);
            live.to60 = cross(live.to60, KMH_60MPH, t, kmh);
            live.to100 = cross(live.to100, KMH_100, t, kmh);
            if (Double.isNaN(live.eighth) && before < EIGHTH_MILE_M && dist >= EIGHTH_MILE_M) {
                double f = (EIGHTH_MILE_M - before) / seg;
                live.eighth = (lastT + f * (t - lastT) - t0) / 1000.0;
            }
            if (Double.isNaN(live.quarter) && before < QUARTER_MILE_M
                    && dist >= QUARTER_MILE_M) {
                double f = (QUARTER_MILE_M - before) / seg;
                live.quarter = (lastT + f * (t - lastT) - t0) / 1000.0;
                live.trapKmh = lastV + f * (kmh - lastV);
            }
            boolean lifted = kmh < live.peakKmh - 8;
            if (!Double.isNaN(live.quarter) || lifted || kmh <= 0.5) {
                running = false;
                if (!Double.isNaN(live.to30)) {
                    last = live;
                    best60 = better(best60, live.to60);
                    bestQuarter = better(bestQuarter, live.quarter);
                    finished = true;
                }
                live = null;
            }
        }

        if (!braking && lastV >= KMH_60MPH && kmh < KMH_60MPH) {
            braking = true;
            brakeStart = lastT + (lastV - KMH_60MPH) / (lastV - kmh) * (t - lastT);
            brakeDist = (KMH_60MPH + kmh) / 2.0 / 3.6 * (t - brakeStart) / 1000.0;
        } else if (braking) {
            if (kmh > lastV + 2) {
                braking = false; // back on the throttle
            } else {
                brakeDist += (lastV + kmh) / 2.0 / 3.6 * dt;
                if (kmh <= 0.5) {
                    braking = false;
                    lastBrakeTime = (t - brakeStart) / 1000.0;
                    lastBrakeDist = brakeDist;
                    bestBrake = better(bestBrake, lastBrakeTime);
                    finished = true;
                }
            }
        }

        if (kmh <= 0.5) {
            if (stoppedSince < 0) {
                stoppedSince = t;
            }
        } else {
            stoppedSince = -1;
        }
        lastT = t;
        lastV = kmh;
        return finished;
    }

    private double cross(double already, double threshold, long t, double kmh) {
        if (!Double.isNaN(already) || !(lastV < threshold && kmh >= threshold)) {
            return already;
        }
        double at = lastT + (threshold - lastV) / (kmh - lastV) * (t - lastT);
        return (at - t0) / 1000.0;
    }
}
