package io.docflow.core.gen.reader;

import com.fasterxml.jackson.annotation.JsonCreator;

public enum ReaderWhere {
    SAME_LINE, NEXT_LINE, COLUMN_BELOW, BLOCK, TABLE_CELL;

    @JsonCreator
    public static ReaderWhere from(String s) { return valueOf(s.toUpperCase()); }
}
