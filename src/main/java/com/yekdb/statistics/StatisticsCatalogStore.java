package com.yekdb.statistics;

import com.yekdb.storage.table.DataType;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.CRC32C;

/**
 * Versioned statistics catalog with a forced full-image WAL.
 * Recovery replays an uncommitted image by generation and is idempotent.
 */
public final class StatisticsCatalogStore {
    public static final String DIRECTORY_NAME = "statistics";
    public static final String CATALOG_FILE_NAME = "catalog.yks";
    public static final String WAL_FILE_NAME = "catalog.yks.wal";

    private static final int CATALOG_MAGIC = 0x594B5354; // YKST
    private static final int WAL_MAGIC = 0x594B5357; // YKSW
    private static final short VERSION = 1;
    private static final int CATALOG_HEADER_SIZE = 24;
    private static final int WAL_HEADER_SIZE = 24;
    private static final byte WAL_COMMITTED = 0x43;
    private static final int MAX_COLLECTION_SIZE = 1_000_000;

    private final Path directory;
    private final Path catalogPath;
    private final Path walPath;
    private long generation;

    public StatisticsCatalogStore(Path databasePath) {
        Objects.requireNonNull(databasePath, "Database path cannot be null.");
        directory = databasePath.resolve(DIRECTORY_NAME);
        catalogPath = directory.resolve(CATALOG_FILE_NAME);
        walPath = directory.resolve(WAL_FILE_NAME);
    }

    public synchronized Map<String, TableStatistics> load() {
        try {
            Files.createDirectories(directory);
            recover();
            if (Files.notExists(catalogPath)) {
                generation = 0;
                return new LinkedHashMap<>();
            }
            DecodedCatalog decoded = decodeCatalog(Files.readAllBytes(catalogPath));
            generation = decoded.generation();
            return decodePayload(decoded.payload());
        } catch (IOException exception) {
            throw new StatisticsPersistenceException(
                    "Statistics catalog could not be loaded.", exception);
        }
    }

    public synchronized void save(Map<String, TableStatistics> statistics) {
        Objects.requireNonNull(statistics, "Statistics cannot be null.");
        try {
            Files.createDirectories(directory);
            long nextGeneration = Math.addExact(generation, 1);
            byte[] image = encodeCatalog(nextGeneration, encodePayload(statistics));
            writeWalImage(nextGeneration, image);
            replaceCatalog(image);
            appendWalCommit();
            generation = nextGeneration;
        } catch (IOException exception) {
            throw new StatisticsPersistenceException(
                    "Statistics catalog could not be saved.", exception);
        }
    }

    public synchronized void checkpoint() {
        try {
            if (Files.notExists(catalogPath)) {
                return;
            }
            byte[] image = Files.readAllBytes(catalogPath);
            DecodedCatalog decoded = decodeCatalog(image);
            writeWalImage(decoded.generation(), image);
            appendWalCommit();
        } catch (IOException exception) {
            throw new StatisticsPersistenceException(
                    "Statistics catalog checkpoint failed.", exception);
        }
    }

    public Path getCatalogPath() {
        return catalogPath;
    }

    public Path getWalPath() {
        return walPath;
    }

    private void recover() throws IOException {
        if (Files.notExists(walPath)) {
            return;
        }

        WalImage walImage;
        try {
            walImage = decodeWal(Files.readAllBytes(walPath));
        } catch (EOFException exception) {
            if (readCatalogGeneration() >= 0) {
                return;
            }
            throw new StatisticsPersistenceException(
                    "Statistics WAL is incomplete and no valid catalog is available.",
                    exception
            );
        }

        long catalogGeneration = readCatalogGeneration();
        if (catalogGeneration < walImage.generation()) {
            replaceCatalog(walImage.image());
        }
        if (!walImage.committed()) {
            appendWalCommit();
        }
    }

    private long readCatalogGeneration() {
        if (Files.notExists(catalogPath)) {
            return -1;
        }
        try {
            return decodeCatalog(Files.readAllBytes(catalogPath)).generation();
        } catch (IOException | RuntimeException exception) {
            return -1;
        }
    }

    private void writeWalImage(long nextGeneration, byte[] image) throws IOException {
        ByteBuffer header = ByteBuffer.allocate(WAL_HEADER_SIZE)
                .order(ByteOrder.BIG_ENDIAN);
        header.putInt(WAL_MAGIC);
        header.putShort(VERSION);
        header.putShort((short) WAL_HEADER_SIZE);
        header.putLong(nextGeneration);
        header.putInt(image.length);
        header.putInt(checksum(image));
        header.flip();

        try (FileChannel channel = FileChannel.open(
                walPath,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE)) {
            writeFully(channel, header);
            writeFully(channel, ByteBuffer.wrap(image));
            channel.force(true);
        }
    }

    private void appendWalCommit() throws IOException {
        try (FileChannel channel = FileChannel.open(
                walPath,
                StandardOpenOption.WRITE,
                StandardOpenOption.APPEND)) {
            writeFully(channel, ByteBuffer.wrap(new byte[]{WAL_COMMITTED}));
            channel.force(true);
        }
    }

