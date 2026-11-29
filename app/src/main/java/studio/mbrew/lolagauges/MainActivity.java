package studio.mbrew.lolagauges;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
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
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import studio.mbrew.lolagauges.obd.Gauge;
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
        sizeButton = barButton("Size", v -> editBounds());
        removeButton = barButton("Remove", v -> dashboard.removeSelected());
        editBar.addView(styleButton);
        editBar.addView(colorButton);
        editBar.addView(sizeButton);
        editBar.addView(removeButton);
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

        setContentView(root);
        goFullScreen();
        onSelectionChanged(null);

        if (!Prefs.hintShown(this)) {
            Prefs.setHintShown(this);
            Toast.makeText(this, "Tap for the menu. Hold a gauge to move, resize or restyle it.",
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
    public void onTap() {
        boolean showing = SystemClock.uptimeMillis() < barVisibleUntil;
        barVisibleUntil = showing ? 0 : SystemClock.uptimeMillis() + BAR_VISIBLE_MS;
        refresh();
    }

    @Override
    public void onEditChanged(boolean editing) {
        editScroll.setVisibility(editing ? View.VISIBLE : View.GONE);
        barVisibleUntil = 0;
        refresh();
    }

    @Override
    public void onSelectionChanged(DashItem selected) {
        // Size and Remove need a gauge. Style and Color also work on every gauge at once.
        float alpha = selected == null ? 0.35f : 1f;
        sizeButton.setAlpha(alpha);
        removeButton.setAlpha(alpha);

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

    /** Type exact position and size, as a percentage of the screen. */
    private void editBounds() {
        final DashItem item = dashboard.selected();
        if (item == null) {
            toast("Tap a gauge first");
            return;
        }
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(8), dp(24), 0);
        final EditText left = numberRow(form, "Left edge (% of screen width)", item.x);
        final EditText top = numberRow(form, "Top edge (% of screen height)", item.y);
        final EditText width = numberRow(form, "Width (% of screen width)", item.w);
        final EditText height = numberRow(form, "Height (% of screen height)", item.h);
        new AlertDialog.Builder(this)
                .setTitle(item.gauge.label + ": position and size")
                .setView(form)
                .setPositiveButton("Apply", (d, w) -> {
                    float x = percent(left, item.x);
                    float y = percent(top, item.y);
                    float wd = percent(width, item.w);
                    float ht = percent(height, item.h);
                    dashboard.setSelectedBounds(x, y, wd, ht);
                    DashItem now = dashboard.selected();
                    if (now != null && (Math.abs(now.x - x) > 0.002f
                            || Math.abs(now.y - y) > 0.002f || Math.abs(now.w - wd) > 0.002f
                            || Math.abs(now.h - ht) > 0.002f)) {
                        toast("Adjusted to keep the gauge on screen and large enough to read");
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private EditText numberRow(LinearLayout form, String label, float fraction) {
        TextView caption = text(label, 13, GaugeRenderer.COLOR_DIM);
        caption.setPadding(0, dp(10), 0, 0);
        form.addView(caption);
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.setText(String.format(Locale.US, "%.1f", fraction * 100f));
        field.setSelectAllOnFocus(true);
        form.addView(field);
        return field;
    }

    /** Reads a 0-100 field as a 0-1 fraction; keeps the old value if it is not a number. */
    private static float percent(EditText field, float fallback) {
        try {
            float v = Float.parseFloat(field.getText().toString().trim().replace(',', '.'));
            if (Float.isNaN(v) || Float.isInfinite(v)) {
                return fallback;
            }
            return Math.max(0f, Math.min(100f, v)) / 100f;
        } catch (NumberFormatException e) {
            return fallback;
        }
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
        if (ObdManager.hasBluetoothPermission(this)) {
            action.run();
            return;
        }
        afterPermission = action;
        List<String> perms = new ArrayList<>();
        perms.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (Build.VERSION.SDK_INT >= 33) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        requestPermissions(perms.toArray(new String[0]), REQ_PERMS);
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
                    .setMessage("Lola Gauges needs the \"Nearby devices\" permission to talk to "
                            + "the OBD adapter. You can allow it in the app's settings.")
                    .setPositiveButton("Open settings", (d, w) -> startActivity(new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + getPackageName()))))
                    .setNegativeButton("Cancel", null)
                    .show();
        }
    }

    private void chooseAdapter() {
        withBluetoothPermission(() -> {
            BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                toast("Turn Bluetooth on first");
                return;
            }
            final List<BluetoothDevice> devices = new ArrayList<>();
            try {
                Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                if (bonded != null) {
                    devices.addAll(bonded);
                }
            } catch (SecurityException e) {
                toast("Bluetooth permission is missing");
                return;
            }
            if (devices.isEmpty()) {
                new AlertDialog.Builder(this)
                        .setTitle("No paired devices")
                        .setMessage("Pair the OBD adapter in Android's Bluetooth settings first "
                                + "(it usually shows up as OBDII, PIN 1234 or 0000), then come "
                                + "back here.")
                        .setPositiveButton("Bluetooth settings", (d, w) ->
                                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)))
                        .setNegativeButton("Cancel", null)
                        .show();
                return;
            }
            String[] names = new String[devices.size()];
            for (int i = 0; i < names.length; i++) {
                names[i] = deviceName(devices.get(i)) + "\n" + devices.get(i).getAddress();
            }
            new AlertDialog.Builder(this)
                    .setTitle("Pick your OBD adapter")
                    .setItems(names, (d, which) -> {
                        BluetoothDevice dev = devices.get(which);
                        Prefs.setAdapter(this, dev.getAddress(), deviceName(dev));
                        Prefs.setDemoMode(this, false);
                        connect();
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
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
        menu.getMenu().add(0, 6, 1, "Premade layouts");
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
                        + "5. Unplug/reconnect to the car. Lola Gauges appears in the car's app "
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
