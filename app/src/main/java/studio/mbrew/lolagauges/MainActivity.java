package studio.mbrew.lolagauges;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import studio.mbrew.lolagauges.obd.Gauge;
import studio.mbrew.lolagauges.obd.GaugeInfo;
import studio.mbrew.lolagauges.obd.ObdManager;

/**
 * The phone screen: a full-screen dashboard. Tapping shows a small status bar with the
 * connect button and menu; holding a gauge opens edit mode with its own toolbar.
 */
public final class MainActivity extends Activity implements DashboardView.Listener {

    private static final int REQ_PERMS = 7;
    private static final long BAR_VISIBLE_MS = 4000;

    /** Set when the user pressed Stop, so rotating or reopening does not reconnect. */
    private static boolean userStopped;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ObdManager obd;
    private DashboardView dashboard;
    private LinearLayout topBar;
    private LinearLayout editBar;
    private HorizontalScrollView editScroll;
    private TextView statusView;
    private TextView connectButton;
    private TextView styleButton;
    private TextView colorButton;
    private TextView removeButton;
    private TextView sizeButton;
    private LinearLayout sizePanel;
    private TextView sizeTitle;
    private CheckBox squareBox;
    private SliderRow rowSide;
    private SliderRow rowWidth;
    private SliderRow rowHeight;
    private SliderRow rowLeft;
    private SliderRow rowTop;
    private boolean syncing;
    private ScrollView infoPanel;
    private TextView infoTitle;
    private TextView infoNow;
    private TextView infoBody;
    private Gauge infoGauge;
    private String infoShown = "";
    private long barVisibleUntil;
    private Runnable afterPermission;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 100);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        obd = ObdManager.get(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(GaugeRenderer.COLOR_BG);

        dashboard = new DashboardView(this);
        dashboard.setListener(this);
        root.addView(dashboard, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Status bar: shown on tap, and whenever the car is not live.
        topBar = pill();
        statusView = text("", 13, GaugeRenderer.COLOR_DIM);
        statusView.setPadding(dp(8), 0, dp(12), 0);
        statusView.setMaxLines(2);
        topBar.addView(statusView, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        connectButton = barButton("Connect", v -> onConnectPressed());
        connectButton.setTextColor(0xFFFFFFFF);
        GradientDrawable red = new GradientDrawable();
        red.setColor(GaugeRenderer.COLORS[0]);
        red.setCornerRadius(dp(18));
        connectButton.setBackground(red);
        topBar.addView(connectButton);
        topBar.addView(barButton("Edit", v -> dashboard.setEditing(true)));
        TextView menu = barButton("⋮", this::showMenu);
        menu.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        menu.setContentDescription("Menu");
        topBar.addView(menu);
        // Narrow enough to fit in portrait too (the activity is not recreated on rotation).
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int barWidth = Math.min(dp(420), Math.min(dm.widthPixels, dm.heightPixels) - dp(24));
        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(barWidth,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        topLp.setMargins(dp(12), dp(14), dp(12), 0);
        root.addView(topBar, topLp);

        // Edit toolbar. It scrolls sideways if the screen is too narrow for every button.
        editBar = new LinearLayout(this);
        editBar.setOrientation(LinearLayout.HORIZONTAL);
        editBar.setGravity(Gravity.CENTER_VERTICAL);
        editBar.addView(barButton("Add", v -> addGauge()));
        styleButton = barButton("Style", v -> pickStyle());
        colorButton = barButton("Color", v -> pickColor());
        sizeButton = barButton("Size", v -> openSizePanel());
        removeButton = barButton("Remove", v -> dashboard.removeSelected());
        editBar.addView(styleButton);
        editBar.addView(colorButton);
        editBar.addView(sizeButton);
        editBar.addView(removeButton);
        editBar.addView(barButton("Theme", v -> pickTheme()));
        editBar.addView(barButton("Layouts", v -> pickPreset()));
        TextView done = barButton("Done", v -> dashboard.setEditing(false));
        done.setTextColor(GaugeRenderer.COLORS[2]);
        editBar.addView(done);
        for (int i = 0; i < editBar.getChildCount(); i++) {
            editBar.getChildAt(i).setPadding(dp(10), dp(9), dp(10), dp(9));
            ((TextView) editBar.getChildAt(i)).setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        }
        editScroll = new HorizontalScrollView(this);
        editScroll.setHorizontalScrollBarEnabled(false);
        editScroll.setPadding(dp(8), dp(6), dp(8), dp(6));
        editScroll.setClipToPadding(false);
        LinearLayout pillLook = pill();
        editScroll.setBackground(pillLook.getBackground());
        editScroll.setElevation(dp(8));
        editScroll.addView(editBar);
        editScroll.setVisibility(View.GONE);
        FrameLayout.LayoutParams editLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        editLp.setMargins(dp(8), dp(14), dp(8), dp(14));
        root.addView(editScroll, editLp);

        buildSizePanel(root);
        buildInfoPanel(root);

        setContentView(root);
        goFullScreen();
        onSelectionChanged(null);

        if (!Prefs.hintShown(this)) {
            Prefs.setHintShown(this);
            Toast.makeText(this, "Tap a gauge to learn about it. Hold a gauge to move, resize or restyle it.",
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!obd.isRunning() && !userStopped
                && (Prefs.demoMode(this) || Prefs.adapterAddress(this) != null)) {
            connect();
        }
        handler.post(tick);
        ServiceReminder.check(this);
        HealthNotifier.check(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
        obd.setPhoneKeys(null); // the phone screen is no longer showing anything
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            goFullScreen();
        }
    }

    /** Hides the status and navigation bars and draws under the camera cut-out. */
    @SuppressWarnings("deprecation")
    private void goFullScreen() {
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    // ---- live refresh ----------------------------------------------------------------------

    private void refresh() {
        dashboard.tick(Prefs.imperial(this));
        refreshInfo();

        String status = obd.status();
        if (!obd.isRunning() && !Prefs.demoMode(this)) {
            String name = Prefs.adapterName(this);
            status = name == null ? "Tap Connect to pick your OBD adapter"
                    : "Not connected — " + name;
        }
        ObdManager.State s = obd.state();
        boolean live = s == ObdManager.State.LIVE;
        float rate = obd.readingsPerSecond();
        if (live && rate > 0f) {
            status = String.format(Locale.US, "Live \u00B7 %.0f readings/s", rate);
        }
        statusView.setText(status);
        statusView.setTextColor(live ? GaugeRenderer.COLORS[2]
                : s == ObdManager.State.ERROR ? GaugeRenderer.COLORS[3] : GaugeRenderer.COLOR_DIM);
        connectButton.setText(obd.isRunning() ? "Stop" : "Connect");

        boolean showTop = !dashboard.isEditing()
                && (!live || SystemClock.uptimeMillis() < barVisibleUntil);
        topBar.setVisibility(showTop ? View.VISIBLE : View.GONE);
    }

    // ---- dashboard callbacks ---------------------------------------------------------------

    @Override
    public void onTap(DashItem item) {
        if (item != null && item.gauge != null && item.gauge != infoGauge) {
            // Tapped a gauge: explain it. The menu bar comes up too, so it is always reachable.
            openInfo(item);
            barVisibleUntil = SystemClock.uptimeMillis() + BAR_VISIBLE_MS;
        } else if (infoGauge != null) {
            closeInfo(); // tapped the same gauge again, or empty space
        } else {
            boolean showing = SystemClock.uptimeMillis() < barVisibleUntil;
            barVisibleUntil = showing ? 0 : SystemClock.uptimeMillis() + BAR_VISIBLE_MS;
        }
        refresh();
    }

    // ---- gauge information card ------------------------------------------------------------

    private void buildInfoPanel(FrameLayout root) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(14), dp(16));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        infoTitle = text("", 18, GaugeRenderer.COLOR_TEXT);
        infoTitle.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(infoTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView close = barButton("Close", v -> {
            closeInfo();
            refresh();
        });
        close.setTextColor(GaugeRenderer.COLORS[2]);
        head.addView(close);
        box.addView(head);

        infoNow = text("", 14, GaugeRenderer.COLOR_TEXT);
        infoNow.setPadding(0, dp(2), 0, dp(4));
        box.addView(infoNow);
        infoBody = text("", 14, GaugeRenderer.COLOR_TEXT);
        infoBody.setLineSpacing(dp(3), 1f);
        box.addView(infoBody);

        infoPanel = new ScrollView(this);
        infoPanel.setBackground(pill().getBackground());
        infoPanel.setElevation(dp(8));
        infoPanel.setClipToOutline(true);
        infoPanel.addView(box);
        infoPanel.setVisibility(View.GONE);
        root.addView(infoPanel, new FrameLayout.LayoutParams(dp(340),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));
    }

    private void openInfo(DashItem item) {
        infoGauge = item.gauge;
        infoShown = "";
        dashboard.setInfoKey(item.key);
        // Sit on the side of the screen away from the gauge, so it stays visible.
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        boolean landscape = dm.widthPixels > dm.heightPixels;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) infoPanel.getLayoutParams();
        if (landscape) {
            lp.gravity = (item.x + item.w / 2f < 0.5f ? Gravity.END : Gravity.START)
                    | Gravity.CENTER_VERTICAL;
            lp.width = dp(340);
        } else {
            lp.gravity = (item.y + item.h / 2f < 0.5f ? Gravity.BOTTOM : Gravity.TOP)
                    | Gravity.CENTER_HORIZONTAL;
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
        }
        lp.setMargins(dp(12), dp(12), dp(12), dp(12));
        infoPanel.setLayoutParams(lp);
        infoPanel.scrollTo(0, 0);
        infoPanel.setVisibility(View.VISIBLE);
    }

    private void closeInfo() {
        infoGauge = null;
        dashboard.setInfoKey(null);
        infoPanel.setVisibility(View.GONE);
    }

    /** Keeps the live number on the card current. */
    private void refreshInfo() {
        Gauge g = infoGauge;
        if (g == null) {
            return;
        }
        boolean imperial = Prefs.imperial(this);
        double now = obd.value(g);
        double peak = obd.peak(g);
        String unit = g.displayUnit(imperial);
        String line = "Now: " + g.format(now, imperial) + " " + unit;
        if (!Double.isNaN(peak)) {
            line += "   \u00B7   Highest this session: " + g.format(peak, imperial) + " " + unit;
        }
        boolean warn = g.isWarning(now);
        boolean missing = obd.knowsSupport() && !obd.isSupported(g);
        String key = g.key + imperial + line + warn + missing;
        if (key.equals(infoShown)) {
            return;
        }
        infoShown = key;
        infoTitle.setText(g.label);
        infoNow.setText(missing ? "Your car does not report this reading."
                : warn ? line + "\nOutside the normal range right now." : line);
        infoNow.setTextColor(warn || missing ? GaugeRenderer.COLORS[3]
                : GaugeRenderer.COLORS[2]);
        GaugeInfo info = GaugeInfo.get(g, imperial);
        android.text.SpannableStringBuilder body = new android.text.SpannableStringBuilder();
        section(body, "What it is", info.what);
        section(body, "Normal readings", info.normal);
        if (!info.watch.isEmpty()) {
            section(body, "What to watch for", info.watch);
        }
        infoBody.setText(body);
    }

    private void section(android.text.SpannableStringBuilder out, String heading, String text) {
        int start = out.length();
        out.append(heading.toUpperCase(Locale.US)).append("\n");
        out.setSpan(new android.text.style.ForegroundColorSpan(GaugeRenderer.COLOR_DIM), start,
                out.length(), 0);
        out.setSpan(new android.text.style.RelativeSizeSpan(0.82f), start, out.length(), 0);
        out.append(text).append("\n\n");
    }

    @Override
    public void onEditChanged(boolean editing) {
        editScroll.setVisibility(editing ? View.VISIBLE : View.GONE);
        if (editing) {
            closeInfo(); // holding a gauge to move it puts the card away
        }
        if (!editing) {
            sizePanel.setVisibility(View.GONE);
        }
        barVisibleUntil = 0;
        refresh();
    }

    @Override
    public void onSelectionChanged(DashItem selected) {
        // Size and Remove need a gauge. Style and Color also work on every gauge at once.
        float alpha = selected == null ? 0.35f : 1f;
        sizeButton.setAlpha(alpha);
        removeButton.setAlpha(alpha);
        if (sizePanel.getVisibility() == View.VISIBLE) {
            if (selected == null) {
                closeSizePanel();
            } else {
                syncSizePanel();
            }
        }

        // Keep the toolbar out of the way: it sits in the half of the screen the selected
        // gauge is not in.
        boolean gaugeInTopHalf = selected != null && selected.y + selected.h / 2f < 0.5f;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) editScroll.getLayoutParams();
        int gravity = (gaugeInTopHalf ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL;
        if (lp.gravity != gravity) {
            lp.gravity = gravity;
            editScroll.setLayoutParams(lp);
        }
    }

    // ---- edit toolbar ----------------------------------------------------------------------

    private void addGauge() {
        List<String> onScreen = dashboard.keysOnScreen();
        final List<Gauge> choices = new ArrayList<>();
        for (Gauge g : Gauge.ALL) {
            if (!onScreen.contains(g.key)) {
                choices.add(g);
            }
        }
        if (choices.isEmpty()) {
            toast("Every gauge is already on the screen");
            return;
        }
        String[] names = new String[choices.size()];
        for (int i = 0; i < names.length; i++) {
            Gauge g = choices.get(i);
            boolean missing = obd.knowsSupport() && !obd.isSupported(g);
            names[i] = g.label + (missing ? "  (not available on this car)" : "");
        }
        new AlertDialog.Builder(this)
                .setTitle("Add a gauge")
                .setItems(names, (d, which) -> dashboard.addGauge(choices.get(which)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void pickStyle() {
        new AlertDialog.Builder(this)
                .setTitle("Gauge style")
                .setItems(GaugeRenderer.STYLE_NAMES, (d, which) -> askScope("style",
                        () -> dashboard.setSelectedStyle(which),
                        () -> dashboard.setAllStyles(which)))
                .show();
    }

    private void pickColor() {
        new AlertDialog.Builder(this)
                .setTitle("Gauge color")
                .setItems(GaugeRenderer.COLOR_NAMES, (d, which) -> askScope("color",
                        () -> dashboard.setSelectedColor(GaugeRenderer.COLORS[which]),
                        () -> dashboard.setAllColors(GaugeRenderer.COLORS[which])))
                .show();
    }

    /** After picking a style or colour: just the selected gauge, or every gauge? */
    private void askScope(String what, Runnable one, Runnable all) {
        if (dashboard.selected() == null) {
            all.run();
            toast("Applied to every gauge. Tap a gauge first to change only that one.");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Apply this " + what + " to\u2026")
                .setItems(new String[] {"This gauge only", "All gauges (both orientations)"},
                        (d, which) -> (which == 0 ? one : all).run())
                .show();
    }

    private void pickPreset() {
        String[] rows = new String[Presets.NAMES.length];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = Presets.NAMES[i] + "\n" + Presets.DESCRIPTIONS[i];
        }
        new AlertDialog.Builder(this)
                .setTitle("Premade layouts")
                .setItems(rows, (d, which) -> new AlertDialog.Builder(this)
                        .setTitle("Use \"" + Presets.NAMES[which] + "\"?")
                        .setMessage("This replaces the current layout for this screen "
                                + "orientation. The other orientation is not changed.")
                        .setPositiveButton("Use it", (d2, w) -> dashboard.applyPreset(which))
                        .setNegativeButton("Cancel", null)
                        .show())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void pickTheme() {
        String[] rows = new String[Theme.ALL.length];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = Theme.ALL[i].name + "\n" + Theme.ALL[i].blurb;
        }
        new AlertDialog.Builder(this)
                .setTitle("Themes")
                .setItems(rows, (d, which) -> dashboard.applyTheme(which))
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---- size panel ------------------------------------------------------------------------

    /** One line of the size panel: name, minus, slider, plus, value. */
    private static final class SliderRow {
        LinearLayout line;
        SeekBar bar;
        TextView value;
    }

    /**
     * A small panel that sits beside the gauge (not a pop-up), so the gauge can be watched
     * while its size and position are adjusted with sliders or the +/- buttons.
     */
    private void buildSizePanel(FrameLayout root) {
        sizePanel = pill();
        sizePanel.setOrientation(LinearLayout.VERTICAL);
        sizePanel.setPadding(dp(14), dp(8), dp(10), dp(8));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        sizeTitle = text("", 14, GaugeRenderer.COLOR_TEXT);
        sizeTitle.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(sizeTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView done = barButton("Done", v -> closeSizePanel());
        done.setTextColor(GaugeRenderer.COLORS[2]);
        head.addView(done);
        sizePanel.addView(head);

        squareBox = new CheckBox(this);
        squareBox.setText("Keep square (untick to set width and height freely)");
        squareBox.setTextColor(GaugeRenderer.COLOR_TEXT);
        squareBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        squareBox.setOnCheckedChangeListener((box, checked) -> {
            if (!syncing) {
                dashboard.setSelectedSquare(checked);
                syncSizePanel();
            }
        });
        sizePanel.addView(squareBox);

        rowSide = sliderRow("Size", commit ->
                dashboard.setSelectedSide(rowSide.bar.getProgress() / 1000f, commit));
        rowWidth = sliderRow("Width", commit -> dashboard.setSelectedSize(
                rowWidth.bar.getProgress() / 1000f, rowHeight.bar.getProgress() / 1000f, commit));
        rowHeight = sliderRow("Height", commit -> dashboard.setSelectedSize(
                rowWidth.bar.getProgress() / 1000f, rowHeight.bar.getProgress() / 1000f, commit));
        rowLeft = sliderRow("Left", commit -> dashboard.setSelectedPosition(
                rowLeft.bar.getProgress() / 1000f, rowTop.bar.getProgress() / 1000f, commit));
        rowTop = sliderRow("Top", commit -> dashboard.setSelectedPosition(
                rowLeft.bar.getProgress() / 1000f, rowTop.bar.getProgress() / 1000f, commit));

        sizePanel.setVisibility(View.GONE);
        root.addView(sizePanel, new FrameLayout.LayoutParams(dp(310),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));
    }

    private interface Apply {
        void run(boolean commit);
    }

    private SliderRow sliderRow(String name, final Apply apply) {
        final SliderRow row = new SliderRow();
        row.line = new LinearLayout(this);
        row.line.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = text(name, 12, GaugeRenderer.COLOR_DIM);
        row.line.addView(label, new LinearLayout.LayoutParams(dp(44),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        row.bar = new SeekBar(this);
        row.bar.setMax(1000);
        TextView minus = barButton("\u2212", v -> {
            row.bar.setProgress(Math.max(0, row.bar.getProgress() - 5));
            apply.run(true);
        });
        TextView plus = barButton("+", v -> {
            row.bar.setProgress(Math.min(1000, row.bar.getProgress() + 5));
            apply.run(true);
        });
        minus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        plus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        minus.setPadding(dp(10), dp(4), dp(10), dp(4));
        plus.setPadding(dp(10), dp(4), dp(10), dp(4));
        row.line.addView(minus);
        row.line.addView(row.bar, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.line.addView(plus);
        row.value = text("", 12, GaugeRenderer.COLOR_TEXT);
        row.value.setGravity(Gravity.END);
        row.line.addView(row.value, new LinearLayout.LayoutParams(dp(46),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        row.bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && !syncing) {
                    apply.run(false); // live preview while sliding
                    row.value.setText(String.format(Locale.US, "%.1f%%", progress / 10f));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                apply.run(true);
                syncSizePanel();
            }
        });
        sizePanel.addView(row.line);
        return row;
    }

    private void openSizePanel() {
        DashItem item = dashboard.selected();
        if (item == null) {
            toast("Tap a gauge first");
            return;
        }
        // Sit on the side of the screen away from the gauge.
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        boolean landscape = dm.widthPixels > dm.heightPixels;
        int gravity;
        if (landscape) {
            gravity = (item.x + item.w / 2f < 0.5f ? Gravity.END : Gravity.START)
                    | Gravity.CENTER_VERTICAL;
        } else {
            gravity = (item.y + item.h / 2f < 0.5f ? Gravity.BOTTOM : Gravity.TOP)
                    | Gravity.CENTER_HORIZONTAL;
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) sizePanel.getLayoutParams();
        lp.gravity = gravity;
        lp.setMargins(dp(12), dp(12), dp(12), dp(12));
        sizePanel.setLayoutParams(lp);
        sizePanel.setVisibility(View.VISIBLE);
        editScroll.setVisibility(View.GONE);
        syncSizePanel();
    }

    private void closeSizePanel() {
        sizePanel.setVisibility(View.GONE);
        if (dashboard.isEditing()) {
            editScroll.setVisibility(View.VISIBLE);
        }
    }

    /** Makes the sliders and numbers match the selected gauge. */
    private void syncSizePanel() {
        DashItem item = dashboard.selected();
        if (item == null) {
            return;
        }
        syncing = true;
        sizeTitle.setText(item.gauge.label + ": size and position");
        squareBox.setChecked(item.square);
        rowSide.line.setVisibility(item.square ? View.VISIBLE : View.GONE);
        rowWidth.line.setVisibility(item.square ? View.GONE : View.VISIBLE);
        rowHeight.line.setVisibility(item.square ? View.GONE : View.VISIBLE);
        setRow(rowSide, dashboard.selectedSide());
        setRow(rowWidth, item.w);
        setRow(rowHeight, item.h);
        setRow(rowLeft, item.x);
        setRow(rowTop, item.y);
        syncing = false;
    }

    private void setRow(SliderRow row, float fraction) {
        row.bar.setProgress(Math.round(fraction * 1000f));
        row.value.setText(String.format(Locale.US, "%.1f%%", fraction * 100f));
    }

    // ---- connecting ------------------------------------------------------------------------

    private void onConnectPressed() {
        if (obd.isRunning()) {
            userStopped = true;
            obd.stop();
            ObdService.stop(this);
            return;
        }
        if (Prefs.demoMode(this)) {
            connect();
        } else if (Prefs.adapterAddress(this) == null) {
            chooseAdapter();
        } else {
            connect();
        }
    }

    private void connect() {
        userStopped = false;
        if (Prefs.demoMode(this)) {
            obd.start();
            return;
        }
        withBluetoothPermission(() -> {
            obd.start();
            ObdService.start(this);
        });
    }

    private void withBluetoothPermission(Runnable action) {
        if (ObdManager.hasBluetoothPermission(this) && canScan()) {
            action.run();
            return;
        }
        afterPermission = action;
        List<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            // One "Nearby devices" prompt covers both of these.
            perms.add(Manifest.permission.BLUETOOTH_CONNECT);
            perms.add(Manifest.permission.BLUETOOTH_SCAN);
        } else {
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION); // needed to search on older Android
        }
        if (Build.VERSION.SDK_INT >= 33) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        requestPermissions(perms.toArray(new String[0]), REQ_PERMS);
    }

    /** Whether the app may search for Bluetooth LE adapters. */
    private boolean canScan() {
        String perm = Build.VERSION.SDK_INT >= 31 ? Manifest.permission.BLUETOOTH_SCAN
                : Manifest.permission.ACCESS_FINE_LOCATION;
        return checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQ_PERMS) {
            return;
        }
        Runnable action = afterPermission;
        afterPermission = null;
        if (ObdManager.hasBluetoothPermission(this)) {
            if (action != null) {
                action.run();
            }
        } else {
            userStopped = true;
            new AlertDialog.Builder(this)
                    .setTitle("Bluetooth permission needed")
                    .setMessage("Lolla Gauges needs the \"Nearby devices\" permission to talk to "
                            + "the OBD adapter. You can allow it in the app's settings.")
                    .setPositiveButton("Open settings", (d, w) -> startActivity(new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + getPackageName()))))
                    .setNegativeButton("Cancel", null)
                    .show();
        }
    }

    /**
     * Shows paired adapters and searches for Bluetooth LE ones (which are not paired in
     * Android's settings, e.g. the Veepeak OBDCheck BLE).
     */
    private void chooseAdapter() {
        withBluetoothPermission(() -> {
            BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
            final BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                toast("Turn Bluetooth on first");
                return;
            }
            final List<BluetoothDevice> devices = new ArrayList<>();
            final List<Boolean> isBle = new ArrayList<>();
            final ArrayAdapter<String> rows =
                    new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
            try {
                Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                if (bonded != null) {
                    for (BluetoothDevice d : bonded) {
                        boolean ble = d.getType() == BluetoothDevice.DEVICE_TYPE_LE;
                        devices.add(d);
                        isBle.add(ble);
                        rows.add(deviceName(d) + "\nPaired \u00B7 "
                                + (ble ? "Bluetooth LE" : "classic Bluetooth"));
                    }
                }
            } catch (SecurityException e) {
                toast("Bluetooth permission is missing");
                return;
            }

            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            final TextView hint = text("Searching for Bluetooth LE adapters\u2026 Plug the adapter "
                    + "in first. A Veepeak shows up as VEEPEAK; pick the Bluetooth LE entry.",
                    13, GaugeRenderer.COLOR_DIM);
            hint.setPadding(dp(24), dp(8), dp(24), dp(8));
            box.addView(hint);
            ListView list = new ListView(this);
            list.setAdapter(rows);
            box.addView(list);

            final AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("Pick your OBD adapter")
                    .setView(box)
                    .setNegativeButton("Cancel", null)
                    .create();

            final BluetoothLeScanner scanner = canScan() ? adapter.getBluetoothLeScanner() : null;
            final ScanCallback found = new ScanCallback() {
                @Override
                public void onScanResult(int callbackType, ScanResult result) {
                    BluetoothDevice d = result.getDevice();
                    String name = null;
                    if (result.getScanRecord() != null) {
                        name = result.getScanRecord().getDeviceName();
                    }
                    if (name == null) {
                        name = deviceName(d);
                    }
                    if (d == null || "Unnamed device".equals(name) || "Device".equals(name)) {
                        return; // phones, earbuds and beacons with no name: not adapters
                    }
                    for (int i = 0; i < devices.size(); i++) {
                        if (isBle.get(i) && devices.get(i).getAddress().equals(d.getAddress())) {
                            return; // already listed
                        }
                    }
                    String lower = name.toLowerCase(Locale.US);
                    boolean likely = lower.contains("veepeak") || lower.contains("obd")
                            || lower.contains("vlink") || lower.contains("vgate")
                            || lower.contains("elm") || lower.contains("icar");
                    int at = likely ? 0 : devices.size();
                    devices.add(at, d);
                    isBle.add(at, true);
                    rows.insert(name + "\nFound nearby \u00B7 Bluetooth LE"
                            + (likely ? " \u00B7 looks like an OBD adapter" : ""), at);
                }
            };
            final Runnable stopScan = () -> {
                if (scanner != null) {
                    try {
                        scanner.stopScan(found);
                    } catch (RuntimeException ignored) {
                        // Bluetooth was switched off meanwhile
                    }
                }
            };
            if (scanner != null) {
                try {
                    scanner.startScan(found);
                } catch (RuntimeException e) {
                    hint.setText("Could not search for Bluetooth LE adapters. Paired adapters "
                            + "are listed below.");
                }
                handler.postDelayed(() -> {
                    stopScan.run();
                    if (dialog.isShowing()) {
                        hint.setText(rows.isEmpty()
                                ? "Nothing found. Check the adapter is plugged in and its light "
                                        + "is on, then try again."
                                : "Search finished. Tap your adapter.");
                    }
                }, 20000);
            } else {
                hint.setText("Paired adapters are listed below. (Searching for Bluetooth LE "
                        + "adapters needs the Nearby devices permission.)");
            }
            dialog.setOnDismissListener(d -> stopScan.run());
            list.setOnItemClickListener((parent, view, position, id) -> {
                BluetoothDevice dev = devices.get(position);
                String label = rows.getItem(position);
                String name = label == null ? "Adapter" : label.split("\n")[0];
                Prefs.setAdapter(this, dev.getAddress(), name, isBle.get(position));
                Prefs.setDemoMode(this, false);
                dialog.dismiss();
                connect();
            });
            dialog.show();
        });
    }

    private String deviceName(BluetoothDevice d) {
        try {
            String n = d.getName();
            return n == null ? "Unnamed device" : n;
        } catch (SecurityException e) {
            return "Device";
        }
    }

    // ---- menu ------------------------------------------------------------------------------

    private void showMenu(View anchor) {
        barVisibleUntil = SystemClock.uptimeMillis() + 60000; // keep the bar up under the menu
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, "Choose OBD adapter");
        menu.getMenu().add(0, 2, 1, "Edit layout");
        menu.getMenu().add(0, 14, 0, "Health check");
        menu.getMenu().add(0, 10, 0, "Engine codes");
        menu.getMenu().add(0, 11, 0, "Performance timers");
        menu.getMenu().add(0, 12, 0, "Battery health");
        menu.getMenu().add(0, 13, 0, "Service reminders");
        menu.getMenu().add(0, 6, 1, "Premade layouts");
        menu.getMenu().add(0, 7, 1, "Themes");
        menu.getMenu().add(0, 3, 2, Prefs.imperial(this)
                ? "Switch to metric (°C, km/h)" : "Switch to US units (°F, mph)");
        menu.getMenu().add(0, 4, 3, Prefs.demoMode(this) ? "Turn demo mode off" : "Demo mode");
        menu.getMenu().add(0, 5, 4, "Android Auto setup");
        menu.setOnDismissListener(m ->
                barVisibleUntil = SystemClock.uptimeMillis() + BAR_VISIBLE_MS);
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    chooseAdapter();
                    return true;
                case 2:
                    dashboard.setEditing(true);
                    return true;
                case 3:
                    Prefs.setImperial(this, !Prefs.imperial(this));
                    return true;
                case 4:
                    boolean demo = !Prefs.demoMode(this);
                    Prefs.setDemoMode(this, demo);
                    obd.stop();
                    ObdService.stop(this);
                    if (demo) {
                        connect();
                    }
                    return true;
                case 5:
                    showAutoHelp();
                    return true;
                case 6:
                    dashboard.setEditing(true);
                    pickPreset();
                    return true;
                case 7:
                    pickTheme();
                    return true;
                case 10:
                case 11:
                case 12:
                case 13:
                case 14:
                    ToolsActivity.open(this, item.getItemId() - 10);
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
    }

    private void showAutoHelp() {
        new AlertDialog.Builder(this)
                .setTitle("Android Auto setup")
                .setMessage("Because this app is installed from an APK and not the Play Store, "
                        + "Android Auto hides it until you allow unknown sources:\n\n"
                        + "1. On the phone open Settings and search for \"Android Auto\".\n"
                        + "2. Scroll to the bottom and tap \"Version\" about 10 times, then "
                        + "accept the developer settings prompt.\n"
                        + "3. Tap the three dots at the top right, then \"Developer settings\".\n"
                        + "4. Turn on \"Unknown sources\".\n"
                        + "5. Unplug/reconnect to the car. Lolla Gauges appears in the car's app "
                        + "list.\n\n"
                        + "Connect to the adapter here on the phone once first, so the car "
                        + "screen knows which adapter to use.")
                .setPositiveButton("OK", null)
                .show();
    }

    // ---- small helpers ---------------------------------------------------------------------

    private LinearLayout pill() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(6), dp(6), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF014171B);
        bg.setCornerRadius(dp(26));
        bg.setStroke(dp(1), 0x26FFFFFF);
        bar.setBackground(bg);
        bar.setElevation(dp(8));
        return bar;
    }

    private TextView barButton(String label, View.OnClickListener onClick) {
        TextView t = text(label, 14, GaugeRenderer.COLOR_TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(dp(13), dp(9), dp(13), dp(9));
        t.setOnClickListener(onClick);
        return t;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
