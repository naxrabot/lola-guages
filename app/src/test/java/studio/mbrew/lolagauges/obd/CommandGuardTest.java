package studio.mbrew.lolagauges.obd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Proves the app can only read from the car. */
public class CommandGuardTest {

    private static final String[] MUST_BE_BLOCKED = {
            // clear codes / control systems
            "04", "0400", "08", "0801", "080100",
            // other OBD services (not needed, so not allowed)
            "02", "0200", "0300", "0700", "09", "0902", "0A00", "05", "06", "0B", "0a",
            // manufacturer diagnostics: sessions, reset, security, write, actuate, flash
            "10", "1003", "1101", "14FFFFFF", "2101", "22F190", "2701", "2803", "2EF190",
            "2F", "3101", "3E00", "34", "36", "37", "3B", "3D",
            // adapter commands that enable custom or raw messaging, or change stored settings
            "ATSH7E0", "ATSH 7E0", "ATCRA7E8", "ATFCSH7E0", "ATCAF0", "ATMA", "ATPP2CSV81",
            "ATPP2CON", "ATD", "ATWS", "ATSP6", "ATTP6", "ATBRD23", "ATBI", "ATIB10", "ATSW00",
            "ATWM", "ATSI", "ATFI", "STPX", "STP33",
            // smuggling a second command or extra bytes behind an allowed one
            "010C\r04", "010C\n04", "010C 04", "010C04", "ATZ\r04", "ATRV\r0400", "010C1",
            "01", "010", "0100 ", " 0100", "010c", "atz", "01GG", "01 0C", "", "\r",
    };

    @Test
    public void writeCapableCommandsAreRefused() {
        for (String cmd : MUST_BE_BLOCKED) {
            assertFalse("should be blocked: " + cmd.replace("\r", "\\r"),
                    CommandGuard.isAllowed(cmd));
        }
        assertFalse(CommandGuard.isAllowed(null));
    }

    @Test
    public void everyServiceExceptReadOnlyOnesIsRefused() {
        // Every possible 2-digit service + 2-digit parameter: only service 01 may pass.
        // On their own, only the three trouble-code report services (03, 07, 0A) may pass.
        for (int service = 0; service <= 0xFF; service++) {
            for (int pid = 0; pid <= 0xFF; pid++) {
                String cmd = String.format("%02X%02X", service, pid);
                assertEquals(cmd, service == 0x01, CommandGuard.isAllowed(cmd));
            }
            boolean report = service == 0x03 || service == 0x07 || service == 0x0A;
            assertEquals(report, CommandGuard.isAllowed(String.format("%02X", service)));
        }
    }

    /**
     * The whole allowlist, pinned. If anyone adds a command to CommandGuard this test fails
     * until it is changed here too, which is the moment to do the review in SAFETY.md.
     */
    @Test
    public void theAllowlistIsExactlyThis() {
        java.util.Set<String> expected = new java.util.TreeSet<>(java.util.Arrays.asList(
                "ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATH1", "ATAT1", "ATSP0", "ATRV",
                "03", "07", "0A"));
        java.util.Set<String> actual = new java.util.TreeSet<>();
        // Try every string of up to 5 characters from the alphabet commands are made of.
        char[] alphabet = "0123456789ABCDEFHLPRSTVZ".toCharArray();
        tryAll("", alphabet, 5, actual);
        java.util.Set<String> mode01 = new java.util.TreeSet<>();
        for (java.util.Iterator<String> it = actual.iterator(); it.hasNext();) {
            String cmd = it.next();
            if (cmd.length() == 4 && cmd.startsWith("01")) {
                mode01.add(cmd);
                it.remove();
            }
        }
        assertEquals(expected, actual);
        assertEquals("all 256 current-data requests and nothing else", 256, mode01.size());
    }

    private static void tryAll(String prefix, char[] alphabet, int depth,
            java.util.Set<String> allowed) {
        if (CommandGuard.isAllowed(prefix)) {
            allowed.add(prefix);
        }
        if (depth == 0) {
            return;
        }
        for (char c : alphabet) {
            tryAll(prefix + c, alphabet, depth - 1, allowed);
        }
    }

