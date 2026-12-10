package io.docflow.api.fx;

import com.ibm.icu.text.RuleBasedNumberFormat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * Amount-in-words, English, via ICU4J's spellout rules.
 * Example: {@code 68400.50 → "sixty-eight thousand four hundred dirhams and fifty cents"}.
 */
public final class WordsEn {

    private WordsEn() {}

    private static final Locale EN = Locale.ENGLISH;

    public static String convert(BigDecimal amount) { return convert(amount, "dirhams", "cents"); }

    public static String convert(BigDecimal amount, String major, String minor) {
        if (amount == null) return "";
        BigDecimal rounded = amount.setScale(2, RoundingMode.HALF_UP);
        long whole = rounded.longValue();
        int cents = rounded.subtract(BigDecimal.valueOf(whole)).movePointRight(2).intValueExact();
        RuleBasedNumberFormat rbnf = new RuleBasedNumberFormat(EN, RuleBasedNumberFormat.SPELLOUT);
        String wholeWords = rbnf.format(whole);
        if (cents == 0) return wholeWords + " " + major;
        return wholeWords + " " + major + " and " + rbnf.format((long) cents) + " " + minor;
    }
}
