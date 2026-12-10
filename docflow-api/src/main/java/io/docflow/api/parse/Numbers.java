package io.docflow.api.parse;

import com.ibm.icu.text.DecimalFormat;
import com.ibm.icu.text.NumberFormat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.ParseException;
import java.text.ParsePosition;
import java.util.Locale;

/** Locale-aware number parsing/formatting via ICU4J. */
public final class Numbers {

    private Numbers() {}

    /** Parse a number string under the given locale ("68 400,00" fr-MA, "2,500.00" en-US, etc.). */
    public static BigDecimal parse(String s, Locale locale) {
        if (s == null) return null;
        String trimmed = s.trim();
        if (trimmed.isEmpty()) return null;
        // Normalise unicode whitespace to regular spaces so ICU sees them
        trimmed = trimmed.replace(' ', ' ').replace(' ', ' ');
        NumberFormat nf = NumberFormat.getInstance(locale);
        if (nf instanceof DecimalFormat df) df.setParseBigDecimal(true);
        ParsePosition pos = new ParsePosition(0);
        Number parsed = nf.parse(trimmed, pos);
        if (parsed == null || pos.getIndex() == 0) {
            // Fall back to locale-independent: strip grouping, convert comma to dot
            String fallback = trimmed.replaceAll("\\s+", "").replace(",", ".");
            try { return new BigDecimal(fallback); }
            catch (NumberFormatException e) { return null; }
        }
        if (parsed instanceof BigDecimal bd) return bd;
        return BigDecimal.valueOf(parsed.doubleValue());
    }

    /** Format with fr-MA style (narrow NBSP thousands, comma decimal). */
    public static String format(BigDecimal value, int decimals, Locale locale) {
        if (value == null) return "";
        BigDecimal rounded = value.setScale(decimals, RoundingMode.HALF_UP);
        DecimalFormat df = (DecimalFormat) NumberFormat.getInstance(locale);
        df.setMinimumFractionDigits(decimals);
        df.setMaximumFractionDigits(decimals);
        return df.format(rounded);
    }
}
