package studio.mbrew.lolagauges;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class MaintenanceTest {

    private static final long DAY = 24L * 60 * 60 * 1000;

    @Test
    public void distanceAndTimeBothCount() {
        long now = 1_000L * DAY;
        Maintenance.Item oil = new Maintenance.Item("Oil", 10000, 12, 16093.44, now);
        // 5,000 miles later, same day.
        double odo = 16093.44 + 5000 * 1.609344;
        assertEquals(5000, Maintenance.milesLeft(oil, odo), 0.01);
        assertFalse(Maintenance.isDue(oil, odo, now));
        assertFalse(Maintenance.isSoon(oil, odo, now));
        assertEquals(0.5f, Maintenance.progress(oil, odo, now), 0.01f);
        // 9,600 miles: coming up.
        assertTrue(Maintenance.isSoon(oil, 16093.44 + 9600 * 1.609344, now));
        // Barely driven, but 13 months on: due by time.
        assertTrue(Maintenance.isDue(oil, 16093.44 + 100, now + 396 * DAY));
        // Past the distance.
        assertTrue(Maintenance.isDue(oil, 16093.44 + 10050 * 1.609344, now));
        assertTrue(Maintenance.status(oil, 16093.44 + 10050 * 1.609344, now, true)
                .startsWith("50 mi overdue"));
        assertTrue(Maintenance.status(oil, odo, now, true).startsWith("5,000 mi left"));
    }

    @Test
    public void itemsSurviveSavingAndLoading() {
        List<Maintenance.Item> items = Maintenance.defaults(1234.5, 99L * DAY);
        items.get(0).name = "Tires | rotate";
        List<Maintenance.Item> back = Maintenance.decode(Maintenance.encode(items));
        assertEquals(items.size(), back.size());
        assertEquals("Tires / rotate", back.get(0).name);
        assertEquals(10000, back.get(1).miles, 0);
        assertEquals(12, back.get(1).months);
        assertEquals(1234.5, back.get(1).doneKm, 1e-9);
        assertEquals(99L * DAY, back.get(1).doneAt);
        assertTrue(Maintenance.decode("garbage\n|||\n").isEmpty());
        assertTrue(Maintenance.decode(null).isEmpty());
    }
}
