package io.docflow.engine.web;

import io.docflow.api.*;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;

/**
 * UI-facing introspection of a TargetDto: role (input / from_source / computed /
 * hidden / sequence), French label, format pattern, type, default value, and
 * a per-field user-friendly {@code example} string (never a format pattern).
 */
public record FieldMeta(
    String name,
    String label,
    String role,
    String format,
    String example,       // placeholder text ("ex : 19")
    String type,
    String defaultValue,
    String sequenceFormat,
    String sequencePrefix
) {

    public static List<FieldMeta> of(Class<?> dto) {
        if (!dto.isRecord()) return List.of();
        List<FieldMeta> out = new ArrayList<>();
        for (RecordComponent rc : dto.getRecordComponents()) {
            Label lb = rc.getAnnotation(Label.class);
            String label = lb != null ? lb.value() : rc.getName();
            String format = rc.getAnnotation(Format.class) != null
                ? rc.getAnnotation(Format.class).value() : "";
            String example = rc.getAnnotation(Example.class) != null
                ? rc.getAnnotation(Example.class).value() : "";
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
                seqPrefix = seqFmt.replaceAll("[-_].*$", "");
            } else if (rc.getAnnotation(Computed.class) != null) {
                role = "computed";
            } else {
                role = "computed";
            }
            out.add(new FieldMeta(rc.getName(), label, role, format, example,
                rc.getType().getSimpleName().toLowerCase(),
                def, seqFmt, seqPrefix));
        }
        return out;
    }
}
