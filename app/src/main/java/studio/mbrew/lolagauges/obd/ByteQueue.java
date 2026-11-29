package studio.mbrew.lolagauges.obd;

import java.io.IOException;
import java.io.InputStream;

/**
 * Bytes pushed in by Bluetooth LE notifications, read out as an ordinary InputStream. Once
 * closed, reads fail so the reader notices the link is gone instead of waiting forever.
 */
public final class ByteQueue extends InputStream {

    private byte[] buf = new byte[512];
    private int head;
    private int count;
    private boolean closed;

    public synchronized void push(byte[] data) {
        if (data == null || closed) {
            return;
        }
        if (count + data.length > buf.length) {
            byte[] bigger = new byte[Math.max(buf.length * 2, count + data.length)];
            for (int i = 0; i < count; i++) {
                bigger[i] = buf[(head + i) % buf.length];
            }
            buf = bigger;
            head = 0;
        }
        for (byte b : data) {
            buf[(head + count) % buf.length] = b;
            count++;
        }
        notifyAll();
    }

    @Override
    public synchronized int available() throws IOException {
        if (count == 0 && closed) {
            throw new IOException("Adapter disconnected");
        }
        return count;
    }

    @Override
    public synchronized int read() throws IOException {
        while (count == 0) {
            if (closed) {
                return -1;
            }
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted");
            }
        }
        int b = buf[head] & 0xFF;
        head = (head + 1) % buf.length;
        count--;
        return b;
    }

    @Override
    public synchronized void close() {
        closed = true;
        notifyAll();
    }
}
