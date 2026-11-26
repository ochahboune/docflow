package io.docflow.app.storage.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "reference_row")
public class ReferenceRowEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "table_id", nullable = false)
    private ReferenceTableEntity table;

    @Column(name = "data_json", nullable = false, columnDefinition = "TEXT")
    private String dataJson;

    @Column(name = "row_index", nullable = false)
    private int rowIndex;

    public ReferenceRowEntity() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public ReferenceTableEntity getTable() { return table; }
    public void setTable(ReferenceTableEntity table) { this.table = table; }

    public String getDataJson() { return dataJson; }
    public void setDataJson(String dataJson) { this.dataJson = dataJson; }

    public int getRowIndex() { return rowIndex; }
    public void setRowIndex(int rowIndex) { this.rowIndex = rowIndex; }
}
