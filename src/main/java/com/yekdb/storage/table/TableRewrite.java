package com.yekdb.storage.table;

import com.yekdb.storage.StorageEngine;
import com.yekdb.storage.record.RecordManager;
import com.yekdb.storage.record.Row;
import com.yekdb.storage.record.RowSerializer;
import com.yekdb.storage.record.page.PageType;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

import static java.nio.file.StandardCopyOption.*;

/** Offline rewrite. While pending exists, the backup is authoritative. */
final class TableRewrite {
    private TableRewrite() {}

    static synchronized void recover(Path directory) {
        Path work = directory.resolve(".schema-rewrite");
        if (!Files.exists(work)) return;
        try {
            if (Files.isSymbolicLink(work) || Files.isSymbolicLink(work.resolve("old"))
                    || !Files.isRegularFile(work.resolve("yekdb-v1"), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Unrecognized rewrite directory");
            Path pending = work.resolve("pending");
            if (Files.exists(pending)) {
                for (String name : Files.readAllLines(pending)) {
                    if (!name.matches("[^/\\\\]+[.](tbl|data|wal|checkpoint)"))
                        throw new IOException("Invalid rewrite manifest");
                    Path backup = work.resolve("old").resolve(name);
                    Path target = directory.resolve(name);
                    if (Files.exists(backup)) {
                        Path restore = work.resolve("restore");
                        Files.copy(backup, restore, REPLACE_EXISTING);
                        Files.move(restore, target, ATOMIC_MOVE, REPLACE_EXISTING);
                    } else Files.deleteIfExists(target);
                }
                Files.delete(pending);
            }
            try (var paths = Files.walk(work)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList())
                    if (!path.equals(work) && !path.equals(work.resolve("yekdb-v1"))) Files.delete(path);
            }
            Files.delete(work.resolve("yekdb-v1"));
            Files.delete(work);
        } catch (IOException e) {
            throw new IllegalStateException("Could not recover schema rewrite", e);
        }
    }

    static synchronized void install(Path schema, Path data, byte[] bytes, Table before, Table after)
            throws IOException {
        Path directory = schema.getParent();
        recover(directory);
        Path work = Files.createDirectory(directory.resolve(".schema-rewrite"));
        Files.createFile(work.resolve("yekdb-v1"));
        try {
            Path old = Files.createDirectory(work.resolve("old"));
            List<Path> files = new ArrayList<>();
            if (Files.exists(data) && layoutChanged(before, after)) {
                StorageEngine source = new StorageEngine(data);
                StorageEngine target = new StorageEngine(work.resolve(data.getFileName()));
                source.initialize();
                try {
                    target.initialize();
                    try {
                        migrate(new RecordManager(source.getPageManager(), PageType.DATA),
                                new RecordManager(target.getPageManager(), PageType.DATA), before, after);
                    } finally { target.shutdown(); }
                } finally { source.shutdown(); }
                files.addAll(List.of(data, source.getWalPath(), source.getCheckpointMetadataPath()));
            }
            files.add(schema);
            Files.write(work.resolve(schema.getFileName()), bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.SYNC);
            for (Path file : files)
                if (Files.exists(file)) Files.copy(file, old.resolve(file.getFileName()));
            Path manifest = work.resolve("manifest");
            Files.write(manifest, files.stream().map(p -> p.getFileName().toString()).toList(),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.SYNC);
            Files.move(manifest, work.resolve("pending"), ATOMIC_MOVE);
            for (Path file : files) {
                Path staged = work.resolve(file.getFileName());
                if (Files.exists(staged)) Files.move(staged, file, ATOMIC_MOVE, REPLACE_EXISTING);
                else Files.deleteIfExists(file);
            }
            Files.delete(work.resolve("pending"));
        } finally {
            recover(directory);
        }
    }

    private static boolean layoutChanged(Table before, Table after) {
        if (before.getColumnCount() != after.getColumnCount()) return true;
        for (int i = 0; i < before.getColumnCount(); i++)
            if (!before.getColumns().get(i).getTypeDeclaration().equals(after.getColumns().get(i).getTypeDeclaration()))
                return true;
        return false;
    }

    private static void migrate(RecordManager source, RecordManager target, Table before, Table after)
            throws IOException {
        var rows = source.getLatestRecords();
        for (var record : rows) {
            Row input = RowSerializer.deserialize(record.getData());
            if (input.size() != before.getColumnCount()) throw new IOException("Invalid source row width");
            Row output = new Row();
            for (Column column : after.getColumns()) {
                Object value = column.defaultValue();
                if (before.hasColumn(column.getName())) {
                    Column origin = before.getColumn(column.getName());
                    value = input.getValue(before.getColumns().indexOf(origin));
                    if (!origin.getTypeDeclaration().equals(column.getTypeDeclaration()))
                        value = ColumnConversion.convert(column, value);
                }
                ColumnValueValidator.validate(column, value);
                output.addValue(value);
            }
            target.appendMigrated(record.getRecordId(), output);
        }
        if (target.getAllRecords().size() != rows.size()) throw new IOException("Rewrite row count mismatch");
    }
}
