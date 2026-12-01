package com.magiii.televipnext.features.messages;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Pure-Java date and header formatter for forwarded message headers.
 * Keeps forward timestamps compact and adaptive (time-only today, localized yesterday,
 * month+day same year, and year when older) so the header line fits cleanly inside bubbles.
 */
public final class ForwardedMessageDateFormatter {

    public static final String HEADER_SEPARATOR = " \u00b7 ";
    private static final long MAX_VALID_EPOCH_SECONDS = 0x7ffffff0L;

    private ForwardedMessageDateFormatter() {}

    /**
     * Value object representing a resolved calendar date in any calendar system.
     */
    public static final class CustomDay {
        public final int year;
        public final int day;
        public final String monthName;

        public CustomDay(int year, int day, String monthName) {
            this.year = year;
            this.day = day;
            this.monthName = monthName;
        }
    }

    /**
     * Combines Telegram's localized "Forwarded from" header text with the formatted timestamp.
     */
    public static String formatHeader(String baseTitle, String formattedDate) {
        String cleanDate = formattedDate != null ? formattedDate.trim() : "";
        String cleanBase = baseTitle != null ? baseTitle.trim() : "";
        if (cleanDate.isEmpty()) {
            return baseTitle;
        }
        if (cleanBase.isEmpty()) {
            return cleanDate;
        }
        String suffix = HEADER_SEPARATOR + cleanDate;
        if (cleanBase.endsWith(suffix)) {
            return cleanBase;
        }
        return cleanBase + suffix;
    }

    /**
     * Formats an original forward epoch timestamp (seconds) relative to {@code nowMillis}.
     */
    public static String formatDate(
            long epochSec,
            long nowMillis,
            boolean is24Hour,
            Locale locale,
            TimeZone timeZone,
            String yesterdayAtPrefix,
            CustomDay customDate,
            CustomDay customNow) {
        if (epochSec <= 0L || epochSec >= MAX_VALID_EPOCH_SECONDS) {
            return null;
        }

        Locale safeLocale = locale != null ? locale : Locale.getDefault();
        TimeZone safeTz = timeZone != null ? timeZone : TimeZone.getDefault();
        long msgMillis = epochSec * 1000L;
        Date msgDate = new Date(msgMillis);

        String timePattern = is24Hour ? "HH:mm" : "h:mm a";
        SimpleDateFormat timeFmt = new SimpleDateFormat(timePattern, safeLocale);
        timeFmt.setTimeZone(safeTz);
        String timeStr = timeFmt.format(msgDate);

        Calendar msgCal = Calendar.getInstance(safeTz, safeLocale);
        msgCal.setTimeInMillis(msgMillis);
        Calendar nowCal = Calendar.getInstance(safeTz, safeLocale);
        nowCal.setTimeInMillis(nowMillis);

        int dayDelta = calendarDayDelta(nowCal, msgCal);
        if (dayDelta == 0) {
            return timeStr;
        }

        if (dayDelta == 1 && yesterdayAtPrefix != null && !yesterdayAtPrefix.trim().isEmpty()) {
            String normalizedYesterday = yesterdayAtPrefix.endsWith(" ")
                    ? yesterdayAtPrefix
                    : (yesterdayAtPrefix.trim() + " ");
            return normalizedYesterday + timeStr;
        }

        if (customDate != null && customNow != null
                && customDate.monthName != null && !customDate.monthName.isEmpty()) {
            boolean sameYear = customDate.year == customNow.year;
            String datePart = sameYear
                    ? (customDate.day + " " + customDate.monthName)
                    : (customDate.day + " " + customDate.monthName + " " + customDate.year);
            return datePart + ", " + timeStr;
        }

        boolean sameYear = msgCal.get(Calendar.ERA) == nowCal.get(Calendar.ERA)
                && msgCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR);
        String datePattern = sameYear ? "d MMM" : "d MMM yyyy";
        SimpleDateFormat dateFmt = new SimpleDateFormat(datePattern, safeLocale);
        dateFmt.setTimeZone(safeTz);
        return dateFmt.format(msgDate) + ", " + timeStr;
    }

    private static int calendarDayDelta(Calendar nowCal, Calendar targetCal) {
        Calendar nowStart = (Calendar) nowCal.clone();
        Calendar targetStart = (Calendar) targetCal.clone();
        resetToNoon(nowStart);
        resetToNoon(targetStart);
        long diffMs = nowStart.getTimeInMillis() - targetStart.getTimeInMillis();
        return (int) Math.round(diffMs / 86_400_000d);
    }

    private static void resetToNoon(Calendar cal) {
        cal.set(Calendar.HOUR_OF_DAY, 12);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
    }
}
