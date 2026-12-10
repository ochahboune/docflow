package io.docflow.api.fx;

import java.time.LocalDate;
import java.time.YearMonth;

/** Return the first day of the month after the given date. */
public final class NextMonth {
    private NextMonth() {}
    public static LocalDate of(LocalDate d) { return YearMonth.from(d).plusMonths(1).atDay(1); }
    public static YearMonth of(YearMonth ym) { return ym.plusMonths(1); }
}
