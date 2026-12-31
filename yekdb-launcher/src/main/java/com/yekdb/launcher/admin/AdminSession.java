package com.yekdb.launcher.admin;

import com.yekdb.cli.metadata.TerminalMetadataService;
import com.yekdb.client.YekdbClient;
import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import com.yekdb.query.executor.QueryExecutor;
import java.io.IOException;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** All calls are serialized on the window's worker thread. */
final class AdminSession implements AutoCloseable {
    record Result(List<String> headers, List<List<String>> rows, String message) {}
    record Catalog(String selected, List<String> databases, Map<String,List<ColumnInfo>> tables, boolean transaction) {}
    private static final Pattern USE = Pattern.compile("(?i)USE\\s+DATABASE\\s+(\\w+)\\s*;?");
    private final Map<String,Map<String,List<ColumnInfo>>> known = new TreeMap<>();
    private String selected = "";
    private DatabaseManager manager;
    private QueryExecutor engine;
    private FileChannel lock;
    private YekdbClient client;
    private boolean transaction;

    static String id(String name) {
        if (!name.matches("[A-Za-z_][A-Za-z_0-9]*")) throw new IllegalArgumentException("Geçersiz nesne adı");
        return name;
    }

    void local(Path folder) throws IOException {
        Files.createDirectories(folder);
        if (Files.exists(folder.resolve(".yekdb-access")))
            throw new IOException("Sunucu veri klasörü. Sunucu bağlantısını kullanın.");
        lock = FileChannel.open(folder.resolve(".yekdb-admin.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        if (lock.tryLock() == null) throw new IOException("Klasör başka bir YekDBAdmin oturumunda açık.");
        manager = new DatabaseManager(folder);
        engine = new QueryExecutor(manager, new StorageQueryDataSource(manager));
    }

    void connect(int port, String user, String password) throws IOException {
        client = new YekdbClient("127.0.0.1", port, user, password);

    }

    private boolean manual, discovered;
    boolean manual() { return manual; }

    private Catalog remoteCatalog() throws IOException {
        var databases = new ArrayList<String>();
        var tables = new TreeMap<String,List<ColumnInfo>>();
        String active = "";
        boolean tx = false;
        var snapshot = client.execute("SHOW CATALOG");
        for (var row : snapshot.rows()) {
            switch (row.get(0)) {
                case "DATABASE" -> {
                    databases.add(row.get(1));
                    if (Boolean.parseBoolean(row.get(5))) {
                        active = row.get(1);
                        tx = Boolean.parseBoolean(row.get(6));
                    }
                }
                case "TABLE" -> tables.put(row.get(2), new ArrayList<>());
                case "COLUMN" -> tables.get(row.get(2)).add(new ColumnInfo(row.get(3), row.get(4)));
                default -> throw new IOException("Bilinmeyen katalog kaydı");
            }
        }
        return new Catalog(active, databases, tables, tx);
    }

    Catalog catalog() throws IOException {
        if (client != null && !manual) {
            try {
                var snapshot = remoteCatalog();
                discovered = true;
                return snapshot;
            } catch (YekdbClient.ServerError e) {
                if (discovered || e.code() != com.yekdb.wire.Wire.SQL_ERROR) throw e;
                manual = true;
            }
        }
        if (manual)
            return new Catalog(selected, List.copyOf(known.keySet()), new TreeMap<>(known.getOrDefault(selected, Map.of())), transaction);
        var meta = new TerminalMetadataService(manager);
        var tables = new TreeMap<String,List<ColumnInfo>>();
        selected = manager.getCurrentDatabase() == null ? "" : meta.getCurrentDatabaseName();
        if (!selected.isEmpty()) {
            for (String table : meta.listTables())
                tables.put(table, meta.describeColumns(table).stream()
                    .map(c -> new ColumnInfo(c.getName(), c.getTypeDeclaration())).toList());
        }
        return new Catalog(selected, manager.listDatabases(), tables, engine.hasActiveTransaction());
    }

    Result execute(String sql) throws IOException {
        if (client != null) {
            var result = client.execute(sql);
            var summary = result.summary();
            if (manual) {
                var use = USE.matcher(sql);
                if (use.matches()) {
                    selected = use.group(1);
                    known.computeIfAbsent(selected, k -> new TreeMap<>());
                }
                if (sql.matches("(?i)BEGIN(?:\\s+TRANSACTION)?\\s*;?")) transaction = true;
                if (sql.matches("(?i)(COMMIT|ROLLBACK)\\s*;?")) transaction = false;
                var preview = Pattern.compile("(?i)SELECT \\* FROM (\\w+) LIMIT 100;").matcher(sql);
                if (preview.matches() && known.containsKey(selected))
                    known.get(selected).put(preview.group(1), summary.columns().stream()
                        .map(c -> new ColumnInfo(c.name(), String.valueOf(c.type()))).toList());
            }
            return new Result(summary.columns().stream().map(c -> c.name()).toList(), result.rows(),
                    summary.message()+"   ·   Etkilenen satır "+summary.affectedRows());
        }
        var result = engine.execute(sql);
        if (!result.isSuccess()) throw new IllegalArgumentException(result.getMessage());
        return new Result(result.getColumns().stream().map(c -> c.getName()).toList(),
            result.getRows().stream().map(row -> row.getValues().stream()
                .map(v -> Objects.toString(v,null)).toList()).toList(),
            result.getMessage()+"   ·   Etkilenen satır "+result.getAffectedRows());
    }

    @Override public void close() throws IOException {
        try {
            if (client != null) client.close();
            if (engine != null) engine.close();
        } finally {
            if (lock != null) lock.close();
        }
    }
}
