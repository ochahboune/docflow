package io.docflow.engine.load;

import io.docflow.api.Mapping;

/**
 * A mapping plus the classloader it came from, plus the metadata needed
 * to lock an issued document to the exact module version that produced it.
 *
 * @param id       the Mapping id, e.g. {@code "example-cra-facture"}
 * @param mapping  the loaded Mapping instance (ran under its own classloader)
 * @param loader   the URLClassLoader the jar lives in — used for resources
 * @param jarName  file name of the jar (e.g. {@code "example-…-1.2.0.jar"})
 * @param version  module semver read from {@code module.properties}'s
 *                 {@code module.version} entry, or {@code "unknown"} for
 *                 legacy jars without that field. Persisted on every
 *                 document the mapping produces so an upgrade can't
 *                 silently reinterpret historical data.
 */
public record LoadedMapping(String id, Mapping<Object, Object> mapping,
                            ClassLoader loader, String jarName, String version) {

    /** Back-compat constructor for call sites that don't carry a version. */
    public LoadedMapping(String id, Mapping<Object, Object> mapping,
                         ClassLoader loader, String jarName) {
        this(id, mapping, loader, jarName, "unknown");
    }
}
