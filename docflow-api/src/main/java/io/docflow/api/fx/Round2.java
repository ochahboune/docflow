package io.docflow.api.fx;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Rounds to 2 decimals, half-up. */
public final class Round2 {
    private Round2() {}
    public static BigDecimal apply(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }
}
