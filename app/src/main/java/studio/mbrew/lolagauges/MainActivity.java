package studio.mbrew.lolagauges;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import studio.mbrew.lolagauges.obd.Gauge;
import studio.mbrew.lolagauges.obd.ObdManager;

/** The phone screen: status bar on top, a grid of gauge tiles below. */
public final class MainActivity extends Activity {

    private static final int REQ_PERMS = 7;

    /** Set when the user pressed Stop, so rotating or reopening does not reconnect. */
    private static boolean userStopped;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<GaugeView> tiles = new ArrayList<>();
    private ObdManager obd;
    private TextView statusView;
    private TextView connectButton;
    private GaugeGrid grid;
    private String shownKeys = "";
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
        getWindow().setStatusBarColor(GaugeRenderer.COLOR_BG);
        getWindow().setNavigationBarColor(GaugeRenderer.COLOR_BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(GaugeRenderer.COLOR_BG);
        root.setFitsSystemWindows(true);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(10), dp(8), dp(10));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("Lola Gauges", 20, GaugeRenderer.COLOR_OK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        statusView = text("", 13, GaugeRenderer.COLOR_DIM);
        titles.addView(title);
        titles.addView(statusView);
        bar.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        connectButton = text("Connect", 15, 0xFFFFFFFF);
        connectButton.setTypeface(Typeface.DEFAULT_BOLD);
        connectButton.setPadding(dp(18), dp(10), dp(18), dp(10));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(GaugeRenderer.COLOR_ACCENT);
        pill.setCornerRadius(dp(22));
        connectButton.setBackground(pill);
        connectButton.setOnClickListener(v -> onConnectPressed());
        bar.addView(connectButton);

        TextView menu = text("⋮", 26, GaugeRenderer.COLOR_OK);
        menu.setPadding(dp(16), dp(4), dp(12), dp(4));
        menu.setContentDescription("Menu");
        menu.setOnClickListener(this::showMenu);
        bar.addView(menu);
        root.addView(bar);

        grid = new GaugeGrid(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(grid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!obd.isRunning() && !userStopped && (Prefs.demoMode(this) || Prefs.adapterAddress(this) != null)) {
            connect();
        }
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
    }

    // ---- live refresh ----------------------------------------------------------------------

    private void refresh() {
        List<Gauge> visible = obd.visibleGauges();
        StringBuilder keys = new StringBuilder();
        for (Gauge g : visible) {
            keys.append(g.key).append(',');
        }
        if (!keys.toString().equals(shownKeys)) {
            shownKeys = keys.toString();
            grid.removeAllViews();
            tiles.clear();
            for (Gauge g : visible) {
                GaugeView v = new GaugeView(this, g);
                tiles.add(v);
                grid.addView(v);
            }
        }
        boolean imperial = Prefs.imperial(this);
        for (GaugeView v : tiles) {
            v.update(obd.value(v.gauge()), imperial);
        }

        String status = obd.status();
        if (!obd.isRunning() && !Prefs.demoMode(this)) {
            String name = Prefs.adapterName(this);
            status = name == null ? "Tap Connect to pick your OBD adapter"
                    : "Not connected — adapter: " + name;
        }
        statusView.setText(status);
        ObdManager.State s = obd.state();
        statusView.setTextColor(s == ObdManager.State.LIVE ? 0xFF57CC99
                : s == ObdManager.State.ERROR ? GaugeRenderer.COLOR_WARN : GaugeRenderer.COLOR_DIM);
        connectButton.setText(obd.isRunning() ? "Stop" : "Connect");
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
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, "Choose OBD adapter");
        menu.getMenu().add(0, 2, 1, "Choose gauges");
        menu.getMenu().add(0, 3, 2, Prefs.imperial(this)
                ? "Switch to metric (°C, km/h)" : "Switch to US units (°F, mph)");
        menu.getMenu().add(0, 4, 3, Prefs.demoMode(this) ? "Turn demo mode off" : "Demo mode");
        menu.getMenu().add(0, 5, 4, "Android Auto setup");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    chooseAdapter();
                    return true;
                case 2:
                    chooseGauges();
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
                default:
                    return false;
            }
        });
        menu.show();
    }

    private void chooseGauges() {
        final List<Gauge> all = Gauge.ALL;
        final Set<String> hidden = Prefs.hiddenGauges(this);
        String[] names = new String[all.size()];
        boolean[] checked = new boolean[all.size()];
        for (int i = 0; i < names.length; i++) {
            Gauge g = all.get(i);
            boolean unavailable = obd.knowsSupport() && !obd.isSupported(g);
            names[i] = g.label + (unavailable ? "  (not available on this car)" : "");
            checked[i] = !hidden.contains(g.key);
        }
        new AlertDialog.Builder(this)
                .setTitle("Gauges to show")
                .setMultiChoiceItems(names, checked, (d, which, isChecked) -> {
                    if (isChecked) {
                        hidden.remove(all.get(which).key);
                    } else {
                        hidden.add(all.get(which).key);
                    }
                })
                .setPositiveButton("Done", (d, w) -> Prefs.setHiddenGauges(this, hidden))
                .setNegativeButton("Cancel", null)
                .show();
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

    /** Lays square tiles out in as many columns as fit. */
    static final class GaugeGrid extends ViewGroup {

        private final int gap;
        private final int minTile;

        GaugeGrid(Context c) {
            super(c);
            float d = c.getResources().getDisplayMetrics().density;
            gap = Math.round(10 * d);
            minTile = Math.round(150 * d);
        }

        private int columns(int width) {
            return Math.max(2, (width - gap) / (minTile + gap));
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int cols = columns(width);
            int tile = (width - gap * (cols + 1)) / cols;
            int rows = (getChildCount() + cols - 1) / cols;
            int spec = MeasureSpec.makeMeasureSpec(tile, MeasureSpec.EXACTLY);
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).measure(spec, spec);
            }
            setMeasuredDimension(width, rows * (tile + gap) + gap);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int width = r - l;
            int cols = columns(width);
            int tile = (width - gap * (cols + 1)) / cols;
            for (int i = 0; i < getChildCount(); i++) {
                int x = gap + (i % cols) * (tile + gap);
                int y = gap + (i / cols) * (tile + gap);
                getChildAt(i).layout(x, y, x + tile, y + tile);
            }
        }
    }
}
