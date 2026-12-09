package io.docflow.core.gen.words;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class WordsFr {

    private WordsFr() {}

    private static final String[] UNITS = {
        "", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf",
        "dix", "onze", "douze", "treize", "quatorze", "quinze", "seize",
        "dix-sept", "dix-huit", "dix-neuf"
    };

    public static String convert(BigDecimal amount) {
        // Split into integer and centimes parts
        BigDecimal scaled = amount.setScale(2, RoundingMode.HALF_UP);
        long intPart = scaled.toBigInteger().longValueExact();
        long centimes = scaled.remainder(BigDecimal.ONE).multiply(BigDecimal.valueOf(100))
                              .abs().setScale(0, RoundingMode.HALF_UP).longValueExact();

        String intWords = intPart == 0 ? "zéro" : words(intPart, false);
        StringBuilder sb = new StringBuilder(intWords).append(" dirhams");
        if (centimes > 0) {
            sb.append(" et ").append(words(centimes, false)).append(" centimes");
        }
        return sb.toString();
    }

    static String words(long n, boolean isCentPluralContext) {
        if (n == 0) return "zéro";
        if (n < 0) return "moins " + words(-n, false);

        if (n >= 1_000_000) {
            long q = n / 1_000_000;
            long r = n % 1_000_000;
            String prefix = q == 1 ? "un million" : words(q, false) + " millions";
            return r > 0 ? prefix + " " + words(r, false) : prefix;
        }

        if (n >= 1000) {
            long q = n / 1000;
            long r = n % 1000;
            String prefix = q == 1 ? "mille" : words(q, false) + " mille";
            return r > 0 ? prefix + " " + words(r, false) : prefix;
        }

        if (n >= 100) {
            long q = n / 100;
            long r = n % 100;
            String centWord;
            if (q == 1) {
                centWord = "cent";
            } else {
                // plural "cents" only when nothing follows
                centWord = words(q, false) + " cent" + (r == 0 ? "s" : "");
            }
            return r > 0 ? centWord + " " + wordsLt100(r) : centWord;
        }

        return wordsLt100(n);
    }

    private static String wordsLt100(long n) {
        if (n < 20) return UNITS[(int) n];

        if (n < 70) {
            long tens = n / 10;
            long ones = n % 10;
            String tensWord = switch ((int) tens) {
                case 2 -> "vingt";
                case 3 -> "trente";
                case 4 -> "quarante";
                case 5 -> "cinquante";
                case 6 -> "soixante";
                default -> throw new IllegalStateException();
            };
            if (ones == 0) return tensWord;
            if (ones == 1) return tensWord + " et un";
            return tensWord + "-" + UNITS[(int) ones];
        }

        if (n < 80) {
            // 70-79: soixante + 10..19
            long ones = n - 70;
            if (ones == 1) return "soixante et onze";
            return "soixante-" + UNITS[(int) (10 + ones)];
        }

        if (n < 90) {
            // 80-89: quatre-vingt(s) + 1..9
            long ones = n - 80;
            if (ones == 0) return "quatre-vingts";
            return "quatre-vingt-" + UNITS[(int) ones];
        }

        // 90-99: quatre-vingt- + 10..19
        long ones = n - 90;
        return "quatre-vingt-" + UNITS[(int) (10 + ones)];
    }
}
