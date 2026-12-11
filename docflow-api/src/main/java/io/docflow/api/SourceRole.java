package io.docflow.api;

/**
 * A named slot a mapping consumes as input. Default mappings expose a single
 * role {@code "source"}; multi-source mappings (e.g. PV + contrat → facture)
 * override {@link Mapping#sources()} to declare each slot separately.
 *
 * @param name     machine-readable id, also the key in
 *                 {@link Sources#get(String)} and the {@code sources} map of
 *                 the /preview and /render request bodies (URL-safe,
 *                 lowercase, e.g. {@code "pv"}, {@code "contrat"})
 * @param label    human-visible label shown in the UI drop zone
 * @param required when {@code false}, the drop zone is optional and preview
 *                 can run even if the slot is empty
 */
public record SourceRole(String name, String label, boolean required) {

    /** Shortcut for the default single-source role. */
    public static SourceRole primary(String label) {
        return new SourceRole("source", label, true);
    }
}
