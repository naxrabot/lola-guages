package studio.mbrew.lolagauges.obd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** The Health check: right conclusions from the data, and no conclusions without enough of it. */
public class InsightsTest {

    private static String day(int n) {
        return String.format("2026-%02d-%02d", n / 28 + 1, n % 28 + 1);
    }

    /** A healthy car over a number of days. */
    private static HealthLog healthy(int days) {
        HealthLog log = new HealthLog();
        for (int d = 0; d < days; d++) {
            for (int i = 0; i < 20; i++) {
                log.add(day(d), HealthCollector.LTFT_IDLE, 2.0);
                log.add(day(d), HealthCollector.STFT_IDLE, -0.5);
                log.add(day(d), HealthCollector.LTFT_CRUISE, 1.0);
                log.add(day(d), HealthCollector.STFT_CRUISE, 0.5);
                log.add(day(d), HealthCollector.MAF_IDLE, 3.0);
                log.add(day(d), HealthCollector.MAP_IDLE, 32);
                log.add(day(d), HealthCollector.COOLANT_RUN, 90);
                log.add(day(d), HealthCollector.COOLANT_WARM, 91);
                log.add(day(d), HealthCollector.CHARGE_V, 14.1);
                log.add(day(d), HealthCollector.IDLE_JITTER, 10);
                log.add(day(d), HealthCollector.IDLE_JITTER, 14);
                log.add(day(d), HealthCollector.IDLE_JITTER, 12);
            }
            log.add(day(d), HealthCollector.REST_V, 12.6);
            log.add(day(d), HealthCollector.CRANK_V, 10.5);
        }
        return log;
    }

    private static void set(HealthLog log, int fromDay, int toDay, String metric, double v, int n) {
        // Overrides by building a fresh log is awkward; instead tests add extreme values on
        // separate metrics or use dedicated logs. This helper appends readings.
        for (int d = fromDay; d < toDay; d++) {
            for (int i = 0; i < n; i++) {
                log.add(day(d), metric, v);
            }
        }
    }

    private static DiagReport cleanScan() {
        DiagReport r = new DiagReport();
        r.applyStatus(new int[] {0, 7, 0x65, 0});
        r.when = 1;
        return r;
    }

    private static Insights.Finding find(List<Insights.Finding> all, String id) {
        for (Insights.Finding f : all) {
            if (f.id.equals(id)) {
                return f;
            }
        }
        return null;
    }

    @Test
    public void aHealthyCarGetsNoWarnings() {
        List<Insights.Finding> all = Insights.analyze(healthy(30), cleanScan(), true);
        assertEquals(Insights.OK, Insights.worst(all));
        for (String id : new String[] {"codes", "fuel", "idle", "cooling", "charging", "battery"}) {
            assertNotNull(id, find(all, id));
            assertEquals(id, Insights.OK, find(all, id).severity);
        }
    }

    @Test
    public void nothingIsClaimedWithoutEnoughData() {
        List<Insights.Finding> none = Insights.analyze(new HealthLog(), null, true);
        assertEquals(Insights.LEARNING, Insights.worst(none));
        // A handful of alarming readings is not enough to raise anything.
        HealthLog thin = new HealthLog();
        set(thin, 0, 1, HealthCollector.LTFT_IDLE, 22, 5);
        set(thin, 0, 1, HealthCollector.CHARGE_V, 12.1, 5);
        set(thin, 0, 1, HealthCollector.COOLANT_RUN, 95, 5);
        set(thin, 0, 1, HealthCollector.REST_V, 11.5, 2);
        assertEquals(Insights.LEARNING, Insights.worst(Insights.analyze(thin, null, true)));
    }

    @Test
    public void leanAtIdleOnlyLooksLikeAnAirLeak() {
        HealthLog log = new HealthLog();
        set(log, 0, 5, HealthCollector.LTFT_IDLE, 13, 20);
        set(log, 0, 5, HealthCollector.STFT_IDLE, 1, 20);
        set(log, 0, 5, HealthCollector.LTFT_CRUISE, 3, 20);
        set(log, 0, 5, HealthCollector.MAP_IDLE, 50, 20);
        Insights.Finding f = find(Insights.analyze(log, cleanScan(), true), "fuel.vacuum");
        assertNotNull(f);
        assertEquals(Insights.WATCH, f.severity);
        assertTrue(f.evidence, f.evidence.contains("+14.0 %"));
        assertTrue(f.evidence.contains("Intake pressure"));
    }

