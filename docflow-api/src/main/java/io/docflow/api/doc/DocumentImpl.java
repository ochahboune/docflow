package io.docflow.api.doc;

import java.util.List;
import java.util.Locale;

/** Simple immutable SourceDocument. */
public record DocumentImpl(List<String> allLines, List<Table> allTables, Locale locale)
    implements SourceDocument {}
