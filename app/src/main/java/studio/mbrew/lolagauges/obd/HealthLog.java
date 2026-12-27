package studio.mbrew.lolagauges.obd;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A compact history of how the car has been running: for each day, the count, total, lowest
 * and highest of a handful of measurements taken under known conditions (warm idle, cruising,
 * charging and so on). The Health check looks for patterns and trends in it. Stored on the
 * phone only.
 */
public final class HealthLog {

    public static final int MAX_DAYS = 120;

    /** Running totals for one measurement. */
    public static final class Stat {
        public double sum;
        public int n;
        public double min = Double.NaN;
        public double max = Double.NaN;

        void add(double v) {
            sum += v;
            n++;
            min = Double.isNaN(min) ? v : Math.min(min, v);
            max = Double.isNaN(max) ? v : Math.max(max, v);
        }

        void merge(Stat o) {
            sum += o.sum;
            n += o.n;
            if (!Double.isNaN(o.min)) {
                min = Double.isNaN(min) ? o.min : Math.min(min, o.min);
            }
            if (!Double.isNaN(o.max)) {
                max = Double.isNaN(max) ? o.max : Math.max(max, o.max);
            }
        }

        public double mean() {
            return n == 0 ? Double.NaN : sum / n;
        }
    }

    /** day ("yyyy-MM-dd") -> measurement name -> totals. Oldest day first. */
    private final LinkedHashMap<String, Map<String, Stat>> days = new LinkedHashMap<>();
    private boolean dirty;

    public synchronized void add(String day, String metric, double value) {
        if (day == null || Double.isNaN(value) || Double.isInfinite(value)) {
            return;
        }
        Map<String, Stat> d = days.get(day);
        if (d == null) {
            d = new LinkedHashMap<>();
            days.put(day, d);
            while (days.size() > MAX_DAYS) {
                days.remove(days.keySet().iterator().next());
            }
        }
        Stat s = d.get(metric);
        if (s == null) {
            s = new Stat();
            d.put(metric, s);
        }
        s.add(value);
        dirty = true;
    }

    public synchronized int dayCount() {
        return days.size();
    }

    public synchronized void clear() {
        days.clear();
        dirty = true;
    }

    /** True if something was added since the last call. */
    public synchronized boolean takeDirty() {
        boolean was = dirty;
        dirty = false;
        return was;
    }

    /**
     * Totals for one measurement over a slice of the history. Days are counted back from the
     * newest: fromNewest = 0, count = 14 is the latest fourteen days that have any data.
     */
    public synchronized Stat pooled(String metric, int fromNewest, int count) {
        Stat out = new Stat();
        List<Map<String, Stat>> list = new ArrayList<>(days.values());
        int end = list.size() - fromNewest;
        int start = Math.max(0, end - count);
        for (int i = start; i < end; i++) {
            Stat s = list.get(i).get(metric);
            if (s != null) {
                out.merge(s);
            }
        }
        return out;
    }

    /** How many of those days have at least one reading of the measurement at or above limit. */
    public synchronized int daysAtOrAbove(String metric, double limit, int fromNewest,
            int count) {
        int hits = 0;
        List<Map<String, Stat>> list = new ArrayList<>(days.values());
        int end = list.size() - fromNewest;
        for (int i = Math.max(0, end - count); i < end; i++) {
            Stat s = list.get(i).get(metric);
            if (s != null && s.max >= limit) {
                hits++;
            }
        }
        return hits;
    }

    public synchronized String encode() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Map<String, Stat>> d : days.entrySet()) {
            sb.append(d.getKey());
            for (Map.Entry<String, Stat> m : d.getValue().entrySet()) {
                Stat s = m.getValue();
                sb.append('|').append(m.getKey()).append('=').append(s.sum).append(',')
                        .append(s.n).append(',').append(s.min).append(',').append(s.max);
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    public static HealthLog decode(String text) {
        HealthLog log = new HealthLog();
        if (text == null) {
            return log;
        }
        for (String line : text.split("\n")) {
            String[] parts = line.split("\\|");
            if (parts.length < 2 || parts[0].length() != 10) {
                continue;
            }
            Map<String, Stat> d = new LinkedHashMap<>();
            for (int i = 1; i < parts.length; i++) {
                int eq = parts[i].indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String[] f = parts[i].substring(eq + 1).split(",");
                if (f.length != 4) {
                    continue;
                }
                try {
                    Stat s = new Stat();
                    s.sum = Double.parseDouble(f[0]);
                    s.n = Integer.parseInt(f[1]);
                    s.min = Double.parseDouble(f[2]);
                    s.max = Double.parseDouble(f[3]);
                    if (s.n > 0) {
                        d.put(parts[i].substring(0, eq), s);
                    }
                } catch (NumberFormatException ignored) {
                    // skip a damaged entry
                }
            }
            if (!d.isEmpty()) {
                log.days.put(parts[0], d);
            }
        }
        while (log.days.size() > MAX_DAYS) {
            log.days.remove(log.days.keySet().iterator().next());
        }
        return log;
    }
}
