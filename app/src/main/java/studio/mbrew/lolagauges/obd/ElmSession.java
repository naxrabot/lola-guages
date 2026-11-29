package studio.mbrew.lolagauges.obd;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Talks to an ELM327-style OBD-II adapter over any byte stream (Bluetooth serial in the app,
 * piped streams in tests). Not thread-safe: use from one thread.
 */
public final class ElmSession {

    private final InputStream in;
    private final OutputStream out;

    public ElmSession(InputStream in, OutputStream out) {
        this.in = in;
        this.out = out;
    }

    /** Sends one command and returns the cleaned response lines (echo and noise removed). */
    public List<String> send(String cmd, long timeoutMs) throws IOException {
        // Read-only safeguard: nothing reaches the adapter without passing this check, and
        // this method is the only place in the app that writes to the adapter.
        CommandGuard.check(cmd);
        // Drop anything left over from a previous command.
        while (in.available() > 0) {
            if (in.read() < 0) {
                throw new IOException("Adapter closed the connection");
            }
        }
        out.write((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
        out.flush();

        StringBuilder sb = new StringBuilder();
        long deadline = System.currentTimeMillis() + timeoutMs;
        boolean done = false;
        while (!done) {
            if (in.available() > 0) {
                int c = in.read();
                if (c < 0) {
                    throw new IOException("Adapter closed the connection");
                }
                if (c == '>') {
                    done = true;
                } else if (c != 0) {
                    sb.append((char) c);
                }
            } else {
                if (System.currentTimeMillis() > deadline) {
                    throw new IOException("Adapter did not answer " + cmd);
                }
                try {
                    Thread.sleep(4);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted");
                }
            }
        }
        return clean(cmd, sb.toString());
    }

    static List<String> clean(String cmd, String raw) {
        List<String> lines = new ArrayList<>();
        for (String part : raw.split("[\r\n]+")) {
            String line = part.trim();
            if (line.isEmpty() || line.equalsIgnoreCase(cmd)
                    || line.toUpperCase(Locale.US).startsWith("SEARCHING")) {
                continue;
            }
            lines.add(line);
        }
        return lines;
    }

    /** Resets the adapter and sets the output format the parser expects. */
    public String init() throws IOException {
        String version = "ELM327";
        List<String> r = send("ATZ", 5000);
        for (String line : r) {
            if (line.toUpperCase(Locale.US).contains("ELM")) {
                version = line;
            }
        }
        send("ATE0", 2000);  // echo off
        send("ATL0", 2000);  // no line feeds
        send("ATS0", 2000);  // no spaces
        send("ATH0", 2000);  // no headers
        send("ATAT1", 2000); // adaptive timing
        send("ATSP0", 2000); // pick the protocol automatically
        return version;
    }

    /**
     * Asks the car which mode 01 PIDs it supports. Returns null if the car is not answering
     * (ignition off, or still waking up).
     */
    public Set<Integer> querySupportedPids() throws IOException {
        Set<Integer> supported = new HashSet<>();
        int[] bases = {0x00, 0x20, 0x40, 0x60, 0x80, 0xA0, 0xC0};
        for (int base : bases) {
            if (base != 0 && !supported.contains(base)) {
                break;
            }
            // The first request also makes the adapter search for the protocol, which is slow.
            List<String> lines = send(String.format(Locale.US, "01%02X", base),
                    base == 0 ? 12000 : 3000);
            boolean any = false;
            for (String line : lines) {
                int[] d = payload(line, base);
                if (d == null || d.length < 4) {
                    continue;
                }
                any = true;
                for (int i = 0; i < 32; i++) {
                    if ((d[i / 8] & (0x80 >> (i % 8))) != 0) {
                        supported.add(base + 1 + i);
                    }
                }
            }
            if (!any && base == 0) {
                return null;
            }
        }
        return supported;
    }

    /** Reads one mode 01 PID. Returns NaN if the car gave no usable answer. */
    public double readPid(Gauge gauge) throws IOException {
        List<String> lines = send(gauge.command(), 2500);
        for (String line : lines) {
            int[] d = payload(line, gauge.pid);
            if (d != null && d.length >= gauge.dataBytes()) {
                return gauge.decode(d);
            }
        }
        return Double.NaN;
    }

    /**
     * Reads the check-engine light state, the emissions self-test readiness and the stored,
     * pending and permanent trouble codes. Every request used here only reports; nothing is
     * cleared or changed (clearing is service 04, which the safeguard refuses).
     */
    public DiagReport readDiagnostics() throws IOException {
        DiagReport report = new DiagReport();
        for (String line : send("0101", 3000)) {
            report.applyStatus(payload(line, 0x01));
        }
        // Show which computer each reply came from, so long replies can be pieced together.
        send("ATH1", 2000);
        try {
            report.stored = Dtc.parse(send("03", 6000), 0x43);
            report.pending = Dtc.parse(send("07", 6000), 0x47);
            report.permanent = Dtc.parse(send("0A", 6000), 0x4A);
        } finally {
            send("ATH0", 2000);
        }
        report.when = System.currentTimeMillis();
        return report;
    }

    /** Reads the battery voltage measured by the adapter itself at the OBD port. */
    public double readAdapterVoltage() throws IOException {
        for (String line : send("ATRV", 2000)) {
            double v = parseVoltage(line);
            if (!Double.isNaN(v)) {
                return v;
            }
        }
        return Double.NaN;
    }

    static double parseVoltage(String line) {
        StringBuilder num = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if ((c >= '0' && c <= '9') || c == '.') {
                num.append(c);
            } else if (num.length() > 0) {
                break;
            }
        }
        if (num.length() == 0 || num.indexOf(".") < 0) {
            return Double.NaN;
        }
        try {
            double v = Double.parseDouble(num.toString());
            return (v > 0 && v < 40) ? v : Double.NaN;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /**
     * Extracts the data bytes from one response line for the given mode 01 PID, or null if the
     * line is not an answer to it. Tolerates spaces, CAN headers left on by clone adapters and
     * the "7E8 06 41 ..." framing.
     */
    static int[] payload(String line, int pid) {
        String hex = line.replace(" ", "").toUpperCase(Locale.US);
        for (int i = 0; i < hex.length(); i++) {
            char c = hex.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F'))) {
                return null; // NO DATA, ERROR, STOPPED, ? ...
            }
        }
        String marker = String.format(Locale.US, "41%02X", pid);
        int at = hex.indexOf(marker);
        // The marker must sit on a byte boundary near the start (0 normally, a little later if
        // headers are still on).
        while (at >= 0 && (at % 2 != 0 && at != 5)) {
            at = hex.indexOf(marker, at + 1);
        }
        if (at < 0 || at > 10) {
            return null;
        }
        String data = hex.substring(at + 4);
        int n = data.length() / 2;
        int[] d = new int[n];
        for (int i = 0; i < n; i++) {
            d[i] = Integer.parseInt(data.substring(i * 2, i * 2 + 2), 16);
        }
        return d;
    }
}
