package studio.mbrew.lolagauges;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;

import java.util.Locale;

import studio.mbrew.lolagauges.obd.Gauge;

/** Draws one gauge in any of the styles. Used by the phone dashboard and for Android Auto. */
public final class GaugeRenderer {

    public static final int STYLE_RING = 0;
    public static final int STYLE_SEGMENTS = 1;
    public static final int STYLE_BAR = 2;
    public static final int STYLE_NUMBER = 3;
    public static final String[] STYLE_NAMES = {"Ring", "Segments", "Bar", "Number only"};

    public static final int[] COLORS = {
            0xFFFF3B47, 0xFF21D4FD, 0xFF5CF2A6, 0xFFFFB703, 0xFFB388FF, 0xFFFF7A1A, 0xFFF2F4F7};
    public static final String[] COLOR_NAMES = {
            "Red", "Ice blue", "Mint", "Amber", "Violet", "Orange", "White"};

    public static final int COLOR_BG = 0xFF000000;
    public static final int COLOR_TEXT = 0xFFF2F4F7;
    public static final int COLOR_DIM = 0xFF7D8794;
    private static final int COLOR_TRACK = 0x1FFFFFFF;
    private static final int COLOR_WARN = 0xFFFFB703;
    private static final int COLOR_WARN_ALT = 0xFFFF3B47;

    private static final float START = 135f;
    private static final float SWEEP = 270f;
    private static final int SEGMENTS = 40;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();
    private final Matrix matrix = new Matrix();
    private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    /**
     * @param shown  the value the bar/arc should show (may be mid-animation), metric
     * @param actual the latest real value, used for the number, metric
     */
    public void draw(Canvas c, RectF b, Gauge g, double shown, double actual, boolean imperial,
            int style, int color) {
        boolean has = !Double.isNaN(actual);
        boolean warn = g.isWarning(actual);
        int accent = warn ? (color == COLOR_WARN ? COLOR_WARN_ALT : COLOR_WARN) : color;
        float frac = has ? g.fraction(Double.isNaN(shown) ? actual : shown) : 0f;
        String value = g.format(actual, imperial);
        String unit = g.displayUnit(imperial);
        String label = g.label.toUpperCase(Locale.US);
        int valueColor = warn ? accent : (has ? COLOR_TEXT : COLOR_DIM);

        switch (style) {
            case STYLE_BAR:
                drawBar(c, b, frac, has, accent, value, unit, label, valueColor);
                break;
            case STYLE_NUMBER:
                drawNumber(c, b, accent, value, unit, label, valueColor);
                break;
            default:
                drawRound(c, b, style == STYLE_SEGMENTS, frac, has, accent, value, unit, label,
                        valueColor);
        }
    }

    private void drawRound(Canvas c, RectF b, boolean segments, float frac, boolean has,
            int accent, String value, String unit, String label, int valueColor) {
        float size = Math.min(b.width(), b.height());
        float cx = b.centerX();
        float cy = b.centerY() + size * 0.02f;
        float r = size / 2f - size * 0.10f;

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        if (segments) {
            float outer = r + size * 0.02f;
            float inner = outer - size * 0.075f;
            paint.setStrokeWidth(size * 0.014f);
            int lit = has ? Math.round(frac * (SEGMENTS - 1)) : -1;
            for (int i = 0; i < SEGMENTS; i++) {
                double a = Math.toRadians(START + SWEEP * i / (SEGMENTS - 1));
                float cos = (float) Math.cos(a);
                float sin = (float) Math.sin(a);
                paint.setColor(i <= lit ? accent : COLOR_TRACK);
                c.drawLine(cx + inner * cos, cy + inner * sin, cx + outer * cos,
                        cy + outer * sin, paint);
            }
        } else {
            arc.set(cx - r, cy - r, cx + r, cy + r);
            paint.setStrokeWidth(size * 0.022f);
            paint.setColor(COLOR_TRACK);
            c.drawArc(arc, START, SWEEP, false, paint);
            if (has) {
                float sweep = Math.max(0.5f, SWEEP * frac);
                // Fades in from the start of the arc and glows.
                SweepGradient fade = new SweepGradient(cx, cy,
                        new int[] {withAlpha(accent, 0x40), accent, accent},
                        new float[] {0f, 0.45f, 1f});
                matrix.setRotate(START - 12f, cx, cy);
                fade.setLocalMatrix(matrix);
                paint.setShader(fade);
                paint.setStrokeWidth(size * 0.042f);
                paint.setShadowLayer(size * 0.05f, 0, 0, withAlpha(accent, 0xB0));
                c.drawArc(arc, START, sweep, false, paint);
                paint.setShader(null);
                paint.clearShadowLayer();
                // Bright tip.
                double a = Math.toRadians(START + sweep);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFFFFFFFF);
                c.drawCircle(cx + r * (float) Math.cos(a), cy + r * (float) Math.sin(a),
                        size * 0.013f, paint);
            }
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);

