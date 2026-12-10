package io.docflow.api.parse;

import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parse "Novembre 2026" / "November 2026" / "11/2026" / "2026-11". */
public final class YearMonths {

    private YearMonths() {}

    private static final List<String> FR_MONTHS = List.of(
        "janvier", "fevrier", "février", "mars", "avril", "mai", "juin",
        "juillet", "aout", "août", "septembre", "octobre", "novembre", "decembre", "décembre");

    private static final List<String> EN_MONTHS = List.of(
        "january", "february", "march", "april", "may", "june",
        "july", "august", "september", "october", "november", "december");

    public static Optional<YearMonth> parse(String s, Locale locale) {
        if (s == null) return Optional.empty();
        return findFirst(s, locale);
    }

    public static Optional<YearMonth> findFirst(String text, Locale locale) {
        if (text == null) return Optional.empty();
        String lower = text.toLowerCase(locale);
        // Try text-month + year (fr / en)
        Matcher m = Pattern.compile("([a-zéû]+)\\s+(\\d{4})").matcher(lower);
        while (m.find()) {
            Integer month = monthFromName(m.group(1));
            if (month != null) {
                return Optional.of(YearMonth.of(Integer.parseInt(m.group(2)), month));
            }
        }
        // Numeric: MM/yyyy
        Matcher n = Pattern.compile("(\\d{1,2})/(\\d{4})").matcher(text);
        if (n.find()) {
            return Optional.of(YearMonth.of(Integer.parseInt(n.group(2)), Integer.parseInt(n.group(1))));
        }
        // Numeric: yyyy-MM
        Matcher iso = Pattern.compile("(\\d{4})-(\\d{1,2})").matcher(text);
        if (iso.find()) {
            return Optional.of(YearMonth.of(Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2))));
        }
        return Optional.empty();
    }

    private static Integer monthFromName(String name) {
        int frIdx = FR_MONTHS.indexOf(name);
        if (frIdx >= 0) return frMonthIndex(frIdx);
        int enIdx = EN_MONTHS.indexOf(name);
        if (enIdx >= 0) return enIdx + 1;
        return null;
    }

    private static int frMonthIndex(int rawIdx) {
        // FR list has duplicates for accented variants; collapse to 1..12.
        String[] canonical = { "janvier", "fevrier", "mars", "avril", "mai", "juin",
            "juillet", "aout", "septembre", "octobre", "novembre", "decembre" };
        String name = FR_MONTHS.get(rawIdx)
            .replace('é', 'e').replace('û', 'u');
        for (int i = 0; i < canonical.length; i++) {
            if (canonical[i].equals(name)) return i + 1;
        }
        return 1;
    }
}
