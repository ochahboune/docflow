package io.docflow.engine.web;

import io.docflow.api.CheckResult;
import io.docflow.api.Inputs;
import io.docflow.api.Mapping;
import io.docflow.api.doc.SourceDocument;
import io.docflow.api.read.DocxReader;
import io.docflow.api.read.PdfReader;
import io.docflow.api.render.PdfConverter;
import io.docflow.api.render.Renderer;
import io.docflow.engine.load.LoadedMapping;
import io.docflow.engine.seq.H2SequenceStore;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.RecordComponent;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The read → allocate-sequence → map → check → render-DOCX → render-PDF
 * pipeline. Called by the UI controller and the CLI.
 */
@Component
public class Generator {

    private final H2SequenceStore sequences;
    private final PdfConverter    pdfConverter;

    public Generator(H2SequenceStore sequences, PdfConverter pdfConverter) {
        this.sequences = sequences;
        this.pdfConverter = pdfConverter;
    }

    public record Output(
        int sequence,
        String sequenceDisplay,
        Map<String, Object> target,
        List<CheckResult> checks,
        byte[] docxBytes,
        byte[] pdfBytes
    ) {}

    public SourceDocument read(byte[] bytes, String filename) throws IOException {
        Locale l = Locale.forLanguageTag("fr-MA");
        return filename.toLowerCase().endsWith(".pdf")
            ? PdfReader.read(bytes, l)
            : DocxReader.read(bytes, l);
    }

    /** Full pipeline. Throws if any check fails (no number consumed, nothing rendered). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Output generate(LoadedMapping lm, SourceDocument source, Map<String, String> inputs,
                           boolean dryRun) throws Exception {
        Mapping m = lm.mapping();
        Object sourceDto = m.read(source);
        Class<?> targetClass = inferTargetClass(m, sourceDto);

        // Look for a @Sequence field on the target. For the dry-run or until checks pass,
        // allocate the number LAST — see below. For now, use "(provisoire)" peek value.
        SequenceField seq = findSequence(targetClass);
        String provisoire = seq != null
            ? formatSequence(seq.format(), LocalDate.now().getYear(),
                             sequences.peek(lm.id(), seq.prefix(), LocalDate.now().getYear()))
            : null;
        Map<String, String> enriched = new LinkedHashMap<>(inputs);
        if (seq != null) enriched.put(seq.name(), provisoire);

        // Run map + checks against the provisoire number first.
        Object target = m.map(sourceDto, Inputs.of(enriched));
        List<CheckResult> checks = m.checks(target);
        boolean allPassed = checks.stream().allMatch(CheckResult::passed);

        if (!allPassed || dryRun) {
            return new Output(
                seq != null ? sequences.peek(lm.id(), seq.prefix(), LocalDate.now().getYear()) : 0,
                provisoire != null ? provisoire : "",
                Renderer.fieldsAsMap(target),
                checks, null, null
            );
        }

        // Checks pass → commit the number, re-map so the TargetDto has the final value, render.
        if (seq != null) {
            int year = LocalDate.now().getYear();
            int next = sequences.allocate(lm.id(), seq.prefix(), year);
            String committed = formatSequence(seq.format(), year, next);
            enriched.put(seq.name(), committed);
            target = m.map(sourceDto, Inputs.of(enriched));
        }

        byte[] templateBytes = loadTemplate(lm);
        byte[] docxBytes = Renderer.renderDocx(templateBytes, target);
        byte[] pdfBytes  = pdfConverter.convert(docxBytes);

        int consumed = seq != null
            ? sequences.peek(lm.id(), seq.prefix(), LocalDate.now().getYear()) - 1
            : 0;
        String finalDisplay = seq != null
            ? formatSequence(seq.format(), LocalDate.now().getYear(), consumed)
            : "";
        return new Output(consumed, finalDisplay, Renderer.fieldsAsMap(target),
            checks, docxBytes, pdfBytes);
    }

    private static Class<?> inferTargetClass(Mapping<?, ?> m, Object sourceDto) {
        // Look at the type of the generic T on Mapping<S,T>. Fall back: call map with
        // a shim-inputs and inspect the returned class (used only in rare direct tests).
        try {
            for (var iface : m.getClass().getGenericInterfaces()) {
                if (iface instanceof java.lang.reflect.ParameterizedType pt
                        && pt.getRawType() == Mapping.class) {
                    var args = pt.getActualTypeArguments();
                    if (args.length == 2 && args[1] instanceof Class<?> c) return c;
                }
            }
        } catch (Exception ignored) {}
        // fallback — may throw; caller wraps
        Object t = ((Mapping) m).map(sourceDto, Inputs.empty());
        return t.getClass();
    }

    private static final Pattern SEQ_W = Pattern.compile("\\{seq:(\\d+)\\}");
    private static String formatSequence(String fmt, int year, int seq) {
        String s = fmt.replace("{yyyy}", String.valueOf(year))
                      .replace("{yy}", String.format("%02d", year % 100))
                      .replace("{seq}", String.valueOf(seq));
        Matcher m = SEQ_W.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) m.appendReplacement(sb,
            String.format("%0" + Integer.parseInt(m.group(1)) + "d", seq));
        m.appendTail(sb);
        return sb.toString();
    }

    private record SequenceField(String name, String format, String prefix) {}

    private static SequenceField findSequence(Class<?> targetClass) {
        if (!targetClass.isRecord()) return null;
        for (RecordComponent rc : targetClass.getRecordComponents()) {
            io.docflow.api.Sequence s = rc.getAnnotation(io.docflow.api.Sequence.class);
            if (s != null) {
                String prefix = s.format().replaceAll("[-_].*$", "");
                return new SequenceField(rc.getName(), s.format(), prefix);
            }
        }
        return null;
    }

    private static byte[] loadTemplate(LoadedMapping lm) throws IOException {
        String path = lm.mapping().template();
        try (InputStream in = lm.loader().getResourceAsStream(path)) {
            if (in == null) throw new IOException("Template not found in mapping jar: " + path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            in.transferTo(out);
            return out.toByteArray();
        }
    }
}
