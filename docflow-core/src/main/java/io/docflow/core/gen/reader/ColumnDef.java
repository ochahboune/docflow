package io.docflow.core.gen.reader;

import io.docflow.core.gen.model.FieldType;

public class ColumnDef {
    private String name;
    private int index;              // 0-based column index in the table
    private String header;          // header cell text (alternative to index)
    private FieldType type = FieldType.TEXT;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public int getIndex() { return index; }
    public void setIndex(int index) { this.index = index; }
    public String getHeader() { return header; }
    public void setHeader(String header) { this.header = header; }
    public FieldType getType() { return type != null ? type : FieldType.TEXT; }
    public void setType(FieldType type) { this.type = type; }
}
