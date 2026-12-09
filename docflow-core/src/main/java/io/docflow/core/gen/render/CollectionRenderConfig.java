package io.docflow.core.gen.render;

import java.util.List;

/**
 * Maps a named collection to an ordered list of field names for column rendering.
 * Column 0 = fieldNames.get(0), column 1 = fieldNames.get(1), etc.
 */
public record CollectionRenderConfig(String collectionName, List<String> fieldNames) {}
