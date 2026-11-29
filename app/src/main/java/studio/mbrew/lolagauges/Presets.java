package studio.mbrew.lolagauges;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import studio.mbrew.lolagauges.obd.Gauge;

/**
 * Premade layouts. Each spot lists the gauge it would like plus fallbacks, and takes the first
 * one this car actually reports, so a preset never leaves a hole for a missing reading.
 */
public final class Presets {

    public static final String[] NAMES = {
            "Automatic grid", "Driver", "Minimal", "Engine health", "Bars"};
    public static final String[] DESCRIPTIONS = {
            "Even grid that fills the screen",
            "Big speed and RPM, key readings at the side",
            "Three large numbers: speed, RPM, coolant",
            "Temperatures, voltages and fuel trims",
            "Eight compact bars"};

    private static final int RING = GaugeRenderer.STYLE_RING;
    private static final int SEG = GaugeRenderer.STYLE_SEGMENTS;
    private static final int BAR = GaugeRenderer.STYLE_BAR;
    private static final int NUM = GaugeRenderer.STYLE_NUMBER;

    /** Used when none of a spot's preferred gauges exist on this car. */
    private static final String[] SPARE = {"0F", "42", "0B", "0E", "10", "33", "1F", "46"};

    private final Predicate<Gauge> supported;
    private final int color;
    private final float aspect;
    private final List<DashItem> out = new ArrayList<>();
    private final Set<String> used = new HashSet<>();

    private Presets(Predicate<Gauge> supported, int color, float aspect) {
        this.supported = supported;
        this.color = color;
        this.aspect = aspect;
    }

    /**
     * Builds a preset, or returns null for "Automatic grid" (which is the unsaved default).
     *
     * @param supported which gauges this car can provide
     * @param aspect    screen width / screen height, so dials come out truly square
     */
    public static List<DashItem> build(int which, boolean land, Predicate<Gauge> supported,
            int color, float aspect) {
        Presets p = new Presets(supported, color, aspect);
        switch (which) {
            case 1:
                p.driver(land);
                break;
            case 2:
                p.minimal(land);
                break;
            case 3:
                p.engine(land);
                break;
            case 4:
                p.bars(land);
                break;
            default:
                return null;
        }
        return p.out;
    }

    private void add(float x, float y, float w, float h, int style, String... wanted) {
        String key = pick(wanted);
        if (key == null) {
            key = pick(SPARE);
        }
        if (key != null) {
            used.add(key);
            DashItem item = new DashItem(key, x, y, w, h, style, color);
            if (style == RING || style == SEG) {
                Layouts.makeSquare(item, aspect);
            } else {
                item.square = false;
            }
            out.add(item);
        }
    }

    private String pick(String[] keys) {
        for (String key : keys) {
            Gauge g = Gauge.byKey(key);
            if (g != null && !used.contains(key) && supported.test(g)) {
                return key;
            }
        }
        return null;
    }

    private void driver(boolean land) {
        if (land) {
            add(0.02f, 0.08f, 0.30f, 0.84f, SEG, "0C", "04");
            add(0.34f, 0.03f, 0.32f, 0.74f, RING, "0D");
            add(0.34f, 0.80f, 0.155f, 0.17f, NUM, Gauge.KEY_MPG, "5E", "11");
            add(0.505f, 0.80f, 0.155f, 0.17f, NUM, "04", "11");
            add(0.69f, 0.05f, 0.29f, 0.28f, BAR, "05");
            add(0.69f, 0.36f, 0.29f, 0.28f, BAR, Gauge.KEY_BATTERY);
            add(0.69f, 0.67f, 0.29f, 0.28f, BAR, "2F", "42");
        } else {
            add(0.08f, 0.03f, 0.84f, 0.36f, RING, "0D");
            add(0.05f, 0.41f, 0.90f, 0.12f, BAR, "0C");
            add(0.03f, 0.55f, 0.46f, 0.21f, RING, "05");
            add(0.51f, 0.55f, 0.46f, 0.21f, RING, Gauge.KEY_BATTERY);
            add(0.03f, 0.77f, 0.46f, 0.21f, RING, "2F", "42");
            add(0.51f, 0.77f, 0.46f, 0.21f, RING, Gauge.KEY_MPG, "04", "11");
        }
    }

    private void minimal(boolean land) {
        String[][] slots = {{"0D"}, {"0C"}, {"05", Gauge.KEY_BATTERY}};
        for (int i = 0; i < 3; i++) {
            if (land) {
                add(0.02f + 0.325f * i, 0.15f, 0.31f, 0.70f, NUM, slots[i]);
            } else {
                add(0.05f, 0.04f + 0.315f * i, 0.90f, 0.29f, NUM, slots[i]);
            }
        }
    }

    private void engine(boolean land) {
        String[][] rings = {{"05"}, {"5C", "0F"}, {Gauge.KEY_BATTERY}, {"42", "46"}};
        String[][] bars = {{"06", "04"}, {"07", "11"}, {"04", "0B"}, {"5E", "10", "0E"}};
        for (int i = 0; i < 4; i++) {
            if (land) {
                add(0.01f + 0.2475f * i, 0.03f, 0.2375f, 0.55f, RING, rings[i]);
                add(0.01f + 0.2475f * i, 0.62f, 0.2375f, 0.34f, BAR, bars[i]);
            } else {
                add(0.03f + 0.48f * (i % 2), 0.02f + 0.25f * (i / 2), 0.46f, 0.24f, RING,
                        rings[i]);
                add(0.05f, 0.54f + 0.115f * i, 0.90f, 0.105f, BAR, bars[i]);
            }
        }
    }

    private void bars(boolean land) {
        String[][] slots = {{"0D"}, {"0C"}, {"05"}, {Gauge.KEY_BATTERY}, {"2F"}, {"04"},
                {"11"}, {Gauge.KEY_MPG}};
        for (int i = 0; i < slots.length; i++) {
            if (land) {
                add(0.02f + 0.49f * (i % 2), 0.02f + 0.245f * (i / 2), 0.47f, 0.225f, BAR,
                        slots[i]);
            } else {
                add(0.05f, 0.01f + 0.123f * i, 0.90f, 0.113f, BAR, slots[i]);
            }
        }
    }
}
