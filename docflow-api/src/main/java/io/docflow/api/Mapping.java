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

    /** Deterministic extraction from the source document. */
    S read(SourceDocument a);

    /** Combine the source values with the client's inputs to produce the target. */
    T map(S source, Inputs inputs);

    /** Evaluated business rules; failing results block generation. */
    List<CheckResult> checks(T target);

    /** Classpath resource path to the DOCX template. */
    String template();
}
