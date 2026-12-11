package io.docflow.api;

import io.docflow.api.doc.SourceDocument;

import java.util.List;

/**
 * The only thing a mapping module must implement.
 *
 * <p>docflow-engine (the Spring Boot app) scans {@code mappings\*.jar} at
 * startup via {@link java.util.ServiceLoader}; each jar's implementation
 * gets its own classloader with the module's {@code templates/} and
 * {@code fonts/} resources. The engine does the rest: client UI driven by
 * annotations on {@code T}, DOCX+PDF render, numbering, checks.</p>
 *
 * <ul>
 *   <li>{@link #id} — stable identifier (e.g. {@code "cra-facture"}). Used
 *       in URLs, in the numbering store, and in {@code docflow run --mapping}.</li>
 *   <li>{@link #name} — human label shown in the UI.</li>
 *   <li>{@link #read} — pulls raw values out of source doc A. Deterministic.</li>
 *   <li>{@link #map} — combines the source values with the client's
 *       {@link Inputs} to produce the fully-populated target. Formulas,
 *       sequences and derived text live here.</li>
 *   <li>{@link #checks} — evaluated rules; any failing result blocks the
 *       generation. See {@link CheckResult}.</li>
 *   <li>{@link #template} — resource path to the DOCX template inside the
 *       module jar (e.g. {@code "templates/facture.docx"}).</li>
 * </ul>
 */
public interface Mapping<S, T> {

    /** Stable identifier — URL-safe, lowercase. */
    String id();

    /** Human label shown in the UI (e.g. {@code "CRA → Facture"}). */
    String name();

    /** Deterministic extraction from the (single) source document.
     *  Multi-source mappings override {@link #read(Sources)} instead. */
    S read(SourceDocument a);

    /** Multi-source extraction. The default delegates to
     *  {@link #read(SourceDocument)} using the first source (keeps every
     *  single-source mapping working unchanged). Override when the mapping
     *  consumes more than one slot. */
    default S read(Sources sources) {
        return read(sources.primary());
    }

    /** Named source slots this mapping expects. Default is a single required
     *  slot named {@code "source"}; multi-source mappings override to list
     *  their roles (e.g. {@code [pv, contrat]}). The UI renders one drop
     *  zone per role. */
    default java.util.List<SourceRole> sources() {
        return java.util.List.of(SourceRole.primary("Document source"));
    }

    /** Combine the source values with the client's inputs to produce the target. */
    T map(S source, Inputs inputs);

    /** Evaluated business rules; failing results block generation. */
    List<CheckResult> checks(T target);

    /** Classpath resource path to the DOCX template. */
    String template();

    /**
     * Per-field read errors: {{@code TargetDto field name} → French message}.
     * Returned when A doesn't carry a given value, independently of whether
     * {@link #read} throws. The engine surfaces each entry under the matching
     * field in the client UI without blocking the others.
     *
     * <p>Default implementation returns an empty map (no per-field checks);
     * mappings that know their source structure should override.</p>
     */
    default java.util.Map<String, String> fieldErrors(SourceDocument a) { return java.util.Map.of(); }

    /**
     * Multi-source variant of {@link #fieldErrors(SourceDocument)}. Default
     * delegates to the single-source method using the primary slot — so
     * existing mappings keep working untouched. Override for mappings with
     * more than one slot so the error message can name the relevant slot
     * label (e.g. {@code "Client : introuvable dans Contrat"}).
     */
    default java.util.Map<String, String> fieldErrors(Sources sources) {
        return fieldErrors(sources.primary());
    }
}
