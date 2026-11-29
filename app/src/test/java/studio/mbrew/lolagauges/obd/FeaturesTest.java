package studio.mbrew.lolagauges.obd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Trouble-code decoding, performance timers and battery health. */
public class FeaturesTest {

    // ---- trouble codes ----

    @Test
    public void codeBytesDecode() {
        assertEquals("P0171", Dtc.code(0x01, 0x71));
        assertEquals("P0420", Dtc.code(0x04, 0x20));
        assertEquals("C0035", Dtc.code(0x40, 0x35));
        assertEquals("B1234", Dtc.code(0x92, 0x34));
        assertEquals("U0100", Dtc.code(0xC1, 0x00));
        assertEquals("P2A00", Dtc.code(0x2A, 0x00));
    }

    @Test
    public void repliesInEveryFormatGiveTheSameCodes() {
        List<String> two = Arrays.asList("P0143", "P0196");
        // Headers on, one frame.
        assertEquals(two, Dtc.parse(Collections.singletonList("7E8 06 43 02 01 43 01 96"), 0x43));
        assertEquals(two, Dtc.parse(Collections.singletonList("7E8064302014301960000"), 0x43));
        // Headers off, one frame.
        assertEquals(two, Dtc.parse(Collections.singletonList("43 02 01 43 01 96"), 0x43));
        // Older (non-CAN) cars: no count byte, three codes per line, zero padded.
        assertEquals(two, Dtc.parse(Collections.singletonList("43 01 43 01 96 00 00"), 0x43));
    }

    @Test
    public void longRepliesArePiecedTogetherPerComputer() {
        // Engine computer: 5 codes over three frames. Transmission computer: one code, and
        // its frame arrives in between the engine's.
        List<String> lines = Arrays.asList(
                "7E8 10 0C 43 05 01 71 03 00",
                "7E9 04 43 01 07 00",
                "7E8 21 04 20 04 55 01 28 00",
                "7E8 22 00 00 00 00 00 00 00");
        assertEquals(Arrays.asList("P0700", "P0171", "P0300", "P0420", "P0455", "P0128"),
                Dtc.parse(lines, 0x43));
        // Same engine reply with headers off (adapter's numbered-line format).
        List<String> plain = Arrays.asList("00C", "0: 43 05 01 71 03 00", "1: 04 20 04 55 01 28 00");
        assertEquals(Arrays.asList("P0171", "P0300", "P0420", "P0455", "P0128"),
                Dtc.parse(plain, 0x43));
    }

    @Test
    public void noCodesMeansAnEmptyList() {
        assertTrue(Dtc.parse(Collections.singletonList("7E8 02 43 00"), 0x43).isEmpty());
        assertTrue(Dtc.parse(Collections.singletonList("4300"), 0x43).isEmpty());
        assertTrue(Dtc.parse(Collections.singletonList("NO DATA"), 0x43).isEmpty());
        assertTrue(Dtc.parse(Collections.<String>emptyList(), 0x43).isEmpty());
        // A reply to a different question is ignored.
        assertTrue(Dtc.parse(Collections.singletonList("7E8 06 47 02 01 43 01 96"), 0x43).isEmpty());
        assertEquals(2, Dtc.parse(Collections.singletonList("7E8 06 47 02 01 43 01 96"), 0x47).size());
    }

    @Test
    public void meaningsAreGiven() {
        assertEquals("Fuel mixture too lean (bank 1)", Dtc.describe("P0171"));
        assertTrue(Dtc.describe("P0999").startsWith("Transmission"));
        assertTrue(Dtc.describe("P1604").contains("Toyota-specific"));
        assertTrue(Dtc.describe("C1201").startsWith("Chassis"));
        assertTrue(Dtc.describe("U0299").startsWith("Communication"));
    }

