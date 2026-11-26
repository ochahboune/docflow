package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.values.ValueParser;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Set;

/**
 * tax / subtotal must be one of a set of known ratios (e.g. 0.07, 0.10, 0.20).
 */
public class RatioInSetCheck implements Check {

    private final String id;
    private final String numeratorField;
    private final String denominatorField;
    private final Set<BigDecimal> allowedRatios;
    private final BigDecimal tolerance;

    public RatioInSetCheck(String id, String numeratorField, String denominatorField,
                           Set<BigDecimal> allowedRatios, BigDecimal tolerance) {
        this.id = id;
        this.numeratorField = numeratorField;
        this.denominatorField = denominatorField;
        this.allowedRatios = allowedRatios;
        this.tolerance = tolerance;
    }

    @Override
    public String id() { return id; }

    @Override
    public CheckResult evaluate(ExtractionResult extraction, DocumentText document) {
        FieldValue numFv  = extraction.get(numeratorField);
        FieldValue denFv  = extraction.get(denominatorField);

        if (numFv == null || numFv.value() == null) {
            return CheckResult.fail(id,
                String.format("field '%s' (numerator) is missing — cannot evaluate ratio", numeratorField));
        }
        if (denFv == null || denFv.value() == null) {
            return CheckResult.fail(id,
                String.format("field '%s' (denominator) is missing — cannot evaluate ratio", denominatorField));
        }

        BigDecimal num = ValueParser.parseNumber(numFv.value());
        BigDecimal den = ValueParser.parseNumber(denFv.value());
        if (num == null) {
            return CheckResult.fail(id,
                String.format("field '%s' value '%s' is not numeric", numeratorField, numFv.value()));
        }
        if (den == null) {
            return CheckResult.fail(id,
                String.format("field '%s' value '%s' is not numeric", denominatorField, denFv.value()));
        }

        if (den.compareTo(BigDecimal.ZERO) == 0) {
            return CheckResult.fail(id,
                String.format("denominator field '%s' is zero", denominatorField));
        }

        BigDecimal ratio = num.divide(den, 10, RoundingMode.HALF_UP);

        boolean found = allowedRatios.stream()
            .anyMatch(r -> ratio.subtract(r).abs().compareTo(tolerance) <= 0);

        if (!found) {
            return CheckResult.fail(id,
                String.format("%s/%s = %s is not in allowed set %s",
                    numeratorField, denominatorField,
                    ratio.setScale(4, RoundingMode.HALF_UP).toPlainString(),
                    allowedRatios));
        }
        return CheckResult.pass(id);
    }
}
