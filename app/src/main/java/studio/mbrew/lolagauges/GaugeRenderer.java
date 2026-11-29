package studio.mbrew.lolagauges;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import studio.mbrew.lolagauges.obd.Gauge;

/**
 * Draws gauges and the dashboard background for every theme. Everything is drawn with plain
 * shapes (no image files), so it scales to any size and works for Android Auto images too.
 */
public final class GaugeRenderer {

    public static final int STYLE_RING = 0;
    public static final int STYLE_SEGMENTS = 1;
    public static final int STYLE_BAR = 2;
    public static final int STYLE_NUMBER = 3;
    public static final String[] STYLE_NAMES = {"Dial", "Segments", "Bar", "Number only"};

    public static final int[] COLORS = {
            0xFFFF3B47, 0xFF21D4FD, 0xFF5CF2A6, 0xFFFFB703, 0xFFB388FF, 0xFFFF7A1A, 0xFFF2F4F7,
            0xFFFF7FA8};
    public static final String[] COLOR_NAMES = {
            "Red", "Ice blue", "Mint", "Amber", "Violet", "Orange", "White", "Pink"};

    /** Colours for the app's own bars and dialogs (not themed). */
    public static final int COLOR_BG = 0xFF000000;
    public static final int COLOR_TEXT = 0xFFF2F4F7;
    public static final int COLOR_DIM = 0xFF7D8794;

    private static final float START = 135f;
    private static final float SWEEP = 270f;
    private static final int SEGMENTS = 40;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();
    private final RectF box = new RectF();
    private final Path path = new Path();
    private final Map<String, Typeface> fonts = new HashMap<>();

    // ---- small helpers ---------------------------------------------------------------------

    private Typeface font(String family, int style) {
        String key = family + style;
        Typeface t = fonts.get(key);
        if (t == null) {
            t = Typeface.create(family, style);
            fonts.put(key, t);
        }
        return t;
    }

    static int mix(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int ar = (a >> 16) & 0xFF;
        int ag = (a >> 8) & 0xFF;
        int ab = a & 0xFF;
        int br = (b >> 16) & 0xFF;
        int bg = (b >> 8) & 0xFF;
        int bb = b & 0xFF;
        return 0xFF000000 | ((int) (ar + (br - ar) * t) << 16) | ((int) (ag + (bg - ag) * t) << 8)
                | (int) (ab + (bb - ab) * t);
    }

    private static int alpha(int color, int a) {
        return (color & 0x00FFFFFF) | (a << 24);
    }

    /** Repeatable "random" number 0..1 for a given index, so details never jump around. */
    static float hash(int n) {
        n = (n << 13) ^ n;
        return ((n * (n * n * 15731 + 789221) + 1376312589) & 0x7fffffff) / 2147483648f;
    }

