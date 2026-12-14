package com.yekdb.storage.record;

import java.nio.ByteBuffer;

/**
 * Record nesnelerini byte dizisine,
 * byte dizilerini tekrar Record nesnesine dönüştürür.
 *
 * Disk formatı:
 *
 * [Record ID: 8 byte]
 * [Deleted Flag: 1 byte]
 * [Data Length: 4 byte]
 * [Data: N byte]
 */
public final class RecordSerializer {

    // Flags 0/1 retain the exact V1 encoding. Flags 2/3 add a fixed metadata prefix.
    public static final int VERSION_HEADER_SIZE = 1 + Long.BYTES * 2 + Integer.BYTES * 2;

    private static final int RECORD_ID_SIZE = Long.BYTES;
    private static final int DELETED_FLAG_SIZE = Byte.BYTES;
    private static final int DATA_LENGTH_SIZE = Integer.BYTES;

    public static final int HEADER_SIZE =
            RECORD_ID_SIZE +
                    DELETED_FLAG_SIZE +
                    DATA_LENGTH_SIZE;

    private RecordSerializer() {
        // Utility class olduğu için nesne oluşturulamaz.
    }

    public static byte[] serialize(Record record) {
        if (record == null) {
            throw new IllegalArgumentException(
                    "Serialize edilecek Record null olamaz."
            );
        }

        byte[] data = record.getData();

        ByteBuffer buffer = ByteBuffer.allocate(
                HEADER_SIZE + data.length + (record.isVersioned() ? VERSION_HEADER_SIZE : 0)
        );

        buffer.putLong(record.getRecordId());
        buffer.put((byte) ((record.isDeleted() ? 1 : 0) | (record.isVersioned() ? 2 : 0)));
        buffer.putInt(data.length + (record.isVersioned() ? VERSION_HEADER_SIZE : 0));
        if (record.isVersioned()) {
            buffer.put((byte) 1); // format version, never inferred from row payload
            buffer.putLong(record.getXmin()).putLong(record.getXmax());
            RecordId previous = record.getPreviousVersion();
            buffer.putInt(previous == null ? -1 : previous.pageId());
            buffer.putInt(previous == null ? -1 : previous.slotId());
        }
        buffer.put(data);

        return buffer.array();
    }

    public static Record deserialize(byte[] bytes) {
        if (bytes == null) {
            throw new IllegalArgumentException(
                    "Deserialize edilecek byte dizisi null olamaz."
            );
        }

        if (bytes.length < HEADER_SIZE) {
            throw new IllegalArgumentException(
                    "Byte dizisi geçerli bir Record için çok küçük."
            );
        }

        ByteBuffer buffer = ByteBuffer.wrap(bytes);

        long recordId = buffer.getLong();
        byte deletedFlag = buffer.get();
        int dataLength = buffer.getInt();

        if (deletedFlag < 0 || deletedFlag > 3) {
            throw new IllegalArgumentException(
                    "Geçersiz silinme bayrağı: " + deletedFlag
            );
        }

        if (dataLength < 0) {
            throw new IllegalArgumentException(
                    "Kayıt veri uzunluğu negatif olamaz."
            );
        }

        if (dataLength != buffer.remaining()) {
            throw new IllegalArgumentException(
                    "Kayıt veri uzunluğu ile byte dizisi uyuşmuyor."
            );
        }

        boolean versioned = (deletedFlag & 2) != 0;
        long xmin = 0, xmax = 0;
        RecordId previous = null;
        if (versioned) {
            if (dataLength < VERSION_HEADER_SIZE || buffer.get() != 1)
                throw new IllegalArgumentException("Unsupported or truncated MVCC record");
            xmin = buffer.getLong(); xmax = buffer.getLong();
            int page = buffer.getInt(), slot = buffer.getInt();
            if ((page == -1) != (slot == -1) || page < -1 || slot < -1 || xmin < 0 || xmax < 0)
                throw new IllegalArgumentException("Invalid MVCC record metadata");
            if (page != -1) previous = new RecordId(page, slot);
            dataLength -= VERSION_HEADER_SIZE;
        }
        byte[] data = new byte[dataLength];
        buffer.get(data);

        Record record = new Record(recordId, data);

        if (versioned) record.setVersion(xmin, xmax, previous);
        if ((deletedFlag & 1) == 1) {
            record.markAsDeleted();
        }

        return record;
    }

    public static int calculateSerializedSize(Record record) {
        if (record == null) {
            throw new IllegalArgumentException(
                    "Record null olamaz."
            );
        }

        return HEADER_SIZE + record.getDataLength() + (record.isVersioned() ? VERSION_HEADER_SIZE : 0);
    }
}
