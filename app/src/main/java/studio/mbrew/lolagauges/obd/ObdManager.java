package studio.mbrew.lolagauges.obd;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import studio.mbrew.lolagauges.DashStore;
import studio.mbrew.lolagauges.Prefs;

/**
 * Owns the connection to the OBD adapter and the latest gauge values. One instance per process,
 * shared by the phone screen and the Android Auto screen, which both simply read from it.
 */
public final class ObdManager {

    public enum State { IDLE, CONNECTING, WAITING_FOR_CAR, LIVE, ERROR }

    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private static ObdManager instance;

    public static synchronized ObdManager get(Context context) {
        if (instance == null) {
            instance = new ObdManager(context.getApplicationContext());
        }
        return instance;
    }

    private final Context app;
    private final Map<String, Double> values = new ConcurrentHashMap<>();
    private volatile Set<Integer> supported; // null until the car has told us
    private volatile State state = State.IDLE;
    private volatile String status = "Not connected";
    private volatile String adapterVersion = "";
    private volatile boolean demo;

    private Thread worker;
    private volatile boolean running;
    private volatile BluetoothSocket socket;

    private ObdManager(Context app) {
        this.app = app;
    }

    // ---- read side (any thread) ------------------------------------------------------------

    public State state() {
        return state;
    }

    public String status() {
        return status;
    }

    public String adapterVersion() {
        return adapterVersion;
    }

    public boolean isRunning() {
        return running;
    }

    public boolean isDemo() {
        return running && demo;
    }

    /** Latest metric value for a gauge, NaN if there is none yet. */
    public double value(Gauge g) {
        Double v = values.get(g.key);
        return v == null ? Double.NaN : v;
    }

    /** True once the car has reported its PID list. */
    public boolean knowsSupport() {
        return supported != null;
    }

    /** Whether the car can provide this gauge. Before the car has answered, assume yes. */
    public boolean isSupported(Gauge g) {
        Set<Integer> s = supported;
        if (s == null) {
            return true;
        }
        if (g.isPid()) {
            return s.contains(g.pid);
        }
        if (Gauge.KEY_MPG.equals(g.key)) {
            return s.contains(0x0D) && s.contains(0x10);
        }
        return true; // battery voltage comes from the adapter itself
    }

    /** The automatic pick when the user has not laid out a screen: first ten the car has. */
    public List<Gauge> defaultGauges() {
        List<Gauge> out = new ArrayList<>();
        for (Gauge g : Gauge.ALL) {
            if (out.size() < 10 && isSupported(g)) {
                out.add(g);
            }
        }
        return out;
    }

    /** Every gauge that is on a dashboard and available on this car. */
    public List<Gauge> visibleGauges() {
        Set<String> keys = DashStore.savedKeys(app);
        if (!DashStore.allSaved(app)) {
            for (Gauge g : defaultGauges()) {
                keys.add(g.key);
            }
        }
        List<Gauge> out = new ArrayList<>();
        for (Gauge g : Gauge.ALL) {
            if (keys.contains(g.key) && isSupported(g)) {
                out.add(g);
            }
        }
        return out;
    }

    public static boolean hasBluetoothPermission(Context c) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    // ---- control ---------------------------------------------------------------------------

    /** Starts (or restarts) the connection using the saved adapter or demo mode. */
    public synchronized void start() {
        stop();
        demo = Prefs.demoMode(app);
        running = true;
        worker = new Thread(demo ? this::runDemo : this::runObd, "obd-worker");
        worker.setDaemon(true);
        worker.start();
    }

    /** Starts only if nothing is running and there is something to connect to. */
    public synchronized void startIfIdle() {
        if (running) {
            return;
        }
        if (Prefs.demoMode(app)
                || (Prefs.adapterAddress(app) != null && hasBluetoothPermission(app))) {
            start();
        }
    }

