package studio.mbrew.lolagauges.obd;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The Health check: looks through the history for patterns that usually mean something is
 * wearing out or needs attention. These are educated guesses from standard engine data, the
 * kind of reasoning a mechanic does from the same numbers. They are not a diagnosis.
 */
public final class Insights {

    public static final int ACT = 3;      // have it looked at
    public static final int WATCH = 2;    // keep an eye on it
    public static final int NOTE = 1;     // worth knowing
    public static final int OK = 0;       // checked, looks normal
    public static final int LEARNING = -1; // not enough data yet

    public static final class Finding {
        public final String id;
        public final int severity;
        public final String title;
        /** The numbers behind it. */
        public final String evidence;
        /** What it may mean and what to do. Empty for OK and LEARNING. */
        public final String advice;

        Finding(String id, int severity, String title, String evidence, String advice) {
            this.id = id;
            this.severity = severity;
            this.title = title;
            this.evidence = evidence;
            this.advice = advice;
        }
    }

    /** How many readings are needed before a pattern is trusted. */
    static final int ENOUGH = 15;
    private static final int RECENT = 14;
    private static final int BASELINE = 60;

    private Insights() {
    }

    private static String pct(double v) {
        return String.format(Locale.US, "%+.1f %%", v);
    }

    private static String volts(double v) {
        return String.format(Locale.US, "%.1f V", v);
    }

    private static String temp(double c, boolean imperial) {
        return imperial ? String.format(Locale.US, "%.0f \u00B0F", c * 9 / 5 + 32)
                : String.format(Locale.US, "%.0f \u00B0C", c);
    }

    private static String learning(HealthLog.Stat s, String need) {
        int percent = Math.min(99, s.n * 100 / ENOUGH);
        return "Still learning (" + percent + "%). Needs " + need + ".";
    }

    /**
     */
    public static List<Finding> analyze(HealthLog log, DiagReport diag, boolean imperial) {
        List<Finding> out = new ArrayList<>();
        codes(out, diag);
        fuel(out, log);
        idle(out, log);
        cooling(out, log, imperial);
        charging(out, log);
        battery(out, log);
        oil(out, log, imperial);
        Collections.sort(out, (a, b) -> Integer.compare(b.severity, a.severity));
        return out;
    }

    /** True if any finding says something needs watching or attention. */
    public static int worst(List<Finding> findings) {
        int w = LEARNING;
        for (Finding f : findings) {
            w = Math.max(w, f.severity);
        }
        return w;
    }

    // ---- trouble codes ---------------------------------------------------------------------

    private static void codes(List<Finding> out, DiagReport d) {
        if (d == null || d.error != null) {
            out.add(new Finding("codes", LEARNING, "Trouble codes",
                    "No scan yet. The app scans by itself about a minute after connecting "
                            + "with the engine running.", ""));
            return;
        }
        if (!d.stored.isEmpty()) {
            String first = d.stored.get(0);
            out.add(new Finding("codes.stored", ACT,
                    d.stored.size() == 1 ? "A fault code is stored: " + first
                            : d.stored.size() + " fault codes are stored",
                    String.join(", ", d.stored) + ". " + first + ": " + Dtc.describe(first)
                            + ".",
                    "The car's own computer has confirmed a fault. See the Engine codes "
                            + "section for each code, and have it diagnosed. A flashing "
                            + "check-engine light means stop driving hard straight away."));
        }
        if (!d.pending.isEmpty()) {
            String first = d.pending.get(0);
            out.add(new Finding("codes.pending", WATCH,
                    "A fault may be developing: " + first,
                    "Pending: " + String.join(", ", d.pending) + ". " + first + ": "
                            + Dtc.describe(first) + ".",
                    "A pending code means the computer has seen a problem once but not "
                            + "confirmed it. This is the earliest warning the car gives. If "
                            + "it comes back on the next few drives it becomes a stored "
                            + "code and the check-engine light comes on."));
        }
        if (d.stored.isEmpty() && d.pending.isEmpty()) {
            out.add(new Finding("codes", OK, "Trouble codes",
                    "No stored or pending codes at the last scan.", ""));
        }
    }

    // ---- fuel mixture ----------------------------------------------------------------------