    private void replaceCatalog(byte[] image) throws IOException {
        Path temporary = directory.resolve(CATALOG_FILE_NAME + ".tmp");
        try (FileChannel channel = FileChannel.open(
                temporary,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE)) {
            writeFully(channel, ByteBuffer.wrap(image));
            channel.force(true);
        }
        try {
            Files.move(
                    temporary,
                    catalogPath,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temporary, catalogPath, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private WalImage decodeWal(byte[] bytes) throws EOFException {
        if (bytes.length < WAL_HEADER_SIZE) {
            throw new EOFException("Statistics WAL header is incomplete.");
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        int magic = buffer.getInt();
        short version = buffer.getShort();
        short headerSize = buffer.getShort();
        long walGeneration = buffer.getLong();
        int imageLength = buffer.getInt();
        int expectedChecksum = buffer.getInt();
        if (magic != WAL_MAGIC || version != VERSION || headerSize != WAL_HEADER_SIZE
                || walGeneration < 0 || imageLength < CATALOG_HEADER_SIZE) {
            throw new StatisticsPersistenceException("Statistics WAL header is invalid.");
        }
        long required = (long) WAL_HEADER_SIZE + imageLength;
        if (required > bytes.length) {
            throw new EOFException("Statistics WAL image is incomplete.");
        }
        byte[] image = new byte[imageLength];
        buffer.get(image);
        if (checksum(image) != expectedChecksum) {
            throw new StatisticsPersistenceException("Statistics WAL checksum mismatch.");
        }
        DecodedCatalog decoded = decodeCatalog(image);
        if (decoded.generation() != walGeneration) {
            throw new StatisticsPersistenceException("Statistics WAL generation mismatch.");
        }
        boolean committed = bytes.length == required + 1
                && bytes[bytes.length - 1] == WAL_COMMITTED;
        if (bytes.length > required + 1 || (bytes.length == required + 1 && !committed)) {
            throw new StatisticsPersistenceException("Statistics WAL contains trailing data.");
        }
        return new WalImage(walGeneration, image, committed);
    }

    private byte[] encodeCatalog(long nextGeneration, byte[] payload) {
        ByteBuffer buffer = ByteBuffer.allocate(CATALOG_HEADER_SIZE + payload.length)
                .order(ByteOrder.BIG_ENDIAN);
        buffer.putInt(CATALOG_MAGIC);
        buffer.putShort(VERSION);
        buffer.putShort((short) CATALOG_HEADER_SIZE);
        buffer.putLong(nextGeneration);
        buffer.putInt(payload.length);
        buffer.putInt(checksum(payload));
        buffer.put(payload);
        return buffer.array();
    }

    private DecodedCatalog decodeCatalog(byte[] bytes) {
        if (bytes.length < CATALOG_HEADER_SIZE) {
            throw new StatisticsPersistenceException("Statistics catalog header is incomplete.");
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        int magic = buffer.getInt();
        short version = buffer.getShort();
        short headerSize = buffer.getShort();
        long decodedGeneration = buffer.getLong();
        int payloadLength = buffer.getInt();
        int expectedChecksum = buffer.getInt();
        if (magic != CATALOG_MAGIC || version != VERSION
                || headerSize != CATALOG_HEADER_SIZE || decodedGeneration < 0
                || payloadLength < 0 || bytes.length != CATALOG_HEADER_SIZE + payloadLength) {
            throw new StatisticsPersistenceException("Statistics catalog header is invalid.");
        }
        byte[] payload = new byte[payloadLength];
        buffer.get(payload);
        if (checksum(payload) != expectedChecksum) {
            throw new StatisticsPersistenceException("Statistics catalog checksum mismatch.");
        }
        return new DecodedCatalog(decodedGeneration, payload);
    }

    private byte[] encodePayload(Map<String, TableStatistics> statistics) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeInt(statistics.size());
            for (TableStatistics table : statistics.values()) {
                writeString(output, table.tableName());
                output.writeLong(table.rowCount());
                output.writeLong(table.analyzedAt().toEpochMilli());
                output.writeInt(table.columns().size());
                for (ColumnStatistics column : table.columns()) {
                    writeString(output, column.columnName());
                    writeString(output, column.dataType().name());
                    output.writeLong(column.nullCount());
                    output.writeDouble(column.nullFraction());
                    output.writeLong(column.distinctCount());
                    writeValue(output, column.minimum());
                    writeValue(output, column.maximum());
                    output.writeInt(column.histogram().size());
                    for (HistogramBucket bucket : column.histogram()) {
                        writeValue(output, bucket.lowerBound());
                        writeValue(output, bucket.upperBound());
                        output.writeLong(bucket.rowCount());
                        output.writeLong(bucket.distinctCount());
                    }
                }
                output.writeInt(table.indexes().size());
                for (IndexStatistics index : table.indexes()) {
                    writeString(output, index.indexName());
                    writeString(output, index.columnName());
                    output.writeLong(index.distinctKeyCount());
                    output.writeLong(index.indexedRowCount());
                    output.writeDouble(index.selectivity());
                }
            }
        }
        return bytes.toByteArray();
    }

    private Map<String, TableStatistics> decodePayload(byte[] payload) {
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(payload))) {
            int tableCount = readCount(input, "table");
            Map<String, TableStatistics> result = new LinkedHashMap<>();
            for (int tableIndex = 0; tableIndex < tableCount; tableIndex++) {
                String tableName = readString(input);
                long rowCount = input.readLong();
                Instant analyzedAt = Instant.ofEpochMilli(input.readLong());
                int columnCount = readCount(input, "column");
                List<ColumnStatistics> columns = new ArrayList<>(columnCount);
                for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                    String columnName = readString(input);
                    DataType dataType = DataType.valueOf(readString(input));
                    long nullCount = input.readLong();
                    double nullFraction = input.readDouble();
                    long distinctCount = input.readLong();
                    Object minimum = readValue(input);
                    Object maximum = readValue(input);
                    int bucketCount = readCount(input, "histogram bucket");
                    List<HistogramBucket> histogram = new ArrayList<>(bucketCount);
                    for (int bucketIndex = 0; bucketIndex < bucketCount; bucketIndex++) {
                        histogram.add(new HistogramBucket(
                                readRequiredValue(input),
                                readRequiredValue(input),
                                input.readLong(),
                                input.readLong()));
                    }
                    columns.add(new ColumnStatistics(
                            columnName, dataType, nullCount, nullFraction,
                            distinctCount, minimum, maximum, histogram));
                }
                int indexCount = readCount(input, "index");
                List<IndexStatistics> indexes = new ArrayList<>(indexCount);
                for (int index = 0; index < indexCount; index++) {
                    indexes.add(new IndexStatistics(
                            readString(input), readString(input),
                            input.readLong(), input.readLong(), input.readDouble()));
                }
                TableStatistics table = new TableStatistics(
                        tableName, rowCount, analyzedAt, columns, indexes);
                if (result.put(tableName.toLowerCase(java.util.Locale.ROOT), table) != null) {
                    throw new StatisticsPersistenceException(
                            "Statistics catalog contains duplicate table entries.");
                }
            }
            if (input.read() != -1) {
                throw new StatisticsPersistenceException(
                        "Statistics catalog payload contains trailing data.");
            }
            return result;
        } catch (IOException | IllegalArgumentException exception) {
            if (exception instanceof StatisticsPersistenceException persistenceException) {
                throw persistenceException;
            }
            throw new StatisticsPersistenceException(
                    "Statistics catalog payload is invalid.", exception);
        }
    }

