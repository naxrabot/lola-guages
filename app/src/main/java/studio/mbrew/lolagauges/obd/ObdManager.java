package studio.mbrew.lolagauges.obd;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import studio.mbrew.lolagauges.DashStore;
import studio.mbrew.lolagauges.ObdService;
import studio.mbrew.lolagauges.Prefs;

/**
 * Owns the connection to the OBD adapter and the latest gauge values. One instance per process,
 * shared by the phone screen and the Android Auto screen, which both simply read from it.
 */
public final class ObdManager {

    public enum State { IDLE, CONNECTING, WAITING_FOR_CAR, LIVE, ERROR }

    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    /**
     * How long to wait between checks for the car's computer while the ignition is off. The
     * gaps grow so a parked car is not kept awake by constant questions.
     */
    private static final long[] PROBE_WAITS = {2500, 2500, 5000, 10000, 20000, 30000, 60000};

    /** With no screen showing and no live data for this long, let go of the adapter. */
    private static final long UNATTENDED_LIMIT_MS = 15 * 60 * 1000;

    private static ObdManager instance;

    public static synchronized ObdManager get(Context context) {
        if (instance == null) {
            instance = new ObdManager(context.getApplicationContext());
        }
        return instance;
    }

    private final Context app;
    /** Guards everything a worker publishes, so a stopped worker can never overwrite state. */
    private final Object lock = new Object();
    private final Map<String, Double> values = new ConcurrentHashMap<>();
    private final Map<String, Long> stamps = new ConcurrentHashMap<>();
    private volatile Set<Integer> supported;  // from the car, this connection
    private volatile Set<Integer> remembered; // from the last real connection
    private volatile State state = State.IDLE;
    private volatile String status = "Not connected";
    private volatile String adapterVersion = "";
    private volatile Worker current;
    private volatile Set<String> phoneKeys;
    private volatile Set<String> carKeys;
    private volatile float readingsPerSecond;
    private volatile long fastStaleMs = 3000;
    private volatile long slowStaleMs = 20000;
    private volatile boolean nudge;

    private ObdManager(Context app) {
        this.app = app;
        this.remembered = Prefs.supportedPids(app);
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
        return current != null;
    }

    /** How many readings per second are arriving from the car right now. */
    public float readingsPerSecond() {
        return state == State.LIVE ? readingsPerSecond : 0f;
    }

    /**
     * Latest metric value for a gauge. NaN if there is none, or if the last reading is too old
     * to still call live (so a frozen number is never shown as current).
     */
    public double value(Gauge g) {
        Double v = values.get(g.key);
        Long at = stamps.get(g.key);
        if (v == null || at == null) {
            return Double.NaN;
        }
        long limit = state == State.LIVE ? (g.fast ? fastStaleMs : slowStaleMs) : 30000;
        return SystemClock.elapsedRealtime() - at > limit ? Double.NaN : v;
    }

    private Set<Integer> knownPids() {
        Set<Integer> s = supported;
        return s != null ? s : remembered;
    }

    /** True once the car has reported its PID list (now, or on an earlier connection). */
    public boolean knowsSupport() {
        return knownPids() != null;
    }

