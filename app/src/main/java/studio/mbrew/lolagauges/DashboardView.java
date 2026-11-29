package studio.mbrew.lolagauges;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import studio.mbrew.lolagauges.obd.Gauge;
import studio.mbrew.lolagauges.obd.ObdManager;

/**
 * The full-screen dashboard. Gauges sit anywhere on the screen at any size. Holding a gauge
 * switches to edit mode, where gauges can be dragged, resized from the corner handle or by
 * pinching, restyled and removed.
 */
public final class DashboardView extends View {

    public interface Listener {
        void onTap();

        void onEditChanged(boolean editing);

        void onSelectionChanged(DashItem selected);
    }

    private static final int MODE_NONE = 0;
    private static final int MODE_PENDING = 1;
    private static final int MODE_MOVE = 2;
    private static final int MODE_RESIZE = 3;

    private final ObdManager obd;
    private final GaugeRenderer renderer = new GaugeRenderer();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Map<String, Double> shown = new HashMap<>();
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private final float density;
    private final float touchSlop;

    private List<DashItem> items = new ArrayList<>();
    /** True while the layout is the automatic grid (nothing saved for this orientation). */
    private boolean auto = true;
    private String autoSignature = "";
    private boolean editing;
    private DashItem selected;
    private int mode = MODE_NONE;
    private boolean changed;
    private float grabX;
    private float grabY;
    private float downX;
    private float downY;
    private boolean imperial;
    private Listener listener;

