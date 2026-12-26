package studio.mbrew.lolagauges.obd;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GaugeInfoTest {

    @Test
    public void everyGaugeHasAnExplanationInBothUnitSystems() {
        for (Gauge g : Gauge.ALL) {
            for (boolean imperial : new boolean[] {true, false}) {
                GaugeInfo info = GaugeInfo.get(g, imperial);
                assertTrue(g.label, info.what.length() > 20);
                assertTrue(g.label, info.normal.length() > 10);
                assertFalse(g.label + " fell through to the generic text",
                        info.what.startsWith("A live reading"));
                String all = info.what + info.normal + info.watch;
                assertFalse(g.label + ": " + all, all.contains("NaN") || all.contains("--"));
            }
        }
    }

    @Test
    public void rangesFollowTheChosenUnits() {
        Gauge coolant = Gauge.byKey("05");
        assertTrue(GaugeInfo.get(coolant, true).normal.contains("180\u2013219 \u00B0F"));
        assertTrue(GaugeInfo.get(coolant, false).normal.contains("82\u2013104 \u00B0C"));
        // A temperature difference must not be converted like a temperature.
        assertTrue(GaugeInfo.get(Gauge.byKey("0F"), true).normal.contains("10\u201325 \u00B0F above"));
        Gauge manifold = Gauge.byKey("0B");
        assertTrue(GaugeInfo.get(manifold, true).normal.contains("psi"));
        assertTrue(GaugeInfo.get(manifold, false).normal.contains("kPa"));
    }
}
