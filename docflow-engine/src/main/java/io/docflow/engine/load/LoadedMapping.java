package io.docflow.engine.load;

import io.docflow.api.Mapping;

/**
 * A mapping plus the classloader it came from. The engine always invokes the
 * mapping under its own classloader so the module's {@code templates/} and
 * {@code fonts/} resources are reachable from {@code Class.getResource}.
 */
public record LoadedMapping(String id, Mapping<Object, Object> mapping, ClassLoader loader, String jarName) {}
