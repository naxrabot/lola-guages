package studio.mbrew.lolagauges.obd;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Checks that raw adapter replies turn into the right numbers. */
public class DecodeTest {

    @Test
    public void repliesAreParsedInEveryAdapterStyle() {
        int[] want = {0x1A, 0xF8};
        assertArrayEquals(want, ElmSession.payload("410C1AF8", 0x0C));            // clean
        assertArrayEquals(want, ElmSession.payload("41 0C 1A F8", 0x0C));         // spaces left on
        assertArrayEquals(want, ElmSession.payload("7E8 04 41 0C 1A F8", 0x0C));  // headers left on
        assertArrayEquals(want, ElmSession.payload("18DAF110 04 41 0C 1A F8", 0x0C));
        assertNull(ElmSession.payload("NO DATA", 0x0C));
        assertNull(ElmSession.payload("UNABLE TO CONNECT", 0x0C));
        assertNull(ElmSession.payload("STOPPED", 0x0C));
        assertNull(ElmSession.payload("?", 0x0C));
        assertNull("answer to a different reading", ElmSession.payload("410D3C", 0x0C));
        assertNull(ElmSession.payload("", 0x0C));
    }

    @Test
    public void valuesMatchTheObdFormulas() {
        assertEquals(1726.0, Gauge.byKey("0C").decode(new int[] {0x1A, 0xF8}), 1e-9);
        assertEquals(60.0, Gauge.byKey("0D").decode(new int[] {0x3C}), 1e-9);
        assertEquals(83.0, Gauge.byKey("05").decode(new int[] {0x7B}), 1e-9);
        assertEquals(-40.0, Gauge.byKey("05").decode(new int[] {0x00}), 1e-9);
        assertEquals(100.0, Gauge.byKey("04").decode(new int[] {0xFF}), 1e-9);
        assertEquals(14.0, Gauge.byKey("42").decode(new int[] {0x36, 0xB0}), 1e-9);
        assertEquals(10.0, Gauge.byKey("10").decode(new int[] {0x03, 0xE8}), 1e-9);
        assertEquals(0.0, Gauge.byKey("06").decode(new int[] {0x80}), 1e-9);
        assertEquals(-100.0, Gauge.byKey("06").decode(new int[] {0x00}), 1e-9);
        assertEquals(10.0, Gauge.byKey("0E").decode(new int[] {0x94}), 1e-9);
        // Too few bytes must not produce a number.
        assertTrue(Double.isNaN(Gauge.byKey("0C").decode(new int[] {0x1A})));
        assertTrue(Double.isNaN(Gauge.byKey("0C").decode(null)));
    }

    @Test
    public void unitsAndWarnings() {
        Gauge coolant = Gauge.byKey("05");
        assertEquals("181", coolant.format(83, true));
        assertEquals("83", coolant.format(83, false));
        assertEquals("--", coolant.format(Double.NaN, true));
        assertTrue(coolant.isWarning(110));
        assertFalse(coolant.isWarning(90));
        assertFalse(coolant.isWarning(Double.NaN));
        Gauge battery = Gauge.byKey(Gauge.KEY_BATTERY);
        assertTrue(battery.isWarning(11.5));
        assertFalse(battery.isWarning(14.2));
        assertEquals(0f, coolant.fraction(-10), 1e-6);
        assertEquals(1f, coolant.fraction(500), 1e-6);
    }

    @Test
    public void economyIsSaneAtTheEdges() {
        Gauge mpg = Gauge.byKey(Gauge.KEY_MPG);
        // 60 mph at 10 g/s of air is about 68.6 mpg.
        assertEquals(68.6, mpg.toDisplay(Gauge.economyKmPerL(96.56, 10), true), 0.1);
        assertEquals(0.0, Gauge.economyKmPerL(0, 3), 1e-9);                  // stopped, idling
        assertTrue(Double.isNaN(Gauge.economyKmPerL(50, 0)));                // no air flow reading
        assertTrue(Double.isNaN(Gauge.economyKmPerL(Double.NaN, 10)));
        assertEquals(99.9, mpg.toDisplay(Gauge.economyKmPerL(120, 0.5), true), 0.01); // capped
    }

    @Test
    public void voltageReplyParsing() {
        assertEquals(12.4, ElmSession.parseVoltage("12.4V"), 1e-9);
        assertEquals(14.1, ElmSession.parseVoltage("14.1 V"), 1e-9);
        assertTrue(Double.isNaN(ElmSession.parseVoltage("OK")));
        assertTrue(Double.isNaN(ElmSession.parseVoltage("?")));
        assertTrue(Double.isNaN(ElmSession.parseVoltage("")));
    }
}
