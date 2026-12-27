package studio.mbrew.lolagauges;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import studio.mbrew.lolagauges.obd.BatteryHealth;
import studio.mbrew.lolagauges.obd.DiagReport;
import studio.mbrew.lolagauges.obd.Dtc;
import studio.mbrew.lolagauges.obd.Gauge;
import studio.mbrew.lolagauges.obd.HealthLog;
import studio.mbrew.lolagauges.obd.Insights;
import studio.mbrew.lolagauges.obd.ObdManager;
import studio.mbrew.lolagauges.obd.PerfTracker;

/**
 * The sections beside the dashboard: engine codes, performance timers, battery health and
 * service reminders. Everything here is display and bookkeeping; the only thing it ever asks
 * of the car is a read-only trouble-code scan.
 */
public final class ToolsActivity extends Activity {

    public static final String EXTRA_TAB = "tab";
    public static final int TAB_CODES = 0;
    public static final int TAB_PERF = 1;
    public static final int TAB_BATTERY = 2;
    public static final int TAB_SERVICE = 3;
    public static final int TAB_HEALTH = 4;

    private static final String[] TAB_NAMES = {"Engine codes", "Performance", "Battery",
            "Service", "Health check"};
    private static final int GOOD = 0xFF5CF2A6;
    private static final int WARN = 0xFFFFB703;
    private static final int BAD = 0xFFFF3B47;
    private static final int CARD = 0xFF14171B;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<TextView> tabViews = new ArrayList<>();
    private ObdManager obd;
    private LinearLayout content;
    private int tab;
    private String shown = "";

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh(false);
            handler.postDelayed(this, 400);
        }
    };

    public static void open(Context c, int tab) {
        c.startActivity(new Intent(c, ToolsActivity.class).putExtra(EXTRA_TAB, tab));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        obd = ObdManager.get(this);
        tab = getIntent().getIntExtra(EXTRA_TAB, TAB_CODES);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(0xFF000000);
        getWindow().setNavigationBarColor(0xFF000000);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF000000);
        root.setFitsSystemWindows(true);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        tabs.setPadding(dp(8), dp(8), dp(8), dp(8));
        TextView back = text("‹", 28, GaugeRenderer.COLOR_TEXT);
        back.setPadding(dp(12), 0, dp(16), dp(4));
        back.setContentDescription("Back to gauges");
        back.setOnClickListener(v -> finish());
        tabs.addView(back);
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int index = i;
            TextView t = text(TAB_NAMES[i], 14, GaugeRenderer.COLOR_TEXT);
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            t.setPadding(dp(14), dp(9), dp(14), dp(9));
            t.setOnClickListener(v -> selectTab(index));
            tabViews.add(t);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, dp(6), 0);
            tabs.addView(t, lp);
        }
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.addView(tabs);
        root.addView(tabScroll);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), dp(32));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        selectTab(tab);
    }

    private void selectTab(int index) {
        tab = index;
        for (int i = 0; i < tabViews.size(); i++) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(20));
            bg.setColor(i == index ? GaugeRenderer.COLORS[0] : CARD);
            tabViews.get(i).setBackground(bg);
        }
        if (index == TAB_CODES && obd.diagnostics() == null) {
            obd.requestDiagnostics(); // read-only scan
        }
        refresh(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        obd.startIfIdle();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
        obd.setPhoneKeys(null);
    }

    /** Rebuilds the section when what it shows has changed. */
    private void refresh(boolean force) {
        // Tell the connection what this screen needs: the timers want speed as fast as possible.
        obd.setPhoneKeys(tab == TAB_PERF ? Arrays.asList("0D", "0C")
                : Collections.<String>emptyList());
        List<View> views = new ArrayList<>();
        StringBuilder sig = new StringBuilder().append(tab);
        switch (tab) {
            case TAB_PERF:
                buildPerformance(views, sig);
                break;
            case TAB_BATTERY:
                buildBattery(views, sig);
                break;
            case TAB_SERVICE:
                buildService(views, sig);
                break;
            case TAB_HEALTH:
                buildHealth(views, sig);
                break;
            default:
                buildCodes(views, sig);
        }
        if (force || !sig.toString().equals(shown)) {
            shown = sig.toString();
            content.removeAllViews();
            for (View v : views) {
                content.addView(v);
            }
        }
    }

    // ---- engine codes ----------------------------------------------------------------------

    private void buildCodes(List<View> out, StringBuilder sig) {
        DiagReport r = obd.diagnostics();
        boolean scanning = obd.isScanning();
        sig.append(scanning).append(r == null ? 0 : r.when).append(obd.state());

        out.add(button(scanning ? "Scanning…" : "Scan for codes", v -> {
            obd.requestDiagnostics();
            refresh(true);
        }));
        if (r == null) {
            out.add(note(scanning ? "Asking the car's computers for stored codes…"
                    : "Connect to the car with the ignition on, then tap Scan for codes."));
        } else if (r.error != null) {
            out.add(card(line(r.error, 15, WARN)));
        } else {
            if (obd.isDemo()) {
                out.add(note("Demo mode: these are made-up example codes."));
            }
            String light = !r.statusKnown ? "Unknown" : r.checkEngineOn ? "ON" : "Off";
            out.add(card(pair("Check engine light", light,
                    !r.statusKnown ? WARN : r.checkEngineOn ? BAD : GOOD)));
            codeGroup(out, "Stored codes", r.stored,
                    "Confirmed faults. These are what turn the check engine light on.");
            codeGroup(out, "Pending codes", r.pending,
                    "Seen recently but not confirmed yet. They clear themselves if the fault "
                            + "does not return.");
            codeGroup(out, "Permanent codes", r.permanent,
                    "Kept until the car itself confirms the repair worked.");
            if (!r.monitors.isEmpty()) {
                int notReady = 0;
                LinearLayout box = column();
                for (DiagReport.Monitor m : r.monitors) {
                    if (!m.ready) {
                        notReady++;
                    }
                    box.addView(pair(m.name, m.ready ? "Ready" : "Not ready",
                            m.ready ? GOOD : WARN));
                }
                out.add(heading("Emissions self-tests"));
                out.add(note(notReady == 0
                        ? "All finished. Nothing here would hold up an emissions inspection."
                        : notReady + " not finished yet. That is normal after a battery "
                                + "disconnect or a repair; they complete with ordinary driving."));
                out.add(card(box));
            }
            out.add(note("Scanned " + new SimpleDateFormat("h:mm a", Locale.US)
                    .format(new Date(r.when)) + "."));
        }
        out.add(note("This app only reads. It cannot clear codes or switch the light off, and "
                + "that is deliberate: clearing is blocked by the read-only safeguard."));
    }

    private void codeGroup(List<View> out, String title, List<String> codes, String meaning) {
        out.add(heading(title + " (" + codes.size() + ")"));
        if (codes.isEmpty()) {
            out.add(card(line("None", 15, GOOD)));
            return;
        }
        out.add(note(meaning));
        LinearLayout box = column();
        for (String code : codes) {
            TextView c = line(code, 18, GaugeRenderer.COLOR_TEXT);
            c.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            box.addView(c);
            TextView d = line(Dtc.describe(code), 14, GaugeRenderer.COLOR_DIM);
            d.setPadding(0, 0, 0, dp(10));
            box.addView(d);
        }
        out.add(card(box));
    }

    // ---- health check ----------------------------------------------------------------------

    private void buildHealth(List<View> out, StringBuilder sig) {
        boolean demo = obd.isDemo();
        HealthLog log = demo ? Insights.demoLog() : obd.health();
        DiagReport report = demo ? Insights.demoReport() : obd.diagnostics();
        List<Insights.Finding> findings = Insights.analyze(log, report, Prefs.imperial(this));
        sig.append(demo).append(log.dayCount());
        for (Insights.Finding f : findings) {
            sig.append(f.id).append(f.severity).append(f.evidence);
        }

        if (demo) {
            out.add(note("Demo mode: this is a made-up history with a few problems in it, to "
                    + "show what findings look like. Your car's real history is kept "
                    + "separately."));
        }
        int worst = Insights.worst(findings);
        String headline = worst >= Insights.ACT ? "Something needs attention"
                : worst == Insights.WATCH ? "Something to keep an eye on"
                : worst == Insights.NOTE ? "Looking fine, with a note"
                : worst == Insights.OK ? "Nothing of concern found" : "Still learning your car";
        LinearLayout top = column();
        top.addView(line(headline, 18, worst >= Insights.ACT ? BAD
                : worst == Insights.WATCH ? WARN : worst >= Insights.OK ? GOOD
                : GaugeRenderer.COLOR_DIM));
        top.addView(line("Based on " + log.dayCount() + (log.dayCount() == 1 ? " day" : " days")
                + " of driving with the app connected.", 13, GaugeRenderer.COLOR_DIM));
        out.add(card(top));

        boolean saidChecked = false;
        for (Insights.Finding f : findings) {
            if (f.severity <= Insights.OK && !saidChecked) {
                saidChecked = true;
                out.add(heading("Checked"));
            }
            String tag;
            int color;
            switch (f.severity) {
                case Insights.ACT:
                    tag = "HAVE IT LOOKED AT";
                    color = BAD;
                    break;
                case Insights.WATCH:
                    tag = "KEEP AN EYE ON IT";
                    color = WARN;
                    break;
                case Insights.NOTE:
                    tag = "WORTH KNOWING";
                    color = GaugeRenderer.COLORS[1];
                    break;
                case Insights.OK:
                    tag = "NORMAL";
                    color = GOOD;
                    break;
                default:
                    tag = "LEARNING";
                    color = GaugeRenderer.COLOR_DIM;
            }
            LinearLayout box = column();
            TextView t = line(tag, 12, color);
            t.setLetterSpacing(0.1f);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            box.addView(t);
            box.addView(line(f.title, 16, GaugeRenderer.COLOR_TEXT));
            box.addView(line(f.evidence, 14, GaugeRenderer.COLOR_DIM));
            if (!f.advice.isEmpty()) {
                TextView a = line(f.advice, 14, GaugeRenderer.COLOR_TEXT);
                a.setPadding(0, dp(8), 0, dp(2));
                box.addView(a);
            }
            out.add(card(box));
        }
        out.add(note("These are educated guesses from the engine data the car shares, not a "
                + "diagnosis. They can be wrong, and a mechanic should confirm anything before "
                + "you pay for parts."));
        out.add(note("It cannot see brakes, tires, suspension, oil level, coolant level or "
                + "leaks, and it only learns while the app is connected. Keep up the normal "
                + "checks in the owner's manual."));
        if (!demo) {
            out.add(button("Clear health history", v -> new AlertDialog.Builder(this)
                    .setTitle("Clear health history?")
                    .setMessage("The Health check starts learning again from nothing. Do "
                            + "this after a repair so old readings do not hide the result.")
                    .setPositiveButton("Clear", (d, w) -> {
                        obd.clearHealth();
                        refresh(true);
                    })
                    .setNegativeButton("Cancel", null)
                    .show()));
        }
    }

    // ---- performance -----------------------------------------------------------------------

    private static String secs(double v) {
        return Double.isNaN(v) ? "—" : String.format(Locale.US, "%.2f s", v);
    }

    private void buildPerformance(List<View> out, StringBuilder sig) {
        boolean imperial = Prefs.imperial(this);
        PerfTracker p = obd.perf();
        Gauge speedGauge = Gauge.byKey("0D");
        double speed = obd.value(speedGauge);
        PerfTracker.Run run = p.lastRun();
        String state;
        int stateColor;
        if (obd.state() != ObdManager.State.LIVE) {
            state = "Not connected to the car";
            stateColor = WARN;
        } else if (p.isTiming()) {
            state = "Timing…";
            stateColor = BAD;
        } else if (p.isArmed()) {
            state = "Ready — the next pull-away is timed";
            stateColor = GOOD;
        } else {
            state = "Come to a complete stop to arm the timer";
            stateColor = GaugeRenderer.COLOR_DIM;
        }
        sig.append(state).append(speedGauge.format(speed, imperial))
                .append(run == null ? 0 : run.when).append(p.lastBrakeTime())
                .append(p.best60()).append(p.bestQuarter()).append(p.bestBrake());

        out.add(note("For private roads and closed courses only. Keep your eyes on the road: "
                + "nothing here needs watching while driving, results stay on screen after."));
        LinearLayout now = column();
        now.addView(line(state, 16, stateColor));
        now.addView(pair("Speed", speedGauge.format(speed, imperial) + " "
                + speedGauge.displayUnit(imperial), GaugeRenderer.COLOR_TEXT));
        out.add(card(now));

        out.add(heading("Last standing start"));
        LinearLayout last = column();
        if (run == null) {
            last.addView(line("No run yet", 15, GaugeRenderer.COLOR_DIM));
        } else {
            last.addView(pair("0–30 mph", secs(run.to30), GaugeRenderer.COLOR_TEXT));
            last.addView(pair("0–60 mph", secs(run.to60), GaugeRenderer.COLOR_TEXT));
            last.addView(pair("0–100 km/h", secs(run.to100), GaugeRenderer.COLOR_TEXT));
            last.addView(pair("1/8 mile", secs(run.eighth), GaugeRenderer.COLOR_TEXT));
            String trap = Double.isNaN(run.trapKmh) ? "" : " @ "
                    + speedGauge.format(run.trapKmh, imperial) + " "
                    + speedGauge.displayUnit(imperial);
            last.addView(pair("1/4 mile", secs(run.quarter) + trap, GaugeRenderer.COLOR_TEXT));
        }
        out.add(card(last));

        out.add(heading("Last 60–0 mph stop"));
        double bd = p.lastBrakeDistance();
        String dist = Double.isNaN(bd) ? "" : String.format(Locale.US, "  ·  %.0f %s",
                imperial ? bd * 3.28084 : bd, imperial ? "ft" : "m");
        out.add(card(pair("Time and distance", secs(p.lastBrakeTime()) + dist,
                GaugeRenderer.COLOR_TEXT)));

        out.add(heading("Bests"));
        LinearLayout best = column();
        best.addView(pair("0–60 mph", secs(p.best60()), GOOD));
        best.addView(pair("1/4 mile", secs(p.bestQuarter()), GOOD));
        best.addView(pair("60–0 mph", secs(p.bestBrake()), GOOD));
        out.add(card(best));
        out.add(button("Clear bests", v -> {
            obd.clearPerfBests();
            refresh(true);
        }));

        out.add(heading("Peaks this session"));
        LinearLayout peaks = column();
        for (String key : new String[] {"0C", "0D", "05", "5C", "04", "10"}) {
            Gauge g = Gauge.byKey(key);
            double v = obd.peak(g);
            if (g != null && !Double.isNaN(v)) {
                sig.append(g.format(v, imperial));
                peaks.addView(pair(g.label, g.format(v, imperial) + " "
                        + g.displayUnit(imperial), GaugeRenderer.COLOR_TEXT));
            }
        }
        if (peaks.getChildCount() == 0) {
            peaks.addView(line("Nothing recorded yet", 15, GaugeRenderer.COLOR_DIM));
        }
        out.add(card(peaks));
        out.add(button("Reset peaks", v -> {
            obd.resetPeaks();
            refresh(true);
        }));
        out.add(note("Times come from the car's speed reading, which arrives a handful of times "
                + "a second in whole km/h. Expect them to be right to within a few tenths of a "
                + "second, and a little optimistic if the wheels spin."));
    }

    // ---- battery ---------------------------------------------------------------------------

    private static String volts(double v) {
        return Double.isNaN(v) ? "—" : String.format(Locale.US, "%.1f V", v);
    }

    private static int verdictColor(String verdict) {
        if (verdict.startsWith("Good") || verdict.startsWith("Strong")
                || verdict.startsWith("Charging") || verdict.startsWith("OK")) {
            return GOOD;
        }
        return verdict.startsWith("Not measured") ? GaugeRenderer.COLOR_DIM : WARN;
    }

    private void buildBattery(List<View> out, StringBuilder sig) {
        BatteryHealth b = obd.battery();
        double now = obd.value(Gauge.byKey(Gauge.KEY_BATTERY));
        double rpm = obd.value(Gauge.byKey("0C"));
        boolean running = rpm >= 400;
        String history = Prefs.batteryHistory(this);
        sig.append(volts(now)).append(running).append(volts(b.resting)).append(volts(b.crankMin))
                .append(volts(b.chargeMax)).append(volts(b.chargeNow)).append(history.length());

        LinearLayout live = column();
        live.addView(pair("Battery now", volts(now), GaugeRenderer.COLOR_TEXT));
        live.addView(pair("Engine", obd.state() != ObdManager.State.LIVE ? "Not connected"
                : running ? "Running" : "Off", GaugeRenderer.COLOR_DIM));
        out.add(card(live));

        out.add(heading("This start"));
        LinearLayout start = column();
        String rest = BatteryHealth.restingVerdict(b.resting);
        String crank = BatteryHealth.crankVerdict(b.crankMin);
        String charge = BatteryHealth.chargeVerdict(b.chargeMax);
        start.addView(pair("At rest: " + volts(b.resting), rest, verdictColor(rest)));
        start.addView(pair("While cranking: " + volts(b.crankMin), crank, verdictColor(crank)));
        start.addView(pair("Charging (highest): " + volts(b.chargeMax), charge,
                verdictColor(charge)));
        out.add(card(start));
        out.add(note("To measure a start: open the app and connect with the ignition on and the "
                + "engine off, wait about ten seconds, then start the engine and let it run for "
                + "half a minute."));
        out.add(note("Toyota lowers the charging voltage at times to save fuel, so readings "
                + "around 12.5–13 V while driving are normal as long as the highest reading "
                + "passes 13.5 V. The adapter's voltmeter is good to about a tenth of a volt, so "
                + "watch the trend more than any single number."));

        out.add(heading("History"));
        LinearLayout hist = column();
        String[] lines = history.isEmpty() ? new String[0] : history.split("\n");
        for (int i = lines.length - 1; i >= Math.max(0, lines.length - 14); i--) {
            String[] f = lines[i].split("\\|");
            if (f.length != 4) {
                continue;
            }
            try {
                hist.addView(pair(f[0], "rest " + volts(Double.parseDouble(f[1])) + "  crank "
                        + volts(Double.parseDouble(f[2])) + "  charge "
                        + volts(Double.parseDouble(f[3])), GaugeRenderer.COLOR_DIM));
            } catch (NumberFormatException ignored) {
                // skip a damaged line
            }
        }
        if (hist.getChildCount() == 0) {
            hist.addView(line("Nothing recorded yet", 15, GaugeRenderer.COLOR_DIM));
        }
        out.add(card(hist));
    }

    // ---- service reminders -----------------------------------------------------------------

    private List<Maintenance.Item> loadItems() {
        String saved = Prefs.maintenance(this);
        if (saved == null) {
            List<Maintenance.Item> fresh = Maintenance.defaults(Prefs.odometerKm(this),
                    System.currentTimeMillis());
            Prefs.setMaintenance(this, Maintenance.encode(fresh));
            return fresh;
        }
        return Maintenance.decode(saved);
    }

    private void buildService(List<View> out, StringBuilder sig) {
        final boolean imperial = Prefs.imperial(this);
        final double odo = Prefs.odometerKm(this);
        final long now = System.currentTimeMillis();
        final List<Maintenance.Item> items = loadItems();
        boolean fromCar = Prefs.odometerFromCar(this);
        String odoText = String.format(Locale.US, "%,.0f %s", imperial ? odo / 1.609344 : odo,
                imperial ? "mi" : "km");
        sig.append(odoText).append(fromCar).append(Maintenance.encode(items))
                .append(now / 3_600_000L);

        LinearLayout top = column();
        top.addView(pair("Odometer", odoText, GaugeRenderer.COLOR_TEXT));
        top.addView(line(fromCar ? "Read from the car."
                : "Your car has not reported an odometer reading, so this is the number you "
                        + "entered plus distance driven while the app was connected. Correct it "
                        + "now and then.", 13, GaugeRenderer.COLOR_DIM));
        out.add(card(top));
        if (!fromCar) {
            out.add(button("Set odometer", v -> askNumber("Odometer now ("
                    + (imperial ? "miles" : "km") + ")", imperial ? odo / 1.609344 : odo, n -> {
                        Prefs.setManualOdometerKm(this, imperial ? n * 1.609344 : n);
                        refresh(true);
                    })));
        }

        for (int index = 0; index < items.size(); index++) {
            final Maintenance.Item item = items.get(index);
            final int at = index;
            boolean due = Maintenance.isDue(item, odo, now);
            boolean soon = Maintenance.isSoon(item, odo, now);
            LinearLayout box = column();
            box.addView(line(item.name, 16, GaugeRenderer.COLOR_TEXT));
            box.addView(line((due ? "Due — " : soon ? "Soon — " : "")
                    + Maintenance.status(item, odo, now, imperial), 14,
                    due ? BAD : soon ? WARN : GaugeRenderer.COLOR_DIM));
            ProgressBar bar = new ProgressBar(this, null,
                    android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress(Math.round(Maintenance.progress(item, odo, now) * 100));
            box.addView(bar);
            LinearLayout row = new LinearLayout(this);
            row.addView(small("Mark done", v -> new AlertDialog.Builder(this)
                    .setTitle(item.name)
                    .setMessage("Record this as done today at " + odoText + "?")
                    .setPositiveButton("Done", (d, w) -> {
                        item.doneKm = odo;
                        item.doneAt = System.currentTimeMillis();
                        Prefs.setMaintenance(this, Maintenance.encode(items));
                        refresh(true);
                    })
                    .setNegativeButton("Cancel", null)
                    .show()));
            row.addView(small("Edit", v -> editItem(items, at)));
            box.addView(row);
            out.add(card(box));
        }
        out.add(button("Add a reminder", v -> {
            items.add(new Maintenance.Item("New reminder", 5000, 6, odo, now));
            Prefs.setMaintenance(this, Maintenance.encode(items));
            editItem(items, items.size() - 1);
        }));
        out.add(note("The intervals are common starting points, not Toyota's official schedule "
                + "for your car. Check them against the Scheduled Maintenance Guide that came "
                + "with it and edit them here."));
        out.add(note("This does not reset the car's own \"Maintenance Required\" message; do "
                + "that from the steering-wheel menu as the owner's manual describes."));
    }

    private void editItem(final List<Maintenance.Item> items, final int index) {
        final Maintenance.Item item = items.get(index);
        LinearLayout form = column();
        form.setPadding(dp(24), dp(8), dp(24), 0);
        form.addView(line("Name", 13, GaugeRenderer.COLOR_DIM));
        final EditText name = new EditText(this);
        name.setText(item.name);
        form.addView(name);
        form.addView(line("Every how many miles (0 = ignore distance)", 13,
                GaugeRenderer.COLOR_DIM));
        final EditText miles = number(item.miles);
        form.addView(miles);
        form.addView(line("Every how many months (0 = ignore time)", 13,
                GaugeRenderer.COLOR_DIM));
        final EditText months = number(item.months);
        form.addView(months);
        new AlertDialog.Builder(this)
                .setTitle("Edit reminder")
                .setView(form)
                .setPositiveButton("Save", (d, w) -> {
                    String n = name.getText().toString().trim();
                    item.name = n.isEmpty() ? item.name : n;
                    item.miles = Math.max(0, parse(miles, item.miles));
                    item.months = (int) Math.max(0, Math.round(parse(months, item.months)));
                    Prefs.setMaintenance(this, Maintenance.encode(items));
                    refresh(true);
                })
                .setNeutralButton("Delete", (d, w) -> {
                    items.remove(index);
                    Prefs.setMaintenance(this, Maintenance.encode(items));
                    refresh(true);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private interface NumberResult {
        void accept(double value);
    }

    private void askNumber(String title, double current, final NumberResult result) {
        final EditText field = number(Math.round(current));
        LinearLayout form = column();
        form.setPadding(dp(24), dp(8), dp(24), 0);
        form.addView(field);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(form)
                .setPositiveButton("Save", (d, w) -> {
                    double v = parse(field, Double.NaN);
                    if (Double.isNaN(v) || v < 0 || v > 2_000_000) {
                        Toast.makeText(this, "That doesn't look like a valid number",
                                Toast.LENGTH_LONG).show();
                    } else {
                        result.accept(v);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private EditText number(double value) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(value == Math.rint(value) ? String.valueOf((long) value)
                : String.valueOf(value));
        e.setSelectAllOnFocus(true);
        return e;
    }

    private static double parse(EditText field, double fallback) {
        try {
            return Double.parseDouble(field.getText().toString().trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    // ---- view helpers ----------------------------------------------------------------------

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private View card(View inner) {
        LinearLayout box = column();
        box.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(14));
        box.setBackground(bg);
        box.addView(inner);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6));
        box.setLayoutParams(lp);
        return box;
    }

    private TextView heading(String s) {
        TextView t = text(s, 13, GaugeRenderer.COLOR_DIM);
        t.setAllCaps(true);
        t.setLetterSpacing(0.1f);
        t.setPadding(dp(4), dp(18), 0, dp(2));
        return t;
    }

    private TextView note(String s) {
        TextView t = text(s, 13, GaugeRenderer.COLOR_DIM);
        t.setPadding(dp(4), dp(6), dp(4), dp(6));
        return t;
    }

    private TextView line(String s, int sp, int color) {
        TextView t = text(s, sp, color);
        t.setPadding(0, dp(2), 0, dp(2));
        return t;
    }

    /** A label on the left with a value on the right. */
    private LinearLayout pair(String label, String value, int valueColor) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(5), 0, dp(5));
        row.addView(text(label, 15, GaugeRenderer.COLOR_TEXT), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView v = text(value, 15, valueColor);
        v.setGravity(Gravity.END);
        v.setPadding(dp(12), 0, 0, 0);
        row.addView(v);
        return row;
    }

    private TextView button(String label, View.OnClickListener onClick) {
        TextView t = text(label, 15, 0xFFFFFFFF);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(18), dp(13), dp(18), dp(13));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF2A2F36);
        bg.setCornerRadius(dp(24));
        t.setBackground(bg);
        t.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(8));
        t.setLayoutParams(lp);
        return t;
    }

    private TextView small(String label, View.OnClickListener onClick) {
        TextView t = text(label, 14, GaugeRenderer.COLORS[1]);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(10), dp(28), dp(4));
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
}
