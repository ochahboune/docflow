package io.docflow.engine.docs;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.Arrays;

/** Produce a copy of a mapping's target record with every amount-like field
 *  negated, so the avoir's DOCX carries negative totals. Non-amount fields
 *  (strings, dates, numero_facture) are copied unchanged. */
public final class AvoirNegator {

    private AvoirNegator() {}

    public static Object negateAmounts(Object original) throws ReflectiveOperationException {
        Class<?> cls = original.getClass();
        if (!cls.isRecord()) return original;
        RecordComponent[] comps = cls.getRecordComponents();
        Object[] args = new Object[comps.length];
        Class<?>[] types = new Class<?>[comps.length];
        for (int i = 0; i < comps.length; i++) {
            RecordComponent rc = comps[i];
            Object v = rc.getAccessor().invoke(original);
            types[i] = rc.getType();
            args[i] = isAmount(rc) ? negate(v) : v;
        }
        return cls.getDeclaredConstructor(types).newInstance(args);
    }

    private static boolean isAmount(RecordComponent rc) {
        String n = rc.getName().toLowerCase();
        return n.startsWith("montant_") || n.endsWith("_ht") || n.endsWith("_tva")
            || n.endsWith("_ttc");
    }

    private static Object negate(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal bd) return bd.negate();
        if (v instanceof String s)      return negateString(s);
        if (v instanceof Integer i)     return -i;
        if (v instanceof Long l)        return -l;
        return v;
    }

    /** Flip "52,500.00 DH" → "-52,500.00 DH" and similar. */
    static String negateString(String s) {
        if (s == null || s.isBlank()) return s;
        // Common amount patterns: already-negative stays negative; others get a leading "-".
        String trimmed = s.trim();
        if (trimmed.startsWith("-")) return s;
        return "-" + s;
    }
}
