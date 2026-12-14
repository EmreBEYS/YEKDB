package com.yekdb.transaction;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.CRC32;

/** Shared transaction-manager state, not another transaction lifecycle manager.
 * A durable commit decision is written only after the version pages have synced.
 * One JVM owns a database; cross-process database access is not supported.
 */
final class TransactionRegistry {
    static final String FILE_NAME = "mvcc-transactions.log";
    private static final Map<Path, TransactionRegistry> DATABASES = new ConcurrentHashMap<>();
    private final Map<Long, TransactionStatus> states = new HashMap<>();
    private final Map<Long, MvccSnapshot> snapshots = new HashMap<>();
    private final Path journal;
    private long nextId = 1;
    private boolean failed;

    TransactionRegistry() { journal = null; }

    static TransactionRegistry database(Path directory) {
        Path key = directory.toAbsolutePath().normalize();
        return DATABASES.compute(key, (p, existing) -> existing != null && Files.exists(existing.journal)
                ? existing : new TransactionRegistry(p.resolve(FILE_NAME)));
    }

    private TransactionRegistry(Path journal) {
        this.journal = journal;
        try {
            Files.createDirectories(journal.getParent());
            if (!Files.exists(journal)) Files.createFile(journal);
            byte[] bytes = Files.readAllBytes(journal);
            int valid = bytes.length - bytes.length % 16;
            ByteBuffer input = ByteBuffer.wrap(bytes);
            while (input.position() < valid) {
                int start = input.position();
                long xid = input.getLong();
                int code = input.getInt();
                int checksum = input.getInt();
                CRC32 crc = new CRC32(); crc.update(bytes, start, 12);
                if (xid <= 0 || xid == Long.MAX_VALUE || code < 0 || code >= TransactionStatus.values().length
                        || (int) crc.getValue() != checksum) {
                    throw new IOException("Corrupt MVCC transaction journal at offset " + start);
                }
                states.put(xid, TransactionStatus.values()[code]);
                nextId = Math.max(nextId, xid + 1);
            }
            // A torn tail is never a commit. Remove it before the next append.
            if (valid != bytes.length) {
                try (FileChannel file = FileChannel.open(journal, StandardOpenOption.WRITE)) {
                    file.truncate(valid); file.force(true);
                }
            }
            states.replaceAll((id, state) -> state == TransactionStatus.ACTIVE
                    ? TransactionStatus.ROLLED_BACK : state);
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    synchronized long begin() {
        if (nextId == Long.MAX_VALUE) throw new IllegalStateException("Transaction ID exhausted");
        long id = nextId++;
        append(id, TransactionStatus.ACTIVE);
        states.put(id, TransactionStatus.ACTIVE);
        snapshots.put(id, capture(id));
        return id;
    }

    synchronized void complete(long id, TransactionStatus state) {
        if (states.get(id) != TransactionStatus.ACTIVE) throw new IllegalStateException("Transaction is not active");
        append(id, state);
        states.put(id, state);
        snapshots.remove(id);
    }

    synchronized TransactionStatus status(long id) { return states.get(id); }
    synchronized Set<Long> activeIds() {
        Set<Long> active = new HashSet<>();
        states.forEach((id, state) -> { if (state == TransactionStatus.ACTIVE) active.add(id); });
        return Set.copyOf(active);
    }
    synchronized MvccSnapshot snapshot(long id) {
        MvccSnapshot snapshot = snapshots.get(id);
        if (snapshot == null) throw new IllegalStateException("Snapshot owner is not active");
        return snapshot;
    }
    synchronized void refresh(long id) {
        if (!snapshots.containsKey(id)) throw new IllegalStateException("Inactive snapshot");
        snapshots.put(id, capture(id));
    }
    synchronized MvccSnapshot capture(long id) { return new MvccSnapshot(id, nextId, activeIds()); }
    synchronized List<MvccSnapshot> snapshots() { return List.copyOf(snapshots.values()); }

    private void append(long xid, TransactionStatus state) {
        if (failed) throw new IllegalStateException("MVCC decision journal requires recovery after an I/O failure");
        if (journal == null) return;
        ByteBuffer entry = ByteBuffer.allocate(16).putLong(xid).putInt(state.ordinal());
        CRC32 crc = new CRC32(); crc.update(entry.array(), 0, 12);
        entry.putInt((int) crc.getValue()).flip();
        try (FileChannel file = FileChannel.open(journal, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            while (entry.hasRemaining()) file.write(entry);
            file.force(true);
        } catch (IOException e) { failed = true; throw new UncheckedIOException(e); }
    }
}
