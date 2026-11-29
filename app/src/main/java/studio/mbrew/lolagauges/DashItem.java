package studio.mbrew.lolagauges;

import studio.mbrew.lolagauges.obd.Gauge;

/** One gauge placed on the dashboard. Position and size are fractions of the screen (0..1). */
public final class DashItem {

    public final String key;
    public final Gauge gauge;
    public float x;
    public float y;
    public float w;
    public float h;
    public int style;
    public int color;
    /** Resizing keeps the gauge a true square on screen unless this is switched off. */
    public boolean square = true;

    public DashItem(String key, float x, float y, float w, float h, int style, int color) {
        this.key = key;
        this.gauge = Gauge.byKey(key);
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
        this.style = style;
        this.color = color;
    }

    public DashItem copy() {
        DashItem c = new DashItem(key, x, y, w, h, style, color);
        c.square = square;
        return c;
    }
}