    @Test
    public void theWireLevelGuardDropsEverythingNotApproved() throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        GuardedOutput out = new GuardedOutput(wire);
        out.write("010C\r".getBytes());
        out.write("ATRV\r".getBytes());
        assertEquals("010C\rATRV\r", wire.toString());
        for (String bad : new String[] {"04\r", "ATSH7E0\r", "2EF190AA\r", "010C04\r",
                "0100000000000000000000000000\r"}) {
            try {
                out.write(bad.getBytes());
                fail("wire guard let through: " + bad.trim());
            } catch (CommandGuard.BlockedCommandException expected) {
                assertNotNull(expected.getMessage());
            }
        }
        // A command with no line ending is never sent, even when flushed.
        out.write("04".getBytes());
        out.flush();
        assertEquals("only the two approved commands reached the wire", "010C\rATRV\r",
                wire.toString());
    }

    @Test
    public void everyGaugeUsesAnAllowedCommand() {
        for (Gauge g : Gauge.ALL) {
            String cmd = g.command();
            if (cmd != null) {
                assertTrue(g.label + " -> " + cmd, CommandGuard.isAllowed(cmd));
            }
        }
    }

    @Test
    public void blockedCommandNeverReachesTheAdapter() throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        ElmSession elm = new ElmSession(new Silent(), wire);
        for (String cmd : new String[] {"04", "ATSH7E0", "2EF190AA", "010C\r04", "0300", "0A01"}) {
            try {
                elm.send(cmd, 50);
                fail("was not blocked: " + cmd);
            } catch (CommandGuard.BlockedCommandException expected) {
                assertNotNull(expected.getMessage());
            }
        }
        assertEquals("nothing may be written for blocked commands", 0, wire.size());
    }

    @Test
    public void aWholeSessionOnlySendsAllowedCommands() throws IOException {
        FakeAdapter fake = new FakeAdapter();
        ElmSession elm = new ElmSession(fake.in, fake.out);
        elm.init();
        Set<Integer> pids = elm.querySupportedPids();
        assertNotNull(pids);
        assertTrue(pids.contains(0x0C));
        for (Gauge g : Gauge.ALL) {
            if (g.isPid()) {
                elm.readPid(g);
            }
        }
        assertEquals(12.4, elm.readAdapterVoltage(), 0.0001);
        assertEquals(1726.0, elm.readPid(Gauge.byKey("0C")), 0.0001);
        assertTrue(fake.received.size() > 20);
        for (String cmd : fake.received) {
            assertTrue("sent a command that is not read-only: " + cmd,
                    CommandGuard.isAllowed(cmd));
        }
    }

    /** An input that never has data. */
    private static final class Silent extends InputStream {
        @Override
        public int read() {
            return -1;
        }
    }

    /** Minimal ELM327 stand-in that records every command it is sent. */
    private static final class FakeAdapter {
        final List<String> received = new ArrayList<>();
        private final StringBuilder pendingCmd = new StringBuilder();
        private byte[] reply = new byte[0];
        private int pos;

        final OutputStream out = new OutputStream() {
            @Override
            public void write(int b) {
                if (b != '\r') {
                    pendingCmd.append((char) b);
                    return;
                }
                String cmd = pendingCmd.toString();
                pendingCmd.setLength(0);
                received.add(cmd);
                reply = (answer(cmd) + "\r\r>").getBytes();
                pos = 0;
            }
        };

        final InputStream in = new InputStream() {
            @Override
            public int available() {
                return reply.length - pos;
            }

            @Override
            public int read() {
                return pos < reply.length ? reply[pos++] : -1;
            }
        };

        private static String answer(String cmd) {
            switch (cmd) {
                case "ATZ": return "ELM327 v1.5";
                case "ATRV": return "12.4V";
                case "0100": return "SEARCHING...\r4100BE3FA813";
                case "0120": return "4120A007B011";
                case "0140": return "4140FED00400";
                case "010C": return "410C1AF8";
                default: return cmd.startsWith("AT") ? "OK" : "NO DATA";
            }
        }
    }
}
