package studio.mbrew.lolagauges.obd;

/**
 * Files each reading into the health history under the conditions it was taken in, so that
 * like is compared with like: fuel trims at a warm idle, coolant once fully warmed up, battery
 * voltage while charging, and so on. It only watches readings the app has already taken; it
 * never asks the car for anything itself.
 */
public final class HealthCollector {

    // Names of the measurements kept in the history.
    public static final String LTFT_IDLE = "ltftIdle";
    public static final String LTFT_CRUISE = "ltftCruise";
    public static final String STFT_IDLE = "stftIdle";
    public static final String STFT_CRUISE = "stftCruise";
    public static final String MAF_IDLE = "mafIdle";
    public static final String MAP_IDLE = "mapIdle";
    public static final String IDLE_JITTER = "idleJitter";
    public static final String COOLANT_WARM = "coolantWarm";
    public static final String COOLANT_RUN = "coolantRun";
    public static final String OIL_RUN = "oilRun";
    public static final String CHARGE_V = "chargeV";
    public static final String REST_V = "restV";
    public static final String CRANK_V = "crankV";
    public static final String ECU_GAP = "ecuGap";

    private static final long FULLY_WARM_MS = 15 * 60 * 1000;

    private final HealthLog log;
    private final BatteryHealth battery;

    private double speed = Double.NaN;
    private double rpm = Double.NaN;
    private double coolant = Double.NaN;
    private double batt = Double.NaN;
    private long tSpeed = -1;
    private long tRpm = -1;
    private long tCoolant = -1;
    private long tBatt = -1;
    private long runSince = -1;
    private long lastRunT = -1;
    private boolean startLogged;
    private double prevIdleRpm = Double.NaN;
    private long prevIdleRpmT = -1;

    public HealthCollector(HealthLog log, BatteryHealth battery) {
        this.log = log;
        this.battery = battery;
    }

    /** Forget what the engine was doing (used when the connection drops). */
    public synchronized void reset() {
        speed = rpm = coolant = batt = Double.NaN;
        tSpeed = tRpm = tCoolant = tBatt = -1;
        runSince = lastRunT = -1;
        prevIdleRpm = Double.NaN;
        prevIdleRpmT = -1;
    }

    private boolean running(long t) {
        return runSince >= 0 && t - lastRunT <= 5000;
    }

    /** Engine warm enough that the computer is in its normal fuel-control mode. */
    private boolean warm(long t) {
        return running(t) && t - runSince >= 60000 && tCoolant >= 0 && t - tCoolant <= 90000
                && coolant >= 80;
    }

    private boolean idle(long t) {
        return warm(t) && tSpeed >= 0 && t - tSpeed <= 5000 && speed <= 0.5
                && rpm >= 450 && rpm <= 1100;
    }

    private boolean cruise(long t) {
        return warm(t) && tSpeed >= 0 && t - tSpeed <= 5000 && speed >= 50
                && rpm >= 1000 && rpm <= 3200;
    }

    /**
     * @param t   a steadily increasing clock in milliseconds
     * @param day today's date as yyyy-MM-dd
     * @param key the gauge key the reading belongs to
     * @param v   the reading, in metric units
     */
    public synchronized void onReading(long t, String day, String key, double v) {
        if (Double.isNaN(v)) {
            return;
        }
        switch (key) {
            case "0C":
                rpm = v;
                tRpm = t;
                if (v >= 400) {
                    if (runSince < 0 || t - lastRunT > 10000) {
                        runSince = t; // the engine has just started (or we just connected)
                        startLogged = false;
                    }
                    lastRunT = t;
                } else if (v < 50) {
                    runSince = -1;
                }
                if (idle(t)) {
                    if (prevIdleRpmT >= 0 && t - prevIdleRpmT <= 1500) {
                        log.add(day, IDLE_JITTER, Math.abs(v - prevIdleRpm));
                    }
                    prevIdleRpm = v;
                    prevIdleRpmT = t;
                } else {
                    prevIdleRpmT = -1;
                }
                break;
            case "0D":
                speed = v;
                tSpeed = t;
                break;
            case "05":
                coolant = v;
                tCoolant = t;
                if (running(t)) {
                    log.add(day, COOLANT_RUN, v);
                    if (t - runSince >= FULLY_WARM_MS) {
                        log.add(day, COOLANT_WARM, v);
                    }
                }
                break;
            case "5C":
                if (running(t)) {
                    log.add(day, OIL_RUN, v);
                }
                break;
            case "07":
                if (idle(t)) {
                    log.add(day, LTFT_IDLE, v);
                } else if (cruise(t)) {
                    log.add(day, LTFT_CRUISE, v);
                }
                break;
            case "06":
                if (idle(t)) {
                    log.add(day, STFT_IDLE, v);
                } else if (cruise(t)) {
                    log.add(day, STFT_CRUISE, v);
                }
                break;
            case "10":
                if (idle(t)) {
                    log.add(day, MAF_IDLE, v);
                }
                break;
            case "0B":
                if (idle(t)) {
                    log.add(day, MAP_IDLE, v);
                }
                break;
            case "42":
                if (running(t) && tBatt >= 0 && t - tBatt <= 15000) {
                    log.add(day, ECU_GAP, batt - v);
                }
                break;
            case Gauge.KEY_BATTERY:
                batt = v;
                tBatt = t;
                if (running(t) && t - runSince >= 20000 && rpm >= 400) {
                    log.add(day, CHARGE_V, v);
                }
                // Half a minute after a start the app watched, note how the battery coped.
                if (running(t) && !startLogged && t - runSince >= 30000) {
                    startLogged = true;
                    if (battery != null && battery.startObserved) {
                        log.add(day, REST_V, battery.resting);
                        log.add(day, CRANK_V, battery.crankMin);
                    }
                }
                break;
            default:
                break;
        }
    }
}
