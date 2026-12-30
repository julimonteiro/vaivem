package dev.jcmonteiro.vaivem;

import static org.junit.Assert.*;

import java.util.Calendar;
import org.junit.Test;

public class FormatTest {
    private static long at(int day, int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(2026, Calendar.DECEMBER, day, hour, minute);
        return c.getTimeInMillis();
    }

    @Test public void days() {
        long now = at(30, 15, 0);
        assertEquals("Hoje", Format.day(at(30, 0, 1), now));
        assertEquals("Ontem", Format.day(at(29, 23, 59), now));
        assertEquals("27/12", Format.day(at(27, 10, 0), now));
        assertEquals("Antes", Format.day(0, now));
    }

    @Test public void sizes() {
        assertEquals("", Format.size(0));
        assertEquals("900 B", Format.size(900));
        assertEquals("12 KB", Format.size(12_300));
        assertEquals("2,1 MB", Format.size(2_100_000));
        assertEquals("4,5 GB", Format.size(4_500_000_000L));
    }

    @Test public void pictures() {
        assertTrue(Format.isPicture("a.JPG"));
        assertTrue(Format.isPicture("b.heic"));
        assertFalse(Format.isPicture("contrato.pdf"));
        assertFalse(Format.isPicture("jpg"));
    }
}
