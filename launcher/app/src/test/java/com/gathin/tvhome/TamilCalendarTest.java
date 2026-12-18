package com.gathin.tvhome;

import org.junit.Test;

import java.util.Calendar;

import static org.junit.Assert.assertEquals;

public class TamilCalendarTest {
    @Test
    public void monthTransitions2026MatchTamilCalendar() {
        assertEquals(6, TamilCalendar.monthIndex(2026, 11, 16)); // Aippasi ends Nov 16
        assertEquals(7, TamilCalendar.monthIndex(2026, 11, 17)); // Karthigai starts Nov 17
        assertEquals(7, TamilCalendar.monthIndex(2026, 12, 15)); // Karthigai ends Dec 15
        assertEquals(8, TamilCalendar.monthIndex(2026, 12, 16)); // Margazhi starts Dec 16
        assertEquals(9, TamilCalendar.monthIndex(2027, 1, 15));  // Thai starts Jan 15, 2027
    }

    @Test
    public void rangeLabelsAndSpansForNovAndDec2026() {
        assertEquals("ஐப்பசி \u2013 கார்த்திகை", TamilCalendar.monthRangeLabel(2026, Calendar.NOVEMBER));
        assertEquals("கார்த்திகை \u2013 மார்கழி", TamilCalendar.monthRangeLabel(2026, Calendar.DECEMBER));

        TamilCalendar.MonthSpan nov = TamilCalendar.monthSpan(2026, Calendar.NOVEMBER);
        assertEquals(6, nov.firstIndex);
        assertEquals(16, nov.firstEndDay);
        assertEquals(7, nov.secondIndex);
        assertEquals(17, nov.secondStartDay);
        assertEquals(6, nov.dayMonthIndex[16]);
        assertEquals(7, nov.dayMonthIndex[17]);

        TamilCalendar.MonthSpan dec = TamilCalendar.monthSpan(2026, Calendar.DECEMBER);
        assertEquals(7, dec.firstIndex);
        assertEquals(15, dec.firstEndDay);
        assertEquals(8, dec.secondIndex);
        assertEquals(16, dec.secondStartDay);
    }
}
