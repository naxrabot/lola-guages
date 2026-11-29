package studio.mbrew.lolagauges.obd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/** Bluetooth LE delivers replies in small pieces; they must still read as whole answers. */
public class BleStreamTest {

    /** Answers like an adapter would, but dribbles the reply out three bytes at a time. */
    private static OutputStream chunkedAdapter(final ByteQueue toApp) {
        return new OutputStream() {
            private final ByteArrayOutputStream cmd = new ByteArrayOutputStream();

            @Override
            public void write(int b) {
                if (b != '\r') {
                    cmd.write(b);
                    return;
                }
                String q = cmd.toString();
                cmd.reset();
                final String reply;
                switch (q) {
                    case "010C": reply = "41 0C 1A F8\r\r>"; break;
                    case "ATRV": reply = "12.6V\r\r>"; break;
                    case "0100": reply = "SEARCHING...\r41 00 BE 3F A8 13\r\r>"; break;
                    default: reply = (q.startsWith("AT") ? "OK" : "NO DATA") + "\r\r>";
                }
                new Thread(() -> {
                    byte[] all = reply.getBytes();
                    for (int at = 0; at < all.length; at += 3) {
                        byte[] piece = new byte[Math.min(3, all.length - at)];
                        System.arraycopy(all, at, piece, 0, piece.length);
                        toApp.push(piece);
                        try {
                            Thread.sleep(2);
                        } catch (InterruptedException ignored) {
                            return;
                        }
                    }
                }).start();
            }
        };
    }

    @Test
    public void repliesSplitAcrossPacketsAreReassembled() throws IOException {
        ByteQueue in = new ByteQueue();
        ElmSession elm = new ElmSession(in, chunkedAdapter(in));
        assertEquals(1726.0, elm.readPid(Gauge.byKey("0C")), 1e-9);
        assertEquals(12.6, elm.readAdapterVoltage(), 1e-9);
        assertTrue(elm.querySupportedPids().contains(0x0C));
        List<String> ok = elm.send("ATE0", 1000);
        assertEquals("OK", ok.get(0));
    }

    @Test
    public void queueKeepsOrderAndGrows() throws IOException {
        ByteQueue q = new ByteQueue();
        byte[] big = new byte[2000];
        for (int i = 0; i < big.length; i++) {
            big[i] = (byte) i;
        }
        q.push(new byte[] {7, 8});
        assertEquals(7, q.read());
        q.push(big);
        assertEquals(2001, q.available());
        assertEquals(8, q.read());
        for (int i = 0; i < big.length; i++) {
            assertEquals(i & 0xFF, q.read());
        }
        assertEquals(0, q.available());
    }

    @Test
    public void aDroppedLinkIsNoticedInsteadOfHangingForever() throws IOException {
        ByteQueue in = new ByteQueue();
        ElmSession elm = new ElmSession(in, new ByteArrayOutputStream());
        in.close(); // adapter unplugged or out of range
        try {
            elm.send("ATRV", 5000);
            fail("should have reported the lost connection");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("disconnected"));
        }
    }
}