    @Test
    public void leanEverywhereAndRichAreToldApart() {
        HealthLog lean = new HealthLog();
        set(lean, 0, 5, HealthCollector.LTFT_IDLE, 19, 20);
        set(lean, 0, 5, HealthCollector.LTFT_CRUISE, 18, 20);
        set(lean, 0, 5, HealthCollector.MAF_IDLE, 1.4, 20);
        Insights.Finding f = find(Insights.analyze(lean, cleanScan(), true), "fuel.lean");
        assertNotNull(f);
        assertEquals(Insights.ACT, f.severity);
        assertTrue(f.evidence.contains("air flow sensor"));
        assertTrue(f.advice.contains("P0171"));

        HealthLog rich = new HealthLog();
        set(rich, 0, 5, HealthCollector.LTFT_IDLE, -12, 20);
        set(rich, 0, 5, HealthCollector.LTFT_CRUISE, -11, 20);
        Insights.Finding r = find(Insights.analyze(rich, cleanScan(), true), "fuel.rich");
        assertNotNull(r);
        assertEquals(Insights.WATCH, r.severity);
    }

    @Test
    public void aSlowDriftIsNoticedBeforeItIsAProblem() {
        HealthLog log = new HealthLog();
        set(log, 0, 30, HealthCollector.LTFT_IDLE, 1, 20);   // earlier weeks
        set(log, 30, 44, HealthCollector.LTFT_IDLE, 7.5, 20); // latest fortnight
        List<Insights.Finding> all = Insights.analyze(log, cleanScan(), true);
        Insights.Finding f = find(all, "fuel.drift");
        assertNotNull(f);
        assertEquals(Insights.NOTE, f.severity);
        assertTrue(f.title.contains("lean"));
        assertNull(find(all, "fuel.lean"));
    }

    @Test
    public void coolingProblemsBothWays() {
        HealthLog hot = healthy(10);
        set(hot, 8, 10, HealthCollector.COOLANT_RUN, 110, 3);
        Insights.Finding h = find(Insights.analyze(hot, cleanScan(), true), "cooling.hot");
        assertNotNull(h);
        assertEquals(Insights.WATCH, h.severity);
        assertTrue(h.evidence, h.evidence.contains("230 \u00B0F"));
        // One brief spike on one day is not enough.
        HealthLog once = healthy(10);
        set(once, 9, 10, HealthCollector.COOLANT_RUN, 109, 1);
        assertNull(find(Insights.analyze(once, cleanScan(), true), "cooling.hot"));

        HealthLog cold = new HealthLog();
        set(cold, 0, 5, HealthCollector.COOLANT_RUN, 70, 20);
        set(cold, 0, 5, HealthCollector.COOLANT_WARM, 71, 20);
        Insights.Finding c = find(Insights.analyze(cold, cleanScan(), false), "cooling.cold");
        assertNotNull(c);
        assertTrue(c.evidence.contains("71 \u00B0C"));
        assertTrue(c.advice.contains("thermostat"));
    }

    @Test
    public void chargingAndBattery() {
        HealthLog low = new HealthLog();
        set(low, 0, 3, HealthCollector.CHARGE_V, 12.6, 20);
        Insights.Finding l = find(Insights.analyze(low, cleanScan(), true), "charging.low");
        assertNotNull(l);
        assertEquals(Insights.ACT, l.severity);
        // Toyota's fuel-saving charging dips are fine as long as it reaches 13.5 V sometimes.
        HealthLog dips = new HealthLog();
        set(dips, 0, 3, HealthCollector.CHARGE_V, 12.7, 30);
        set(dips, 0, 3, HealthCollector.CHARGE_V, 14.0, 5);
        assertEquals(Insights.OK, find(Insights.analyze(dips, cleanScan(), true), "charging").severity);

        HealthLog weak = new HealthLog();
        set(weak, 0, 4, HealthCollector.REST_V, 12.3, 1);
        set(weak, 0, 4, HealthCollector.CRANK_V, 9.3, 1);
        Insights.Finding w = find(Insights.analyze(weak, cleanScan(), true), "battery.weak");
        assertNotNull(w);
        assertEquals(Insights.WATCH, w.severity);

        HealthLog fading = new HealthLog();
        set(fading, 0, 30, HealthCollector.REST_V, 12.7, 1);
        set(fading, 0, 30, HealthCollector.CRANK_V, 10.8, 1);
        set(fading, 30, 44, HealthCollector.REST_V, 12.4, 1);
        set(fading, 30, 44, HealthCollector.CRANK_V, 10.1, 1);
        assertEquals(Insights.NOTE,
                find(Insights.analyze(fading, cleanScan(), true), "battery.trend").severity);
    }

    @Test
    public void codesLeadTheList() {
        DiagReport r = cleanScan();
        r.pending.add("P0302");
        List<Insights.Finding> all = Insights.analyze(healthy(20), r, true);
        assertEquals("codes.pending", all.get(0).id);
        assertEquals(Insights.WATCH, all.get(0).severity);
        r.stored.add("P0420");
        all = Insights.analyze(healthy(20), r, true);
        assertEquals("codes.stored", all.get(0).id);
        assertEquals(Insights.ACT, Insights.worst(all));
    }

