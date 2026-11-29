package studio.mbrew.lolagauges.car;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.car.app.CarContext;
import androidx.car.app.CarToast;
import androidx.car.app.Screen;
import androidx.car.app.constraints.ConstraintManager;
import androidx.car.app.model.Action;
import androidx.car.app.model.ActionStrip;
import androidx.car.app.model.CarIcon;
import androidx.car.app.model.GridItem;
import androidx.car.app.model.GridTemplate;
import androidx.car.app.model.ItemList;
import androidx.car.app.model.Template;
import androidx.core.graphics.drawable.IconCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import studio.mbrew.lolagauges.DashStore;
import studio.mbrew.lolagauges.GaugeRenderer;
import studio.mbrew.lolagauges.ObdService;
import studio.mbrew.lolagauges.Prefs;
import studio.mbrew.lolagauges.Theme;
import studio.mbrew.lolagauges.obd.Gauge;
import studio.mbrew.lolagauges.obd.ObdManager;

/**
 * The Android Auto screen: a grid of gauge dials, redrawn about once a second. Android Auto only
 * allows apps to fill in its own templates, so each dial is an image inside a grid item.
 */
public final class GaugeScreen extends Screen implements DefaultLifecycleObserver {

    private static final long REFRESH_MS = 1000;
    private static final int IMAGE_PX = 220;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final GaugeRenderer renderer = new GaugeRenderer();
    private final ObdManager obd;
    private boolean startedHere;
    private final Map<String, Long> alerted = new HashMap<>();

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            invalidate();
            showAlerts();
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    public GaugeScreen(@NonNull CarContext carContext) {
        super(carContext);
        obd = ObdManager.get(carContext);
        getLifecycle().addObserver(this);
    }

    @Override
    public void onStart(@NonNull LifecycleOwner owner) {
        // Connect on our own if the phone app isn't already doing it.
        if (obd.startIfIdle()) {
            startedHere = true;
        }
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, REFRESH_MS);
    }

    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        handler.removeCallbacks(tick);
        obd.setCarKeys(null); // stop polling for a screen nobody can see
    }

    @Override
    public void onDestroy(@NonNull LifecycleOwner owner) {
        // If the car screen opened the connection and the phone app is not using it, let go
        // of the adapter when Android Auto closes.
        if (startedHere && !ObdService.isRunning()) {
            obd.stop();
        }
    }

    @NonNull
    @Override
    public Template onGetTemplate() {
        boolean imperial = Prefs.imperial(getCarContext());
        List<Gauge> gauges = obd.visibleGauges();
        int limit = gridLimit();

        ItemList.Builder list = new ItemList.Builder();
        List<String> shownKeys = new ArrayList<>();
        if (obd.isRunning()) {
            int count = Math.min(limit, gauges.size());
            for (int i = 0; i < count; i++) {
                Gauge g = gauges.get(i);
                shownKeys.add(g.key);
                double value = obd.value(g);
                CarIcon image = new CarIcon.Builder(IconCompat.createWithBitmap(
                        renderer.toBitmap(IMAGE_PX, g, value, imperial,
                                DashStore.colorFor(getCarContext(), g.key),
                                Theme.get(Prefs.theme(getCarContext()))))).build();
                // The title must stay the same between refreshes, so the live number goes in
                // the text line and in the image.
                list.addItem(new GridItem.Builder()
                        .setTitle(g.label)
                        .setText(g.format(value, imperial) + " " + g.displayUnit(imperial))
                        .setImage(image, GridItem.IMAGE_TYPE_LARGE)
                        .build());
            }
        }
        if (getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)) {
            obd.setCarKeys(shownKeys); // only these are polled for the car screen
        }
        list.setNoItemsMessage(obd.isRunning()
                ? "No gauges on the dashboard. Add some in the phone app."
                : "Open Lolla Gauges on the phone and connect to the OBD adapter once.");

        return new GridTemplate.Builder()
                .setTitle("Lolla Gauges")
                .setHeaderAction(Action.APP_ICON)
                .setActionStrip(new ActionStrip.Builder()
                        .addAction(new Action.Builder()
                                .setTitle("More")
                                .setOnClickListener(() -> getScreenManager().push(
                                        new MenuScreen(getCarContext())))
                                .build())
                        .build())
                .setSingleList(list.build())
                .build();
    }

    /** A brief pop-up on the car screen when a gauge crosses its warning limit. */
    private void showAlerts() {
        long now = SystemClock.elapsedRealtime();
        boolean imperial = Prefs.imperial(getCarContext());
        for (Gauge g : obd.warnings()) {
            Long last = alerted.get(g.key);
            if (last != null && now - last < 120000) {
                continue; // already said so recently
            }
            alerted.put(g.key, now);
            CarToast.makeText(getCarContext(), g.label + " warning: "
                    + g.format(obd.value(g), imperial) + " " + g.displayUnit(imperial),
                    CarToast.LENGTH_LONG).show();
            break; // one at a time
        }
    }

    private int gridLimit() {
        try {
            if (getCarContext().getCarAppApiLevel() >= 2) {
                return getCarContext().getCarService(ConstraintManager.class)
                        .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID);
            }
        } catch (RuntimeException e) {
            // fall through to the safe default
        }
        return 6;
    }
}
