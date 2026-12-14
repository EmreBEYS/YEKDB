package com.yekdb.storage.record;

import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class VersionedRowFormatTest {
    @Test void versionMetadataAndPhysicalReferenceRoundTrip() {
        var row = new Row(Arrays.asList(1, "Türkçe", null, 42L));
        var record = new Record(7, RowSerializer.serialize(row));
        record.setVersion(11, 15, new RecordId(2, 4));
        byte[] encoded = RecordSerializer.serialize(record);
        var restored = RecordSerializer.deserialize(encoded);
        assertEquals(7, restored.getRecordId()); assertEquals(11, restored.getXmin());
        assertEquals(15, restored.getXmax()); assertEquals(new RecordId(2, 4), restored.getPreviousVersion());
        assertArrayEquals(record.getData(), restored.getData());
        assertEquals(encoded.length, RecordSerializer.calculateSerializedSize(record));
        assertEquals(2, encoded[8]);
    }

    @Test void legacyEncodingRemainsByteForByteCompatible() {
        var record = new Record(42, new byte[]{9, 8, 7});
        byte[] expected = ByteBuffer.allocate(16).putLong(42).put((byte) 0).putInt(3).put(new byte[]{9, 8, 7}).array();
        assertArrayEquals(expected, RecordSerializer.serialize(record));
        assertFalse(RecordSerializer.deserialize(expected).isVersioned());
    }

    @Test void gcTombstoneAndNoPreviousVersionRoundTrip() {
        var record = new Record(1, RowSerializer.serialize(new Row(List.of("data"))));
        record.setVersion(2, 0, null); record.markAsDeleted();
        var copy = RecordSerializer.deserialize(RecordSerializer.serialize(record));
        assertTrue(copy.isDeleted()); assertTrue(copy.isVersioned()); assertNull(copy.getPreviousVersion());
    }

    @Test void rejectsTruncatedUnknownVersionAndInvalidReference() {
        var record = new Record(1, new byte[]{1}); record.setVersion(1, 0, null);
        byte[] bytes = RecordSerializer.serialize(record);
        assertThrows(IllegalArgumentException.class, () -> RecordSerializer.deserialize(Arrays.copyOf(bytes, 20)));
        byte[] unknown = bytes.clone(); unknown[13] = 99;
        assertThrows(IllegalArgumentException.class, () -> RecordSerializer.deserialize(unknown));
        byte[] invalid = bytes.clone(); ByteBuffer.wrap(invalid).putInt(30, 1);
        assertThrows(IllegalArgumentException.class, () -> RecordSerializer.deserialize(invalid));
        assertThrows(IllegalArgumentException.class, () -> record.setVersion(-1, 0, null));
    }

    @Test void snapshotRowDefensivelyCopiesCallerData() {
        var row = new Row(List.of(1)); var version = new VersionedRow(0, 1, 0, null, row);
        row.addValue(2); assertEquals(1, version.row().size());
    }
}