    private static void fuel(List<Finding> out, HealthLog log) {
        HealthLog.Stat li = log.pooled(HealthCollector.LTFT_IDLE, 0, RECENT);
        HealthLog.Stat lc = log.pooled(HealthCollector.LTFT_CRUISE, 0, RECENT);
        HealthLog.Stat si = log.pooled(HealthCollector.STFT_IDLE, 0, RECENT);
        HealthLog.Stat sc = log.pooled(HealthCollector.STFT_CRUISE, 0, RECENT);
        boolean haveIdle = li.n >= ENOUGH;
        boolean haveCruise = lc.n >= ENOUGH;
        if (!haveIdle && !haveCruise) {
            HealthLog.Stat more = li.n >= lc.n ? li : lc;
            out.add(new Finding("fuel", LEARNING, "Fuel mixture", learning(more,
                    "a few minutes of warm idling or steady driving"), ""));
            return;
        }
        // Total correction = what it has learned plus what it is adding right now.
        double idle = haveIdle ? li.mean() + (si.n > 0 ? si.mean() : 0) : Double.NaN;
        double cruise = haveCruise ? lc.mean() + (sc.n > 0 ? sc.mean() : 0) : Double.NaN;
        String numbers = (haveIdle ? "Fuel correction at idle " + pct(idle) : "")
                + (haveIdle && haveCruise ? ", " : "")
                + (haveCruise ? (haveIdle ? "while driving " : "Fuel correction while driving ")
                        + pct(cruise) : "")
                + " (normal is within \u00B110 %).";
        boolean idleLean = haveIdle && idle >= 10;
        boolean cruiseLean = haveCruise && cruise >= 10;
        boolean idleRich = haveIdle && idle <= -10;
        boolean cruiseRich = haveCruise && cruise <= -10;
        double worst = Math.max(haveIdle ? Math.abs(idle) : 0, haveCruise ? Math.abs(cruise) : 0);
        int sev = worst >= 17 ? ACT : WATCH;
        String soon = worst >= 17 ? " At this level a check-engine light (P0171 or P0172) is "
                + "likely soon." : "";

        if (idleLean && haveCruise && cruise < 7) {
            HealthLog.Stat map = log.pooled(HealthCollector.MAP_IDLE, 0, RECENT);
            String extra = map.n >= ENOUGH && map.mean() > 45
                    ? " Intake pressure at idle is also higher than usual, which fits." : "";
            out.add(new Finding("fuel.vacuum", sev, "Possible air (vacuum) leak",
                    numbers + extra,
                    "The engine needs extra fuel at idle but not at speed. That pattern "
                            + "usually means unmetered air is getting in: a cracked or "
                            + "loose intake or vacuum hose, the PCV valve or hose, or an "
                            + "intake gasket. Have the intake hoses checked." + soon));
        } else if (idleLean || cruiseLean) {
            HealthLog.Stat maf = log.pooled(HealthCollector.MAF_IDLE, 0, RECENT);
            String extra = maf.n >= ENOUGH && maf.mean() < 1.8
                    ? " Air flow at idle also reads low (" + String.format(Locale.US,
                            "%.1f g/s", maf.mean()) + "), which points at the air flow "
                            + "sensor." : "";
            out.add(new Finding("fuel.lean", sev, "Engine is running lean",
                    numbers + extra,
                    "The computer is adding fuel to keep the mixture right. Common causes, "
                            + "most likely first: a dirty mass air flow sensor (cleaning it "
                            + "is cheap), an air leak, or weak fuel delivery (fuel filter "
                            + "or pump)." + soon));
        } else if (idleRich || cruiseRich) {
            out.add(new Finding("fuel.rich", sev, "Engine is running rich",
                    numbers,
                    "The computer is removing fuel. Common causes: a clogged engine air "
                            + "filter (check it first), a leaking fuel injector, a stuck "
                            + "evaporative purge valve, or an air flow sensor reading high. "
                            + "Running rich for long wastes fuel and can damage the "
                            + "catalytic converter." + soon));
        } else {
            // Not out of range. Is it heading that way?
            HealthLog.Stat oldI = log.pooled(HealthCollector.LTFT_IDLE, RECENT, BASELINE);
            HealthLog.Stat oldC = log.pooled(HealthCollector.LTFT_CRUISE, RECENT, BASELINE);
            double drift = 0;
            if (haveIdle && oldI.n >= ENOUGH) {
                drift = li.mean() - oldI.mean();
            }
            if (haveCruise && oldC.n >= ENOUGH
                    && Math.abs(lc.mean() - oldC.mean()) > Math.abs(drift)) {
                drift = lc.mean() - oldC.mean();
            }
            if (Math.abs(drift) >= 5) {
                out.add(new Finding("fuel.drift", NOTE, "Fuel mixture is drifting "
                        + (drift > 0 ? "lean" : "rich"),
                        numbers + " Long-term correction has moved " + pct(drift)
                                + " compared with earlier weeks.",
                        "Still in the normal range, but moving. If it keeps going the same "
                                + "way, expect " + (drift > 0 ? "an air leak or a dirty air "
                                + "flow sensor" : "a clogging air filter or a leaking "
                                + "injector") + " to be behind it. A change of fuel brand "
                                + "or season can also shift it a few percent."));
            } else {
                out.add(new Finding("fuel", OK, "Fuel mixture", numbers, ""));
            }
        }
    }

