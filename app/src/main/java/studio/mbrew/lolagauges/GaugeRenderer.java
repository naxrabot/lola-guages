package studio.mbrew.lolagauges;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import studio.mbrew.lolagauges.obd.Gauge;

/** Draws one gauge dial. Used by the phone tiles and to make the Android Auto images. */
public final class GaugeRenderer {

    public static final int COLOR_BG = 0xFF0B0D10;
    public static final int COLOR_TILE = 0xFF15191E;
    public static final int COLOR_TRACK = 0xFF2A313A;
    public static final int COLOR_ACCENT = 0xFFE5383B; // red, for Lola
    public static final int COLOR_OK = 0xFFE8ECF1;
    public static final int COLOR_WARN = 0xFFFFB703;
    public static final int COLOR_DIM = 0xFF8A94A3;

    private static final float START_ANGLE = 135f;
    private static final float SWEEP = 270f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();

    /**
     * @param showLabel draw the gauge name under the dial (the car screen shows it separately)
     */
    public void draw(Canvas canvas, float w, float h, Gauge g, double metric, boolean imperial,
            boolean showLabel) {
        float size = Math.min(w, h);
        float cx = w / 2f;
        float cy = h / 2f + (showLabel ? -size * 0.03f : size * 0.04f);
        float stroke = size * 0.085f;
        float radius = size * (showLabel ? 0.37f : 0.42f);
        boolean warn = g.isWarning(metric);
        boolean hasValue = !Double.isNaN(metric);

        arc.set(cx - radius, cy - radius, cx + radius, cy + radius);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(stroke);
        paint.setColor(COLOR_TRACK);
        canvas.drawArc(arc, START_ANGLE, SWEEP, false, paint);

        if (hasValue) {
            paint.setColor(warn ? COLOR_WARN : COLOR_ACCENT);
            float sweep = Math.max(0.5f, SWEEP * g.fraction(metric));
            canvas.drawArc(arc, START_ANGLE, sweep, false, paint);
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);

        String value = g.format(metric, imperial);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setColor(warn ? COLOR_WARN : (hasValue ? COLOR_OK : COLOR_DIM));
        float valueSize = size * 0.24f;
        paint.setTextSize(valueSize);
        float maxWidth = radius * 1.45f;
        float measured = paint.measureText(value);
        if (measured > maxWidth) {
            valueSize *= maxWidth / measured;
            paint.setTextSize(valueSize);
        }
        canvas.drawText(value, cx, cy + valueSize * 0.30f, paint);

        paint.setTypeface(Typeface.DEFAULT);
        paint.setColor(COLOR_DIM);
        paint.setTextSize(size * 0.095f);
        canvas.drawText(g.displayUnit(imperial), cx, cy + radius * 0.62f, paint);

        if (showLabel) {
            paint.setColor(COLOR_OK);
            paint.setTextSize(size * 0.10f);
            canvas.drawText(g.label, cx, h - size * 0.07f, paint);
        }
    }

    /** Renders a square dial image for Android Auto. */
    public Bitmap toBitmap(int sizePx, Gauge g, double metric, boolean imperial) {
        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(COLOR_TILE);
        float r = sizePx * 0.12f;
        c.drawRoundRect(0, 0, sizePx, sizePx, r, r, paint);
        draw(c, sizePx, sizePx, g, metric, imperial, false);
        return bmp;
    }
}
