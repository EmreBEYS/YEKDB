package com.yekdb.storage.record;

import java.util.Objects;

/** MVCC metadata. RecordId continues to mean the physical page/slot address. */
public record VersionedRow(long recordId, long xmin, long xmax,
                           RecordId previousVersion, Row row) {
    public VersionedRow {
        if (recordId < 0 || xmin < 0 || xmax < 0) throw new IllegalArgumentException("Negative MVCC identifier");
        Objects.requireNonNull(row, "row");
        row = RowSerializer.deserialize(RowSerializer.serialize(row));
    }
    @Override public Row row() { return RowSerializer.deserialize(RowSerializer.serialize(row)); }
}