    @Test
    public void statusBytesGiveLightAndReadiness() {
        DiagReport r = new DiagReport();
        // Light on, 3 codes; misfire/fuel/components supported and ready;
        // catalyst + evap + O2 + O2 heater supported, evap not finished.
        r.applyStatus(new int[] {0x83, 0x07, 0x65, 0x04});
        assertTrue(r.statusKnown);
        assertTrue(r.checkEngineOn);
        assertEquals(3, r.reportedCount);
        assertEquals(7, r.monitors.size());
        for (DiagReport.Monitor m : r.monitors) {
            assertEquals(m.name, !m.name.equals("Evaporative system"), m.ready);
        }
        DiagReport off = new DiagReport();
        off.applyStatus(new int[] {0x00, 0x07, 0x65, 0x00});
        assertFalse(off.checkEngineOn);
        assertEquals(0, off.reportedCount);
    }

    @Test
    public void aFullScanOnlyUsesReadOnlyRequests() throws Exception {
        final java.util.List<String> sent = new java.util.ArrayList<>();
        final ByteQueue in = new ByteQueue();
        java.io.OutputStream adapter = new java.io.OutputStream() {
            private final StringBuilder cmd = new StringBuilder();

            @Override
            public void write(int b) {
                if (b != '\r') {
                    cmd.append((char) b);
                    return;
                }
                String q = cmd.toString();
                cmd.setLength(0);
                sent.add(q);
                String reply;
                switch (q) {
                    case "0101": reply = "41018107E500"; break;
                    case "03": reply = "7E8064302017104 20".replace(" ", ""); break;
                    case "07": reply = "7E8044701030 0".replace(" ", ""); break;
                    case "0A": reply = "7E8024A00"; break;
                    default: reply = "OK";
                }
                in.push((reply + "\r\r>").getBytes());
            }
        };
        ElmSession elm = new ElmSession(in, new GuardedOutput(adapter));
        DiagReport r = elm.readDiagnostics();
        assertTrue(r.checkEngineOn);
        assertEquals(Arrays.asList("P0171", "P0420"), r.stored);
        assertEquals(Collections.singletonList("P0300"), r.pending);
        assertTrue(r.permanent.isEmpty());
        assertEquals(Arrays.asList("0101", "ATH1", "03", "07", "0A", "ATH0"), sent);
        for (String cmd : sent) {
            assertTrue(cmd, CommandGuard.isAllowed(cmd));
        }
    }

    // ---- performance timers ----

    /** Drives a tracker with constant acceleration (m/s^2) sampled every stepMs. */
    private static void accelerate(PerfTracker p, long[] clock, double fromMs, double a,
            double seconds, int stepMs) {
        for (long t = stepMs; t <= seconds * 1000; t += stepMs) {
            clock[0] += stepMs;
            p.onSpeed(clock[0], Math.max(0, (fromMs + a * t / 1000.0) * 3.6));
        }
    }

    @Test
    public void standingStartTimesMatchPhysics() {
        PerfTracker p = new PerfTracker();
        long[] clock = {10_000};
        for (int i = 0; i < 20; i++) { // sitting still for 2 s
            clock[0] += 100;
            p.onSpeed(clock[0], 0);
        }
        assertTrue(p.isArmed());
        accelerate(p, clock, 0, 3.0, 17.0, 100);
        PerfTracker.Run run = p.lastRun();
        assertNotNull(run);
        // v = a t: 30 mph (13.41 m/s) at 4.47 s, 60 mph (26.82 m/s) at 8.94 s.
        assertEquals(4.47, run.to30, 0.08);
        assertEquals(8.94, run.to60, 0.08);
        assertEquals(9.26, run.to100, 0.08);
        // d = a t^2 / 2: 201.168 m at 11.58 s, 402.336 m at 16.38 s, at 49.1 m/s (176.9 km/h).
        assertEquals(11.58, run.eighth, 0.08);
        assertEquals(16.38, run.quarter, 0.08);
        assertEquals(176.9, run.trapKmh, 1.0);
        assertEquals(run.to60, p.best60(), 1e-9);
        assertFalse(p.isTiming());
    }

