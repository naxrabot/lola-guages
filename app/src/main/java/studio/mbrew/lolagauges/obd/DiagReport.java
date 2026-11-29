package studio.mbrew.lolagauges.obd;

import java.util.ArrayList;
import java.util.List;

/** The result of one trouble-code scan. */
public final class DiagReport {

    /** One emissions self-test ("monitor") and whether it has finished since the last reset. */
    public static final class Monitor {
        public final String name;
        public final boolean ready;

        Monitor(String name, boolean ready) {
            this.name = name;
            this.ready = ready;
        }
    }

    /** Whether the car answered the status question at all. */
    public boolean statusKnown;
    public boolean checkEngineOn;
    /** How many codes the car says are stored (from the status reading). */
    public int reportedCount;
    public List<String> stored = new ArrayList<>();
    public List<String> pending = new ArrayList<>();
    public List<String> permanent = new ArrayList<>();
    public List<Monitor> monitors = new ArrayList<>();
    /** Clock time of the scan, System.currentTimeMillis(). */
    public long when;
    /** Set if the scan could not be completed. */
    public String error;

    public int totalCodes() {
        return stored.size() + pending.size() + permanent.size();
    }

    private static final String[] CONTINUOUS = {"Misfire", "Fuel system", "Components"};
    private static final String[] SPARK = {"Catalytic converter", "Heated catalyst",
            "Evaporative system", "Secondary air", "A/C refrigerant", "Oxygen sensor",
            "Oxygen sensor heater", "EGR / valve timing"};
    private static final String[] DIESEL = {"NMHC catalyst", "NOx aftertreatment", null,
            "Boost pressure", null, "Exhaust gas sensor", "Particulate filter",
            "EGR / valve timing"};

    /** Fills in the check-engine light state and readiness from the four bytes of PID 01. */
    void applyStatus(int[] d) {
        if (d == null || d.length < 4) {
            return;
        }
        statusKnown = true;
        checkEngineOn |= (d[0] & 0x80) != 0;
        reportedCount = Math.max(reportedCount, d[0] & 0x7F);
        if (!monitors.isEmpty()) {
            return; // readiness comes from the first (engine) computer
        }
        for (int i = 0; i < 3; i++) {
            if ((d[1] & (1 << i)) != 0) {
                monitors.add(new Monitor(CONTINUOUS[i], (d[1] & (1 << (i + 4))) == 0));
            }
        }
        String[] names = (d[1] & 0x08) != 0 ? DIESEL : SPARK;
        for (int i = 0; i < 8; i++) {
            if (names[i] != null && (d[2] & (1 << i)) != 0) {
                monitors.add(new Monitor(names[i], (d[3] & (1 << i)) == 0));
            }
        }
    }
}