    public synchronized void stop() {
        running = false;
        closeSocket();
        if (worker != null) {
            worker.interrupt();
            try {
                worker.join(1500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            worker = null;
        }
        values.clear();
        supported = null;
        state = State.IDLE;
        status = "Not connected";
    }

    private void closeSocket() {
        BluetoothSocket s = socket;
        socket = null;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }
    }

    // ---- worker ----------------------------------------------------------------------------

    private void runObd() {
        while (running) {
            try {
                connectAndPoll();
            } catch (SecurityException e) {
                fail("Bluetooth permission is missing");
            } catch (IOException e) {
                fail(e.getMessage() == null ? "Connection lost" : e.getMessage());
            } catch (RuntimeException e) {
                fail("Unexpected error: " + e);
            }
            closeSocket();
            if (running) {
                pause(3000); // then try again
            }
        }
    }

    private void fail(String message) {
        if (running) {
            state = State.ERROR;
            status = message + " — retrying";
        }
    }

    private void connectAndPoll() throws IOException {
        String address = Prefs.adapterAddress(app);
        if (address == null) {
            throw new IOException("No OBD adapter chosen");
        }
        if (!hasBluetoothPermission(app)) {
            throw new SecurityException();
        }
        BluetoothManager bm = (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            throw new IOException("Bluetooth is turned off");
        }

        state = State.CONNECTING;
        status = "Connecting to adapter…";
        BluetoothDevice device = adapter.getRemoteDevice(address);
        BluetoothSocket s;
        try {
            s = device.createRfcommSocketToServiceRecord(SPP);
            socket = s;
            s.connect();
        } catch (IOException first) {
            closeSocket();
            if (!running) {
                throw first;
            }
            // Many clone adapters only accept the insecure variant.
            try {
                s = device.createInsecureRfcommSocketToServiceRecord(SPP);
                socket = s;
                s.connect();
            } catch (IOException second) {
                throw new IOException("Can't reach the adapter (is it plugged in and paired?)");
            }
        }

        ElmSession elm = new ElmSession(s.getInputStream(), s.getOutputStream());
        status = "Setting up adapter…";
        adapterVersion = elm.init();

        while (running) {
            // Wait for the car's computer to answer (ignition on).
            state = State.WAITING_FOR_CAR;
            status = "Adapter connected — waiting for the car (turn ignition on)";
            Set<Integer> pids = null;
            while (running && pids == null) {
                pids = elm.querySupportedPids();
                double v = elm.readAdapterVoltage();
                if (!Double.isNaN(v)) {
                    values.put(Gauge.KEY_BATTERY, v);
                }
                if (pids == null) {
                    pause(2500);
                }
            }
            if (!running) {
                return;
            }
            supported = pids;
            state = State.LIVE;
            status = "Live";
            pollLoop(elm);
        }
    }

    /** Polls until the car stops answering (returns) or the link drops (throws). */
    private void pollLoop(ElmSession elm) throws IOException {
        int slowIndex = 0;
        int silentCycles = 0;
        while (running) {
            Set<String> wanted = new HashSet<>();
            for (Gauge g : visibleGauges()) {
                wanted.add(g.key);
            }
            boolean wantEconomy = wanted.contains(Gauge.KEY_MPG);
            List<Gauge> fast = new ArrayList<>();
            List<Gauge> slow = new ArrayList<>();
            for (Gauge g : Gauge.ALL) {
                if (g.command() == null || !isSupported(g)) {
                    continue;
                }
                boolean neededForEconomy = wantEconomy && (g.pid == 0x0D || g.pid == 0x10);
                if (!wanted.contains(g.key) && !neededForEconomy) {
                    continue;
                }
                (g.fast ? fast : slow).add(g);
            }

            boolean anyAnswer = false;
            for (Gauge g : fast) {
                anyAnswer |= readInto(elm, g);
            }
            if (!slow.isEmpty()) {
                slowIndex = slowIndex % slow.size();
                anyAnswer |= readInto(elm, slow.get(slowIndex));
                slowIndex++;
            }
            if (wantEconomy) {
                double kmPerL = Gauge.economyKmPerL(valueOf("0D"), valueOf("10"));
                if (Double.isNaN(kmPerL)) {
                    values.remove(Gauge.KEY_MPG);
                } else {
                    values.put(Gauge.KEY_MPG, kmPerL);
                }
            }

            boolean askedCar = !fast.isEmpty() || slow.size() > 1
                    || (slow.size() == 1 && slow.get(0).isPid());
            if (askedCar && !anyAnswer) {
                silentCycles++;
                if (silentCycles > 8) {
                    // Ignition went off. Keep battery voltage, drop the rest.
                    Double batt = values.get(Gauge.KEY_BATTERY);
                    values.clear();
                    if (batt != null) {
                        values.put(Gauge.KEY_BATTERY, batt);
                    }
                    return;
                }
            } else {
                silentCycles = 0;
            }
            if (fast.isEmpty()) {
                pause(250);
            }
        }
    }

    private boolean readInto(ElmSession elm, Gauge g) throws IOException {
        double v = g.isPid() ? elm.readPid(g) : elm.readAdapterVoltage();
        if (Double.isNaN(v)) {
            return false;
        }
        values.put(g.key, v);
        return g.isPid();
    }

    private double valueOf(String key) {
        Double v = values.get(key);
        return v == null ? Double.NaN : v;
    }

    private void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---- demo mode -------------------------------------------------------------------------

    private void runDemo() {
        Set<Integer> all = new HashSet<>();
        for (Gauge g : Gauge.ALL) {
            if (g.isPid()) {
                all.add(g.pid);
            }
        }
        supported = all;
        adapterVersion = "Demo";
        state = State.LIVE;
        status = "Demo mode (simulated data)";
        long t0 = System.currentTimeMillis();
        while (running) {
            double t = (System.currentTimeMillis() - t0) / 1000.0;
            double drive = 0.5 + 0.5 * Math.sin(t / 6.0);       // 0..1 slow wave
            double pedal = 0.5 + 0.5 * Math.sin(t / 2.3 + 1.0); // 0..1 faster wave
            double speed = 20 + 90 * drive;
            double maf = 3 + 45 * pedal * (0.4 + 0.6 * drive);
            values.put(Gauge.KEY_BATTERY, 14.1 + 0.2 * Math.sin(t / 4.0));
            values.put("42", 14.0 + 0.2 * Math.sin(t / 4.0));
            values.put("05", Math.min(92, 40 + t * 1.5) + 2 * pedal);
            values.put("5C", Math.min(98, 35 + t * 1.2) + 3 * pedal);
            values.put("0C", 800 + 3800 * pedal * (0.3 + 0.7 * drive));
            values.put("0D", speed);
            values.put("04", 15 + 70 * pedal);
            values.put("11", 12 + 60 * pedal);
            values.put("2F", Math.max(5, 64 - t / 30.0));
            values.put("0F", 31 + 4 * drive);
            values.put("46", 24.0);
            values.put("10", maf);
            values.put("0B", 30 + 65 * pedal);
            values.put("0E", 8 + 22 * (1 - pedal));
            values.put("06", 3 * Math.sin(t));
            values.put("07", 1.6);
            values.put("5E", 0.8 + 9 * pedal);
            values.put("33", 100.0);
            values.put("1F", t / 60.0);
            values.put(Gauge.KEY_MPG, Gauge.economyKmPerL(speed, maf));
            pause(100);
        }
    }
}
