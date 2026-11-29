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
            "02", "0200", "03", "07", "09", "0902", "0A",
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
    public void everyServiceExceptCurrentDataIsRefused() {
        // Every possible 2-digit service + 2-digit parameter: only service 01 may pass.
        for (int service = 0; service <= 0xFF; service++) {
            for (int pid = 0; pid <= 0xFF; pid++) {
                String cmd = String.format("%02X%02X", service, pid);
                assertEquals(cmd, service == 0x01, CommandGuard.isAllowed(cmd));
            }
            assertFalse(CommandGuard.isAllowed(String.format("%02X", service)));
        }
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
        for (String cmd : new String[] {"04", "ATSH7E0", "2EF190AA", "010C\r04"}) {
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
