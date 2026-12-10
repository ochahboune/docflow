package io.docflow.api.parse;

import com.ibm.icu.text.DecimalFormat;
import com.ibm.icu.text.DecimalFormatSymbols;
import com.ibm.icu.text.NumberFormat;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
        trimmed = trimmed.replace(' ', ' ').replace(' ', ' ');
        NumberFormat nf = NumberFormat.getInstance(locale);
        if (nf instanceof DecimalFormat df) df.setParseBigDecimal(true);
        ParsePosition pos = new ParsePosition(0);
        Number parsed = nf.parse(trimmed, pos);
        if (parsed == null || pos.getIndex() == 0) {
            String fallback = trimmed.replaceAll("\\s+", "").replace(",", ".");
            try { return new BigDecimal(fallback); }
            catch (NumberFormatException e) { return null; }
        }
        if (parsed instanceof BigDecimal bd) return bd;
        return BigDecimal.valueOf(parsed.doubleValue());
    }

    /** Format with fr-MA business style: narrow NBSP (U+202F) thousands, comma decimal. */
    public static String format(BigDecimal value, int decimals, Locale locale) {
        if (value == null) return "";
        BigDecimal rounded = value.setScale(decimals, RoundingMode.HALF_UP);
        DecimalFormat df = (DecimalFormat) NumberFormat.getInstance(locale);
        if ("fr".equalsIgnoreCase(locale.getLanguage())) {
            DecimalFormatSymbols sym = df.getDecimalFormatSymbols();
            sym.setGroupingSeparator(' ');
            sym.setDecimalSeparator(',');
            df.setDecimalFormatSymbols(sym);
        }
        df.setMinimumFractionDigits(decimals);
        df.setMaximumFractionDigits(decimals);
        return df.format(rounded);
    }

    /** Format using a DecimalFormat pattern + optional space+suffix
     *  ({@code "#,##0.00 DH"} → {@code "57 000,00 DH"}). */
    public static String formatPattern(BigDecimal value, String pattern, Locale locale) {
        if (value == null) return "";
        if (pattern == null || pattern.isBlank()) return format(value, 2, locale);
        String numPart = pattern, suffix = "";
        int sp = pattern.indexOf(' ');
        if (sp > 0 && sp < pattern.length() - 1 && !Character.isDigit(pattern.charAt(sp + 1))) {
            numPart = pattern.substring(0, sp);
            suffix  = pattern.substring(sp);
        }
        DecimalFormat df = new DecimalFormat(numPart);
        if ("fr".equalsIgnoreCase(locale.getLanguage())) {
            DecimalFormatSymbols sym = df.getDecimalFormatSymbols();
            sym.setGroupingSeparator(' ');
            sym.setDecimalSeparator(',');
            df.setDecimalFormatSymbols(sym);
        }
        return df.format(value) + suffix;
    }
}
