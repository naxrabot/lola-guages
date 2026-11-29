package studio.mbrew.lolagauges;

import java.util.ArrayList;
import java.util.List;

import studio.mbrew.lolagauges.obd.Gauge;

/** Layout maths that needs no Android classes: the automatic grid and square fitting. */
public final class Layouts {

    private Layouts() {
    }

    /**
     * Shrinks an item to the largest true square that fits its current box, keeping it
     * centred. Positions are fractions of the screen, so a square on screen needs the screen's
     * shape: aspect = screen width / screen height.
     */
    public static void makeSquare(DashItem item, float aspect) {
        float sidePx = Math.min(item.w * aspect, item.h); // in units of screen height
        float w = sidePx / aspect;
        float h = sidePx;
        item.x += (item.w - w) / 2f;
        item.y += (item.h - h) / 2f;
        item.w = w;
        item.h = h;
        item.square = true;
    }

    /** An even grid of square gauges that fills the whole screen. */
    public static List<DashItem> autoLayout(List<Gauge> gauges, boolean landscape, int style,
            int color, float aspect) {
        List<DashItem> out = new ArrayList<>();
        int n = gauges.size();
        if (n == 0) {
            return out;
        }
        int cols;
        if (landscape) {
            cols = n <= 3 ? n : (n + 1) / 2;
        } else {
            cols = n <= 3 ? 1 : 2;
        }
        int rows = (n + cols - 1) / cols;
        float cw = 1f / cols;
        float ch = 1f / rows;
        float m = 0.006f;
        for (int i = 0; i < n; i++) {
            DashItem item = new DashItem(gauges.get(i).key, (i % cols) * cw + m,
                    (i / cols) * ch + m, cw - 2 * m, ch - 2 * m, style, color);
            boolean round = style == GaugeRenderer.STYLE_RING
                    || style == GaugeRenderer.STYLE_SEGMENTS;
            if (round) {
                makeSquare(item, aspect);
            } else {
                item.square = false;
            }
            out.add(item);
        }
        return out;
    }
}