    // ---- idle ------------------------------------------------------------------------------

    private static void idle(List<Finding> out, HealthLog log) {
        HealthLog.Stat j = log.pooled(HealthCollector.IDLE_JITTER, 0, RECENT);
        if (j.n < ENOUGH * 4) {
            return; // rolled into the fuel "learning" line; not worth its own
        }
        String numbers = String.format(Locale.US,
                "Idle speed moves about %.0f rpm from one reading to the next "
                        + "(a smooth idle is under 25).", j.mean());
        if (j.mean() >= 45) {
            out.add(new Finding("idle.rough", WATCH, "Idle is uneven", numbers,
                    "A hunting or lumpy idle on a warm engine often comes before a misfire "
                            + "code. Usual causes: worn spark plugs or a weak ignition "
                            + "coil, a dirty throttle body, or an air leak. Worth "
                            + "mentioning at the next service; sooner if you can feel it."));
        } else {
            out.add(new Finding("idle", OK, "Idle smoothness", numbers, ""));
        }
    }

    // ---- cooling ---------------------------------------------------------------------------

    private static void cooling(List<Finding> out, HealthLog log, boolean imperial) {
        HealthLog.Stat run = log.pooled(HealthCollector.COOLANT_RUN, 0, RECENT);
        HealthLog.Stat warm = log.pooled(HealthCollector.COOLANT_WARM, 0, RECENT);
        if (run.n < ENOUGH) {
            out.add(new Finding("cooling", LEARNING, "Cooling system",
                    learning(run, "a drive or two"), ""));
            return;
        }
        int hotDays = log.daysAtOrAbove(HealthCollector.COOLANT_RUN, 108, 0, RECENT);
        String peak = "Highest coolant temperature lately: " + temp(run.max, imperial) + ".";
        if (run.max >= 113 || hotDays >= 2) {
            out.add(new Finding("cooling.hot", run.max >= 113 ? ACT : WATCH,
                    "Engine is running hot",
                    peak + " It passed " + temp(108, imperial) + " on " + hotDays
                            + (hotDays == 1 ? " day." : " days."),
                    "Check the coolant level in the overflow tank with the engine cold. "
                            + "If it is low, there is a leak to find. If it is full, the "
                            + "radiator fan, thermostat or a blocked radiator are the usual "
                            + "suspects. Do not keep driving an engine that is "
                            + "overheating."));
            return;
        }
        if (warm.n >= ENOUGH && warm.mean() < 78) {
            out.add(new Finding("cooling.cold", WATCH, "Engine is not reaching full "
                    + "temperature",
                    "After 15 minutes of running, coolant averages only "
                            + temp(warm.mean(), imperial) + " (normal is "
                            + temp(82, imperial) + " or more).",
                    "The usual cause is a thermostat stuck open. It is not urgent, but an "
                            + "engine that runs cool uses more fuel, wears faster and gives "
                            + "weak cabin heat, and it tends to end in code P0128."));
            return;
        }
        HealthLog.Stat old = log.pooled(HealthCollector.COOLANT_WARM, RECENT, BASELINE);
        if (warm.n >= ENOUGH && old.n >= ENOUGH && warm.mean() - old.mean() >= 5) {
            out.add(new Finding("cooling.trend", NOTE, "Engine is running warmer than "
                    + "it used to",
                    "Warmed-up coolant averages " + temp(warm.mean(), imperial) + ", up from "
                            + temp(old.mean(), imperial) + " in earlier weeks.",
                    "Hotter weather explains some of this. If the weather has not changed, "
                            + "check the coolant level and that the front of the radiator "
                            + "is not blocked with leaves or debris."));
            return;
        }
        out.add(new Finding("cooling", OK, "Cooling system",
                peak + (warm.n >= ENOUGH ? " Warmed up it averages "
                        + temp(warm.mean(), imperial) + "." : ""), ""));
    }

