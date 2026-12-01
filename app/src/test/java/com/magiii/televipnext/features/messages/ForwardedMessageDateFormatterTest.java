package com.magiii.televipnext.features.messages;

import org.junit.Test;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ForwardedMessageDateFormatterTest {

    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    private static long epochSeconds(int year, int month, int day, int hour, int minute) {
        Calendar cal = Calendar.getInstance(UTC, Locale.US);
        cal.set(Calendar.YEAR, year);
        cal.set(Calendar.MONTH, month);
        cal.set(Calendar.DAY_OF_MONTH, day);
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis() / 1000L;
    }

    @Test
    public void sameDayFormatsTimeOnlyRespectingClockMode() {
        long nowMs = epochSeconds(2026, Calendar.DECEMBER, 1, 16, 40) * 1000L;
        long fwdSec = epochSeconds(2026, Calendar.DECEMBER, 1, 14, 25);

        assertEquals("14:25", ForwardedMessageDateFormatter.formatDate(
                fwdSec, nowMs, true, Locale.US, UTC, "Yesterday at ", null, null));
        assertEquals("2:25 PM", ForwardedMessageDateFormatter.formatDate(
                fwdSec, nowMs, false, Locale.US, UTC, "Yesterday at ", null, null));
    }

    @Test
    public void yesterdayUsesLocalizedPrefixIncludingYearBoundary() {
        long nowMs = epochSeconds(2026, Calendar.JANUARY, 1, 9, 10) * 1000L;
        long fwdSec = epochSeconds(2025, Calendar.DECEMBER, 31, 22, 15);

        assertEquals("Yesterday at 22:15", ForwardedMessageDateFormatter.formatDate(
                fwdSec, nowMs, true, Locale.US, UTC, "Yesterday at ", null, null));
        assertEquals("Hôm qua lúc 22:15", ForwardedMessageDateFormatter.formatDate(
                fwdSec, nowMs, true, Locale.US, UTC, "Hôm qua lúc", null, null));
    }

    @Test
    public void sameYearAndOlderYearsIncludeDateAndYearAccordingly() {
        long nowMs = epochSeconds(2026, Calendar.DECEMBER, 1, 10, 0) * 1000L;
        long sameYearSec = epochSeconds(2026, Calendar.NOVEMBER, 15, 14, 25);
        long olderYearSec = epochSeconds(2025, Calendar.NOVEMBER, 15, 14, 25);

        assertEquals("15 Nov, 14:25", ForwardedMessageDateFormatter.formatDate(
                sameYearSec, nowMs, true, Locale.US, UTC, "Yesterday at ", null, null));
        assertEquals("15 Nov 2025, 14:25", ForwardedMessageDateFormatter.formatDate(
                olderYearSec, nowMs, true, Locale.US, UTC, "Yesterday at ", null, null));
    }

    @Test
    public void customCalendarUsedForOlderSameAndDifferentYears() {
        long nowMs = epochSeconds(2026, Calendar.DECEMBER, 1, 10, 0) * 1000L;
        long sameYearSec = epochSeconds(2026, Calendar.NOVEMBER, 15, 14, 25);
        long olderYearSec = epochSeconds(2025, Calendar.NOVEMBER, 15, 14, 25);

        ForwardedMessageDateFormatter.CustomDay customNow =
                new ForwardedMessageDateFormatter.CustomDay(1405, 10, "Azar");
        ForwardedMessageDateFormatter.CustomDay customSame =
                new ForwardedMessageDateFormatter.CustomDay(1405, 24, "Aban");
        ForwardedMessageDateFormatter.CustomDay customOlder =
                new ForwardedMessageDateFormatter.CustomDay(1404, 24, "Aban");

        assertEquals("24 Aban, 14:25", ForwardedMessageDateFormatter.formatDate(
                sameYearSec, nowMs, true, Locale.US, UTC, "Yesterday at ", customSame, customNow));
        assertEquals("24 Aban 1404, 14:25", ForwardedMessageDateFormatter.formatDate(
                olderYearSec, nowMs, true, Locale.US, UTC, "Yesterday at ", customOlder, customNow));
    }

    @Test
    public void invalidEpochsAndHeaderCompositionAreSafe() {
        long nowMs = epochSeconds(2026, Calendar.DECEMBER, 1, 10, 0) * 1000L;
        assertNull(ForwardedMessageDateFormatter.formatDate(0L, nowMs, true, Locale.US, UTC, "Yesterday at ", null, null));
        assertNull(ForwardedMessageDateFormatter.formatDate(0x7fffffffL, nowMs, true, Locale.US, UTC, "Yesterday at ", null, null));

        assertEquals("Forwarded from · 15 Nov, 14:25",
                ForwardedMessageDateFormatter.formatHeader("Forwarded from ", "15 Nov, 14:25"));
        assertEquals("Forwarded from · 15 Nov, 14:25",
                ForwardedMessageDateFormatter.formatHeader("Forwarded from · 15 Nov, 14:25", "15 Nov, 14:25"));
        assertEquals("Forwarded from",
                ForwardedMessageDateFormatter.formatHeader("Forwarded from", null));
    }
}
