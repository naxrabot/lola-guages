package studio.mbrew.lolagauges.obd;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * A Bluetooth LE serial link to an ELM327-style adapter (Veepeak OBDCheck BLE, Vgate and
 * similar). These adapters expose a "serial port" as one characteristic that notifies with
 * incoming bytes and one that accepts outgoing bytes. This class finds that pair and presents
 * it as plain input/output streams, so the rest of the app is the same as for classic
 * Bluetooth, including the read-only safeguard in ElmSession.
 */
@SuppressWarnings({"deprecation", "MissingPermission"})
public final class BleLink implements Closeable {

    private static final UUID CCCD = uuid16(0x2902);

    /** Known serial services: {service, notify characteristic, write characteristic}. */
    private static final UUID[][] KNOWN = {
            {uuid16(0xFFF0), uuid16(0xFFF1), uuid16(0xFFF2)},
            {uuid16(0xFFE0), uuid16(0xFFE1), uuid16(0xFFE1)},
            {uuid16(0x18F0), uuid16(0x2AF0), uuid16(0x2AF1)},
            {UUID.fromString("e7810a71-73ae-499d-8c15-faa9aef0c3f2"),
                    UUID.fromString("bef8d6c9-9c21-4c9e-b632-bd58c1009f9f"),
                    UUID.fromString("bef8d6c9-9c21-4c9e-b632-bd58c1009f9f")},
            {UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e"),
                    UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e"),
                    UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")},
    };

    private static UUID uuid16(int v) {
        return UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", v));
    }

    private final ByteQueue in = new ByteQueue();
    private final CountDownLatch ready = new CountDownLatch(1);
    private final Semaphore writeDone = new Semaphore(0);
    private volatile BluetoothGatt gatt;
    private volatile BluetoothGattCharacteristic writeChar;
    private volatile String failure;
    private volatile boolean closed;

    private final OutputStream out = new OutputStream() {
        private final ByteArrayOutputStream pending = new ByteArrayOutputStream();

        @Override
        public void write(int b) {
            pending.write(b);
        }

        @Override
        public void flush() throws IOException {
            byte[] all = pending.toByteArray();
            pending.reset();
            // 20 bytes always fits in one BLE packet.
            for (int at = 0; at < all.length; at += 20) {
                int n = Math.min(20, all.length - at);
                byte[] chunk = new byte[n];
                System.arraycopy(all, at, chunk, 0, n);
                send(chunk);
            }
        }
    };

    private BleLink() {
    }

    /** Connects and sets the link up. Blocks for up to about 20 seconds. */
    public static BleLink connect(Context context, BluetoothDevice device) throws IOException {
        BleLink link = new BleLink();
        link.gatt = device.connectGatt(context, false, link.callback,
                BluetoothDevice.TRANSPORT_LE);
        if (link.gatt == null) {
            throw new IOException("Bluetooth LE is not available");
        }
        boolean done;
        try {
            done = link.ready.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            link.close();
            throw new IOException("Interrupted");
        }
        if (!done || link.failure != null || link.writeChar == null) {
            String why = link.failure != null ? link.failure
                    : "Can't reach the adapter (is it plugged in and in range?)";
            link.close();
            throw new IOException(why);
        }
        return link;
    }

    public InputStream input() {
        return in;
    }

    public OutputStream output() {
        return out;
    }

    private void send(byte[] chunk) throws IOException {
        BluetoothGatt g = gatt;
        BluetoothGattCharacteristic c = writeChar;
        if (closed || g == null || c == null) {
            throw new IOException("Adapter disconnected");
        }
        boolean withResponse =
                (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0;
        c.setWriteType(withResponse ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        c.setValue(chunk);
        writeDone.drainPermits();
        boolean started = false;
        for (int attempt = 0; attempt < 10 && !started; attempt++) {
            started = g.writeCharacteristic(c);
            if (!started) {
                pause(40); // the Bluetooth stack was still busy with the last operation
            }
        }
        if (!started) {
            throw new IOException("Could not send to the adapter");
        }
        try {
            if (!writeDone.tryAcquire(3, TimeUnit.SECONDS)) {
                throw new IOException("Adapter did not accept the command");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted");
        }
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        closed = true;
        in.close();
        BluetoothGatt g = gatt;
        gatt = null;
        if (g != null) {
            try {
                g.disconnect();
                g.close();
            } catch (RuntimeException ignored) {
                // closing anyway
            }
        }
        ready.countDown();
        writeDone.release();
    }

    private void fail(String why) {
        if (failure == null) {
            failure = why;
        }
        in.close();
        ready.countDown();
        writeDone.release();
    }

    private static boolean canNotify(BluetoothGattCharacteristic c) {
        return (c.getProperties() & (BluetoothGattCharacteristic.PROPERTY_NOTIFY
                | BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0;
    }

    private static boolean canWrite(BluetoothGattCharacteristic c) {
        return (c.getProperties() & (BluetoothGattCharacteristic.PROPERTY_WRITE
                | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0;
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {

        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED
                    && status == BluetoothGatt.GATT_SUCCESS) {
                if (!g.discoverServices()) {
                    fail("Could not read the adapter's services");
                }
            } else {
                fail(ready.getCount() > 0
                        ? "Can't reach the adapter (is it plugged in and in range?)"
                        : "Adapter disconnected");
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("Could not read the adapter's services");
                return;
            }
            BluetoothGattCharacteristic notify = null;
            BluetoothGattCharacteristic write = null;
            for (UUID[] known : KNOWN) {
                BluetoothGattService s = g.getService(known[0]);
                if (s == null) {
                    continue;
                }
                BluetoothGattCharacteristic n = s.getCharacteristic(known[1]);
                BluetoothGattCharacteristic w = s.getCharacteristic(known[2]);
                if (n != null && w != null && canNotify(n) && canWrite(w)) {
                    notify = n;
                    write = w;
                    break;
                }
            }
            if (notify == null) {
                // Unknown adapter: take the first vendor service that can both talk and listen.
                for (BluetoothGattService s : g.getServices()) {
                    String id = s.getUuid().toString();
                    if (id.startsWith("00001800") || id.startsWith("00001801")
                            || id.startsWith("0000180a")) {
                        continue; // generic access / attribute / device info
                    }
                    BluetoothGattCharacteristic n = null;
                    BluetoothGattCharacteristic w = null;
                    for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                        if (n == null && canNotify(c)) {
                            n = c;
                        }
                        if (w == null && canWrite(c)) {
                            w = c;
                        }
                    }
                    if (n != null && w != null) {
                        notify = n;
                        write = w;
                        break;
                    }
                }
            }
            if (notify == null) {
                fail("This Bluetooth LE device does not look like an OBD adapter");
                return;
            }
            writeChar = write;
            g.setCharacteristicNotification(notify, true);
            BluetoothGattDescriptor d = notify.getDescriptor(CCCD);
            if (d == null) {
                ready.countDown();
                return;
            }
            boolean indicateOnly = (notify.getProperties()
                    & BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0;
            d.setValue(indicateOnly ? BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                    : BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            if (!g.writeDescriptor(d)) {
                fail("Could not switch on the adapter's replies");
            }
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                ready.countDown();
            } else {
                fail("Could not switch on the adapter's replies");
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            in.push(c.getValue());
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c,
                int status) {
            writeDone.release();
        }
    };
}