    // ---- charging and battery --------------------------------------------------------------

    private static void charging(List<Finding> out, HealthLog log) {
        HealthLog.Stat c = log.pooled(HealthCollector.CHARGE_V, 0, RECENT);
        if (c.n < ENOUGH) {
            out.add(new Finding("charging", LEARNING, "Charging system",
                    learning(c, "a few minutes with the engine running"), ""));
            return;
        }
        String numbers = "With the engine running the battery sees " + volts(c.mean())
                + " on average, " + volts(c.max) + " at most.";
        if (c.max > 15.2) {
            out.add(new Finding("charging.high", ACT, "Charging voltage is too high",
                    numbers,
                    "More than about 15 V cooks the battery and can damage electronics. "
                            + "The voltage regulator in the alternator is the usual cause. "
                            + "Have the charging system tested. (The adapter's voltmeter "
                            + "can be off by a few tenths, so confirm with a meter.)"));
        } else if (c.max < 13.3) {
            out.add(new Finding("charging.low", c.max < 12.9 ? ACT : WATCH,
                    "Battery is not being charged properly", numbers,
                    "A healthy system reaches at least 13.5 V at some point in a drive. "
                            + "Staying below that points at the alternator, its drive belt "
                            + "or a bad connection, and the battery will slowly run down. "
                            + "Most parts stores test charging for free."));
        } else {
            HealthLog.Stat gap = log.pooled(HealthCollector.ECU_GAP, 0, RECENT);
            if (gap.n >= ENOUGH && Math.abs(gap.mean()) >= 0.8) {
                out.add(new Finding("charging.gap", NOTE, "Voltage differs between the "
                        + "battery and the engine computer",
                        String.format(Locale.US, "The adapter reads %.1f V %s than the "
                                + "engine computer.", Math.abs(gap.mean()),
                                gap.mean() > 0 ? "higher" : "lower"),
                        "Often this is only the adapter's voltmeter being a little off. If "
                                + "you also notice dim lights or odd electrical behaviour, "
                                + "have the battery terminals and ground straps checked."));
            } else {
                out.add(new Finding("charging", OK, "Charging system", numbers, ""));
            }
        }
    }

