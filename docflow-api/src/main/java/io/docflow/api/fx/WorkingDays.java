package io.docflow.api.fx;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Set;

/**
 * Count working days (Mon–Fri, minus holidays) in a given month.
 * {@code holidays} is typically loaded via {@link Holidays#load}.
 */
public final class WorkingDays {

    private WorkingDays() {}

    public static int of(YearMonth ym, Set<LocalDate> holidays) {
        int count = 0;
        LocalDate d = ym.atDay(1);
        LocalDate end = ym.atEndOfMonth();
        while (!d.isAfter(end)) {
            if (isWorkingDay(d, holidays)) count++;
            d = d.plusDays(1);
        }
        return count;
    }

    public static boolean isWorkingDay(LocalDate d, Set<LocalDate> holidays) {
        DayOfWeek dow = d.getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) return false;
        return !holidays.contains(d);
    }
}
