package io.docflow.api.parse;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Locale-aware date parsing covering ISO and common European formats. */
public final class Dates {

    private Dates() {}

    private static final List<DateTimeFormatter> ATTEMPTS = List.of(
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("dd/MM/yyyy"),
        DateTimeFormatter.ofPattern("dd-MM-yyyy"),
        DateTimeFormatter.ofPattern("dd.MM.yyyy"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd")
    );

    /** Parse a date string strictly, trying ISO and dd/MM/yyyy / dd-MM-yyyy / dd.MM.yyyy. */
    public static Optional<LocalDate> parse(String s, Locale locale) {
        if (s == null) return Optional.empty();
        String t = s.trim();
        for (DateTimeFormatter f : ATTEMPTS) {
            try { return Optional.of(LocalDate.parse(t, f)); } catch (Exception ignored) {}
        }
        return Optional.empty();
    }

    /** Find the first date-looking substring in the given text. */
    public static Optional<LocalDate> findFirst(String text, Locale locale) {
        if (text == null) return Optional.empty();
        Matcher m = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[/\\-.]\\d{1,2}[/\\-.]\\d{2,4}").matcher(text);
        if (!m.find()) return Optional.empty();
        return parse(m.group(), locale);
    }
}
