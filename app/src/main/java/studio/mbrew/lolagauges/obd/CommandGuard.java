package studio.mbrew.lolagauges.obd;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * The read-only safeguard. Every command passes through {@link #check} before it is written
 * to the adapter, and anything not on this list is refused, so the app cannot change
 * anything on the car even if other code asks it to.
 *
 * Allowed (the complete list is ALLOWED_EXACT plus the service 01 pattern):
 *  - OBD-II service 01 ("show current data"): 01 plus one PID. Read-only by definition.
 *  - OBD-II services 03, 07 and 0A: report stored, pending and permanent trouble codes.
 *    They take no parameters and only report; none of them clears or changes anything.
 *  - A fixed handful of adapter commands that only configure or query the ELM327 dongle
 *    itself (output formatting, protocol auto-detect, its voltage reading).
 *
 * Never allowed, among everything else:
 *  - 04 (clear trouble codes / reset monitors), 08 (control on-board systems)
 *  - 10, 11, 14, 27, 28, 2E, 2F, 30, 31, 34-37, 3B, 3D (manufacturer diagnostics: sessions,
 *    ECU reset, security access, writing data, actuator control, flashing)
 *  - AT SH / AT CRA / AT FC and friends (custom headers and raw CAN messaging)
 *
 * Adding anything here needs the review in SAFETY.md. CommandGuardTest pins the exact list and
 * fails the build if it changes without the test being changed too.
 */
public final class CommandGuard {

    private static final Set<String> ADAPTER_COMMANDS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "ATZ",   // restart the adapter
                    "ATE0",  // adapter echo off
                    "ATL0",  // adapter line feeds off
                    "ATS0",  // adapter spaces off
                    "ATH0",  // adapter hides message headers
                    "ATH1",  // adapter shows message headers (to tell the car's computers apart)
                    "ATAT1", // adapter adaptive timing
                    "ATSP0", // adapter picks the car's protocol automatically
                    "ATRV"   // adapter reports the voltage at the OBD port
            )));

    /** Trouble-code reports: stored, pending, permanent. Request-only, no parameters. */
    private static final Set<String> REPORT_SERVICES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("03", "07", "0A")));

    private CommandGuard() {
    }

    /** True only for commands that cannot change anything on the car. */
    public static boolean isAllowed(String cmd) {
        if (cmd == null) {
            return false;
        }
        if (ADAPTER_COMMANDS.contains(cmd) || REPORT_SERVICES.contains(cmd)) {
            return true;
        }
        // Exactly "01" + two hex digits. No spaces, no line breaks, nothing appended.
        if (cmd.length() != 4 || cmd.charAt(0) != '0' || cmd.charAt(1) != '1') {
            return false;
        }
        return isHex(cmd.charAt(2)) && isHex(cmd.charAt(3));
    }

    /** Throws if the command is not on the read-only list. */
    public static void check(String cmd) {
        if (!isAllowed(cmd)) {
            throw new BlockedCommandException(cmd);
        }
    }

    private static boolean isHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'A' && c <= 'F');
    }

    /** Thrown instead of sending a command that is not read-only. */
    public static final class BlockedCommandException extends RuntimeException {
        BlockedCommandException(String cmd) {
            super("Blocked by read-only safeguard: "
                    + (cmd == null ? "null" : cmd.replaceAll("[^ -~]", "?")));
        }
    }
}