    private int readCount(DataInputStream input, String label) throws IOException {
        int count = input.readInt();
        if (count < 0 || count > MAX_COLLECTION_SIZE) {
            throw new StatisticsPersistenceException("Invalid " + label + " count: " + count);
        }
        return count;
    }

    private void writeValue(DataOutputStream output, Object value) throws IOException {
        if (value == null) {
            output.writeByte(0);
        } else if (value instanceof Integer integer) {
            output.writeByte(1);
            output.writeInt(integer);
        } else if (value instanceof Long longValue) {
            output.writeByte(2);
            output.writeLong(longValue);
        } else if (value instanceof Double doubleValue) {
            output.writeByte(3);
            output.writeDouble(doubleValue);
        } else if (value instanceof Boolean booleanValue) {
            output.writeByte(4);
            output.writeBoolean(booleanValue);
        } else if (value instanceof String stringValue) {
            output.writeByte(5);
            writeString(output, stringValue);
        } else {
            throw new StatisticsPersistenceException(
                    "Unsupported statistics value type: " + value.getClass().getName());
        }
    }

    private Object readRequiredValue(DataInputStream input) throws IOException {
        Object value = readValue(input);
        if (value == null) {
            throw new StatisticsPersistenceException("Histogram bounds cannot be null.");
        }
        return value;
    }

    private Object readValue(DataInputStream input) throws IOException {
        return switch (input.readUnsignedByte()) {
            case 0 -> null;
            case 1 -> input.readInt();
            case 2 -> input.readLong();
            case 3 -> input.readDouble();
            case 4 -> input.readBoolean();
            case 5 -> readString(input);
            default -> throw new StatisticsPersistenceException(
                    "Unknown statistics value type.");
        };
    }

    private void writeString(DataOutputStream output, String value) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        output.writeInt(encoded.length);
        output.write(encoded);
    }

    private String readString(DataInputStream input) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > 16 * 1024 * 1024) {
            throw new StatisticsPersistenceException("Invalid statistics string length.");
        }
        byte[] encoded = input.readNBytes(length);
        if (encoded.length != length) {
            throw new EOFException("Statistics string is incomplete.");
        }
        return new String(encoded, StandardCharsets.UTF_8);
    }

    private int checksum(byte[] bytes) {
        CRC32C crc = new CRC32C();
        crc.update(bytes, 0, bytes.length);
        return (int) crc.getValue();
    }

    private void writeFully(FileChannel channel, ByteBuffer buffer) throws IOException {
        while (buffer.hasRemaining()) {
            channel.write(buffer);
        }
    }

    private record DecodedCatalog(long generation, byte[] payload) {
    }

    private record WalImage(long generation, byte[] image, boolean committed) {
    }
}