    /** Whether the car can provide this gauge. Before the car has ever answered, assume yes. */
    public boolean isSupported(Gauge g) {
        Set<Integer> s = knownPids();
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

    /**
     * The phone screen says which gauges it is showing right now (null when it is not visible).
     * Only gauges somebody is looking at are polled, which keeps the visible ones fast.
     */
    public void setPhoneKeys(Collection<String> keys) {
        if (phoneKeys == null && keys != null) {
            nudge = true; // someone just started looking: check for the car right away
        }
        phoneKeys = keys == null ? null : new HashSet<>(keys);
    }

    /** Same, for the Android Auto screen. */
    public void setCarKeys(Collection<String> keys) {
        if (carKeys == null && keys != null) {
            nudge = true;
        }
        carKeys = keys == null ? null : new HashSet<>(keys);
    }

    private boolean unattended() {
        return phoneKeys == null && carKeys == null;
    }

    public boolean hasCarClient() {
        return carKeys != null;
    }

    private Set<String> wantedKeys() {
        Set<String> wanted = new HashSet<>();
        Set<String> p = phoneKeys;
        Set<String> c = carKeys;
        if (p != null) {
            wanted.addAll(p);
        }
        if (c != null) {
            wanted.addAll(c);
        }
        if (p == null && c == null) {
            for (Gauge g : visibleGauges()) {
                wanted.add(g.key);
            }
        }
        return wanted;
    }

    public static boolean hasBluetoothPermission(Context c) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    // ---- control ---------------------------------------------------------------------------

    /** Starts (or restarts) the connection using the saved adapter or demo mode. */
    public void start() {
        synchronized (lock) {
            stopLocked();
            Worker w = new Worker(Prefs.demoMode(app));
            current = w;
            w.thread.start();
        }
    }

    /** Starts only if nothing is running and there is something to connect to. */
    public boolean startIfIdle() {
        synchronized (lock) {
            if (current != null) {
                return false;
            }
            if (Prefs.demoMode(app)
                    || (Prefs.adapterAddress(app) != null && hasBluetoothPermission(app))) {
                start();
                return true;
            }
            return false;
        }
    }

    public void stop() {
        synchronized (lock) {
            stopLocked();
        }
    }

    private void stopLocked() {
        Worker w = current;
        current = null;
        if (w != null) {
            w.cancel();
        }
        values.clear();
        stamps.clear();
        supported = null;
        readingsPerSecond = 0f;
        state = State.IDLE;
        status = "Not connected";
    }

    // ---- worker ----------------------------------------------------------------------------

    /**
     * One connection attempt loop. Each start() makes a new worker; a cancelled worker can no
     * longer publish anything, even if its thread takes a moment to notice.
     */
    private final class Worker implements Runnable {

        private final boolean demo;
        private final Thread thread;
        private volatile boolean active = true;
        private volatile Closeable link;
        private int failures;
        private long lastLive = SystemClock.elapsedRealtime();

        Worker(boolean demo) {
            this.demo = demo;
            this.thread = new Thread(this, "obd-worker");
            this.thread.setDaemon(true);
        }

        void cancel() {
            active = false;
            closeSocket();
            thread.interrupt();
        }

        private void closeSocket() {
            Closeable s = link;
            link = null;
            if (s != null) {
                try {
                    s.close();
                } catch (IOException ignored) {
                    // closing anyway
                }
            }
        }

        // -- publishing, all refused once cancelled --

        private void publish(State s, String text) {
            synchronized (lock) {
                if (active) {
                    state = s;
                    status = text;
                }
            }
        }

        private void put(String key, double v) {
            synchronized (lock) {
                if (active) {
                    values.put(key, v);
                    stamps.put(key, SystemClock.elapsedRealtime());
                }
            }
        }

        private void drop(String key) {
            synchronized (lock) {
                if (active) {
                    values.remove(key);
                    stamps.remove(key);
                }
            }
        }

        private void pause(long ms) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void run() {
            if (demo) {
                runDemo();
                return;
            }
            while (active) {
                try {
                    connectAndPoll();
                } catch (SecurityException e) {
                    fail("Bluetooth permission is missing");
                } catch (IOException e) {
                    fail(e.getMessage() == null ? "Connection lost" : e.getMessage());
                } catch (RuntimeException e) {
                    fail("Unexpected error: " + e.getMessage());
                }
                closeSocket();
                if (active && giveUpIfUnattended()) {
                    return;
                }
                if (active) {
                    Thread.interrupted(); // clear, so the retry pause really waits
                    // Retry quickly at first, then ease off (3s, 6s, 12s, 24s, 30s...).
                    pause(Math.min(30000L, 3000L << Math.min(failures, 4)));
                    failures++;
                }
            }
        }

        /**
         * Nobody is looking and there has been no live data for a while (car parked, or the
         * phone walked away): stop instead of retrying for hours. Opening the app or the car
         * screen connects again.
         */
        private boolean giveUpIfUnattended() {
            if (!unattended()
                    || SystemClock.elapsedRealtime() - lastLive < UNATTENDED_LIMIT_MS) {
                return false;
            }
            boolean wasCurrent;
            synchronized (lock) {
                wasCurrent = current == this;
                if (wasCurrent) {
                    stopLocked();
                }
            }
            if (wasCurrent) {
                app.stopService(new Intent(app, ObdService.class));
            }
            return true;
        }

        private void fail(String message) {
            synchronized (lock) {
                if (active) {
                    state = State.ERROR;
                    status = message + " — retrying";
                    readingsPerSecond = 0f;
                }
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
            BluetoothManager bm =
                    (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                throw new IOException("Bluetooth is turned off");
            }

            publish(State.CONNECTING, "Connecting to adapter\u2026");
            BluetoothDevice device = adapter.getRemoteDevice(address);
            InputStream is;
            OutputStream os;
            if (Prefs.adapterBle(app)) {
                // Bluetooth LE adapters (Veepeak OBDCheck BLE and similar): no pairing needed.
                BleLink ble = BleLink.connect(app, device);
                link = ble;
                if (!active) {
                    throw new IOException("Stopped");
                }
                is = ble.input();
                os = ble.output();
            } else {
                BluetoothSocket s;
                try {
                    s = device.createRfcommSocketToServiceRecord(SPP);
                    link = s;
                    if (!active) {
                        throw new IOException("Stopped");
                    }
                    s.connect();
                } catch (IOException first) {
                    closeSocket();
                    if (!active) {
                        throw first;
                    }
                    // Many clone adapters only accept the insecure variant.
                    try {
                        s = device.createInsecureRfcommSocketToServiceRecord(SPP);
                        link = s;
                        if (!active) {
                            throw new IOException("Stopped");
                        }
                        s.connect();
                    } catch (IOException second) {
                        throw new IOException(
                                "Can't reach the adapter (is it plugged in and paired?)");
                    }
                }
                is = s.getInputStream();
                os = s.getOutputStream();
            }

            ElmSession elm = new ElmSession(is, os);
            publish(State.CONNECTING, "Setting up adapter…");
            String version = elm.init();
            synchronized (lock) {
                if (active) {
                    adapterVersion = version;
                }
            }
            failures = 0;

            while (active) {
                // Wait for the car's computer to answer (ignition on).
                publish(State.WAITING_FOR_CAR,
                        "Adapter connected — waiting for the car (turn ignition on)");
                Set<Integer> pids = null;
                int tries = 0;
                double baseline = Double.NaN;
                nudge = false;
                while (active && pids == null) {
                    pids = elm.querySupportedPids();
                    double v = elm.readAdapterVoltage();
                    if (!Double.isNaN(v)) {
                        put(Gauge.KEY_BATTERY, v);
                        if (Double.isNaN(baseline)) {
                            baseline = v;
                        }
                    }
                    if (pids != null) {
                        break;
                    }
                    if (giveUpIfUnattended()) {
                        return;
                    }
                    // Wait before asking the car again. Meanwhile only the adapter's own
                    // voltage reading is used (no traffic on the car's network); a jump in
                    // voltage means the engine started, so check straight away.
                    long wait = PROBE_WAITS[Math.min(tries++, PROBE_WAITS.length - 1)];
                    long until = SystemClock.elapsedRealtime() + wait;
                    while (active && !nudge && SystemClock.elapsedRealtime() < until) {
                        pause(Math.min(2500, Math.max(1, until - SystemClock.elapsedRealtime())));
                        if (wait > 5000 && active) {
                            double now = elm.readAdapterVoltage();
                            if (!Double.isNaN(now)) {
                                put(Gauge.KEY_BATTERY, now);
                                if (now >= 13.2 || now - baseline >= 0.5) {
                                    break;
                                }
                            }
                        }
                    }
                    if (nudge) {
                        nudge = false;
                        tries = 0;
                    }
                }
                if (!active) {
                    return;
                }
                synchronized (lock) {
                    if (!active) {
                        return;
                    }
                    supported = pids;
                    remembered = pids;
                }
                Prefs.setSupportedPids(app, pids);
                publish(State.LIVE, "Live");
                pollLoop(elm);
            }
        }

        /** Polls until the car stops answering (returns) or the link drops (throws). */
        private void pollLoop(ElmSession elm) throws IOException {
            int slowIndex = 0;
            int silentCycles = 0;
            int answered = 0;
            long rateStart = SystemClock.elapsedRealtime();
            while (active) {
                long cycleStart = SystemClock.elapsedRealtime();
                lastLive = cycleStart;
                Set<String> wanted = wantedKeys();
                boolean wantEconomy = wanted.contains(Gauge.KEY_MPG)
                        && isSupported(Gauge.byKey(Gauge.KEY_MPG));
                List<Gauge> fast = new ArrayList<>();
                List<Gauge> slow = new ArrayList<>();
                for (Gauge g : Gauge.ALL) {
                    if (g.command() == null || !isSupported(g)) {
                        continue;
                    }
                    boolean forEconomy = wantEconomy && (g.pid == 0x0D || g.pid == 0x10);
                    if (!wanted.contains(g.key) && !forEconomy) {
                        continue;
                    }
                    // Economy needs fresh speed and air flow every cycle.
                    ((g.fast || forEconomy) ? fast : slow).add(g);
                }

                boolean askedCar = false;
                boolean carAnswered = false;
                for (Gauge g : fast) {
                    askedCar = true;
                    if (readInto(elm, g)) {
                        carAnswered = true;
                        answered++;
                    }
                }
                if (!slow.isEmpty()) {
                    slowIndex = slowIndex % slow.size();
                    Gauge g = slow.get(slowIndex++);
                    boolean ok = readInto(elm, g);
                    if (g.isPid()) {
                        askedCar = true;
                        if (ok) {
                            carAnswered = true;
                            answered++;
                        }
                    }
                }
                if (wantEconomy) {
                    double kmPerL = Gauge.economyKmPerL(
                            value(Gauge.byKey("0D")), value(Gauge.byKey("10")));
                    if (Double.isNaN(kmPerL)) {
                        drop(Gauge.KEY_MPG);
                    } else {
                        put(Gauge.KEY_MPG, kmPerL);
                    }
                }

                if (askedCar && !carAnswered) {
                    silentCycles++;
                    if (silentCycles > 8) {
                        // Ignition went off: stop showing engine numbers.
                        synchronized (lock) {
                            if (active) {
                                Double batt = values.get(Gauge.KEY_BATTERY);
                                Long at = stamps.get(Gauge.KEY_BATTERY);
                                values.clear();
                                stamps.clear();
                                if (batt != null && at != null) {
                                    values.put(Gauge.KEY_BATTERY, batt);
                                    stamps.put(Gauge.KEY_BATTERY, at);
                                }
                                readingsPerSecond = 0f;
                            }
                        }
                        return;
                    }
                } else if (askedCar) {
                    silentCycles = 0;
                }

                // Work out how old a reading may get before it counts as stale.
                long now = SystemClock.elapsedRealtime();
                long cycleMs = Math.max(1, now - cycleStart);
                fastStaleMs = Math.max(3000, cycleMs * 5);
                slowStaleMs = Math.max(8000, cycleMs * Math.max(1, slow.size()) * 3);
                if (now - rateStart >= 1000) {
                    readingsPerSecond = answered * 1000f / (now - rateStart);
                    answered = 0;
                    rateStart = now;
                }
                if (fast.isEmpty()) {
                    pause(200);
                }
            }
        }

        /** Reads one gauge. True if a usable value came back. */
        private boolean readInto(ElmSession elm, Gauge g) throws IOException {
            double v = g.isPid() ? elm.readPid(g) : elm.readAdapterVoltage();
            if (Double.isNaN(v)) {
                return false;
            }
            put(g.key, v);
            return true;
        }

        // -- demo mode --

        private void runDemo() {
            Set<Integer> all = new HashSet<>();
            for (Gauge g : Gauge.ALL) {
                if (g.isPid()) {
                    all.add(g.pid);
                }
            }
            synchronized (lock) {
                if (!active) {
                    return;
                }
                supported = all;
                adapterVersion = "Demo";
                state = State.LIVE;
                status = "Demo mode (simulated data)";
                readingsPerSecond = 0f;
            }
            long t0 = SystemClock.elapsedRealtime();
            while (active) {
                double t = (SystemClock.elapsedRealtime() - t0) / 1000.0;
                double drive = 0.5 + 0.5 * Math.sin(t / 6.0);       // 0..1 slow wave
                double pedal = 0.5 + 0.5 * Math.sin(t / 2.3 + 1.0); // 0..1 faster wave
                double speed = 20 + 90 * drive;
                double maf = 3 + 45 * pedal * (0.4 + 0.6 * drive);
                put(Gauge.KEY_BATTERY, 14.1 + 0.2 * Math.sin(t / 4.0));
                put("42", 14.0 + 0.2 * Math.sin(t / 4.0));
                put("05", Math.min(92, 40 + t * 1.5) + 2 * pedal);
                put("5C", Math.min(98, 35 + t * 1.2) + 3 * pedal);
                put("0C", 800 + 3800 * pedal * (0.3 + 0.7 * drive));
                put("0D", speed);
                put("04", 15 + 70 * pedal);
                put("11", 12 + 60 * pedal);
                put("2F", Math.max(5, 64 - t / 30.0));
                put("0F", 31 + 4 * drive);
                put("46", 24.0);
                put("10", maf);
                put("0B", 30 + 65 * pedal);
                put("0E", 8 + 22 * (1 - pedal));
                put("06", 3 * Math.sin(t));
                put("07", 1.6);
                put("5E", 0.8 + 9 * pedal);
                put("33", 100.0);
                put("1F", t / 60.0);
                put(Gauge.KEY_MPG, Gauge.economyKmPerL(speed, maf));
                pause(100);
            }
        }
    }
}
