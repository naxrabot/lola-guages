package studio.mbrew.lolagauges.car;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.car.app.CarContext;
import androidx.car.app.Screen;
import androidx.car.app.model.Action;
import androidx.car.app.model.Pane;
import androidx.car.app.model.PaneTemplate;
import androidx.car.app.model.Row;
import androidx.car.app.model.Template;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import studio.mbrew.lolagauges.Maintenance;
import studio.mbrew.lolagauges.Prefs;
import studio.mbrew.lolagauges.obd.BatteryHealth;
import studio.mbrew.lolagauges.obd.DiagReport;
import studio.mbrew.lolagauges.obd.Dtc;
import studio.mbrew.lolagauges.obd.Gauge;
import studio.mbrew.lolagauges.obd.Insights;
import studio.mbrew.lolagauges.obd.ObdManager;

/**
 * A four-line detail page on the car screen. Row titles stay fixed so Android Auto treats each
 * update as a refresh; only the text under them changes.
 */
public final class InfoScreen extends Screen implements DefaultLifecycleObserver {

    public static final int CODES = 0;
    public static final int BATTERY = 1;
    public static final int SERVICE = 2;
    public static final int HEALTH = 3;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ObdManager obd;
    private final int section;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            invalidate();
            handler.postDelayed(this, 2000);
        }
    };

    public InfoScreen(@NonNull CarContext carContext, int section) {
        super(carContext);
        this.section = section;
        this.obd = ObdManager.get(carContext);
        getLifecycle().addObserver(this);
        if (section == CODES && obd.diagnostics() == null) {
            obd.requestDiagnostics(); // read-only scan
        }
    }

    @Override
    public void onStart(@NonNull LifecycleOwner owner) {
        handler.removeCallbacks(tick);
        if (section != HEALTH) {
            handler.postDelayed(tick, 2000);
        }
    }

    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        handler.removeCallbacks(tick);
    }

    private static Row row(String title, String text) {
        return new Row.Builder().setTitle(title).addText(text).build();
    }

    private static String volts(double v) {
        return Double.isNaN(v) ? "Not measured yet" : String.format(Locale.US, "%.1f V", v);
    }

    private static String codeList(List<String> codes) {
        if (codes.isEmpty()) {
            return "None";
        }
        if (codes.size() == 1) {
            return codes.get(0) + ": " + Dtc.describe(codes.get(0));
        }
        return String.join(", ", codes.subList(0, Math.min(6, codes.size())))
                + (codes.size() > 6 ? " and more" : "");
    }

    @NonNull
    @Override
    public Template onGetTemplate() {
        Pane.Builder pane = new Pane.Builder();
        String title;
        if (section == BATTERY) {
            title = "Battery";
            BatteryHealth b = obd.battery();
            pane.addRow(row("Battery now", volts(obd.value(Gauge.byKey(Gauge.KEY_BATTERY)))));
            pane.addRow(row("At rest", volts(b.resting) + " · "
                    + BatteryHealth.restingVerdict(b.resting)));
            pane.addRow(row("While cranking", volts(b.crankMin) + " · "
                    + BatteryHealth.crankVerdict(b.crankMin)));
            pane.addRow(row("Charging (highest)", volts(b.chargeMax) + " · "
                    + BatteryHealth.chargeVerdict(b.chargeMax)));
        } else if (section == HEALTH) {
            title = "Health check";
            // Row titles here do change with the findings, so this page is not auto-refreshed
            // into something Android Auto would count as a new screen: it shows up to four.
            List<Insights.Finding> all = Insights.analyze(obd.health(), obd.diagnostics(),
                    Prefs.imperial(getCarContext()));
            int shown = 0;
            for (Insights.Finding f : all) {
                if (shown < 4 && f.severity >= Insights.NOTE) {
                    pane.addRow(row(f.title, f.evidence));
                    shown++;
                }
            }
            if (shown == 0) {
                pane.addRow(row(Insights.worst(all) == Insights.LEARNING
                        ? "Still learning your car" : "Nothing of concern found",
                        "Details and advice are in the phone app, under Health check."));
            }
        } else if (section == SERVICE) {
            title = "Service";
            String saved = Prefs.maintenance(getCarContext());
            List<Maintenance.Item> items = saved == null ? new ArrayList<Maintenance.Item>()
                    : Maintenance.decode(saved);
            final double odo = Prefs.odometerKm(getCarContext());
            final long now = System.currentTimeMillis();
            // Closest to due first.
            items.sort((a, b) -> Float.compare(Maintenance.progress(b, odo, now),
                    Maintenance.progress(a, odo, now)));
            boolean imperial = Prefs.imperial(getCarContext());
            int shown = Math.min(4, items.size());
            for (int i = 0; i < shown; i++) {
                Maintenance.Item item = items.get(i);
                pane.addRow(row(item.name, Maintenance.status(item, odo, now, imperial)));
            }
            if (shown == 0) {
                pane.addRow(row("No reminders yet",
                        "Open the Service section in the phone app to set them up."));
            }
        } else {
            title = "Engine codes";
            DiagReport r = obd.diagnostics();
            String light;
            String stored;
            String pending;
            String note;
            if (obd.isScanning() || r == null) {
                light = "Scanning…";
                stored = "—";
                pending = "—";
                note = "Reading only. Nothing is cleared or changed.";
            } else if (r.error != null) {
                light = "Unknown";
                stored = "—";
                pending = "—";
                note = r.error;
            } else {
                light = !r.statusKnown ? "Unknown" : r.checkEngineOn ? "ON" : "Off";
                stored = codeList(r.stored);
                pending = codeList(r.pending);
                note = r.permanent.isEmpty() ? "No permanent codes. Details are in the phone app."
                        : "Permanent: " + codeList(r.permanent);
            }
            pane.addRow(row("Check engine light", light));
            pane.addRow(row("Stored codes", stored));
            pane.addRow(row("Pending codes", pending));
            pane.addRow(row("Notes", note));
            pane.addAction(new Action.Builder()
                    .setTitle("Scan again")
                    .setOnClickListener(() -> {
                        obd.requestDiagnostics();
                        invalidate();
                    })
                    .build());
        }
        return new PaneTemplate.Builder(pane.build())
                .setTitle(title)
                .setHeaderAction(Action.BACK)
                .build();
    }
}
