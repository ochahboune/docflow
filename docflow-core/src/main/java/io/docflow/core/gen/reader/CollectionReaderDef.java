package io.docflow.core.gen.reader;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public class CollectionReaderDef {
    private String collection;
    @JsonProperty("table_index")
    private int tableIndex = 0;
    @JsonProperty("skip_header")
    private boolean skipHeader = true;
    @JsonProperty("start_marker")
    private String startMarker;  // cell text that marks the first data row (optional)
    private List<ColumnDef> columns = List.of();

    public String getCollection() { return collection; }
    public void setCollection(String collection) { this.collection = collection; }
    public int getTableIndex() { return tableIndex; }
    public void setTableIndex(int tableIndex) { this.tableIndex = tableIndex; }
    public boolean isSkipHeader() { return skipHeader; }
    public void setSkipHeader(boolean skipHeader) { this.skipHeader = skipHeader; }
    public String getStartMarker() { return startMarker; }
    public void setStartMarker(String startMarker) { this.startMarker = startMarker; }
    public List<ColumnDef> getColumns() { return columns != null ? columns : List.of(); }
    public void setColumns(List<ColumnDef> columns) { this.columns = columns; }
}