    private void stroke(int color, float width, Paint.Cap cap) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(cap);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(width);
        paint.setColor(color);
    }

    private void fill(int color) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
    }

    private static float px(float cx, float r, float deg) {
        return cx + r * (float) Math.cos(Math.toRadians(deg));
    }

    private static float py(float cy, float r, float deg) {
        return cy + r * (float) Math.sin(Math.toRadians(deg));
    }

    private void setArc(float cx, float cy, float r) {
        arc.set(cx - r, cy - r, cx + r, cy + r);
    }

    /** Soft halo behind a lit arc, built from wide faint strokes. */
    private void glowArc(Canvas c, float sweep, float width, int color) {
        stroke(alpha(color, 0x16), width * 3.4f, Paint.Cap.ROUND);
        c.drawArc(arc, START, sweep, false, paint);
        stroke(alpha(color, 0x22), width * 2.3f, Paint.Cap.ROUND);
        c.drawArc(arc, START, sweep, false, paint);
        stroke(alpha(color, 0x36), width * 1.5f, Paint.Cap.ROUND);
        c.drawArc(arc, START, sweep, false, paint);
    }

    /** An arc whose colour changes along the scale: stops are spread over the full 270 degrees. */
    private void gradientArc(Canvas c, float cx, float cy, float r, float sweep, float width,
            int[] stops) {
        int steps = Math.max(1, (int) Math.ceil(sweep / 4f));
        stroke(stops[0], width, Paint.Cap.BUTT);
        for (int i = 0; i < steps; i++) {
            float a0 = sweep * i / steps;
            float a1 = sweep * (i + 1) / steps;
            paint.setColor(stopColor(stops, (a0 + a1) / 2f / SWEEP));
            c.drawArc(arc, START + a0, a1 - a0 + 0.8f, false, paint);
        }
        fill(stops[0]);
        c.drawCircle(px(cx, r, START), py(cy, r, START), width / 2f, paint);
        fill(stopColor(stops, sweep / SWEEP));
        c.drawCircle(px(cx, r, START + sweep), py(cy, r, START + sweep), width / 2f, paint);
    }

    private static int stopColor(int[] stops, float t) {
        t = Math.max(0f, Math.min(1f, t)) * (stops.length - 1);
        int i = Math.min(stops.length - 2, (int) t);
        return mix(stops[i], stops[i + 1], t - i);
    }

    private float fit(String text, float size, float maxWidth) {
        paint.setTextSize(size);
        float measured = paint.measureText(text);
        if (measured > maxWidth && measured > 0) {
            size *= maxWidth / measured;
            paint.setTextSize(size);
        }
        return size;
    }

    private void valueFont(Theme th) {
        paint.setTypeface(font(th.valueFont, th.valueFontStyle));
        paint.setTextSkewX(th.skew);
        paint.setLetterSpacing("sans-serif-light".equals(th.valueFont) ? -0.02f : 0f);
    }

    private void labelFont(Theme th, float spacing) {
        paint.setTypeface(font(th.labelFont, "sans-serif-medium".equals(th.labelFont) ? 0 : 1));
        paint.setTextSkewX(0f);
        paint.setLetterSpacing(spacing);
    }

    private void resetText() {
        paint.setTextSkewX(0f);
        paint.setLetterSpacing(0f);
        paint.setTextAlign(Paint.Align.LEFT);
    }

    /** The colour a lit part should be, taking warnings into account. */
    private static int accent(Theme th, int color, boolean warn) {
        if (!warn) {
            return color;
        }
        return color == th.warn ? 0xFFFF3B47 : th.warn;
    }

    private static int[] heat(int color) {
        return new int[] {mix(color, 0xFF7A0E00, 0.75f), mix(color, 0xFFFF2A00, 0.35f), color,
                0xFFFFE27A};
    }

    // ---- background ------------------------------------------------------------------------

    public void drawBackground(Canvas c, float w, float h, Theme th, long t) {
        paint.setStyle(Paint.Style.FILL);
        if (th.bgTop == th.bgBottom) {
            paint.setShader(null);
            paint.setColor(th.bgTop);
        } else {
            paint.setColor(0xFFFFFFFF);
            paint.setShader(new LinearGradient(0, 0, 0, h, th.bgTop, th.bgBottom,
                    Shader.TileMode.CLAMP));
        }
        c.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
        float u = Math.min(w, h);
        switch (th.background) {
            case Theme.BG_EMBERS:
                // Sparks drifting upward.
                for (int i = 0; i < 46; i++) {
                    float speed = 0.00002f + hash(i * 7 + 1) * 0.00005f;
                    float y = 1f - ((hash(i * 7 + 2) + t * speed) % 1f);
                    float x = hash(i * 7 + 3) + 0.02f * (float) Math.sin(t * 0.001 + i);
                    float life = y; // brighter near the bottom
                    fill(alpha(mix(0xFFFF4A12, 0xFFFFD27A, hash(i * 7 + 4)),
                            (int) (30 + 150 * life)));
                    c.drawCircle(x * w, y * h, u * (0.0015f + 0.003f * hash(i * 7 + 5)), paint);
                }
                break;
            case Theme.BG_GRIT:
                for (int i = 0; i < 260; i++) {
                    fill(hash(i * 3) > 0.5f ? 0xFF1B1C1E : 0xFF08080A);
                    c.drawCircle(hash(i * 3 + 1) * w, hash(i * 3 + 2) * h,
                            u * (0.0012f + 0.0022f * hash(i * 3 + 7)), paint);
                }
                // Worn hazard tape along the top and bottom edges.
                float band = u * 0.012f;
                float step = band * 2.2f;
                for (int k = 0; k * step < w + band; k++) {
                    if (hash(k * 5 + 11) < 0.12f) {
                        continue; // chipped away
                    }
                    fill(k % 2 == 0 ? 0xFF8A6C0B : 0xFF0A0A0B);
                    for (int edge = 0; edge < 2; edge++) {
                        float y0 = edge == 0 ? 0 : h - band;
                        path.reset();
                        path.moveTo(k * step, y0 + band);
                        path.lineTo(k * step + band, y0);
                        path.lineTo(k * step + band + step, y0);
                        path.lineTo(k * step + step, y0 + band);
                        path.close();
                        c.drawPath(path, paint);
                    }
                }
                break;
            case Theme.BG_CARBON:
                float cell = u / 54f;
                fill(0xFF15151A);
                for (int row = 0; row * cell < h; row++) {
                    for (int col = row % 2; col * cell < w; col += 2) {
                        c.drawRect(col * cell, row * cell, col * cell + cell * 0.92f,
                                row * cell + cell * 0.92f, paint);
                    }
                }
                break;
            case Theme.BG_PAWS:
                float gap = u * 0.17f;
                for (int row = 0; row * gap < h + gap; row++) {
                    for (int col = 0; col * gap < w + gap; col++) {
                        float x = col * gap + (row % 2) * gap * 0.5f;
                        float y = row * gap;
                        c.save();
                        c.rotate(-18f + 36f * hash(row * 31 + col), x, y);
                        paw(c, x, y, u * 0.018f, 0xFFFCE1EA);
                        c.restore();
                    }
                }
                break;
            case Theme.BG_DOTS:
                float space = u * 0.11f;
                fill(0xFFFFFFFF);
                for (int row = 0; row * space < h + space; row++) {
                    for (int col = 0; col * space < w + space; col++) {
                        c.drawCircle(col * space + (row % 2) * space * 0.5f, row * space,
                                u * 0.012f, paint);
                    }
                }
                break;
            case Theme.BG_SUNSET: {
                float horizon = h * 0.62f;
                float sunR = u * 0.22f;
                // Striped sun sitting on the horizon.
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFFFFFFFF);
                // Kept dim so numbers in front of it stay easy to read.
                paint.setShader(new LinearGradient(0, horizon - sunR, 0, horizon,
                        mix(0xFFFFD64A, th.bgTop, 0.45f), mix(0xFFFF3D9A, th.bgBottom, 0.45f),
                        Shader.TileMode.CLAMP));
                c.drawCircle(w / 2f, horizon, sunR, paint);
                paint.setShader(null);
                for (int i = 0; i < 5; i++) {
                    float y = horizon - sunR * (0.50f - i * 0.10f);
                    fill(mix(th.bgTop, th.bgBottom, y / h));
                    c.drawRect(w / 2f - sunR, y, w / 2f + sunR, y + sunR * (0.018f + 0.012f * i),
                            paint);
                }
                // Ground with a grid rolling towards the viewer.
                fill(0xFF12031F);
                c.drawRect(0, horizon, w, h, paint);
                stroke(alpha(0xFFFF2BD6, 0x66), u * 0.003f, Paint.Cap.BUTT);
                for (int k = -14; k <= 14; k++) {
                    c.drawLine(w / 2f + k * w * 0.028f, horizon, w / 2f + k * w * 0.20f, h,
                            paint);
                }
                float phase = (t % 2500L) / 2500f;
                for (int i = 0; i < 10; i++) {
                    float p = (float) Math.pow((i + phase) / 10f, 2.2);
                    c.drawLine(0, horizon + p * (h - horizon), w, horizon + p * (h - horizon),
                            paint);
                }
                stroke(0xFF21E6F5, u * 0.004f, Paint.Cap.BUTT);
                c.drawLine(0, horizon, w, horizon, paint);
                break;
            }
            case Theme.BG_BLUEPRINT: {
                float grid = u / 36f;
                for (int i = 0; i * grid < w; i++) {
                    stroke(alpha(0xFFFFFFFF, i % 6 == 0 ? 0x2A : 0x12), u * 0.0015f,
                            Paint.Cap.BUTT);
                    c.drawLine(i * grid, 0, i * grid, h, paint);
                }
                for (int i = 0; i * grid < h; i++) {
                    stroke(alpha(0xFFFFFFFF, i % 6 == 0 ? 0x2A : 0x12), u * 0.0015f,
                            Paint.Cap.BUTT);
                    c.drawLine(0, i * grid, w, i * grid, paint);
                }
                break;
            }
            case Theme.BG_STARS:
                for (int i = 0; i < 110; i++) {
                    float twinkle = (float) Math.abs(Math.sin(t * 0.0018 + i * 2.1));
                    int tint = i % 9 == 0 ? 0xFFFFD9A8 : i % 7 == 0 ? 0xFFA8C8FF : 0xFFFFFFFF;
                    fill(alpha(tint, (int) (70 + 170 * twinkle)));
                    c.drawCircle(hash(i * 5 + 1) * w, hash(i * 5 + 2) * h,
                            u * (0.0012f + 0.0026f * hash(i * 5 + 3)), paint);
                }
                break;
            default:
                break;
        }
    }

    private void paw(Canvas c, float x, float y, float s, int color) {
        fill(color);
        c.drawCircle(x, y + s * 0.5f, s, paint);
        c.drawCircle(x - s * 1.05f, y - s * 0.55f, s * 0.48f, paint);
        c.drawCircle(x - s * 0.36f, y - s * 1.05f, s * 0.48f, paint);
        c.drawCircle(x + s * 0.36f, y - s * 1.05f, s * 0.48f, paint);
        c.drawCircle(x + s * 1.05f, y - s * 0.55f, s * 0.48f, paint);
    }

    // ---- one gauge -------------------------------------------------------------------------

    /**
     * @param shown  the value the dial should show (may be mid-animation), metric
     * @param actual the latest real value, used for the number, metric
     * @param t      animation clock in milliseconds
     */
    public void draw(Canvas c, RectF b, Gauge g, double shown, double actual, boolean imperial,
            int style, int color, Theme th, long t) {
        boolean has = !Double.isNaN(actual);
        boolean warn = g.isWarning(actual);
        int lit = accent(th, color, warn);
        float frac = has ? g.fraction(Double.isNaN(shown) ? actual : shown) : 0f;
        String value = g.format(actual, imperial);
        String unit = g.displayUnit(imperial);
        String label = g.label.toUpperCase(Locale.US);

        if (style == STYLE_BAR) {
            drawBar(c, b, th, frac, has, warn, lit, value, unit, label);
        } else if (style == STYLE_NUMBER) {
            drawNumber(c, b, th, has, warn, lit, value, unit, label);
        } else if (style == STYLE_SEGMENTS) {
            drawSegments(c, b, th, frac, has, warn, lit, value, unit, label);
        } else {
            float size = Math.min(b.width(), b.height());
            float cx = b.centerX();
            float cy = b.centerY();
            switch (th.dial) {
                case Theme.DIAL_FIRE:
                    dialFire(c, cx, cy, size, th, frac, has, warn, lit, value, unit, label, t);
                    break;
                case Theme.DIAL_GRIT:
                    dialGrit(c, cx, cy, size, th, frac, has, warn, lit, value, unit, label,
                            g.pid);
                    break;
                case Theme.DIAL_TUNER:
                    dialTuner(c, cx, cy, size, th, frac, has, warn, lit, value, unit, label,
                            g.toDisplay(g.min, imperial), g.toDisplay(g.max, imperial));
                    break;
                case Theme.DIAL_CAT:
                case Theme.DIAL_BEAR:
                    dialCat(c, cx, cy, size, th, frac, has, warn, lit, value, unit, label,
                            t + (g.pid & 0xFF) * 397L, th.dial == Theme.DIAL_BEAR);
                    break;
                case Theme.DIAL_OUTRUN:
                    dialOutrun(c, cx, cy, size, th, frac, has, warn, lit, value, unit, label);
                    break;
                case Theme.DIAL_BLUEPRINT:
                    dialBlueprint(c, b, cx, cy, size, th, frac, has, warn, lit, value, unit,
                            label);
                    break;
                case Theme.DIAL_ORBIT:
                    dialOrbit(c, cx, cy, size, th, frac, has, warn, lit, value, unit, label);
                    break;
                case Theme.DIAL_CANDY:
                    dialCandy(c, cx, cy, size, th, frac, has, warn, lit, value, unit, label,
                            t, g.pid);
                    break;
                default:
                    dialNeon(c, cx, cy, size, th, frac, has, warn, lit, value, unit, label);
            }
        }
        resetText();
        paint.setShader(null);
    }

    /** Number, unit and name stacked in the middle of a round gauge. */
    private void centerText(Canvas c, float cx, float cy, float r, float size, Theme th,
            String value, String unit, String label, int valueColor, float valueSize,
            float valueY, float unitY, float labelY, int labelColor) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setTextAlign(Paint.Align.CENTER);
        valueFont(th);
        paint.setColor(valueColor);
        float vs = fit(value, valueSize, r * 1.4f);
        c.drawText(value, cx, valueY + vs * 0.34f, paint);
        labelFont(th, 0.08f);
        paint.setColor(th.dim);
        paint.setTextSize(size * 0.062f);
        c.drawText(unit, cx, unitY, paint);
        labelFont(th, th.isLight() ? 0.06f : 0.16f);
        paint.setColor(labelColor);
        fit(label, size * 0.058f, r * 1.15f);
        c.drawText(label, cx, labelY, paint);
    }

    // -- Midnight --

    private void dialNeon(Canvas c, float cx, float cy, float size, Theme th, float frac,
            boolean has, boolean warn, int lit, String value, String unit, String label) {
        cy += size * 0.02f;
        float r = size / 2f - size * 0.10f;
        setArc(cx, cy, r);
        stroke(th.track, size * 0.022f, Paint.Cap.ROUND);
        c.drawArc(arc, START, SWEEP, false, paint);
        if (has) {
            float sweep = Math.max(0.5f, SWEEP * frac);
            float w = size * 0.042f;
            glowArc(c, sweep, w, lit);
            stroke(lit, w, Paint.Cap.ROUND);
            c.drawArc(arc, START, sweep, false, paint);
            fill(0xFFFFFFFF);
            c.drawCircle(px(cx, r, START + sweep), py(cy, r, START + sweep), size * 0.013f,
                    paint);
        }
        centerText(c, cx, cy, r, size, th, value, unit, label,
                warn ? lit : (has ? th.text : th.dim), size * 0.27f, cy, cy + r * 0.50f,
                cy + r * 0.93f, th.text);
    }

    // -- Inferno --

    private void dialFire(Canvas c, float cx, float cy, float size, Theme th, float frac,
            boolean has, boolean warn, int lit, String value, String unit, String label,
            long t) {
        cy += size * 0.03f;
        float r = size / 2f - size * 0.17f;
        setArc(cx, cy, r);
        stroke(th.track, size * 0.03f, Paint.Cap.ROUND);
        c.drawArc(arc, START, SWEEP, false, paint);
        int[] heat = heat(lit);
        if (has) {
            float sweep = Math.max(0.5f, SWEEP * frac);
            // Flames lick outward from the lit part and get taller towards the tip.
            int tongues = Math.max(1, (int) (sweep / 5.5f));
            for (int k = 0; k < tongues; k++) {
                float along = (k + 0.5f) / tongues;
                float a = START + sweep * along;
                float flicker = 0.62f + 0.26f * (float) Math.sin(t * 0.011 + k * 1.7)
                        + 0.12f * (float) Math.sin(t * 0.023 + k * 0.6);
                float base = size * (0.05f + 0.10f * along * (0.4f + 0.6f * frac));
                float height = base * flicker * (warn ? 1.35f : 1f);
                float half = size * 0.026f;
                float sway = half * 0.9f * (float) Math.sin(t * 0.007 + k * 2.3);
                c.save();
                c.translate(px(cx, r, a), py(cy, r, a));
                c.rotate(a + 90f, 0, 0);
                flame(c, half, height, sway, alpha(heat[1], 0xD0));
                flame(c, half * 0.62f, height * 0.66f, sway * 0.6f, heat[2]);
                flame(c, half * 0.30f, height * 0.36f, sway * 0.3f, heat[3]);
                c.restore();
            }
            glowArc(c, sweep, size * 0.04f, heat[2]);
            gradientArc(c, cx, cy, r, sweep, size * 0.045f, heat);
        }
        centerText(c, cx, cy, r, size, th, value, unit, label,
                warn ? th.warn : (has ? th.text : th.dim), size * 0.25f, cy - r * 0.04f,
                cy + r * 0.52f, cy + r * 0.95f, has ? heat[2] : th.dim);
    }

    /** A teardrop pointing up (-y) from a base centred on the origin. */
    private void flame(Canvas c, float half, float height, float sway, int color) {
        path.reset();
        path.moveTo(-half, 0);
        path.quadTo(-half, -height * 0.55f, sway, -height);
        path.quadTo(half, -height * 0.55f, half, 0);
        path.close();
        fill(color);
        c.drawPath(path, paint);
    }

    // -- Asphalt --

    private void dialGrit(Canvas c, float cx, float cy, float size, Theme th, float frac,
            boolean has, boolean warn, int lit, String value, String unit, String label,
            int seed) {
        float r = size / 2f - size * 0.08f;
        // Steel bezel and matte face.
        fill(0xFF0D0E0F);
        c.drawCircle(cx, cy, r, paint);
        stroke(0xFF2B2D30, size * 0.05f, Paint.Cap.BUTT);
        c.drawCircle(cx, cy, r, paint);
        stroke(0xFF4A4D52, size * 0.008f, Paint.Cap.BUTT);
        c.drawCircle(cx, cy, r + size * 0.022f, paint);
        stroke(0xFF17181A, size * 0.006f, Paint.Cap.BUTT);
        c.drawCircle(cx, cy, r - size * 0.026f, paint);
        // Scratches.
        for (int i = 0; i < 4; i++) {
            float a = 360f * hash(seed * 13 + i * 5 + 1);
            float len = r * (0.35f + 0.4f * hash(seed * 13 + i * 5 + 2));
            float ox = (hash(seed * 13 + i * 5 + 3) - 0.5f) * r * 0.9f;
            float oy = (hash(seed * 13 + i * 5 + 4) - 0.5f) * r * 0.9f;
            stroke(0xFF1D1E21, size * 0.004f, Paint.Cap.ROUND);
            c.drawLine(cx + ox, cy + oy, px(cx + ox, len, a), py(cy + oy, len, a), paint);
        }
        // Rivets.
        for (int i = 0; i < 4; i++) {
            float a = 45f + 90f * i;
            fill(0xFF5A5E63);
            c.drawCircle(px(cx, r, a), py(cy, r, a), size * 0.016f, paint);
            fill(0xFF26282B);
            c.drawCircle(px(cx, r, a), py(cy, r, a), size * 0.007f, paint);
        }
        // Painted ticks, some worn off; the top of the scale is the red zone.
        float outer = r - size * 0.045f;
        int ticks = 36;
        for (int k = 0; k <= ticks; k++) {
            boolean major = k % 4 == 0;
            if (!major && hash(seed * 7 + k * 31) < 0.14f) {
                continue;
            }
            float f = k / (float) ticks;
            float a = START + SWEEP * f;
            float len = size * (major ? 0.075f : 0.04f);
            stroke(f >= 0.85f ? 0xFFC8321E : th.text, size * (major ? 0.014f : 0.008f),
                    Paint.Cap.BUTT);
            c.drawLine(px(cx, outer - len, a), py(cy, outer - len, a), px(cx, outer, a),
                    py(cy, outer, a), paint);
        }
        // Stamped plate for the number.
        float plateW = r * 0.92f;
        float plateH = r * 0.34f;
        float plateY = cy + r * 0.36f;
        box.set(cx - plateW / 2f, plateY - plateH / 2f, cx + plateW / 2f, plateY + plateH / 2f);
        fill(0xFF060607);
        c.drawRoundRect(box, size * 0.012f, size * 0.012f, paint);
        stroke(0xFF3A3C40, size * 0.006f, Paint.Cap.BUTT);
        c.drawRoundRect(box, size * 0.012f, size * 0.012f, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        valueFont(th);
        paint.setColor(warn ? th.warn : (has ? th.text : th.dim));
        float vs = fit(value + " " + unit, plateH * 0.62f, plateW * 0.88f);
        c.drawText(value + " " + unit, cx, plateY + vs * 0.35f, paint);
        labelFont(th, 0.10f);
        paint.setColor(th.dim);
        fit(label, size * 0.06f, r * 1.0f);
        c.drawText(label, cx, cy - r * 0.30f, paint);
        // Needle.
        if (has) {
            float a = START + SWEEP * frac;
            stroke(0xFF000000, size * 0.03f, Paint.Cap.ROUND);
            c.drawLine(px(cx, r * 0.14f, a + 180f), py(cy, r * 0.14f, a + 180f),
                    px(cx, r * 0.74f, a), py(cy, r * 0.74f, a), paint);
            stroke(lit, size * 0.02f, Paint.Cap.ROUND);
            c.drawLine(px(cx, r * 0.14f, a + 180f), py(cy, r * 0.14f, a + 180f),
                    px(cx, r * 0.74f, a), py(cy, r * 0.74f, a), paint);
        }
        fill(0xFF1C1D1F);
        c.drawCircle(cx, cy, size * 0.045f, paint);
        stroke(0xFF4A4D52, size * 0.008f, Paint.Cap.BUTT);
        c.drawCircle(cx, cy, size * 0.045f, paint);
    }

    // -- Tuner --

    private void dialTuner(Canvas c, float cx, float cy, float size, Theme th, float frac,
            boolean has, boolean warn, int lit, String value, String unit, String label,
            double lo, double hi) {
        float r = size / 2f - size * 0.07f;
        // Chrome bezel around an ivory face.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFFFFF);
        paint.setShader(new LinearGradient(cx, cy - r, cx, cy + r, 0xFFFAFAFA, 0xFF63676D,
                Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r + size * 0.03f, paint);
        fill(0xFF1A1B1E);
        c.drawCircle(cx, cy, r + size * 0.004f, paint);
        fill(0xFFF4F1E8);
        c.drawCircle(cx, cy, r, paint);
        // Red zone band, ticks and numbers.
        float outer = r - size * 0.03f;
        setArc(cx, cy, outer - size * 0.012f);
        stroke(0xFFD1202A, size * 0.024f, Paint.Cap.BUTT);
        c.drawArc(arc, START + SWEEP * 0.85f, SWEEP * 0.15f, false, paint);
        boolean thousands = Math.max(Math.abs(lo), Math.abs(hi)) >= 1000;
        for (int k = 0; k <= 50; k++) {
            boolean major = k % 5 == 0;
            float f = k / 50f;
            float a = START + SWEEP * f;
            float len = size * (major ? 0.07f : 0.035f);
            stroke(0xFF15161A, size * (major ? 0.012f : 0.006f), Paint.Cap.BUTT);
            c.drawLine(px(cx, outer - len, a), py(cy, outer - len, a), px(cx, outer, a),
                    py(cy, outer, a), paint);
            if (k % 10 == 0) {
                double v = lo + (hi - lo) * f;
                if (thousands) {
                    v /= 1000.0;
                }
                double span = Math.abs(hi - lo) / (thousands ? 1000.0 : 1.0);
                String n = span >= 20 || Math.abs(v - Math.rint(v)) < 0.05
                        ? String.valueOf((long) Math.rint(v))
                        : String.format(Locale.US, "%.1f", v);
                paint.setStyle(Paint.Style.FILL);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTypeface(font("sans-serif-condensed", 1));
                paint.setTextSkewX(-0.12f);
                paint.setLetterSpacing(0f);
                paint.setColor(f >= 0.85f ? 0xFFD1202A : 0xFF15161A);
                paint.setTextSize(size * 0.068f);
                float nr = outer - size * 0.12f;
                c.drawText(n, px(cx, nr, a), py(cy, nr, a) + size * 0.027f, paint);
            }
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        labelFont(th, 0.08f);
        paint.setColor(0xFF15161A);
        fit(label, size * 0.058f, r * 0.9f);
        c.drawText(label, cx, cy - r * 0.26f, paint);
        paint.setColor(0xFF6B6E75);
        paint.setTextSize(size * 0.045f);
        c.drawText(thousands ? unit + " x1000" : unit, cx, cy - r * 0.13f, paint);
        // Small digital readout.
        float lw = r * 0.54f;
        float lh = r * 0.22f;
        float ly = cy + r * 0.60f;
        box.set(cx - lw / 2f, ly - lh / 2f, cx + lw / 2f, ly + lh / 2f);
        fill(0xFF101114);
        c.drawRoundRect(box, lh * 0.25f, lh * 0.25f, paint);
        paint.setTypeface(font("monospace", 1));
        paint.setTextSkewX(0f);
        paint.setColor(warn ? th.warn : (has ? 0xFFFF6A4A : 0xFF5A5C62));
        float vs = fit(value, lh * 0.74f, lw * 0.84f);
        c.drawText(value, cx, ly + vs * 0.35f, paint);
        // Tapered needle with a hub.
        if (has) {
            float a = START + SWEEP * frac;
            c.save();
            c.rotate(a, cx, cy);
            path.reset();
            path.moveTo(cx - r * 0.18f, cy - size * 0.016f);
            path.lineTo(cx + r * 0.80f, cy - size * 0.003f);
            path.lineTo(cx + r * 0.80f, cy + size * 0.003f);
            path.lineTo(cx - r * 0.18f, cy + size * 0.016f);
            path.close();
            fill(lit);
            c.drawPath(path, paint);
            c.restore();
        }
        fill(0xFF15161A);
        c.drawCircle(cx, cy, size * 0.05f, paint);
        fill(0xFFB9BCC2);
        c.drawCircle(cx, cy, size * 0.016f, paint);
    }

    // -- Neko --

    private void dialCat(Canvas c, float cx, float cy, float size, Theme th, float frac,
            boolean has, boolean warn, int lit, String value, String unit, String label,
            long t, boolean bear) {
        cy += size * 0.065f;
        float r = size * 0.34f;
        int line = bear ? 0xFFC89B6D : 0xFFEBA9BF;
        int ink = th.text;
        // Ears poke out behind the ring.
        for (int side = -1; side <= 1; side += 2) {
            if (bear) {
                // Round ears.
                float ex = px(cx, r * 1.04f, -90f + side * 42f);
                float ey = py(cy, r * 1.04f, -90f + side * 42f);
                fill(0xFFFFFFFF);
                c.drawCircle(ex, ey, r * 0.30f, paint);
                stroke(line, size * 0.016f, Paint.Cap.ROUND);
                c.drawCircle(ex, ey, r * 0.30f, paint);
                fill(mix(lit, 0xFFFFFFFF, 0.45f));
                c.drawCircle(ex, ey, r * 0.15f, paint);
                continue;
            }
            float a0 = -90f + side * 14f;
            float a1 = -90f + side * 47f;
            float tip = -90f + side * 33f;
            path.reset();
            path.moveTo(px(cx, r * 0.96f, a0), py(cy, r * 0.96f, a0));
            path.lineTo(px(cx, r * 1.36f, tip), py(cy, r * 1.36f, tip));
            path.lineTo(px(cx, r * 0.96f, a1), py(cy, r * 0.96f, a1));
            path.close();
            fill(0xFFFFFFFF);
            c.drawPath(path, paint);
            stroke(line, size * 0.016f, Paint.Cap.ROUND);
            c.drawPath(path, paint);
            path.reset();
            float b0 = -90f + side * 21f;
            float b1 = -90f + side * 41f;
            path.moveTo(px(cx, r * 1.0f, b0), py(cy, r * 1.0f, b0));
            path.lineTo(px(cx, r * 1.24f, tip), py(cy, r * 1.24f, tip));
            path.lineTo(px(cx, r * 1.0f, b1), py(cy, r * 1.0f, b1));
            path.close();
            fill(mix(lit, 0xFFFFFFFF, 0.45f));
            c.drawPath(path, paint);
        }
        // Face.
        fill(0xFFFFFFFF);
        c.drawCircle(cx, cy, r, paint);
        // The ring is the gauge.
        setArc(cx, cy, r);
        stroke(th.track, size * 0.05f, Paint.Cap.ROUND);
        c.drawArc(arc, START, SWEEP, false, paint);
        if (has) {
            float sweep = Math.max(0.5f, SWEEP * frac);
            stroke(lit, size * 0.05f, Paint.Cap.ROUND);
            c.drawArc(arc, START, sweep, false, paint);
            float bx = px(cx, r, START + sweep);
            float by = py(cy, r, START + sweep);
            fill(0xFFFFFFFF);
            c.drawCircle(bx, by, size * 0.022f, paint);
            stroke(lit, size * 0.008f, Paint.Cap.ROUND);
            c.drawCircle(bx, by, size * 0.022f, paint);
        }
        // Cheeks, eyes, nose, mouth, whiskers.
        float eyeY = cy - r * 0.34f;
        float eyeX = r * 0.34f;
        fill(mix(lit, 0xFFFFFFFF, 0.72f));
        box.set(cx - r * 0.66f, cy - r * 0.16f, cx - r * 0.40f, cy - r * 0.02f);
        c.drawOval(box, paint);
        box.set(cx + r * 0.40f, cy - r * 0.16f, cx + r * 0.66f, cy - r * 0.02f);
        c.drawOval(box, paint);
        boolean blink = (t % 4300L) < 150L;
        for (int side = -1; side <= 1; side += 2) {
            float ex = cx + side * eyeX;
            if (warn) {
                // Squeezed shut: > <
                stroke(ink, size * 0.014f, Paint.Cap.ROUND);
                c.drawLine(ex - side * r * 0.07f, eyeY - r * 0.07f, ex + side * r * 0.06f, eyeY,
                        paint);
                c.drawLine(ex - side * r * 0.07f, eyeY + r * 0.07f, ex + side * r * 0.06f, eyeY,
                        paint);
            } else if (blink) {
                stroke(ink, size * 0.014f, Paint.Cap.ROUND);
                c.drawLine(ex - r * 0.07f, eyeY, ex + r * 0.07f, eyeY, paint);
            } else {
                fill(ink);
                box.set(ex - r * 0.065f, eyeY - r * 0.09f, ex + r * 0.065f, eyeY + r * 0.09f);
                c.drawOval(box, paint);
                fill(0xFFFFFFFF);
                c.drawCircle(ex + r * 0.02f, eyeY - r * 0.035f, r * 0.025f, paint);
            }
        }
        float noseY = cy - r * 0.20f;
        if (bear) {
            fill(mix(lit, 0xFFFFFFFF, 0.80f));
            box.set(cx - r * 0.24f, noseY - r * 0.10f, cx + r * 0.24f, noseY + r * 0.18f);
            c.drawOval(box, paint);
        }
        path.reset();
        path.moveTo(cx - r * 0.05f, noseY - r * 0.03f);
        path.lineTo(cx + r * 0.05f, noseY - r * 0.03f);
        path.lineTo(cx, noseY + r * 0.035f);
        path.close();
        fill(bear ? ink : lit);
        c.drawPath(path, paint);
        stroke(ink, size * 0.009f, Paint.Cap.ROUND);
        box.set(cx - r * 0.11f, noseY - r * 0.02f, cx, noseY + r * 0.11f);
        c.drawArc(box, 0f, 180f, false, paint);
        box.set(cx, noseY - r * 0.02f, cx + r * 0.11f, noseY + r * 0.11f);
        c.drawArc(box, 0f, 180f, false, paint);
        stroke(0xFFD9A7B8, size * 0.006f, Paint.Cap.ROUND);
        for (int side = bear ? 3 : -1; side <= 1; side += 2) { // bears have no whiskers
            float wx = cx + side * r * 0.50f;
            c.drawLine(wx, noseY - r * 0.01f, wx + side * r * 0.26f, noseY - r * 0.06f, paint);
            c.drawLine(wx, noseY + r * 0.05f, wx + side * r * 0.26f, noseY + r * 0.07f, paint);
        }
        centerText(c, cx, cy, r, size, th, value, unit, label,
                warn ? th.warn : (has ? th.text : th.dim), size * 0.17f, cy + r * 0.26f,
                cy + r * 0.62f, cy + r * 0.97f, th.dim);
    }

    // -- Sakura --

    private void dialCandy(Canvas c, float cx, float cy, float size, Theme th, float frac,
            boolean has, boolean warn, int lit, String value, String unit, String label,
            long t, int seed) {
        cy += size * 0.02f;
        float r = size / 2f - size * 0.14f;
        setArc(cx, cy, r);
        stroke(th.track, size * 0.088f, Paint.Cap.ROUND);
        c.drawArc(arc, START, SWEEP, false, paint);
        stroke(0xFFFFFFFF, size * 0.068f, Paint.Cap.ROUND);
        c.drawArc(arc, START, SWEEP, false, paint);
        if (has) {
            float sweep = Math.max(0.5f, SWEEP * frac);
            // Candy stripes.
            int pale = mix(lit, 0xFFFFFFFF, 0.55f);
            stroke(lit, size * 0.068f, Paint.Cap.ROUND);
            c.drawArc(arc, START, sweep, false, paint);
            stroke(pale, size * 0.068f, Paint.Cap.BUTT);
            for (float a = 9f; a + 9f < sweep; a += 18f) {
                c.drawArc(arc, START + a, 9f, false, paint);
            }
            float a = START + sweep;
            heart(c, px(cx, r, a), py(cy, r, a), size * 0.058f, warn ? th.warn : 0xFFFF5C8A);
        }
        // Twinkling sparkles around the ring.
        for (int k = 0; k < 5; k++) {
            float a = 200f + 140f * hash(seed * 17 + k * 3) + k * 9f;
            float d = r + size * (0.085f + 0.035f * hash(seed * 17 + k * 3 + 1));
            float s = size * 0.022f * (0.45f + 0.55f * (float) Math.abs(
                    Math.sin(t * 0.0025 + k * 1.3 + seed)));
            sparkle(c, px(cx, d, a), py(cy, d, a), s, k % 2 == 0 ? 0xFFFFC94D : 0xFF8FE3CF);
        }
        centerText(c, cx, cy, r, size, th, value, unit, label,
                warn ? th.warn : (has ? th.text : th.dim), size * 0.24f, cy - r * 0.02f,
                cy + r * 0.52f, cy + r * 0.98f, th.dim);
    }

    private void heart(Canvas c, float x, float y, float s, int color) {
        path.reset();
        path.moveTo(x, y + s * 0.55f);
        path.cubicTo(x - s * 1.25f, y - s * 0.25f, x - s * 0.55f, y - s * 0.95f, x, y - s * 0.32f);
        path.cubicTo(x + s * 0.55f, y - s * 0.95f, x + s * 1.25f, y - s * 0.25f, x, y + s * 0.55f);
        path.close();
        stroke(0xFFFFFFFF, s * 0.34f, Paint.Cap.ROUND);
        c.drawPath(path, paint);
        fill(color);
        c.drawPath(path, paint);
        fill(0xFFFFFFFF);
        c.drawCircle(x - s * 0.33f, y - s * 0.28f, s * 0.13f, paint);
    }

    private void sparkle(Canvas c, float x, float y, float s, int color) {
        path.reset();
        path.moveTo(x, y - s);
        path.quadTo(x, y, x + s, y);
        path.quadTo(x, y, x, y + s);
        path.quadTo(x, y, x - s, y);
        path.quadTo(x, y, x, y - s);
        path.close();
        fill(color);
        c.drawPath(path, paint);
    }

    // -- Outrun --

    private void dialOutrun(Canvas c, float cx, float cy, float size, Theme th, float frac,
            boolean has, boolean warn, int lit, String value, String unit, String label) {
        int cyan = 0xFF21E6F5;
        cy += size * 0.02f;
        float r = size / 2f - size * 0.12f;
        setArc(cx, cy, r + size * 0.05f);
        stroke(cyan, size * 0.007f, Paint.Cap.ROUND);
        c.drawArc(arc, START, SWEEP, false, paint);
        setArc(cx, cy, r);
        stroke(th.track, size * 0.03f, Paint.Cap.ROUND);
        c.drawArc(arc, START, SWEEP, false, paint);
        if (has) {
            float sweep = Math.max(0.5f, SWEEP * frac);
            float w = size * 0.04f;
            glowArc(c, sweep, w, lit);
            // A cyan ghost just off to the side, like a misregistered print.
            c.save();
            c.translate(-size * 0.009f, size * 0.004f);
            stroke(cyan, w, Paint.Cap.ROUND);
            c.drawArc(arc, START, sweep, false, paint);
            c.restore();
            stroke(lit, w, Paint.Cap.ROUND);
            c.drawArc(arc, START, sweep, false, paint);
            fill(0xFFFFFFFF);
            c.drawCircle(px(cx, r, START + sweep), py(cy, r, START + sweep), size * 0.012f,
                    paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        valueFont(th);
        paint.setColor(cyan);
        float vs = fit(value, size * 0.26f, r * 1.4f);
        c.drawText(value, cx - size * 0.009f, cy + vs * 0.34f + size * 0.005f, paint);
        centerText(c, cx, cy, r, size, th, value, unit, label,
                warn ? th.warn : (has ? th.text : th.dim), size * 0.26f, cy, cy + r * 0.52f,
                cy + r * 0.95f, has ? lit : th.dim);
    }

    // -- Blueprint --

    private void dialBlueprint(Canvas c, RectF b, float cx, float cy, float size, Theme th,
            float frac, boolean has, boolean warn, int lit, String value, String unit,
            String label) {
        int ink = th.text;
        float r = size / 2f - size * 0.11f;
        float inner = r - size * 0.06f;
        stroke(alpha(ink, 0xB0), size * 0.004f, Paint.Cap.BUTT);
        c.drawCircle(cx, cy, r, paint);
        c.drawCircle(cx, cy, inner, paint);
        // Centre marks outside the dial, as on a drawing.
        for (int k = 0; k < 4; k++) {
            float a = 90f * k;
            c.drawLine(px(cx, r * 1.04f, a), py(cy, r * 1.04f, a), px(cx, r * 1.16f, a),
                    py(cy, r * 1.16f, a), paint);
        }
        for (int k = 0; k <= 27; k++) {
            float a = START + SWEEP * k / 27f;
            float from = k % 3 == 0 ? inner - size * 0.035f : inner;
            c.drawLine(px(cx, from, a), py(cy, from, a), px(cx, r, a), py(cy, r, a), paint);
        }
        // Corner brackets around the whole gauge.
        float half = size * 0.48f;
        float len = size * 0.06f;
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                float x = cx + sx * half;
                float y = cy + sy * half;
                c.drawLine(x, y, x - sx * len, y, paint);
                c.drawLine(x, y, x, y - sy * len, paint);
            }
        }
        if (has) {
            float sweep = Math.max(0.5f, SWEEP * frac);
            setArc(cx, cy, (r + inner) / 2f);
            stroke(lit, size * 0.045f, Paint.Cap.BUTT);
            c.drawArc(arc, START, sweep, false, paint);
            // Pointer on the scale.
            float a = START + sweep;
            c.save();
            c.rotate(a, cx, cy);
            path.reset();
            path.moveTo(cx + r + size * 0.012f, cy);
            path.lineTo(cx + r + size * 0.06f, cy - size * 0.022f);
            path.lineTo(cx + r + size * 0.06f, cy + size * 0.022f);
            path.close();
            fill(lit);
            c.drawPath(path, paint);
            c.restore();
        }
        centerText(c, cx, cy, inner, size, th, value, unit, label,
                warn ? th.warn : (has ? th.text : th.dim), size * 0.20f, cy - inner * 0.10f,
                cy + inner * 0.40f, cy + inner * 0.74f, th.dim);
    }

    // -- Orbit --

    private void dialOrbit(Canvas c, float cx, float cy, float size, Theme th, float frac,
            boolean has, boolean warn, int lit, String value, String unit, String label) {
        cy += size * 0.02f;
        float r = size / 2f - size * 0.13f;
        // Soft planet glow behind the number.
        for (int i = 3; i >= 1; i--) {
            fill(alpha(lit, 0x0D));
            c.drawCircle(cx, cy, r * (0.42f + 0.14f * i), paint);
        }
        // A tilted outer ring for depth.
        c.save();
        c.rotate(-18f, cx, cy);
        box.set(cx - r * 1.24f, cy - r * 0.36f, cx + r * 1.24f, cy + r * 0.36f);
        stroke(alpha(th.text, 0x30), size * 0.005f, Paint.Cap.BUTT);
        c.drawOval(box, paint);
        c.restore();
        // Dotted orbit.
        fill(alpha(th.text, 0x55));
        for (int k = 0; k <= 60; k++) {
            float a = START + SWEEP * k / 60f;
            c.drawCircle(px(cx, r, a), py(cy, r, a), size * 0.005f, paint);
        }
        if (has) {
            float sweep = Math.max(0.5f, SWEEP * frac);
            setArc(cx, cy, r);
            glowArc(c, sweep, size * 0.02f, lit);
            stroke(lit, size * 0.02f, Paint.Cap.ROUND);
            c.drawArc(arc, START, sweep, false, paint);
            // The moon riding the end of the arc.
            float mx = px(cx, r, START + sweep);
            float my = py(cy, r, START + sweep);
            fill(alpha(lit, 0x40));
            c.drawCircle(mx, my, size * 0.06f, paint);
            fill(warn ? th.warn : 0xFFE8EEFF);
            c.drawCircle(mx, my, size * 0.036f, paint);
            fill(0xFFB9C2DD);
            c.drawCircle(mx + size * 0.010f, my + size * 0.008f, size * 0.010f, paint);
            c.drawCircle(mx - size * 0.014f, my - size * 0.006f, size * 0.007f, paint);
        }
        centerText(c, cx, cy, r, size, th, value, unit, label,
                warn ? th.warn : (has ? th.text : th.dim), size * 0.25f, cy, cy + r * 0.52f,
                cy + r * 0.95f, th.text);
    }

    // -- styles shared by every theme --

    private void drawSegments(Canvas c, RectF b, Theme th, float frac, boolean has,
            boolean warn, int lit, String value, String unit, String label) {
        float size = Math.min(b.width(), b.height());
        float cx = b.centerX();
        float cy = b.centerY() + size * 0.02f;
        float r = size / 2f - size * 0.10f;
        float outer = r + size * 0.02f;
        float inner = outer - size * 0.075f;
        int[] heat = th.dial == Theme.DIAL_FIRE ? heat(lit) : null;
        int count = has ? Math.round(frac * (SEGMENTS - 1)) : -1;
        for (int i = 0; i < SEGMENTS; i++) {
            float f = i / (float) (SEGMENTS - 1);
            float a = START + SWEEP * f;
            int color = i <= count ? (heat != null ? stopColor(heat, f) : lit) : th.track;
            stroke(color, size * (th.isLight() ? 0.022f : 0.014f), Paint.Cap.ROUND);
            c.drawLine(px(cx, inner, a), py(cy, inner, a), px(cx, outer, a), py(cy, outer, a),
                    paint);
        }
        centerText(c, cx, cy, r, size, th, value, unit, label,
                warn ? lit : (has ? th.text : th.dim), size * 0.25f, cy, cy + r * 0.50f,
                cy + r * 0.93f, th.text);
    }

    private void drawBar(Canvas c, RectF b, Theme th, float frac, boolean has, boolean warn,
            int lit, String value, String unit, String label) {
        float w = b.width();
        float h = b.height();
        float base = Math.min(h, w * 0.55f);
        float left = b.left + w * 0.06f;
        float right = b.right - w * 0.06f;
        float barY = b.centerY() + base * 0.34f;

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setTextAlign(Paint.Align.LEFT);
        labelFont(th, th.isLight() ? 0.06f : 0.16f);
        paint.setColor(th.dial == Theme.DIAL_FIRE ? lit : th.text);
        fit(label, base * 0.13f, (right - left) * 0.9f);
        c.drawText(label, left, b.centerY() - base * 0.30f, paint);

        valueFont(th);
        paint.setColor(warn ? lit : (has ? th.text : th.dim));
        float vs = fit(value, base * 0.42f, (right - left) * 0.62f);
        float baseline = b.centerY() + base * 0.17f;
        c.drawText(value, left, baseline, paint);
        float valueWidth = paint.measureText(value);

        labelFont(th, 0.08f);
        paint.setColor(th.dim);
        paint.setTextSize(base * 0.13f);
        c.drawText(unit, left + valueWidth + vs * 0.22f, baseline, paint);

        float thick = base * (th.isLight() ? 0.10f : 0.07f);
        stroke(th.track, thick * 0.7f, Paint.Cap.ROUND);
        c.drawLine(left, barY, right, barY, paint);
        if (has) {
            float end = left + Math.max(1f, (right - left) * frac);
            if (th.glow) {
                stroke(alpha(lit, 0x24), thick * 2.6f, Paint.Cap.ROUND);
                c.drawLine(left, barY, end, barY, paint);
            }
            stroke(lit, thick, Paint.Cap.ROUND);
            if (th.dial == Theme.DIAL_FIRE) {
                int[] heat = heat(lit);
                paint.setColor(0xFFFFFFFF);
                paint.setShader(new LinearGradient(left, 0, right, 0, heat[1], heat[3],
                        Shader.TileMode.CLAMP));
            }
            c.drawLine(left, barY, end, barY, paint);
            paint.setShader(null);
            if (th.dial == Theme.DIAL_CANDY) {
                heart(c, end, barY, thick * 0.95f, 0xFFFF5C8A);
            } else if (th.dial == Theme.DIAL_CAT) {
                fill(0xFFFFFFFF);
                c.drawCircle(end, barY, thick * 0.55f, paint);
                stroke(lit, thick * 0.18f, Paint.Cap.ROUND);
                c.drawCircle(end, barY, thick * 0.55f, paint);
            }
        }
    }

    private void drawNumber(Canvas c, RectF b, Theme th, boolean has, boolean warn, int lit,
            String value, String unit, String label) {
        float w = b.width();
        float h = b.height();
        float base = Math.min(h, w * 0.6f);
        float cx = b.centerX();
        float cy = b.centerY();

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setTextAlign(Paint.Align.CENTER);
        labelFont(th, th.isLight() ? 0.06f : 0.16f);
        paint.setColor(th.isLight() ? mix(lit, th.text, 0.35f) : lit);
        fit(label, base * 0.12f, w * 0.88f);
        c.drawText(label, cx, cy - base * 0.30f, paint);

        valueFont(th);
        paint.setColor(warn ? th.warn : (has ? th.text : th.dim));
        float vs = fit(value, base * 0.50f, w * 0.84f);
        c.drawText(value, cx, cy + vs * 0.36f, paint);

        labelFont(th, 0.08f);
        paint.setColor(th.dim);
        paint.setTextSize(base * 0.12f);
        c.drawText(unit, cx, cy + base * 0.40f, paint);
    }

    /** Renders a square gauge image for Android Auto. */
    public Bitmap toBitmap(int sizePx, Gauge g, double metric, boolean imperial, int color,
            Theme th) {
        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        fill(th.isLight() ? th.bgTop : mix(th.bgTop, 0xFF1A1C20, 0.5f));
        float r = sizePx * 0.12f;
        box.set(0, 0, sizePx, sizePx);
        c.drawRoundRect(box, r, r, paint);
        draw(c, new RectF(0, 0, sizePx, sizePx), g, metric, metric, imperial, STYLE_RING, color,
                th, 0L);
        return bmp;
    }
}