    @Test
    public void theDemoHistoryShowsSomething() {
        List<Insights.Finding> all = Insights.analyze(Insights.demoLog(), Insights.demoReport(), true);
        assertNotNull(find(all, "codes.pending"));
        assertNotNull(find(all, "fuel.vacuum"));
        assertNotNull(find(all, "battery.trend"));
    }

    @Test
    public void historySurvivesSavingAndIsCapped() {
        HealthLog log = healthy(130);
        assertEquals(HealthLog.MAX_DAYS, log.dayCount());
        HealthLog back = HealthLog.decode(log.encode());
        assertEquals(HealthLog.MAX_DAYS, back.dayCount());
        assertEquals(log.pooled(HealthCollector.LTFT_IDLE, 0, 14).mean(),
                back.pooled(HealthCollector.LTFT_IDLE, 0, 14).mean(), 1e-9);
        assertEquals(20 * 14, back.pooled(HealthCollector.COOLANT_RUN, 0, 14).n);
        assertEquals(0, HealthLog.decode("rubbish\n|x=1\n2026-01-01|bad\n").dayCount());
        assertEquals(0, HealthLog.decode(null).dayCount());
    }

    @Test
    public void readingsAreFiledUnderTheRightConditions() {
        HealthLog log = new HealthLog();
        BatteryHealth b = new BatteryHealth();
        HealthCollector c = new HealthCollector(log, b);
        String d = "2026-03-01";
        long t = 0;
        // Ignition on, engine off.
        for (int i = 0; i < 12; i++) {
            t += 500;
            b.update(t, 12.5, 0);
            c.onReading(t, d, "0C", 0);
            c.onReading(t, d, Gauge.KEY_BATTERY, 12.5);
        }
        // Start, then two minutes cold: nothing about fuel may be recorded yet.
        b.update(t += 300, 10.3, 300);
        for (int i = 0; i < 240; i++) {
            t += 500;
            b.update(t, 14.2, 750);
            c.onReading(t, d, "0C", 750 + (i % 2) * 10);
            c.onReading(t, d, "0D", 0);
            c.onReading(t, d, "05", 30 + i * 0.1);
            c.onReading(t, d, "07", 9.0);
            c.onReading(t, d, Gauge.KEY_BATTERY, 14.2);
        }
        assertEquals("cold engine: trims ignored", 0, log.pooled(HealthCollector.LTFT_IDLE, 0, 9).n);
        assertEquals(1, log.pooled(HealthCollector.REST_V, 0, 9).n);
        assertEquals(12.5, log.pooled(HealthCollector.REST_V, 0, 9).mean(), 1e-9);
        assertEquals(10.3, log.pooled(HealthCollector.CRANK_V, 0, 9).mean(), 1e-9);
        assertTrue(log.pooled(HealthCollector.CHARGE_V, 0, 9).n > 100);
        // Warm idle.
        for (int i = 0; i < 40; i++) {
            t += 500;
            c.onReading(t, d, "0C", 700 + (i % 2) * 10);
            c.onReading(t, d, "0D", 0);
            c.onReading(t, d, "05", 90);
            c.onReading(t, d, "07", 2.5);
            c.onReading(t, d, "10", 3.1);
        }
        assertEquals(40, log.pooled(HealthCollector.LTFT_IDLE, 0, 9).n);
        assertEquals(2.5, log.pooled(HealthCollector.LTFT_IDLE, 0, 9).mean(), 1e-9);
        assertEquals(10.0, log.pooled(HealthCollector.IDLE_JITTER, 0, 9).mean(), 1e-9);
        // Driving.
        for (int i = 0; i < 30; i++) {
            t += 500;
            c.onReading(t, d, "0C", 1800);
            c.onReading(t, d, "0D", 80);
            c.onReading(t, d, "07", 1.0);
            c.onReading(t, d, "10", 14);
        }
        assertEquals(30, log.pooled(HealthCollector.LTFT_CRUISE, 0, 9).n);
        assertEquals("air flow only counted at idle", 40, log.pooled(HealthCollector.MAF_IDLE, 0, 9).n);
        assertEquals("not yet 15 minutes", 0, log.pooled(HealthCollector.COOLANT_WARM, 0, 9).n);
    }

    @Test
    public void connectingWithTheEngineAlreadyRunningRecordsNoStart() {
        HealthLog log = new HealthLog();
        BatteryHealth b = new BatteryHealth();
        HealthCollector c = new HealthCollector(log, b);
        long t = 0;
        for (int i = 0; i < 100; i++) {
            t += 500;
            b.update(t, 14.1, 800);
            c.onReading(t, "2026-03-01", "0C", 800);
            c.onReading(t, "2026-03-01", Gauge.KEY_BATTERY, 14.1);
        }
        assertEquals(0, log.pooled(HealthCollector.CRANK_V, 0, 9).n);
        assertTrue(Double.isNaN(b.crankMin));
    }
}