        paint.setTypeface(light);
        paint.setLetterSpacing(-0.02f);
        paint.setColor(valueColor);
        float vs = fit(value, size * 0.27f, r * 1.45f);
        c.drawText(value, cx, cy + vs * 0.34f, paint);

        paint.setTypeface(medium);
        paint.setLetterSpacing(0.08f);
        paint.setColor(COLOR_DIM);
        paint.setTextSize(size * 0.062f);
        c.drawText(unit, cx, cy + r * 0.50f, paint);

        // The name sits in the opening at the bottom of the ring.
        paint.setLetterSpacing(0.16f);
        paint.setColor(COLOR_TEXT);
        fit(label, size * 0.058f, r * 1.15f);
        c.drawText(label, cx, cy + r * 0.93f, paint);
        paint.setLetterSpacing(0f);
    }

    private void drawBar(Canvas c, RectF b, float frac, boolean has, int accent, String value,
            String unit, String label, int valueColor) {
        float w = b.width();
        float h = b.height();
        float base = Math.min(h, w * 0.55f);
        float left = b.left + w * 0.06f;
        float right = b.right - w * 0.06f;
        float barY = b.centerY() + base * 0.34f;

        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(medium);
        paint.setLetterSpacing(0.16f);
        paint.setColor(COLOR_TEXT);
        fit(label, base * 0.13f, (right - left) * 0.9f);
        c.drawText(label, left, b.centerY() - base * 0.30f, paint);

        paint.setTypeface(light);
        paint.setLetterSpacing(-0.02f);
        paint.setColor(valueColor);
        float vs = fit(value, base * 0.42f, (right - left) * 0.62f);
        float baseline = b.centerY() + base * 0.17f;
        c.drawText(value, left, baseline, paint);
        float valueWidth = paint.measureText(value);

        paint.setTypeface(medium);
        paint.setLetterSpacing(0.08f);
        paint.setColor(COLOR_DIM);
        paint.setTextSize(base * 0.13f);
        c.drawText(unit, left + valueWidth + vs * 0.18f, baseline, paint);
        paint.setLetterSpacing(0f);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(base * 0.045f);
        paint.setColor(COLOR_TRACK);
        c.drawLine(left, barY, right, barY, paint);
        if (has) {
            paint.setStrokeWidth(base * 0.07f);
            paint.setColor(accent);
            paint.setShadowLayer(base * 0.10f, 0, 0, withAlpha(accent, 0xB0));
            c.drawLine(left, barY, left + Math.max(1f, (right - left) * frac), barY, paint);
            paint.clearShadowLayer();
        }
    }

    private void drawNumber(Canvas c, RectF b, int accent, String value, String unit,
            String label, int valueColor) {
        float w = b.width();
        float h = b.height();
        float base = Math.min(h, w * 0.6f);
        float cx = b.centerX();
        float cy = b.centerY();

        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(medium);
        paint.setLetterSpacing(0.16f);
        paint.setColor(accent);
        fit(label, base * 0.12f, w * 0.88f);
        c.drawText(label, cx, cy - base * 0.30f, paint);

        paint.setTypeface(light);
        paint.setLetterSpacing(-0.02f);
        paint.setColor(valueColor);
        float vs = fit(value, base * 0.50f, w * 0.84f);
        c.drawText(value, cx, cy + vs * 0.36f, paint);

        paint.setTypeface(medium);
        paint.setLetterSpacing(0.08f);
        paint.setColor(COLOR_DIM);
        paint.setTextSize(base * 0.12f);
        c.drawText(unit, cx, cy + base * 0.40f, paint);
        paint.setLetterSpacing(0f);
    }

    /** Sets the text size, shrinking it if the text would be wider than maxWidth. */
    private float fit(String text, float size, float maxWidth) {
        paint.setTextSize(size);
        float measured = paint.measureText(text);
        if (measured > maxWidth && measured > 0) {
            size *= maxWidth / measured;
            paint.setTextSize(size);
        }
        return size;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    /** Renders a square ring gauge image for Android Auto. */
    public Bitmap toBitmap(int sizePx, Gauge g, double metric, boolean imperial, int color) {
        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF0C0E11);
        float r = sizePx * 0.12f;
        c.drawRoundRect(0, 0, sizePx, sizePx, r, r, paint);
        draw(c, new RectF(0, 0, sizePx, sizePx), g, metric, metric, imperial, STYLE_RING, color);
        return bmp;
    }
}
