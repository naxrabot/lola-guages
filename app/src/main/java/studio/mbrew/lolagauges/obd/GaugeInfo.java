package studio.mbrew.lolagauges.obd;

/**
 * Plain-English help for each gauge: what it measures, what readings are normal, and what a
 * reading outside that means. Ranges are typical figures for a healthy, warmed-up petrol
 * engine like the Corolla's 2.0 litre, not factory limits.
 */
public final class GaugeInfo {

    public final String what;
    public final String normal;
    public final String watch;

    private GaugeInfo(String what, String normal, String watch) {
        this.what = what;
        this.normal = normal;
        this.watch = watch;
    }

    /** A range written in the user's units, e.g. "180-220 °F". Values are metric. */
    private static String r(Gauge g, double lo, double hi, boolean imperial) {
        return g.format(lo, imperial) + "\u2013" + g.format(hi, imperial) + " "
                + g.displayUnit(imperial);
    }

    /** One value written in the user's units. */
    private static String v(Gauge g, double value, boolean imperial) {
        return g.format(value, imperial) + " " + g.displayUnit(imperial);
    }

    public static GaugeInfo get(Gauge g, boolean imp) {
        switch (g.key) {
            case Gauge.KEY_BATTERY:
                return new GaugeInfo(
                        "The voltage of the car's 12-volt battery, measured by the adapter at "
                                + "the OBD port. It shows how charged the battery is with the "
                                + "engine off, and whether the alternator is charging it with "
                                + "the engine running.",
                        "Engine off: 12.4\u201312.7 V is a healthy, charged battery. Engine "
                                + "running: usually 13.5\u201314.8 V. Toyota sometimes lowers "
                                + "charging to about 12.5\u201313 V to save fuel, which is "
                                + "normal.",
                        "Below about 12.2 V with the engine off means the battery is low. "
                                + "Never rising past 13.5 V while driving, or going above "
                                + "15 V, points at the charging system. See the Battery "
                                + "section in the menu for a fuller check.");
            case "05":
                return new GaugeInfo(
                        "The temperature of the coolant flowing through the engine. It is the "
                                + "main sign of whether the engine is cold, at working "
                                + "temperature or overheating. The dash gauge is deliberately "
                                + "vague; this is the real number.",
                        "Warmed up: " + r(g, 82, 104, imp) + ". It climbs from outside "
                                + "temperature over the first 5\u201310 minutes of driving, "
                                + "then holds steady. A little higher in traffic on a hot day "
                                + "is fine; the fan brings it back down.",
                        "Above " + v(g, 108, imp) + " and still climbing: ease off, turn the "
                                + "heater on full, and stop safely if it keeps rising. If it "
                                + "never reaches about " + v(g, 75, imp) + " after a long "
                                + "drive, the thermostat may be stuck open.");
            case "5C":
                return new GaugeInfo(
                        "The temperature of the engine oil. Oil warms up more slowly than "
                                + "coolant, so this shows when the engine is truly up to "
                                + "temperature and ready to be worked hard.",
                        "Warmed up: " + r(g, 90, 115, imp) + ". Expect it to take 10\u201320 "
                                + "minutes to get there, and to rise under hard driving or "
                                + "long hills.",
                        "Go easy on the engine until it passes about " + v(g, 70, imp)
                                + ". Sustained readings above " + v(g, 125, imp)
                                + " mean the oil is being overworked: back off and let it "
                                + "cool.");
            case "0C":
                return new GaugeInfo(
                        "How fast the engine is spinning, in revolutions per minute.",
                        "Warm idle: about 600\u2013800 rpm (higher for a minute after a cold "
                                + "start). Cruising with the CVT: roughly 1,200\u20132,500 "
                                + "rpm. Hard acceleration: up to about 6,500 rpm.",
                        "An idle that hunts up and down, or sits well above 1,000 rpm once "
                                + "warm, can point to a vacuum leak or a dirty throttle body.");
            case "0D":
                return new GaugeInfo(
                        "Road speed as the car's computer reports it, in whole km/h "
                                + "converted to your units.",
                        "It usually reads 1\u20133 " + g.displayUnit(imp) + " lower than "
                                + "the dash speedometer, because speedometers are set to "
                                + "read slightly high.",
                        "Nothing to watch here. Trust the dash speedometer for speed "
                                + "limits.");
            case Gauge.KEY_MPG:
                return new GaugeInfo(
                        "Fuel economy right now, worked out by the app from speed and the "
                                + "amount of air the engine is taking in. It is an estimate, "
                                + "not the car's own figure.",
                        "It jumps around a lot. Roughly " + r(g, 4, 11, imp)
                                + " while accelerating, " + r(g, 13, 19, imp)
                                + " at a steady cruise, and very high when coasting. It "
                                + "reads 0 when stopped.",
                        "Useful for seeing how your right foot affects fuel use. For real "
                                + "economy, go by the car's trip average or by fill-ups.");
            case "04":
                return new GaugeInfo(
                        "How hard the engine is working compared with the most it could "
                                + "produce at its current speed. It is worked out from air "
                                + "flow, so it reflects effort, not pedal position.",
                        "Warm idle: about 20\u201335 %. Steady cruise: 30\u201360 %. Hard "
                                + "acceleration or a steep hill: 80\u2013100 %.",
                        "Idle load well above 40 % with everything switched off can mean "
                                + "something is dragging on the engine, such as the air "
                                + "conditioning or a heavy electrical load.");
            case "11":
                return new GaugeInfo(
                        "How far the throttle plate in the intake is open. The car's "
                                + "computer moves it; your pedal is a request, so the two do "
                                + "not always match.",
                        "It does not read 0 at rest: about 12\u201320 % at idle is normal. "
                                + "Light cruising: 20\u201335 %. Full throttle: around "
                                + "80\u201390 %.",
                        "Nothing to watch in normal driving. Erratic jumps with a steady "
                                + "pedal usually come with a check-engine code.");
            case "2F":
                return new GaugeInfo(
                        "How full the fuel tank is, from the same float sensor the dash "
                                + "gauge uses.",
                        "It moves a few percent with hills, cornering and braking as fuel "
                                + "sloshes. The Corolla Hatchback's tank holds about 13.2 "
                                + "US gallons (50 litres), so 10 % is roughly 1.3 gallons.",
                        "It turns amber below 12 %. Running very low often is hard on the "
                                + "fuel pump, which sits in the tank and is cooled by fuel.");
            case "0F":
                return new GaugeInfo(
                        "The temperature of the air entering the engine, measured in the "
                                + "intake. Cooler air is denser, so the engine makes a little "
                                + "more power with it.",
                        "On the move: about " + (imp ? "10\u201325 \u00B0F" : "5\u201315 \u00B0C")
                                + " above the outside "
                                + "temperature. Sitting in traffic or after a hot restart it "
                                + "can climb to " + r(g, 45, 60, imp)
                                + " from engine-bay heat, then drops once you move.",
                        "High readings that never drop at speed are worth a look. A reading "
                                + "stuck at " + v(g, -40, imp)
                                + " means the sensor is unplugged or failed.");
            case "46":
                return new GaugeInfo(
                        "The outside air temperature from the sensor behind the front "
                                + "bumper, the same one the dash display uses.",
                        "It should be close to the weather. It reads high after the car has "
                                + "been parked in the sun or idling, and settles after a few "
                                + "minutes of driving.",
                        "Near " + v(g, 3, imp) + " and below, watch for ice on the road.");
            case "42":
                return new GaugeInfo(
                        "The voltage the engine computer itself is receiving. It follows "
                                + "the battery gauge closely but is measured inside the car "
                                + "rather than by the adapter.",
                        "Engine running: usually 13.5\u201314.8 V, sometimes dropping to "
                                + "about 12.5\u201313 V when Toyota's charging control eases "
                                + "off. Ignition on, engine off: about 12.0\u201312.6 V.",
                        "A steady gap of more than about 0.5 V between this and the Battery "
                                + "gauge suggests a poor connection or ground somewhere.");
            case "10":
                return new GaugeInfo(
                        "The mass of air flowing into the engine each second, from the mass "
                                + "air flow sensor in the intake. The computer uses it to "
                                + "decide how much fuel to inject.",
                        "Warm idle: about 2\u20134 g/s for this 2.0 litre engine. Steady "
                                + "cruise: 8\u201320 g/s. Full throttle at high revs: "
                                + "100 g/s or more.",
                        "Idle readings well outside 2\u20135 g/s, especially together with "
                                + "fuel trims far from zero, point to a dirty sensor or an "
                                + "air leak after it.");
            case "0B":
                return new GaugeInfo(
                        "The air pressure inside the intake manifold. With the throttle "
                                + "nearly shut the engine pulls a vacuum, so this is low at "
                                + "idle and rises toward outside air pressure as you open "
                                + "the throttle.",
                        "Warm idle: " + r(g, 25, 40, imp) + ". Cruising: " + r(g, 40, 70, imp)
                                + ". Full throttle: close to the Barometer reading, about "
                                + v(g, 100, imp) + " at sea level. Engine off: equal to the "
                                + "barometer.",
                        "A warm idle reading above about " + v(g, 45, imp)
                                + " can mean a vacuum leak or an engine that is not "
                                + "breathing well.");
            case "0E":
                return new GaugeInfo(
                        "How many degrees before the piston reaches the top the spark plug "
                                + "fires. The computer adjusts it constantly for power, "
                                + "economy and to avoid knock.",
                        "Warm idle: about 5\u201320\u00B0 and always moving. Light cruise: "
                                + "25\u201345\u00B0. Under heavy load it drops back, "
                                + "sometimes close to 0\u00B0.",
                        "It is meant to jump around. Timing that stays unusually low under "
                                + "load can mean the engine is pulling it back for knock, "
                                + "often from low-octane or poor fuel.");
            case "06":
                return new GaugeInfo(
                        "The engine computer's moment-to-moment fuel correction, based on "
                                + "the oxygen sensor in the exhaust. Positive means it is "
                                + "adding fuel because the mixture looked lean; negative "
                                + "means it is taking fuel away because it looked rich.",
                        "Flicking back and forth within about \u00B15 % once warm, sometimes "
                                + "to \u00B110 % for a moment. It reads 0 when cold and "
                                + "during hard acceleration or coasting, when the computer "
                                + "is not correcting.",
                        "On its own it means little. Staying beyond \u00B110 % for long "
                                + "stretches is worth noting; check Long trim to see if the "
                                + "computer has made it permanent.");
            case "07":
                return new GaugeInfo(
                        "The fuel correction the engine computer has learned over time and "
                                + "now applies all the time. Positive means it has learned "
                                + "to add fuel (the engine was running lean); negative "
                                + "means it has learned to remove fuel (running rich). It "
                                + "is the best single number for the health of the fuel and "
                                + "air system.",
                        "Within \u00B15 % is ideal and \u00B110 % is acceptable. It changes "
                                + "slowly, over minutes and days, and can differ a little "
                                + "between idle and cruising.",
                        "Beyond \u00B110 % for days means something is off. Positive: often "
                                + "an air leak, a dirty air flow sensor or weak fuel "
                                + "delivery. Negative: often a leaking injector or a "
                                + "clogged air filter. Around \u00B120\u201325 % the "
                                + "check-engine light comes on (codes P0171 or P0172).");
            case "5E":
                return new GaugeInfo(
                        "How much fuel the engine is burning right now, in litres per hour. "
                                + "One litre per hour is about 0.26 US gallons per hour. "
                                + "Many cars, including many Toyotas, do not report this.",
                        "Warm idle: about 0.6\u20131.0 L/h (more with the air conditioning "
                                + "on). Steady highway cruise: roughly 4\u20137 L/h. Full "
                                + "throttle: 30 L/h or more.",
                        "Handy for seeing what idling costs: an hour of idling burns about "
                                + "a fifth of a gallon.");
            case "33":
                return new GaugeInfo(
                        "The outside air pressure as measured by the car. The engine uses "
                                + "it to allow for altitude.",
                        "About " + v(g, 101, imp) + " at sea level, moving a little with "
                                + "the weather, and dropping roughly " + v(g, 3.5, imp)
                                + " for every 1,000 ft (300 m) you climb.",
                        "It should match local weather reports once height is allowed for. "
                                + "It is the baseline for the Manifold gauge.");
            case "1F":
                return new GaugeInfo(
                        "Minutes since the engine was started.",
                        "It resets to zero at every start.",
                        "Useful for judging warm-up: coolant should be at working "
                                + "temperature within about 10 minutes of driving, oil "
                                + "within about 20.");
            case Gauge.KEY_ODOMETER:
                return new GaugeInfo(
                        "The total distance the car has covered, read from the car's "
                                + "computer. Not every car reports it.",
                        "It should agree with the dash odometer.",
                        "The Service section uses this to work out when maintenance is "
                                + "due.");
            default:
                return new GaugeInfo("A live reading from the car's computer.",
                        "No typical range is recorded for this gauge.", "");
        }
    }
}
