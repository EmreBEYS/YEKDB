package com.yekdb.storage.wal;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.LongFunction;

/**
 * Binary fiziksel WAL dosyasinin yasam dongusunu ve kaliciligini yonetir.
 */
public final class WalManager implements AutoCloseable {

    public static final String FILE_SUFFIX = ".wal";

    static final int FILE_MAGIC = 0x59454B57;

    static final short FILE_VERSION = 1;

    static final short FILE_HEADER_SIZE = 16;

    private final Path walPath;

    private final WalWriter writer;

    private final WalReader reader;

    private FileChannel channel;

    private long nextLsn;

    private long durableLsn;

    private boolean repairedTornTailOnOpen;

    public WalManager(Path walPath) {

        this.walPath = Objects.requireNonNull(
                walPath,
                "WAL path cannot be null."
        );
        this.writer = new WalWriter();
        this.reader = new WalReader();
        this.nextLsn = 1;
        this.durableLsn = 0;
        this.repairedTornTailOnOpen = false;
    }

    public synchronized void open() throws IOException {

        if (isOpen()) {
            return;
        }

        Path parent = walPath.getParent();

        if (parent != null) {
            Files.createDirectories(parent);
        }

        channel = FileChannel.open(
                walPath,
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE
        );

        try {
            if (channel.size() == 0) {
                writeFileHeader();
            }

            WalReader.ScanResult scanResult =
                    reader.scan(channel);

            repairedTornTailOnOpen = scanResult.tornTail();
            repairTornTail(scanResult);
            nextLsn = scanResult.lastLsn() + 1;
            durableLsn = scanResult.lastLsn();
        } catch (IOException | RuntimeException exception) {
            closeAfterOpenFailure();
            throw exception;
        }
    }

    public synchronized long appendPageUpdate(
            long transactionId,
            int pageId,
            byte[] beforeImage,
            byte[] afterImage
    ) throws IOException {

        return append(
                transactionId,
                pageId,
                WalRecordType.PAGE_UPDATE,
                beforeImage,
                afterImage
        );
    }

    public synchronized long appendPageUpdate(
            long transactionId,
            int pageId,
            byte[] beforeImage,
            LongFunction<byte[]> afterImageFactory
    ) throws IOException {
        Objects.requireNonNull(
                afterImageFactory,
                "After-image factory cannot be null."
        );
        return append(
                transactionId,
                pageId,
                WalRecordType.PAGE_UPDATE,
                beforeImage,
                afterImageFactory
        );
    }

    public synchronized long appendTransactionBegin(
            long transactionId
    ) throws IOException {
        return appendBoundary(
                transactionId,
                WalRecordType.TRANSACTION_BEGIN
        );
    }

    public synchronized long appendTransactionCommit(
            long transactionId
    ) throws IOException {
        return appendBoundary(
                transactionId,
                WalRecordType.TRANSACTION_COMMIT
        );
    }

    public synchronized long appendTransactionRollback(
            long transactionId
    ) throws IOException {
        return appendBoundary(
                transactionId,
                WalRecordType.TRANSACTION_ROLLBACK
        );
    }

    public synchronized long appendCheckpoint(
            long lastTransactionId
    ) throws IOException {
        return append(
                lastTransactionId,
                -1,
                WalRecordType.CHECKPOINT,
                new byte[0],
                new byte[0]
        );
    }

    public synchronized List<WalRecord> readAll()
            throws IOException {

        ensureOpen();

        return reader.scan(channel).records();
    }

    public synchronized void force() throws IOException {
        ensureOpen();
        channel.force(true);
        durableLsn = Math.max(durableLsn, nextLsn - 1);
    }

    public synchronized void forceThrough(long lsn) throws IOException {
        ensureOpen();
        if (lsn < 0 || lsn >= nextLsn) {
            throw new IllegalArgumentException("Unknown WAL LSN: " + lsn);
        }
        if (durableLsn < lsn) {
            force();
        }
    }

    public synchronized long getDurableLsn() {
        ensureOpen();
        return durableLsn;
    }

    /**
     * retentionLsn oncesindeki kayitlari atomik bir WAL degisimiyle temizler.
     * Checkpoint kaydi retention sinirinda kaldigi icin LSN yuksek su izi korunur.
     */
    public synchronized int pruneBefore(
            long retentionLsn
    ) throws IOException {
        ensureOpen();
        if (retentionLsn <= 0) {
            throw new IllegalArgumentException(
                    "WAL retention LSN must be positive."
            );
        }

        WalReader.ScanResult scan = reader.scan(channel);
        List<WalRecord> retained = new ArrayList<>();
        for (WalRecord record : scan.records()) {
            if (record.getLsn() >= retentionLsn) {
                retained.add(record);
            }
        }
        if (retained.size() == scan.records().size()) {
            return retained.size();
        }
        if (retained.isEmpty()) {
            throw new IllegalStateException(
                    "WAL pruning must retain a checkpoint anchor."
            );
        }

        Path temporary = walPath.resolveSibling(
                walPath.getFileName() + ".prune.tmp"
        );
        writePrunedWal(temporary, retained);

        channel.close();
        channel = null;
        boolean replaced = false;
        try {
            try {
                Files.move(
                        temporary,
                        walPath,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                );
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(
                        temporary,
                        walPath,
                        StandardCopyOption.REPLACE_EXISTING
                );
            }
            replaced = true;
        } finally {
            Files.deleteIfExists(temporary);
            reopenAfterPrune();
        }
        if (!replaced) {
            throw new IOException("WAL pruning did not replace the WAL file.");
        }
        return retained.size();
    }

