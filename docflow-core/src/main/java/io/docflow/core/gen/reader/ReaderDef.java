package io.docflow.core.gen.reader;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.docflow.core.gen.model.FieldSource;
import io.docflow.core.gen.model.FieldType;

public class ReaderDef {
    private String field;
    private FieldType type = FieldType.TEXT;
    private FieldSource source = FieldSource.FROM_A;
    // label-based readers
    private String label;
    private ReaderWhere where;
    // direct DOCX named field (content control tag)
    @JsonProperty("docx_field")
    private String docxField;
    // direct XLSX cell reference (e.g. "A1", "B3")
    @JsonProperty("xlsx_cell")
    private String xlsxCell;
    // XLSX named range
    @JsonProperty("xlsx_named_range")
    private String xlsxNamedRange;

    public String getField() { return field; }
    public void setField(String field) { this.field = field; }
    public FieldType getType() { return type != null ? type : FieldType.TEXT; }
    public void setType(FieldType type) { this.type = type; }
    public FieldSource getSource() { return source; }
    public void setSource(FieldSource source) { this.source = source; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public ReaderWhere getWhere() { return where; }
    public void setWhere(ReaderWhere where) { this.where = where; }
    public String getDocxField() { return docxField; }
    public void setDocxField(String docxField) { this.docxField = docxField; }
    public String getXlsxCell() { return xlsxCell; }
    public void setXlsxCell(String xlsxCell) { this.xlsxCell = xlsxCell; }
    public String getXlsxNamedRange() { return xlsxNamedRange; }
    public void setXlsxNamedRange(String xlsxNamedRange) { this.xlsxNamedRange = xlsxNamedRange; }
}