    @Test
    public void liftingOffEndsTheRunAndKeepsWhatWasReached() {
        PerfTracker p = new PerfTracker();
        long[] clock = {0};
        for (int i = 0; i < 10; i++) {
            clock[0] += 100;
            p.onSpeed(clock[0], 0);
        }
        accelerate(p, clock, 0, 3.0, 6.0, 100);     // reaches 18 m/s = 64.8 km/h (past 30 mph)
        accelerate(p, clock, 18.0, -3.0, 2.0, 100); // lifts
        PerfTracker.Run run = p.lastRun();
        assertNotNull(run);
        assertEquals(4.47, run.to30, 0.08);
        assertTrue(Double.isNaN(run.to60));
        assertTrue(Double.isNaN(run.quarter));
        assertTrue(Double.isNaN(p.best60()));
    }

    @Test
    public void rollingStartsAndCreepingAreNotTimed() {
        PerfTracker p = new PerfTracker();
        long[] clock = {0};
        p.onSpeed(clock[0] += 100, 40); // already moving when the app connects
        accelerate(p, clock, 11.1, 3.0, 8.0, 100);
        assertNull(p.lastRun());
        // A gap in the data (connection hiccup) must not produce a bogus time.
        PerfTracker q = new PerfTracker();
        q.onSpeed(1000, 0);
        q.onSpeed(2000, 0);
        q.onSpeed(9000, 120);
        q.onSpeed(9100, 121);
        assertNull(q.lastRun());
        assertFalse(q.isTiming());
    }

    @Test
    public void brakingFromSixtyIsTimed() {
        PerfTracker p = new PerfTracker();
        long[] clock = {0};
        p.onSpeed(clock[0] += 100, 108); // 30 m/s
        accelerate(p, clock, 30.0, -8.0, 3.75, 50);
        p.onSpeed(clock[0] += 50, 0);
        // From 26.82 m/s at 8 m/s^2: 3.35 s and 44.96 m.
        assertEquals(3.35, p.lastBrakeTime(), 0.08);
        assertEquals(44.96, p.lastBrakeDistance(), 1.5);
        assertEquals(p.lastBrakeTime(), p.bestBrake(), 1e-9);
    }

    // ---- battery ----

    @Test
    public void batteryStartSequenceIsCaptured() {
        BatteryHealth b = new BatteryHealth();
        long t = 0;
        for (int i = 0; i < 20; i++) { // ignition on, engine off, 12.5 V
            b.update(t += 500, 12.5, 0);
        }
        b.update(t += 300, 10.9, 0);   // starter engaged, engine speed not registering yet
        b.update(t += 300, 10.4, 0);
        b.update(t += 300, 10.2, 250); // cranking
        b.update(t += 300, 11.8, 600);
        for (int i = 0; i < 80; i++) { // running
            b.update(t += 500, 14.1 + (i == 50 ? 0.2 : 0), 800);
        }
        assertEquals(12.5, b.resting, 0.01);
        assertEquals(10.2, b.crankMin, 0.01);
        assertEquals(14.3, b.chargeMax, 0.01);
        assertEquals(14.1, b.chargeNow, 0.01);
        assertEquals("Good", BatteryHealth.restingVerdict(b.resting));
        assertEquals("Strong", BatteryHealth.crankVerdict(b.crankMin));
        assertEquals("Charging normally", BatteryHealth.chargeVerdict(b.chargeMax));
        assertTrue(BatteryHealth.crankVerdict(9.0).startsWith("Weak"));
        assertTrue(BatteryHealth.restingVerdict(11.9).startsWith("Low"));
    }

    @Test
    public void odometerReadingDecodes() {
        Gauge odo = Gauge.byKey(Gauge.KEY_ODOMETER);
        // 0x0001E240 = 123456 -> 12345.6 km
        assertEquals(12345.6, odo.decode(new int[] {0x00, 0x01, 0xE2, 0x40}), 1e-6);
        assertEquals("7671", odo.format(12345.6, true));
        assertEquals("mi", odo.displayUnit(true));
        assertTrue(CommandGuard.isAllowed(odo.command()));
    }
}
