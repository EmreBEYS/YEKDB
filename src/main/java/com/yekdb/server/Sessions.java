package com.yekdb.server;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.command.*;
import com.yekdb.query.datasource.StorageQueryDataSource;
import com.yekdb.query.executor.ExecuteResult;
import com.yekdb.query.executor.QueryExecutor;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** One live catalog per database. Socket I/O never runs under the session lock. */
final class Sessions {
    static final class Busy extends IllegalStateException {
        Busy() { super("Database busy"); }
    }

    private final Path root;
    private final Map<Path, DatabaseSlot> databases = new HashMap<>();

    private final AccessCatalog access;
    private final Map<Long, Session> clients = new java.util.LinkedHashMap<>();
    private final Operations operations = new Operations(Long.getLong("yekdb.slow.ms", 250L));
    private long nextId;

    Sessions(Path root, String password) throws java.io.IOException {
        access = new AccessCatalog(root, password);
        this.root = root;
    }

    private QueryExecutor executor() {
        var manager = new DatabaseManager(root);
        return new QueryExecutor(manager, new StorageQueryDataSource(manager));
    }

    private final class DatabaseSlot {
        final QueryExecutor engine = executor();
        Session owner;
        int users;
    }

    final class Session implements AutoCloseable {
        private final QueryExecutor catalog = executor();
        private DatabaseSlot selected;
        private String actor;
        private long id;
        private String database;

        boolean login(String user, String password) {
            if (actor != null || !access.authenticate(user, password)) return false;
            synchronized (Sessions.this) {
                actor = user;
                id = ++nextId;
                clients.put(id, this);
            }
            return true;
        }

        ExecuteResult execute(String sql) {
            synchronized (Sessions.this) {
                if (actor == null) throw new AccessCatalog.Denied();
                String report = Operations.command(sql);
                if (report != null) {
                    if (!actor.equals("admin")) throw new AccessCatalog.Denied();
                    return operations.show(report, clients.values().stream().map(Session::snapshot).toList(),
                            database == null ? null : root.resolve(database));
                }
                long start = System.nanoTime();
                boolean success = false;
                try {
                    var result = run(sql);
                    success = result.isSuccess();
                    return result;
                } finally {
                    operations.record(id, sql, System.nanoTime() - start, success);
                }
            }
        }

        private Operations.Client snapshot() {
            return new Operations.Client(id, actor, database, selected != null && selected.owner == this);
        }

        private ExecuteResult run(String sql) {
            if (access.manage(actor, sql)) return ExecuteResult.success("Access catalog updated");
            var backup = PhysicalBackup.parse(sql);
            if (backup != null) return backup(backup);
            Command command = catalog.parseCommand(sql);
            access.check(actor, database, command);
            boolean inTransaction = selected != null && selected.owner == this;
            if (command instanceof UseDatabaseCommand use) {
                if (inTransaction) throw new IllegalStateException("Cannot switch during a transaction");
                return select(use);
            }
            if (command instanceof DropDatabaseCommand drop &&
                    databases.containsKey(root.resolve(drop.getDatabaseName()))) {
                throw new IllegalStateException("Database is in use");
            }
            if (command instanceof CreateDatabaseCommand || command instanceof DropDatabaseCommand) {
                if (inTransaction) throw new IllegalStateException("Database DDL during transaction");
                return catalog.execute(command);
            }
            if (selected == null) throw new IllegalStateException("Select a database first");
            if (selected.owner != null && !inTransaction) {
                throw new Busy();
            }
            try {
                return selected.engine.execute(command);
            } finally {
                selected.owner = selected.engine.hasActiveTransaction() ? this : null;
            }
        }

        private ExecuteResult backup(PhysicalBackup.Request request) {
            if (!actor.equals("admin")) throw new AccessCatalog.Denied();
            DatabaseSlot slot = databases.get(root.resolve(request.database()));
            if ((selected != null && selected.owner == this) || (slot != null && slot.owner != null))
                throw new Busy();
            if (!request.restore()) {
                if (slot == null || selected != slot) throw new IllegalStateException("Select the source database");
                ExecuteResult checkpoint = slot.engine.execute("CHECKPOINT");
                if (!checkpoint.isSuccess()) return checkpoint;
            } else if (slot != null) throw new Busy();
            try {
                PhysicalBackup.run(root, request);
                return ExecuteResult.success(request.restore() ? "Database restored" : "Backup verified");
            } catch (java.io.IOException e) {
                return ExecuteResult.failure(e.getMessage());
            }
        }

        private ExecuteResult select(UseDatabaseCommand use) {
            Path key = root.resolve(use.getDatabaseName());
            DatabaseSlot next = databases.get(key);
            ExecuteResult result = ExecuteResult.success("Database selected");
            if (next == null) {
                next = new DatabaseSlot();
                try {
                    result = next.engine.execute(use);
                    if (!result.isSuccess()) return result;
                    databases.put(key, next);
                } finally {
                    if (!databases.containsKey(key)) next.engine.close();
                }
            }
            next.users++;
            release();
            selected = next;
            database = use.getDatabaseName();
            return result;
        }

        private void release() {
            if (selected == null) return;
            try {
                if (selected.owner == this) selected.engine.execute("ROLLBACK");
            } finally {
                // Never hand an unfinished rollback to another connection.
                if (selected.owner == this && !selected.engine.hasActiveTransaction()) selected.owner = null;
                if (--selected.users == 0) {
                    databases.values().remove(selected);
                    selected.engine.close();
                }
                selected = null;
            }
        }

        @Override public void close() {
            synchronized (Sessions.this) {
                clients.remove(id);
                try (catalog) {
                    release();
                }
            }
        }
    }
}
