package studio.mbrew.lolagauges.obd;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Trouble codes: decoding the car's replies and explaining codes in plain words. */
public final class Dtc {

    private Dtc() {
    }

    /** Turns the two raw bytes of a trouble code into the familiar form, e.g. P0171. */
    public static String code(int hi, int lo) {
        char system = "PCBU".charAt((hi >> 6) & 0x03);
        return String.format(Locale.US, "%c%d%X%02X", system, (hi >> 4) & 0x03, hi & 0x0F, lo);
    }

    /**
     * Pulls the trouble codes out of the adapter's reply to service 03, 07 or 0A.
     *
     * @param lines       cleaned reply lines
     * @param responseSid 0x43, 0x47 or 0x4A
     */
    public static List<String> parse(List<String> lines, int responseSid) {
        Set<String> codes = new LinkedHashSet<>();
        Map<String, int[]> perEcu = new LinkedHashMap<>(); // id -> {expected length}
        Map<String, List<Integer>> buffers = new LinkedHashMap<>();
        List<Integer> noHeader = new ArrayList<>();
        int noHeaderLength = -1;
        List<List<Integer>> wholeMessages = new ArrayList<>();

        for (String raw : lines) {
            String line = raw.replace(" ", "").toUpperCase(Locale.US);
            int colon = line.indexOf(':');
            boolean numbered = colon == 1; // "0:4306..." continuation lines, headers off
            String hex = numbered ? line.substring(2) : line;
            if (hex.isEmpty() || !isHex(hex)) {
                continue;
            }
            if (numbered) {
                noHeader.addAll(bytes(hex));
                continue;
            }
            if (hex.length() == 3) {
                noHeaderLength = Integer.parseInt(hex, 16); // total length line, headers off
                continue;
            }
            int idLen = headerLength(hex, responseSid);
            if (idLen == 0) {
                // Headers off, whole message on one line.
                wholeMessages.add(bytes(hex));
                continue;
            }
            String id = hex.substring(0, idLen);
            List<Integer> b = bytes(hex.substring(idLen));
            if (b.isEmpty()) {
                continue;
            }
            int pci = b.get(0);
            int type = pci >> 4;
            if (type == 0) {
                int len = Math.min(pci & 0x0F, b.size() - 1);
                wholeMessages.add(new ArrayList<>(b.subList(1, 1 + len)));
            } else if (type == 1 && b.size() >= 2) {
                perEcu.put(id, new int[] {((pci & 0x0F) << 8) | b.get(1)});
                buffers.put(id, new ArrayList<>(b.subList(2, b.size())));
            } else if (type == 2 && buffers.containsKey(id)) {
                buffers.get(id).addAll(b.subList(1, b.size()));
            }
        }
        for (Map.Entry<String, List<Integer>> e : buffers.entrySet()) {
            int want = perEcu.get(e.getKey())[0];
            List<Integer> all = e.getValue();
            wholeMessages.add(all.subList(0, Math.min(want, all.size())));
        }
        if (!noHeader.isEmpty()) {
            int want = noHeaderLength > 0 ? Math.min(noHeaderLength, noHeader.size())
                    : noHeader.size();
            wholeMessages.add(noHeader.subList(0, want));
        }

        for (List<Integer> m : wholeMessages) {
            if (m.size() < 2 || m.get(0) != responseSid) {
                continue;
            }
            // On CAN the byte after the service is the number of codes; older protocols go
            // straight into the codes, three per line.
            int count = m.get(1);
            boolean hasCount = m.size() >= 2 + 2 * count && (m.size() - 2) % 2 == 0;
            int start = hasCount ? 2 : 1;
            int limit = hasCount ? count : (m.size() - 1) / 2;
            for (int i = 0; i < limit && start + 2 * i + 1 < m.size(); i++) {
                int hi = m.get(start + 2 * i);
                int lo = m.get(start + 2 * i + 1);
                if (hi != 0 || lo != 0) {
                    codes.add(code(hi, lo));
                }
            }
        }
        return new ArrayList<>(codes);
    }

    /** Length of the CAN id at the start of a line, or 0 if the line has no header. */
    private static int headerLength(String hex, int responseSid) {
        String sid = String.format(Locale.US, "%02X", responseSid);
        if (hex.startsWith(sid)) {
            return 0;
        }
        if (hex.length() % 2 == 1 && hex.length() >= 7) {
            return 3; // 11-bit id, e.g. 7E8
        }
        if (hex.length() >= 12 && hex.startsWith("18")) {
            return 8; // 29-bit id, e.g. 18DAF110
        }
        return 0;
    }