    public Path getWalPath() {
        return walPath;
    }

    public synchronized boolean repairedTornTailOnOpen() {
        return repairedTornTailOnOpen;
    }

    public synchronized boolean isOpen() {
        return channel != null && channel.isOpen();
    }

    @Override
    public synchronized void close() throws IOException {

        if (!isOpen()) {
            return;
        }

        try {
            channel.force(true);
        } finally {
            channel.close();
            channel = null;
        }
    }

    private void writeFileHeader() throws IOException {

        ByteBuffer header = ByteBuffer.allocate(
                FILE_HEADER_SIZE
        );
        header.putInt(FILE_MAGIC);
        header.putShort(FILE_VERSION);
        header.putShort(FILE_HEADER_SIZE);
        header.putLong(0L);
        header.flip();

        long position = 0;

        while (header.hasRemaining()) {
            position += channel.write(
                    header,
                    position
            );
        }

        channel.force(true);
    }

    private void writePrunedWal(
            Path temporary,
            List<WalRecord> records
    ) throws IOException {
        try (FileChannel output = FileChannel.open(
                temporary,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE
        )) {
            ByteBuffer header = ByteBuffer.allocate(FILE_HEADER_SIZE);
            header.putInt(FILE_MAGIC);
            header.putShort(FILE_VERSION);
            header.putShort(FILE_HEADER_SIZE);
            header.putLong(0L);
            header.flip();
            while (header.hasRemaining()) {
                output.write(header);
            }
            for (WalRecord record : records) {
                ByteBuffer bytes = ByteBuffer.wrap(writer.serialize(record));
                while (bytes.hasRemaining()) {
                    output.write(bytes);
                }
            }
            output.force(true);
        }
    }

    private void reopenAfterPrune() throws IOException {
        channel = FileChannel.open(
                walPath,
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE
        );
        WalReader.ScanResult scan = reader.scan(channel);
        nextLsn = scan.lastLsn() + 1;
        durableLsn = scan.lastLsn();
    }

    private long appendBoundary(
            long transactionId,
            WalRecordType type
    ) throws IOException {
        return append(
                transactionId,
                -1,
                type,
                new byte[0],
                new byte[0]
        );
    }

    private long append(
            long transactionId,
            int pageId,
            WalRecordType type,
            byte[] beforeImage,
            byte[] afterImage
    ) throws IOException {

        return append(
                transactionId,
                pageId,
                type,
                beforeImage,
                ignored -> afterImage
        );
    }

    private long append(
            long transactionId,
            int pageId,
            WalRecordType type,
            byte[] beforeImage,
            LongFunction<byte[]> afterImageFactory
    ) throws IOException {

        ensureOpen();

        try (FileLock ignored = channel.lock()) {
            WalReader.ScanResult scanResult = reader.scan(channel);
            repairTornTail(scanResult);

            long lsn = Math.max(
                    nextLsn,
                    scanResult.lastLsn() + 1
            );
            byte[] afterImage = Objects.requireNonNull(
                    afterImageFactory.apply(lsn),
                    "After image cannot be null."
            );
            WalRecord record = new WalRecord(
                    lsn,
                    transactionId,
                    pageId,
                    type,
                    beforeImage,
                    afterImage
            );
            ByteBuffer buffer = ByteBuffer.wrap(
                    writer.serialize(record)
            );
            long writePosition = channel.size();

            while (buffer.hasRemaining()) {
                writePosition += channel.write(
                        buffer,
                        writePosition
                );
            }

            channel.force(true);
            durableLsn = lsn;
            nextLsn = lsn + 1;
            return lsn;
        }
    }

    private void repairTornTail(
            WalReader.ScanResult scanResult
    ) throws IOException {

        if (scanResult.tornTail()) {
            channel.truncate(
                    scanResult.validEnd()
            );
            channel.force(true);
        }
    }

    private void ensureOpen() {

        if (!isOpen()) {
            throw new IllegalStateException(
                    "WalManager must be opened before use."
            );
        }
    }

    private void closeAfterOpenFailure() {

        try {
            if (channel != null) {
                channel.close();
            }
        } catch (IOException ignored) {
            // Acilis hatasini gizlememek icin yutulur.
        } finally {
            channel = null;
        }
    }
}
