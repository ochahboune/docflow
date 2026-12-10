package io.docflow.api.doc;

import java.util.List;

/** Minimal table view: rows of cells (strings), reading order. */
public record Table(List<List<String>> rows) {}
