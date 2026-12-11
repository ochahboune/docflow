package io.docflow.api;

import io.docflow.api.doc.SourceDocument;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Parsed source documents keyed by role. Passed to
 * {@link Mapping#read(Sources)} when a mapping declares more than one
 * {@link SourceRole}. Single-source mappings can keep using
 * {@link Mapping#read(SourceDocument)} — the default
 * {@code read(Sources)} delegates to it.
 */
public final class Sources {

    private final Map<String, SourceDocument> byRole;

    public Sources(Map<String, SourceDocument> byRole) {
        this.byRole = Map.copyOf(byRole);
    }

    public static Sources of(String role, SourceDocument sd) {
        Map<String, SourceDocument> m = new LinkedHashMap<>();
        m.put(role, sd);
        return new Sources(m);
    }

    /** Returns the document bound to {@code role}, or empty if none. */
    public Optional<SourceDocument> get(String role) {
        return Optional.ofNullable(byRole.get(role));
    }

    /** First role in iteration order (useful when the mapping doesn't care). */
    public SourceDocument primary() {
        if (byRole.isEmpty())
            throw new IllegalStateException("No source documents");
        return byRole.values().iterator().next();
    }

    public Set<String> roles() { return byRole.keySet(); }

    public int size() { return byRole.size(); }
}
