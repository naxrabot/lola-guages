package studio.mbrew.lolagauges.car;

import androidx.annotation.NonNull;
import androidx.car.app.CarContext;
import androidx.car.app.Screen;
import androidx.car.app.model.Action;
import androidx.car.app.model.ItemList;
import androidx.car.app.model.ListTemplate;
import androidx.car.app.model.Row;
import androidx.car.app.model.Template;

import java.util.List;
import java.util.Locale;

import studio.mbrew.lolagauges.HealthNotifier;
import studio.mbrew.lolagauges.ServiceReminder;
import studio.mbrew.lolagauges.obd.BatteryHealth;
import studio.mbrew.lolagauges.obd.DiagReport;
import studio.mbrew.lolagauges.obd.Insights;
import studio.mbrew.lolagauges.obd.ObdManager;

/** The "More" list on the car screen: engine codes, battery and service, each with a summary. */
public final class MenuScreen extends Screen {

    private final ObdManager obd;

    public MenuScreen(@NonNull CarContext carContext) {
        super(carContext);
        obd = ObdManager.get(carContext);
    }

    @NonNull
    @Override
    public Template onGetTemplate() {
        DiagReport r = obd.diagnostics();
        String codes;
        if (r == null || r.error != null) {
            codes = "Not scanned yet";
        } else if (r.totalCodes() == 0) {
            codes = "No codes" + (r.checkEngineOn ? ", but the light is on" : "");
        } else {
            codes = r.totalCodes() + (r.totalCodes() == 1 ? " code" : " codes")
                    + (r.checkEngineOn ? ", check engine light on" : "");
        }
        BatteryHealth b = obd.battery();
        String battery = Double.isNaN(b.resting) ? "Not measured yet"
                : String.format(Locale.US, "%.1f V at rest · %s", b.resting,
                        BatteryHealth.restingVerdict(b.resting));
        List<String> due = ServiceReminder.dueLines(getCarContext());
        String service = due.isEmpty() ? "Nothing coming up" : due.get(0);

        List<Insights.Finding> concerns = HealthNotifier.concerns(getCarContext());
        String health = concerns.isEmpty() ? "Nothing of concern found"
                : concerns.size() == 1 ? concerns.get(0).title
                : concerns.size() + " things to look at";

        ItemList.Builder list = new ItemList.Builder();
        list.addItem(row("Health check", health, InfoScreen.HEALTH));
        list.addItem(row("Engine codes", codes, InfoScreen.CODES));
        list.addItem(row("Battery", battery, InfoScreen.BATTERY));
        list.addItem(row("Service", service, InfoScreen.SERVICE));
        return new ListTemplate.Builder()
                .setTitle("Lolla Gauges")
                .setHeaderAction(Action.BACK)
                .setSingleList(list.build())
                .build();
    }

    private Row row(String title, String summary, final int section) {
        return new Row.Builder()
                .setTitle(title)
                .addText(summary)
                .setBrowsable(true)
                .setOnClickListener(() -> getScreenManager().push(
                        new InfoScreen(getCarContext(), section)))
                .build();
    }
}
