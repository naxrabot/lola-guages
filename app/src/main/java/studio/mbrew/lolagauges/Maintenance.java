package studio.mbrew.lolagauges;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Service reminders by distance and time. Pure bookkeeping; nothing is read from or sent to the car here. */
public final class Maintenance {

    private static final double KM_PER_MILE = 1.609344;
    private static final long DAY_MS = 24L * 60 * 60 * 1000;

    private Maintenance() {
    }

    public static final class Item {
        public String name;
        /** Repeat every this many miles (0 = no distance rule). */
        public double miles;
        /** Repeat every this many months (0 = no time rule). */
        public int months;
        /** Odometer in km when last done. */
        public double doneKm;
        /** Clock time when last done. */
        public long doneAt;

        public Item(String name, double miles, int months, double doneKm, long doneAt) {
            this.name = name;
            this.miles = miles;
            this.months = months;
            this.doneKm = doneKm;
            this.doneAt = doneAt;
        }
    }

    /** Sensible starting points for a Corolla; the Scheduled Maintenance Guide is the authority. */
    public static List<Item> defaults(double odoKm, long now) {
        List<Item> out = new ArrayList<>();
        out.add(new Item("Tire rotation and inspection", 5000, 6, odoKm, now));
        out.add(new Item("Oil and filter change", 10000, 12, odoKm, now));
        out.add(new Item("Engine air filter", 30000, 36, odoKm, now));
        out.add(new Item("Cabin air filter", 30000, 36, odoKm, now));
        out.add(new Item("Engine coolant", 100000, 120, odoKm, now));
        out.add(new Item("Spark plugs", 120000, 144, odoKm, now));
        return out;
    }

    /** Miles until due (negative = overdue), or NaN if the item has no distance rule. */
    public static double milesLeft(Item i, double odoKm) {
        if (i.miles <= 0 || Double.isNaN(odoKm)) {
            return Double.NaN;
        }
        return i.miles - (odoKm - i.doneKm) / KM_PER_MILE;
    }

    /** Days until due (negative = overdue), or Integer.MAX_VALUE if the item has no time rule. */
    public static int daysLeft(Item i, long now) {
        if (i.months <= 0) {
            return Integer.MAX_VALUE;
        }
        long due = i.doneAt + Math.round(i.months * 30.4375 * DAY_MS);
        return (int) Math.floor((due - now) / (double) DAY_MS);
    }

    public static boolean isDue(Item i, double odoKm, long now) {
        double miles = milesLeft(i, odoKm);
        return (!Double.isNaN(miles) && miles <= 0) || daysLeft(i, now) <= 0;
    }

    /** Coming up: within 500 miles or 14 days. */
    public static boolean isSoon(Item i, double odoKm, long now) {
        double miles = milesLeft(i, odoKm);
        return isDue(i, odoKm, now) || (!Double.isNaN(miles) && miles <= 500)
                || daysLeft(i, now) <= 14;
    }

    /** 0 = just done, 1 = due. Whichever of distance and time is closer wins. */
    public static float progress(Item i, double odoKm, long now) {
        float byMiles = 0f;
        double miles = milesLeft(i, odoKm);
        if (!Double.isNaN(miles)) {
            byMiles = (float) (1.0 - miles / i.miles);
        }
        float byTime = 0f;
        if (i.months > 0) {
            double total = i.months * 30.4375;
            byTime = (float) (1.0 - daysLeft(i, now) / total);
        }
        return Math.max(0f, Math.min(1f, Math.max(byMiles, byTime)));
    }

    public static String status(Item i, double odoKm, long now, boolean imperial) {
        double miles = milesLeft(i, odoKm);
        int days = daysLeft(i, now);
        List<String> parts = new ArrayList<>();
        if (!Double.isNaN(miles)) {
            double shown = imperial ? miles : miles * KM_PER_MILE;
            String unit = imperial ? "mi" : "km";
            parts.add(miles <= 0
                    ? String.format(Locale.US, "%,.0f %s overdue", -shown, unit)
                    : String.format(Locale.US, "%,.0f %s left", shown, unit));
        }
        if (days != Integer.MAX_VALUE) {
            if (days <= 0) {
                parts.add(-days + " days overdue");
            } else if (days > 60) {
                parts.add(Math.round(days / 30.4375) + " months left");
            } else {
                parts.add(days + " days left");
            }
        }
        if (parts.isEmpty()) {
            return "No interval set";
        }
        return String.join(" · ", parts);
    }

    // ---- saving ----------------------------------------------------------------------------

    public static String encode(List<Item> items) {
        StringBuilder sb = new StringBuilder();
        for (Item i : items) {
            sb.append(i.name.replace('|', '/').replace('\n', ' ')).append('|').append(i.miles)
                    .append('|').append(i.months).append('|').append(i.doneKm).append('|')
                    .append(i.doneAt).append('\n');
        }
        return sb.toString();
    }

    public static List<Item> decode(String text) {
        List<Item> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String line : text.split("\n")) {
            String[] f = line.split("\\|");
            if (f.length != 5) {
                continue;
            }
            try {
                out.add(new Item(f[0], Double.parseDouble(f[1]), Integer.parseInt(f[2]),
                        Double.parseDouble(f[3]), Long.parseLong(f[4])));
            } catch (NumberFormatException ignored) {
                // skip a damaged line
            }
        }
        return out;
    }
}