    private static boolean isHex(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F'))) {
                return false;
            }
        }
        return true;
    }

    private static List<Integer> bytes(String hex) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i + 1 < hex.length(); i += 2) {
            out.add(Integer.parseInt(hex.substring(i, i + 2), 16));
        }
        return out;
    }

    // ---- plain-English meanings ------------------------------------------------------------

    private static final Map<String, String> KNOWN = new HashMap<>();

    static {
        String[] table = {
                "P0010=Intake camshaft timing actuator circuit (bank 1)",
                "P0011=Intake camshaft timing over-advanced (bank 1)",
                "P0012=Intake camshaft timing over-retarded (bank 1)",
                "P0013=Exhaust camshaft timing actuator circuit (bank 1)",
                "P0014=Exhaust camshaft timing over-advanced (bank 1)",
                "P0015=Exhaust camshaft timing over-retarded (bank 1)",
                "P0016=Crankshaft and camshaft positions don't agree (bank 1, intake)",
                "P0017=Crankshaft and camshaft positions don't agree (bank 1, exhaust)",
                "P0030=Oxygen sensor heater control circuit (bank 1, sensor 1)",
                "P0031=Oxygen sensor heater circuit low (bank 1, sensor 1)",
                "P0037=Oxygen sensor heater circuit low (bank 1, sensor 2)",
                "P0100=Mass air flow sensor circuit",
                "P0101=Mass air flow sensor reading out of range",
                "P0102=Mass air flow sensor signal low",
                "P0103=Mass air flow sensor signal high",
                "P0106=Manifold pressure sensor reading out of range",
                "P0107=Manifold pressure sensor signal low",
                "P0108=Manifold pressure sensor signal high",
                "P0110=Intake air temperature sensor circuit",
                "P0111=Intake air temperature sensor reading out of range",
                "P0112=Intake air temperature sensor signal low",
                "P0113=Intake air temperature sensor signal high",
                "P0115=Engine coolant temperature sensor circuit",
                "P0116=Engine coolant temperature sensor reading out of range",
                "P0117=Engine coolant temperature sensor signal low",
                "P0118=Engine coolant temperature sensor signal high",
                "P0120=Throttle position sensor circuit",
                "P0121=Throttle position sensor reading out of range",
                "P0122=Throttle position sensor signal low",
                "P0123=Throttle position sensor signal high",
                "P0125=Engine not warming up enough for normal fuel control",
                "P0128=Engine running too cool (thermostat likely stuck open)",
                "P0130=Oxygen sensor circuit (bank 1, sensor 1)",
                "P0131=Oxygen sensor signal low (bank 1, sensor 1)",
                "P0132=Oxygen sensor signal high (bank 1, sensor 1)",
                "P0133=Oxygen sensor slow to respond (bank 1, sensor 1)",
                "P0134=Oxygen sensor shows no activity (bank 1, sensor 1)",
                "P0135=Oxygen sensor heater circuit (bank 1, sensor 1)",
                "P0136=Oxygen sensor circuit (bank 1, sensor 2)",
                "P0137=Oxygen sensor signal low (bank 1, sensor 2)",
                "P0138=Oxygen sensor signal high (bank 1, sensor 2)",
                "P0139=Oxygen sensor slow to respond (bank 1, sensor 2)",
                "P0140=Oxygen sensor shows no activity (bank 1, sensor 2)",
                "P0141=Oxygen sensor heater circuit (bank 1, sensor 2)",
                "P0171=Fuel mixture too lean (bank 1)",
                "P0172=Fuel mixture too rich (bank 1)",
                "P0174=Fuel mixture too lean (bank 2)",
                "P0175=Fuel mixture too rich (bank 2)",
                "P0200=Fuel injector circuit",
                "P0201=Fuel injector circuit, cylinder 1",
                "P0202=Fuel injector circuit, cylinder 2",
                "P0203=Fuel injector circuit, cylinder 3",
                "P0204=Fuel injector circuit, cylinder 4",
                "P0217=Engine overheating",
                "P0219=Engine over-revved",
                "P0220=Throttle/pedal position sensor B circuit",
                "P0300=Random or multiple cylinder misfire",
                "P0301=Misfire in cylinder 1",
                "P0302=Misfire in cylinder 2",
                "P0303=Misfire in cylinder 3",
                "P0304=Misfire in cylinder 4",
                "P0305=Misfire in cylinder 5",
                "P0306=Misfire in cylinder 6",
                "P0325=Knock sensor circuit (bank 1)",
                "P0327=Knock sensor signal low (bank 1)",
                "P0328=Knock sensor signal high (bank 1)",
                "P0335=Crankshaft position sensor circuit",
                "P0336=Crankshaft position sensor reading out of range",
                "P0340=Camshaft position sensor circuit (bank 1)",
                "P0341=Camshaft position sensor reading out of range (bank 1)",
                "P0351=Ignition coil circuit, cylinder 1",
                "P0352=Ignition coil circuit, cylinder 2",
                "P0353=Ignition coil circuit, cylinder 3",
                "P0354=Ignition coil circuit, cylinder 4",
                "P0400=Exhaust gas recirculation flow problem",
                "P0401=Exhaust gas recirculation flow too low",
                "P0402=Exhaust gas recirculation flow too high",
                "P0420=Catalytic converter efficiency below threshold (bank 1)",
                "P0430=Catalytic converter efficiency below threshold (bank 2)",
                "P0440=Evaporative emission system problem",
                "P0441=Evaporative emission system incorrect purge flow",
                "P0442=Evaporative emission system small leak",
                "P0443=Evaporative purge valve circuit",
                "P0446=Evaporative emission vent control circuit",
                "P0455=Evaporative emission system large leak (check the fuel cap)",
                "P0456=Evaporative emission system very small leak",
                "P0457=Evaporative emission leak (fuel cap loose or off)",
                "P0460=Fuel level sensor circuit",
                "P0461=Fuel level sensor reading out of range",
                "P0462=Fuel level sensor signal low",
                "P0463=Fuel level sensor signal high",
                "P0500=Vehicle speed sensor",
                "P0504=Brake switch signals don't agree",
                "P0505=Idle control system",
                "P0506=Idle speed lower than expected",
                "P0507=Idle speed higher than expected",
                "P0560=System voltage problem",
                "P0562=System voltage low",
                "P0563=System voltage high",
                "P0571=Brake switch circuit",
                "P0600=Communication link between control modules",
                "P0601=Engine computer memory error",
                "P0604=Engine computer memory (RAM) error",
                "P0606=Engine computer processor fault",
                "P0607=Engine computer performance",
                "P0617=Starter relay circuit high",
                "P0620=Alternator control circuit",
                "P0625=Alternator field terminal circuit low",
                "P0630=VIN not programmed or doesn't match",
                "P0700=Transmission control system fault (ask the transmission computer)",
                "P0705=Transmission range sensor circuit",
                "P0710=Transmission fluid temperature sensor circuit",
                "P0715=Transmission input speed sensor circuit",
                "P0720=Transmission output speed sensor circuit",
                "P0730=Incorrect gear ratio",
                "P0741=Torque converter clutch stuck off or not engaging",
                "P0750=Shift solenoid A",
                "P0755=Shift solenoid B",
                "P0A80=Hybrid battery pack needs replacing",
                "P2096=Fuel trim too lean after the catalytic converter (bank 1)",
                "P2097=Fuel trim too rich after the catalytic converter (bank 1)",
                "P2101=Throttle actuator motor circuit performance",
                "P2102=Throttle actuator motor circuit low",
                "P2103=Throttle actuator motor circuit high",
                "P2111=Throttle actuator stuck open",
                "P2112=Throttle actuator stuck closed",
                "P2118=Throttle actuator motor current out of range",
                "P2119=Throttle body performance",
                "P2135=Throttle position sensors don't agree",
                "P2138=Accelerator pedal position sensors don't agree",
                "P2187=Fuel mixture too lean at idle (bank 1)",
                "P2188=Fuel mixture too rich at idle (bank 1)",
                "P2195=Air-fuel sensor stuck lean (bank 1, sensor 1)",
                "P2196=Air-fuel sensor stuck rich (bank 1, sensor 1)",
                "P2237=Air-fuel sensor pumping current circuit open (bank 1, sensor 1)",
                "P2238=Air-fuel sensor pumping current circuit low (bank 1, sensor 1)",
                "P2A00=Air-fuel sensor reading out of range (bank 1, sensor 1)",
                "U0001=High-speed CAN communication bus",
                "U0073=Control module communication bus off",
                "U0100=Lost communication with the engine computer",
                "U0101=Lost communication with the transmission computer",
                "U0121=Lost communication with the ABS computer",
                "U0129=Lost communication with the brake system computer",
                "U0140=Lost communication with the body computer",
                "U0155=Lost communication with the instrument cluster",
        };
        for (String row : table) {
            int eq = row.indexOf('=');
            KNOWN.put(row.substring(0, eq), row.substring(eq + 1));
        }
    }

    /** True if the app has a specific meaning for this code (not only its general area). */
    public static boolean isKnown(String code) {
        return KNOWN.containsKey(code);
    }

    /** A plain-English meaning, or at least the area of the car the code belongs to. */
    public static String describe(String code) {
        String known = KNOWN.get(code);
        if (known != null) {
            return known;
        }
        if (code == null || code.length() != 5) {
            return "Unknown code";
        }
        char system = code.charAt(0);
        char kind = code.charAt(1);
        boolean makerSpecific = kind == '1' || (system == 'P' && kind == '3'
                && code.charAt(2) <= '3');
        String area;
        if (system == 'P') {
            switch (code.charAt(2)) {
                case '0':
                case '1':
                case '2':
                    area = "Fuel and air metering";
                    break;
                case '3':
                    area = "Ignition system or misfire";
                    break;
                case '4':
                    area = "Emission controls";
                    break;
                case '5':
                    area = "Vehicle speed, idle control or auxiliary inputs";
                    break;
                case '6':
                    area = "Engine computer or its outputs";
                    break;
                case '7':
                case '8':
                case '9':
                    area = "Transmission";
                    break;
                case 'A':
                case 'B':
                case 'C':
                    area = "Hybrid/electric drive";
                    break;
                default:
                    area = "Engine or transmission";
            }
        } else if (system == 'C') {
            area = "Chassis (brakes, steering, suspension)";
        } else if (system == 'B') {
            area = "Body (airbags, climate, lighting, comfort)";
        } else {
            area = "Communication between the car's computers";
        }
        return area + (makerSpecific ? " — Toyota-specific code, look it up by number"
                : " — look this code up by number for the exact fault");
    }
}
