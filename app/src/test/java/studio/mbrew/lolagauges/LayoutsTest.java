package studio.mbrew.lolagauges;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import studio.mbrew.lolagauges.obd.Gauge;

/** Layout maths: dials really are square on screen, and nothing leaves the screen. */
public class LayoutsTest {

    private static final float[] ASPECTS = {2340f / 1080f, 1080f / 2340f, 16f / 9f, 1f};

    private static void assertOnScreen(DashItem i) {
        assertTrue(i.key + " left", i.x >= -1e-4f);
        assertTrue(i.key + " top", i.y >= -1e-4f);
        assertTrue(i.key + " right", i.x + i.w <= 1.0001f);
        assertTrue(i.key + " bottom", i.y + i.h <= 1.0001f);
        assertTrue(i.key + " has size", i.w > 0.02f && i.h > 0.02f);
    }

    private static void assertSquare(DashItem i, float aspect) {
        // width in pixels = w * W, height in pixels = h * H, and W = aspect * H
        assertEquals(i.key + " is square", i.w * aspect, i.h, 1e-4f);
    }

    @Test
    public void automaticGridIsSquareAndOnScreen() {
        for (float aspect : ASPECTS) {
            for (int n = 1; n <= 12; n++) {
                List<Gauge> gauges = new ArrayList<>(Gauge.ALL.subList(0, n));
                List<DashItem> items = Layouts.autoLayout(gauges, aspect >= 1f,
                        GaugeRenderer.STYLE_RING, 0xFFFF0000, aspect);
                assertEquals(n, items.size());
                for (DashItem i : items) {
                    assertOnScreen(i);
                    assertSquare(i, aspect);
                    assertTrue(i.square);
                }
            }
        }
    }

    @Test
    public void presetsFitTheScreenAndNeverRepeatAGauge() {
        for (float aspect : ASPECTS) {
            for (int which = 1; which < Presets.NAMES.length; which++) {
                List<DashItem> items = Presets.build(which, aspect >= 1f, g -> true, 0xFFFF0000,
                        aspect);
                assertFalse(Presets.NAMES[which], items.isEmpty());
                List<String> seen = new ArrayList<>();
                for (DashItem i : items) {
                    assertOnScreen(i);
                    assertFalse("repeated " + i.key, seen.contains(i.key));
                    seen.add(i.key);
                    if (i.style == GaugeRenderer.STYLE_RING
                            || i.style == GaugeRenderer.STYLE_SEGMENTS) {
                        assertSquare(i, aspect);
                    } else {
                        assertFalse(i.square);
                    }
                }
            }
        }
    }

    @Test
    public void presetsSwapInOtherGaugesWhenTheCarLacksSome() {
        // A car that reports almost nothing still gets a usable layout with no unsupported gauge.
        for (int which = 1; which < Presets.NAMES.length; which++) {
            List<DashItem> items = Presets.build(which, true,
                    g -> !g.isPid() || g.pid == 0x0C || g.pid == 0x0D || g.pid == 0x05,
                    0xFFFF0000, 2f);
            assertFalse(items.isEmpty());
            for (DashItem i : items) {
                assertTrue(i.key, !i.gauge.isPid() || i.gauge.pid == 0x0C || i.gauge.pid == 0x0D
                        || i.gauge.pid == 0x05);
            }
        }
    }

    @Test
    public void makeSquareKeepsTheCentre() {
        DashItem i = new DashItem("0C", 0.1f, 0.2f, 0.5f, 0.4f, GaugeRenderer.STYLE_RING, 0);
        float cx = i.x + i.w / 2f;
        float cy = i.y + i.h / 2f;
        Layouts.makeSquare(i, 2f);
        assertEquals(cx, i.x + i.w / 2f, 1e-5f);
        assertEquals(cy, i.y + i.h / 2f, 1e-5f);
        assertSquare(i, 2f);
    }
}
