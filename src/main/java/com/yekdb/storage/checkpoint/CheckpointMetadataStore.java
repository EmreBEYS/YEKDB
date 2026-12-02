package com.yekdb.storage.checkpoint;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.CRC32;

/** Checkpoint metadata dosyasini checksum ile atomik olarak saklar. */
public final class CheckpointMetadataStore {

    public static final String FILE_SUFFIX = ".checkpoint";
    private static final int MAGIC = 0x59434B50;
    private static final short VERSION = 1;
    private static final short HEADER_SIZE = 48;
    private static final int ACTIVE_ENTRY_SIZE = Long.BYTES * 3;
    private static final int DIRTY_ENTRY_SIZE = Integer.BYTES + Long.BYTES;

    private final Path path;

    public CheckpointMetadataStore(Path path) {
        this.path = Objects.requireNonNull(path, "Checkpoint path cannot be null.");
    }

    public LoadResult load() {
        if (Files.notExists(path)) {
            return new LoadResult(Optional.empty(), Status.ABSENT);
        }
        try {
            return new LoadResult(
                    Optional.of(deserialize(Files.readAllBytes(path))),
                    Status.VALID
            );
        } catch (IOException | RuntimeException exception) {
            return new LoadResult(Optional.empty(), Status.CORRUPT);
        }
    }

    public void store(CheckpointMetadata metadata) throws IOException {
        byte[] bytes = serialize(metadata);
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temporary = path.resolveSibling(
                path.getFileName() + ".tmp"
        );
        try {
            try (FileChannel output = FileChannel.open(
                    temporary,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE
            )) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    output.write(buffer);
                }
                output.force(true);
            }
            try {
                Files.move(
                        temporary,
                        path,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                );
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(
                        temporary,
                        path,
                        StandardCopyOption.REPLACE_EXISTING
                );
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public Path getPath() {
        return path;
    }

    private byte[] serialize(CheckpointMetadata metadata) {
        int size = Math.addExact(
                HEADER_SIZE + Integer.BYTES,
                Math.addExact(
                        Math.multiplyExact(metadata.activeTransactions().size(), ACTIVE_ENTRY_SIZE),
                        Math.multiplyExact(metadata.dirtyPages().size(), DIRTY_ENTRY_SIZE)
                )
        );
        ByteBuffer buffer = ByteBuffer.allocate(size);
        buffer.putInt(MAGIC);
        buffer.putShort(VERSION);
        buffer.putShort(HEADER_SIZE);
        buffer.putLong(metadata.createdAtMillis());
        buffer.putLong(metadata.checkpointLsn());
        buffer.putLong(metadata.safeWalLsn());
        buffer.putLong(metadata.lastTransactionId());
        buffer.putInt(metadata.activeTransactions().size());
        buffer.putInt(metadata.dirtyPages().size());
        metadata.activeTransactions().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    buffer.putLong(entry.getKey());
                    buffer.putLong(entry.getValue().firstLsn());
                    buffer.putLong(entry.getValue().lastLsn());
                });
        metadata.dirtyPages().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    buffer.putInt(entry.getKey());
                    buffer.putLong(entry.getValue());
                });
        CRC32 crc = new CRC32();
        crc.update(buffer.array(), 0, size - Integer.BYTES);
        buffer.putInt((int) crc.getValue());
        return buffer.array();
    }

    private CheckpointMetadata deserialize(byte[] bytes) {
        if (bytes.length < HEADER_SIZE + Integer.BYTES) {
            throw new IllegalArgumentException("Checkpoint metadata is incomplete.");
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        if (buffer.getInt() != MAGIC
                || buffer.getShort() != VERSION
                || buffer.getShort() != HEADER_SIZE) {
            throw new IllegalArgumentException("Invalid checkpoint metadata header.");
        }
        long createdAt = buffer.getLong();
        long checkpointLsn = buffer.getLong();
        long safeWalLsn = buffer.getLong();
        long lastTransactionId = buffer.getLong();
        int activeCount = buffer.getInt();
        int dirtyCount = buffer.getInt();
        if (activeCount < 0 || dirtyCount < 0) {
            throw new IllegalArgumentException("Invalid checkpoint entry count.");
        }
        long expected = (long) HEADER_SIZE
                + (long) activeCount * ACTIVE_ENTRY_SIZE
                + (long) dirtyCount * DIRTY_ENTRY_SIZE
                + Integer.BYTES;
        if (expected != bytes.length) {
            throw new IllegalArgumentException("Invalid checkpoint metadata length.");
        }
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, bytes.length - Integer.BYTES);
        int expectedChecksum = ByteBuffer.wrap(
                bytes,
                bytes.length - Integer.BYTES,
                Integer.BYTES
        ).getInt();
        if ((int) crc.getValue() != expectedChecksum) {
            throw new IllegalArgumentException("Checkpoint metadata CRC32 mismatch.");
        }
        Map<Long, CheckpointTransaction> active = new LinkedHashMap<>();
        for (int index = 0; index < activeCount; index++) {
            long transactionId = buffer.getLong();
            CheckpointTransaction transaction = new CheckpointTransaction(
                    buffer.getLong(),
                    buffer.getLong()
            );
            if (active.put(transactionId, transaction) != null) {
                throw new IllegalArgumentException("Duplicate checkpoint transaction.");
            }
        }
        Map<Integer, Long> dirty = new LinkedHashMap<>();
        for (int index = 0; index < dirtyCount; index++) {
            int pageId = buffer.getInt();
            long recLsn = buffer.getLong();
            if (dirty.put(pageId, recLsn) != null) {
                throw new IllegalArgumentException("Duplicate dirty checkpoint page.");
            }
        }
        return new CheckpointMetadata(
                createdAt,
                checkpointLsn,
                safeWalLsn,
                lastTransactionId,
                active,
                dirty
        );
    }

    public enum Status {
        ABSENT,
        VALID,
        CORRUPT
    }

    public record LoadResult(
            Optional<CheckpointMetadata> metadata,
            Status status
    ) {
        public LoadResult {
            metadata = Objects.requireNonNull(metadata);
            status = Objects.requireNonNull(status);
        }
    }
}