    public DashboardView(Context context) {
        super(context);
        obd = ObdManager.get(context);
        density = getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setBackgroundColor(GaugeRenderer.COLOR_BG);
        setHapticFeedbackEnabled(true);

        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (editing) {
                    return;
                }
                // Hold a gauge: start editing and pick it up straight away.
                setEditing(true);
                DashItem hit = itemAt(e.getX(), e.getY());
                select(hit);
                if (hit != null) {
                    grab(hit, e.getX(), e.getY());
                    mode = MODE_MOVE;
                }
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (editing) {
                    boolean onSelectedHandle = selected != null
                            && onHandle(selected, e.getX(), e.getY());
                    if (!onSelectedHandle) {
                        select(itemAt(e.getX(), e.getY()));
                    }
                } else if (listener != null) {
                    listener.onTap();
                }
                return true;
            }
        });

        pinch = new ScaleGestureDetector(context,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector d) {
                        if (!editing || selected == null) {
                            return false;
                        }
                        float f = d.getScaleFactor();
                        float cx = selected.x + selected.w / 2f;
                        float cy = selected.y + selected.h / 2f;
                        float w = clamp(selected.w * f, minW(), 1f);
                        float h = clamp(selected.h * f, minH(), 1f);
                        selected.w = w;
                        selected.h = h;
                        selected.x = clamp(cx - w / 2f, 0f, 1f - w);
                        selected.y = clamp(cy - h / 2f, 0f, 1f - h);
                        changed = true;
                        invalidate();
                        return true;
                    }
                });
    }

    public void setListener(Listener l) {
        listener = l;
    }

    // ---- layout ----------------------------------------------------------------------------

    private boolean landscape() {
        return getWidth() > getHeight();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        reload();
    }

    /** Loads the layout for the current orientation. */
    public void reload() {
        if (getWidth() == 0) {
            return;
        }
        List<DashItem> saved = DashStore.load(getContext(), landscape());
        if (saved != null) {
            items = saved;
            auto = false;
        } else {
            auto = true;
            autoSignature = "";
            rebuildAuto(true);
        }
        select(null);
        invalidate();
    }

    /**
     * Rebuilds the automatic grid when the gauges the car offers (or the theme) changed. While
     * editing it is left alone so nothing jumps under the finger, unless forced.
     */
    private void rebuildAuto(boolean force) {
        if (!auto || getWidth() == 0 || (editing && !force)) {
            return;
        }
        List<Gauge> gauges = obd.defaultGauges();
        int style = Prefs.themeStyle(getContext());
        int color = Prefs.themeColor(getContext());
        StringBuilder sig = new StringBuilder(landscape() ? "L" : "P");
        sig.append(style).append('/').append(color).append('/');
        for (Gauge g : gauges) {
            sig.append(g.key).append(',');
        }
        if (force || !sig.toString().equals(autoSignature)) {
            autoSignature = sig.toString();
            items = DashStore.autoLayout(gauges, landscape(), style, color);
        }
    }

    private void save() {
        auto = false;
        DashStore.save(getContext(), landscape(), items);
    }

    /** Called about ten times a second by the activity. */
    public void tick(boolean imperial) {
        this.imperial = imperial;
        rebuildAuto(false);
        // Tell the connection which gauges are on screen, so only those are polled.
        obd.setPhoneKeys(keysOnScreen());
        invalidate();
    }

    // ---- edit actions used by the toolbar --------------------------------------------------

    public boolean isEditing() {
        return editing;
    }

    public DashItem selected() {
        return selected;
    }

    public void setEditing(boolean on) {
        if (editing == on) {
            return;
        }
        editing = on;
        mode = MODE_NONE;
        if (!on) {
            select(null);
            autoSignature = ""; // lets the automatic grid catch up with the car
        }
        if (listener != null) {
            listener.onEditChanged(on);
        }
        invalidate();
    }

    public List<String> keysOnScreen() {
        List<String> keys = new ArrayList<>();
        for (DashItem i : items) {
            keys.add(i.key);
        }
        return keys;
    }

    public void addGauge(Gauge g) {
        float w = Math.max(minW(), landscape() ? 0.22f : 0.46f);
        float h = Math.max(minH(), landscape() ? 0.46f : 0.22f);
        DashItem item = new DashItem(g.key, (1f - w) / 2f, (1f - h) / 2f, w, h,
                Prefs.themeStyle(getContext()), Prefs.themeColor(getContext()));
        items.add(item);
        save();
        select(item);
        invalidate();
    }

    public void removeSelected() {
        if (selected != null) {
            items.remove(selected);
            save();
            select(null);
            invalidate();
        }
    }

    public void setSelectedStyle(int style) {
        if (selected != null) {
            selected.style = style;
            save();
            invalidate();
        }
    }

    public void setSelectedColor(int color) {
        if (selected != null) {
            selected.color = color;
            save();
            invalidate();
        }
    }

    /** Themes every gauge, in both the landscape and the portrait layout. */
    public void setAllColors(int color) {
        Prefs.setThemeColor(getContext(), color);
        DashStore.restyleAll(getContext(), color, null);
        for (DashItem i : items) {
            i.color = color;
        }
        if (!auto) {
            save();
        }
        invalidate();
    }

    /** Same, for the gauge style. */
    public void setAllStyles(int style) {
        Prefs.setThemeStyle(getContext(), style);
        DashStore.restyleAll(getContext(), null, style);
        for (DashItem i : items) {
            i.style = style;
        }
        if (!auto) {
            save();
        }
        invalidate();
    }

    /**
     * Places the selected gauge by numbers. All four are fractions of the screen (0..1) and
     * are pulled back inside the screen and above the minimum size if needed.
     */
    public void setSelectedBounds(float x, float y, float w, float h) {
        if (selected == null) {
            return;
        }
        selected.w = clamp(w, minW(), 1f);
        selected.h = clamp(h, minH(), 1f);
        selected.x = clamp(x, 0f, 1f - selected.w);
        selected.y = clamp(y, 0f, 1f - selected.h);
        save();
        if (listener != null) {
            listener.onSelectionChanged(selected);
        }
        invalidate();
    }

    /** Switches this orientation to a premade layout (0 = the automatic grid). */
    public void applyPreset(int which) {
        List<DashItem> preset = Presets.build(which, landscape(), obd,
                Prefs.themeColor(getContext()));
        select(null);
        if (preset == null) {
            DashStore.clear(getContext(), landscape());
            auto = true;
            rebuildAuto(true);
        } else {
            items = preset;
            save();
        }
        invalidate();
    }

    private void select(DashItem item) {
        if (selected == item) {
            return;
        }
        selected = item;
        if (item != null) {
            // Bring to the front.
            items.remove(item);
            items.add(item);
        }
        if (listener != null) {
            listener.onSelectionChanged(item);
        }
        invalidate();
    }

    // ---- touch -----------------------------------------------------------------------------

    private float minW() {
        return Math.min(1f, 60 * density / Math.max(1, getWidth()));
    }

    private float minH() {
        return Math.min(1f, 60 * density / Math.max(1, getHeight()));
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Snaps a pixel position to an 8dp grid so gauges line up easily. */
    private float snap(float px) {
        float step = 8 * density;
        return Math.round(px / step) * step;
    }

    private void toRect(DashItem i) {
        rect.set(i.x * getWidth(), i.y * getHeight(), (i.x + i.w) * getWidth(),
                (i.y + i.h) * getHeight());
    }

    private DashItem itemAt(float x, float y) {
        for (int n = items.size() - 1; n >= 0; n--) {
            DashItem i = items.get(n);
            toRect(i);
            if (rect.contains(x, y)) {
                return i;
            }
        }
        return null;
    }

    private boolean onHandle(DashItem i, float x, float y) {
        toRect(i);
        float reach = 30 * density;
        return Math.abs(x - rect.right) < reach && Math.abs(y - rect.bottom) < reach;
    }

    private void grab(DashItem i, float x, float y) {
        grabX = x - i.x * getWidth();
        grabY = y - i.y * getHeight();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (editing) {
            pinch.onTouchEvent(e);
        }
        gestures.onTouchEvent(e);
        float x = e.getX();
        float y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                mode = MODE_NONE;
                if (editing) {
                    if (selected != null && onHandle(selected, x, y)) {
                        mode = MODE_RESIZE;
                    } else {
                        DashItem hit = itemAt(x, y);
                        if (hit != null) {
                            select(hit);
                            grab(hit, x, y);
                            mode = MODE_PENDING;
                        }
                    }
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                mode = MODE_NONE; // second finger: pinch takes over
                break;
            case MotionEvent.ACTION_MOVE:
                if (!editing || selected == null || pinch.isInProgress()) {
                    break;
                }
                if (mode == MODE_PENDING
                        && Math.hypot(x - downX, y - downY) > touchSlop) {
                    mode = MODE_MOVE;
                }
                if (mode == MODE_MOVE) {
                    selected.x = clamp(snap(x - grabX) / getWidth(), 0f, 1f - selected.w);
                    selected.y = clamp(snap(y - grabY) / getHeight(), 0f, 1f - selected.h);
                    changed = true;
                    invalidate();
                } else if (mode == MODE_RESIZE) {
                    float right = snap(x) / getWidth();
                    float bottom = snap(y) / getHeight();
                    selected.w = clamp(right - selected.x, minW(), 1f - selected.x);
                    selected.h = clamp(bottom - selected.y, minH(), 1f - selected.y);
                    changed = true;
                    invalidate();
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mode = MODE_NONE;
                if (changed) {
                    changed = false;
                    save();
                    if (listener != null) {
                        listener.onSelectionChanged(selected); // lets the toolbar move aside
                    }
                }
                break;
            default:
                break;
        }
        return true;
    }

    // ---- drawing ---------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        boolean animating = false;
        boolean filter = !editing && obd.knowsSupport();
        int drawn = 0;
        for (DashItem i : items) {
            if (i.gauge == null || (filter && !obd.isSupported(i.gauge))) {
                continue;
            }
            drawn++;
            toRect(i);
            if (editing) {
                float r = 14 * density;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(i == selected ? 0x1FFFFFFF : 0x0DFFFFFF);
                canvas.drawRoundRect(rect, r, r, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth((i == selected ? 2f : 1f) * density);
                paint.setColor(i == selected ? i.color : 0x33FFFFFF);
                canvas.drawRoundRect(rect, r, r, paint);
            }

            // Ease the bar/arc towards the newest reading.
            double actual = obd.value(i.gauge);
            Double prev = shown.get(i.key);
            double show = actual;
            if (!Double.isNaN(actual) && prev != null && !Double.isNaN(prev)) {
                double span = i.gauge.max - i.gauge.min;
                show = prev + (actual - prev) * 0.22;
                if (Math.abs(actual - show) < span * 0.001) {
                    show = actual;
                } else {
                    animating = true;
                }
            }
            shown.put(i.key, show);

            renderer.draw(canvas, rect, i.gauge, show, actual, imperial, i.style, i.color);

            if (editing && i == selected) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(i.color);
                canvas.drawCircle(rect.right - 4 * density, rect.bottom - 4 * density,
                        11 * density, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2 * density);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setColor(0xFF000000);
                float hx = rect.right - 4 * density;
                float hy = rect.bottom - 4 * density;
                float a = 4 * density;
                canvas.drawLine(hx - a, hy + a, hx + a, hy - a, paint);
            }
        }
        if (drawn == 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setColor(GaugeRenderer.COLOR_DIM);
            paint.setTextSize(16 * density);
            canvas.drawText(editing ? "Tap Add to place a gauge"
                            : "No gauges to show \u2014 hold the screen to edit",
                    getWidth() / 2f, getHeight() / 2f, paint);
            paint.setTextAlign(Paint.Align.LEFT);
        }
        if (animating) {
            postInvalidateOnAnimation();
        }
    }
}
