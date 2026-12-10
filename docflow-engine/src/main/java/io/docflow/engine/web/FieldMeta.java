package io.docflow.engine.web;

import io.docflow.api.*;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;

/**
 * Introspects a TargetDto record once at startup and tells the UI how to
 * render each field: the role ({@code input}, {@code from_source},
 * {@code computed}, {@code hidden}, {@code sequence}), the label, the
 * format pattern, the Java type, and — for sequence fields — the format
 * template.
 */
public record FieldMeta(
    String name,
    String label,
    String role,           // "input" | "from_source" | "computed" | "hidden" | "sequence"
    String format,
    String type,
    String defaultValue,   // for inputs
    String sequenceFormat, // for sequence fields
    String sequencePrefix  // derived from sequenceFormat
) {

    public static List<FieldMeta> of(Class<?> dto) {
        if (!dto.isRecord()) return List.of();
        List<FieldMeta> out = new ArrayList<>();
        for (RecordComponent rc : dto.getRecordComponents()) {
            Label lb = rc.getAnnotation(Label.class);
            String label = lb != null ? lb.value() : rc.getName();
            String format = rc.getAnnotation(Format.class) != null
                ? rc.getAnnotation(Format.class).value() : "";
            String role;
            String def = "";
            String seqFmt = "";
            String seqPrefix = "";
            if (rc.getAnnotation(Input.class) != null) {
                role = "input";
                def = rc.getAnnotation(Input.class).defaultValue();
            } else if (rc.getAnnotation(FromSource.class) != null) {
                role = "from_source";
            } else if (rc.getAnnotation(Hidden.class) != null) {
                role = "hidden";
            } else if (rc.getAnnotation(Sequence.class) != null) {
                role = "sequence";
                seqFmt = rc.getAnnotation(Sequence.class).format();
                seqPrefix = seqFmt.replaceAll("[-_].*$", "");  // "FAC-{yyyy}-{seq:4}" → "FAC"
            } else if (rc.getAnnotation(Computed.class) != null) {
                role = "computed";
            } else {
                role = "computed"; // default
            }
            out.add(new FieldMeta(
                rc.getName(), label, role, format,
                rc.getType().getSimpleName().toLowerCase(),
                def, seqFmt, seqPrefix));
        }
        return out;
    }
}
