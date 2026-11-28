package studio.mbrew.lolagauges;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import studio.mbrew.lolagauges.obd.Gauge;

/** One gauge tile on the phone screen. */
public final class GaugeView extends View {

    private final GaugeRenderer renderer = new GaugeRenderer();
    private final Paint tile = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Gauge gauge;
    private double value = Double.NaN;
    private boolean imperial;

    public GaugeView(Context context, Gauge gauge) {
        super(context);
        this.gauge = gauge;
        tile.setColor(GaugeRenderer.COLOR_TILE);
    }

    public Gauge gauge() {
        return gauge;
    }

    public void update(double metric, boolean imperial) {
        boolean same = (Double.isNaN(metric) && Double.isNaN(value)) || metric == value;
        if (same && imperial == this.imperial) {
            return;
        }
        this.value = metric;
        this.imperial = imperial;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float r = Math.min(w, h) * 0.10f;
        canvas.drawRoundRect(0, 0, w, h, r, r, tile);
        renderer.draw(canvas, w, h, gauge, value, imperial, true);
    }
}
