package studio.mbrew.lolagauges.obd;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * A second, independent safeguard sitting directly on the Bluetooth link. Bytes are held back
 * until a whole command line (ending in carriage return) has arrived; the line is checked
 * against the same read-only list and only then released to the adapter. Anything else is
 * thrown away. So even code that bypassed ElmSession could not get a write command, a partial
 * command or stray bytes onto the wire.
 */
public final class GuardedOutput extends OutputStream {

    private static final int MAX_LINE = 16;

    private final OutputStream wire;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream();

    public GuardedOutput(OutputStream wire) {
        this.wire = wire;
    }

    @Override
    public synchronized void write(int b) throws IOException {
        if (b != '\r') {
            line.write(b);
            if (line.size() > MAX_LINE) {
                line.reset();
                throw new CommandGuard.BlockedCommandException("(over-long command)");
            }
            return;
        }
        String cmd = new String(line.toByteArray(), StandardCharsets.US_ASCII);
        line.reset();
        CommandGuard.check(cmd); // throws, and nothing has been sent
        wire.write((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
    }

    /** Only complete, approved lines are ever on the wire, so flushing is safe. */
    @Override
    public synchronized void flush() throws IOException {
        wire.flush();
    }

    @Override
    public void close() throws IOException {
        wire.close();
    }
}
