package com.yekdb.server;

import com.yekdb.concurrency.LockManagerRegistry;
import com.yekdb.query.executor.ExecuteResult;
import com.yekdb.storage.buffer.BufferPoolManager;
import com.yekdb.storage.checkpoint.CheckpointMetadataStore;
import com.yekdb.storage.record.Row;
import com.yekdb.storage.table.Column;
import com.yekdb.storage.table.DataType;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

final class Operations {
    record Client(long id, String user, String database, boolean transaction) {}
    private final long threshold;
    private final Deque<Row> slow = new ArrayDeque<>();
    private long commands, failures, elapsed;

    Operations(long threshold) { this.threshold = Math.max(0, threshold); }

    void record(long id, String sql, long nanos, boolean success) {
        commands++;
        elapsed += nanos;
        if (!success) failures++;
        long ms = TimeUnit.NANOSECONDS.toMillis(nanos);
        if (ms < threshold) return;
        if (slow.size() == 100) slow.removeFirst();
        String verb = sql.stripLeading().split("\\s+", 2)[0].toUpperCase(Locale.ROOT);
        if (!Set.of("SELECT","INSERT","UPDATE","DELETE","BEGIN","COMMIT","ROLLBACK",
                "CREATE","GRANT","REVOKE","BACKUP","RESTORE","CHECKPOINT").contains(verb)) verb = "OTHER";
        slow.addLast(row(Instant.now(), id, verb, ms, success));
    }

    private static Row row(Object... values) {
        return new Row(Arrays.stream(values).map(v -> Objects.toString(v, "")).toList());
    }

    private static ExecuteResult result(String names, List<Row> rows) {
        return ExecuteResult.selectSuccess("Server snapshot", Arrays.stream(names.split(" "))
                .map(n -> new Column(n, DataType.STRING)).toList(), rows);
    }

    static String command(String sql) {
        String key = sql.strip().replaceFirst(";$", "").strip().toUpperCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
        return switch (key) {
            case "SHOW SESSIONS", "SHOW TRANSACTIONS", "SHOW LOCKS", "SHOW DEADLOCKS",
                 "SHOW BUFFER POOL", "SHOW WAL", "SHOW CHECKPOINTS", "SHOW SLOW QUERIES",
                 "SHOW HEALTH" -> key;
            default -> null;
        };
    }

    ExecuteResult show(String key, List<Client> clients, Path database) {
        var locks = LockManagerRegistry.global().snapshot();
        var pool = BufferPoolManager.processStats();
        return switch (key) {
            case "SHOW SESSIONS", "SHOW TRANSACTIONS" -> result("session_id username database_name active_tx",
                    clients.stream().filter(c -> c.transaction || key.equals("SHOW SESSIONS"))
                            .map(c -> row(c.id, c.user, c.database, c.transaction)).toList());
            case "SHOW LOCKS" -> result("resource_state", locks.resources().stream().map(r -> row(r)).toList());
            case "SHOW DEADLOCKS" -> result("deadlock_state", locks.recentDeadlocks().stream().map(r -> row(r)).toList());
            case "SHOW BUFFER POOL" -> result("hits misses hit_ratio reads writes evictions flushes",
                    List.of(row(pool.cacheHits(), pool.cacheMisses(), pool.hitRatio(), pool.physicalPageReads(),
                            pool.physicalPageWrites(), pool.evictions(), pool.flushes())));
            case "SHOW SLOW QUERIES" -> result("recorded_at session_id operation duration_ms success", List.copyOf(slow));
            case "SHOW HEALTH" -> result("sessions transactions commands failures mean_ms locks waiting deadlocks hit_ratio",
                    List.of(row(clients.size(), clients.stream().filter(Client::transaction).count(), commands, failures,
                            commands == 0 ? 0 : elapsed / 1e6 / commands, locks.getActiveResourceCount(),
                            locks.getWaitingRequestCount(), locks.detectedDeadlockCount(), pool.hitRatio())));
            case "SHOW WAL", "SHOW CHECKPOINTS" -> files(database, key.equals("SHOW WAL"));
            default -> throw new IllegalArgumentException("Unknown report");
        };
    }

    private ExecuteResult files(Path database, boolean wal) {
        if (database == null) throw new IllegalStateException("Select a database first");
        var rows = new ArrayList<Row>();
        try (var paths = Files.walk(database)) {
            for (var p : paths.filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)).sorted().toList()) {
                if (wal && p.toString().endsWith(".wal"))
                    rows.add(row(database.relativize(p), Files.size(p), Files.getLastModifiedTime(p)));
                if (!wal && p.toString().endsWith(".checkpoint")) {
                    var state = new CheckpointMetadataStore(p).load();
                    rows.add(row(database.relativize(p), state.status(),
                            state.metadata().map(m -> Long.toString(m.checkpointLsn())).orElse("")));
                }
            }
        } catch (IOException e) { throw new IllegalStateException("Cannot inspect storage", e); }
        return result(wal ? "filename bytes modified" : "filename status checkpoint_lsn", rows);
    }
}
