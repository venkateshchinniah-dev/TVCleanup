package com.gathin.tvhome;

import java.util.Calendar;

/**
 * Computes Tamil solar months (Chithirai .. Panguni) from Jean Meeus solar longitude with
 * Lahiri ayanamsa evaluated at 18:00 IST (12:30 UTC), matching standard Tamil Panchangam dates.
 */
final class TamilCalendar {

    private static final String[] TAMIL_MONTHS = {
            "\u0B9A\u0BBF\u0BA4\u0BCD\u0BA4\u0BBF\u0BB0\u0BC8", // சித்திரை (Chithirai)
            "\u0BB5\u0BC8\u0B95\u0BBE\u0B9A\u0BBF",             // வைகாசி (Vaikasi)
            "\u0B86\u0BA9\u0BBF",                                 // ஆனி (Aani)
            "\u0B86\u0B9F\u0BBF",                                 // ஆடி (Aadi)
            "\u0B86\u0BB5\u0BA3\u0BBF",                         // ஆவணி (Avani)
            "\u0BAA\u0BC1\u0BB0\u0B9F\u0BCD\u0B9F\u0BBE\u0B9A\u0BBF", // புரட்டாசி (Purattasi)
            "\u0B90\u0BAA\u0BCD\u0BAA\u0B9A\u0BBF",             // ஐப்பசி (Aippasi)
            "\u0B95\u0BBE\u0BB0\u0BCD\u0BA4\u0BCD\u0BA4\u0BBF\u0B95\u0BC8", // கார்த்திகை (Karthigai)
            "\u0BAE\u0BBE\u0BB0\u0BCD\u0B95\u0BB4\u0BBF",         // மார்கழி (Margazhi)
            "\u0BA4\u0BC8",                                     // தை (Thai)
            "\u0BAE\u0BBE\u0B9A\u0BBF",                         // மாசி (Maasi)
            "\u0BAA\u0B99\u0BCD\u0B95\u0BC1\u0BA9\u0BBF"          // பங்குனி (Panguni)
    };

    /** Per-month breakdown within one Gregorian month (up to two Tamil solar months). */
    static final class MonthSpan {
        final int[] dayMonthIndex; // 1-based day -> Tamil month index (0..11)
        final int firstIndex;
        final int firstEndDay;
        final int secondIndex;     // -1 if single Tamil month
        final int secondStartDay;
        final int daysInMonth;

        MonthSpan(int[] dayMonthIndex, int firstIndex, int firstEndDay,
                  int secondIndex, int secondStartDay, int daysInMonth) {
            this.dayMonthIndex = dayMonthIndex;
            this.firstIndex = firstIndex;
            this.firstEndDay = firstEndDay;
            this.secondIndex = secondIndex;
            this.secondStartDay = secondStartDay;
            this.daysInMonth = daysInMonth;
        }
    }

    private TamilCalendar() {}

    /** Returns the Tamil month index (0 = Chithirai .. 11 = Panguni) for a Gregorian date. */
    static int monthIndex(int year, int month1Based, int day) {
        double j = julianDay(year, month1Based, day, 12.5); // 18:00 IST = 12:30 UTC
        double lon = siderealSolarLongitude(j);
        return ((int) Math.floor(lon / 30.0)) % 12;
    }

    /** Computes the Tamil month index for every day 1..daysInMonth in the given 0-based Gregorian month. */
    static MonthSpan monthSpan(int year, int month0Based) {
        Calendar cal = Calendar.getInstance();
        cal.set(year, month0Based, 1);
        int daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH);
        int m1 = month0Based + 1;

        int[] dayIdx = new int[daysInMonth + 1];
        int first = monthIndex(year, m1, 1);
        int firstEnd = daysInMonth;
        int second = -1;
        int secondStart = -1;

        for (int d = 1; d <= daysInMonth; d++) {
            int idx = monthIndex(year, m1, d);
            dayIdx[d] = idx;
            if (idx != first && second == -1) {
                second = idx;
                secondStart = d;
                firstEnd = d - 1;
            }
        }
        return new MonthSpan(dayIdx, first, firstEnd, second, secondStart, daysInMonth);
    }

    /** Returns the Tamil month name(s) spanning the given 0-based Gregorian month, e.g. "ஐப்பசி – கார்த்திகை". */
    static String monthRangeLabel(int year, int month0Based) {
        MonthSpan span = monthSpan(year, month0Based);
        if (span.secondIndex < 0) {
            return TAMIL_MONTHS[span.firstIndex];
        }
        return TAMIL_MONTHS[span.firstIndex] + " \u2013 " + TAMIL_MONTHS[span.secondIndex];
    }

    static String monthName(int index) {
        return TAMIL_MONTHS[Math.floorMod(index, 12)];
    }

    private static double julianDay(int y, int m, int d, double utcHour) {
        if (m <= 2) {
            y -= 1;
            m += 12;
        }
        int a = y / 100;
        int b = 2 - a + a / 4;
        return Math.floor(365.25 * (y + 4716))
                + Math.floor(30.6001 * (m + 1))
                + d + utcHour / 24.0 + b - 1524.5;
    }

    private static double siderealSolarLongitude(double jd) {
        double t = (jd - 2451545.0) / 36525.0;
        double l0 = mod360(280.46646 + 36000.76983 * t + 0.0003032 * t * t);
        double m = Math.toRadians(mod360(357.52911 + 35999.05029 * t - 0.0001537 * t * t));
        double c = (1.914602 - 0.004817 * t - 0.000014 * t * t) * Math.sin(m)
                + (0.019993 - 0.000101 * t) * Math.sin(2.0 * m)
                + 0.000289 * Math.sin(3.0 * m);
        double omega = Math.toRadians(125.04 - 1934.136 * t);
        double tropical = l0 + c - 0.00569 - 0.00478 * Math.sin(omega);
        double lahiriAyanamsa = 23.853055 + (50.290966 * (jd - 2451545.0) / 365.25) / 3600.0;
        return mod360(tropical - lahiriAyanamsa);
    }

    private static double mod360(double deg) {
        double r = deg % 360.0;
        return r < 0 ? r + 360.0 : r;
    }
}