    private static void battery(List<Finding> out, HealthLog log) {
        HealthLog.Stat rest = log.pooled(HealthCollector.REST_V, 0, RECENT);
        HealthLog.Stat crank = log.pooled(HealthCollector.CRANK_V, 0, RECENT);
        if (rest.n < 3) {
            out.add(new Finding("battery", LEARNING, "Battery condition",
                    "Has watched " + rest.n + " of the 3 engine starts it needs. Connect "
                            + "with the ignition on before starting the engine.", ""));
            return;
        }
        String numbers = "Over the last " + rest.n + " starts: " + volts(rest.mean())
                + " at rest, dipping to " + volts(crank.mean()) + " while cranking.";
        HealthLog.Stat oldRest = log.pooled(HealthCollector.REST_V, RECENT, BASELINE);
        HealthLog.Stat oldCrank = log.pooled(HealthCollector.CRANK_V, RECENT, BASELINE);
        boolean weakCrank = crank.n >= 3 && crank.mean() < 9.6;
        boolean lowRest = rest.mean() < 12.2;
        if (weakCrank || lowRest) {
            out.add(new Finding("battery.weak", crank.mean() < 9.0 || rest.mean() < 12.0
                    ? ACT : WATCH, "Battery is getting weak", numbers,
                    (lowRest ? "It is sitting below 12.2 V, which is under half charge. "
                            : "")
                            + (weakCrank ? "It sags below 9.6 V when the starter turns, the "
                            + "level battery testers treat as failing. " : "")
                            + "Expect slow starts, then a no-start, most likely on a cold "
                            + "morning. Have it load-tested (free at most parts stores) "
                            + "and plan on replacing it. Lots of short trips can also "
                            + "leave a good battery undercharged."));
        } else if (oldRest.n >= 3 && (oldRest.mean() - rest.mean() >= 0.25
                || (oldCrank.n >= 3 && crank.n >= 3 && oldCrank.mean() - crank.mean() >= 0.5))) {
            out.add(new Finding("battery.trend", NOTE, "Battery is slowly weakening",
                    numbers + " Earlier weeks: " + volts(oldRest.mean()) + " at rest, "
                            + volts(oldCrank.mean()) + " while cranking.",
                    "Still fine, but heading down. Colder weather lowers these numbers on "
                            + "its own, so judge it over a few weeks. If it keeps falling, "
                            + "get it tested before winter."));
        } else {
            out.add(new Finding("battery", OK, "Battery condition", numbers, ""));
        }
    }

    // ---- oil -------------------------------------------------------------------------------

    private static void oil(List<Finding> out, HealthLog log, boolean imperial) {
        HealthLog.Stat o = log.pooled(HealthCollector.OIL_RUN, 0, RECENT);
        if (o.n < ENOUGH) {
            return; // most Toyotas do not report oil temperature; say nothing
        }
        if (o.max >= 130) {
            out.add(new Finding("oil.hot", WATCH, "Oil has been getting very hot",
                    "Highest oil temperature lately: " + temp(o.max, imperial) + ".",
                    "Oil breaks down faster above about " + temp(125, imperial)
                            + ". If this was hard driving or a long climb, consider "
                            + "changing the oil a little early. If it happens in ordinary "
                            + "driving, check the oil level."));
        } else {
            out.add(new Finding("oil", OK, "Oil temperature",
                    "Highest lately: " + temp(o.max, imperial) + ".", ""));
        }
    }

    // ---- demo ------------------------------------------------------------------------------

    /** A made-up history with a few problems in it, so the screen can be tried in demo mode. */
    public static HealthLog demoLog() {
        HealthLog log = new HealthLog();
        for (int d = 0; d < 40; d++) {
            String day = String.format(Locale.US, "2026-%02d-%02d", d < 20 ? 1 : 2, d % 20 + 1);
            boolean recent = d >= 26;
            for (int i = 0; i < 12; i++) {
                log.add(day, HealthCollector.LTFT_IDLE, recent ? 12.5 : 3.0);
                log.add(day, HealthCollector.STFT_IDLE, recent ? 1.5 : 0.5);
                log.add(day, HealthCollector.LTFT_CRUISE, recent ? 3.5 : 2.0);
                log.add(day, HealthCollector.STFT_CRUISE, 0.5);
                log.add(day, HealthCollector.MAP_IDLE, recent ? 48 : 33);
                log.add(day, HealthCollector.MAF_IDLE, 2.9);
                log.add(day, HealthCollector.COOLANT_RUN, 88 + i % 5);
                log.add(day, HealthCollector.COOLANT_WARM, 90 + i % 3);
                log.add(day, HealthCollector.CHARGE_V, 13.9 + (i % 4) * 0.1);
                for (int k = 0; k < 6; k++) {
                    log.add(day, HealthCollector.IDLE_JITTER, 12 + k);
                }
            }
            log.add(day, HealthCollector.REST_V, recent ? 12.25 : 12.6);
            log.add(day, HealthCollector.CRANK_V, recent ? 9.9 : 10.6);
        }
        return log;
    }

    /** The example scan that goes with the demo history. */
    public static DiagReport demoReport() {
        DiagReport r = new DiagReport();
        r.applyStatus(new int[] {0x00, 0x07, 0x65, 0x00});
        r.pending.add("P0171");
        r.when = System.currentTimeMillis();
        return r;
    }
}
