package io.docflow.core.gen.calendar;

import java.time.*;
import java.util.ArrayList;
import java.util.List;

public final class MoroccanCalendar {

    private static final List<MonthDay> FIXED_HOLIDAYS = List.of(
        MonthDay.of(1, 1),
        MonthDay.of(1, 11),
        MonthDay.of(5, 1),
        MonthDay.of(7, 30),
        MonthDay.of(8, 14),
        MonthDay.of(8, 20),
        MonthDay.of(8, 21),
        MonthDay.of(11, 6),
        MonthDay.of(11, 18)
    );

    private final List<LocalDate> movableHolidays = new ArrayList<>();

    public void addMovableHoliday(LocalDate d) { movableHolidays.add(d); }

    public int workingDays(YearMonth ym) {
        int count = 0;
        for (int day = 1; day <= ym.lengthOfMonth(); day++) {
            if (isWorkingDay(LocalDate.of(ym.getYear(), ym.getMonthValue(), day))) count++;
        }
        return count;
    }

    public LocalDate lastWorkingDay(YearMonth ym) {
        for (int day = ym.lengthOfMonth(); day >= 1; day--) {
            LocalDate d = LocalDate.of(ym.getYear(), ym.getMonthValue(), day);
            if (isWorkingDay(d)) return d;
        }
        throw new IllegalStateException("Aucun jour ouvrable en " + ym);
    }

    private boolean isWorkingDay(LocalDate d) {
        DayOfWeek dow = d.getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) return false;
        if (FIXED_HOLIDAYS.contains(MonthDay.of(d.getMonth(), d.getDayOfMonth()))) return false;
        if (movableHolidays.contains(d)) return false;
        return true;
    }
}
