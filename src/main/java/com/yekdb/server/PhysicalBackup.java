package com.yekdb.server;

import com.yekdb.database.DatabaseManager;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.regex.Pattern;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Called under the server's exclusive session monitor. No user-supplied paths. */
final class PhysicalBackup {
    private static final String ID = "([A-Za-z_][A-Za-z_0-9]{0,62})";
    private static final Pattern COMMAND = Pattern.compile(
            "(?i)(BACKUP|RESTORE)\\s+DATABASE\\s+" + ID + "\\s+(TO|FROM)\\s+'"+ID+"';?");
    record Request(boolean restore, String database, String label) {}

    static Request parse(String sql) {
        var m = COMMAND.matcher(sql.strip());
        if (!m.matches()) return null;
        boolean restore = m.group(1).equalsIgnoreCase("RESTORE");
        if (restore != m.group(3).equalsIgnoreCase("FROM"))
            throw new IllegalArgumentException("Use BACKUP TO or RESTORE FROM");
        return new Request(restore, m.group(2), m.group(4));
    }

    private static String digest(Path file) throws IOException {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            try (var in = new DigestInputStream(Files.newInputStream(file, NOFOLLOW_LINKS), hash)) {
                in.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    private static void directory(Path path) throws IOException {
        if (!Files.isDirectory(path, NOFOLLOW_LINKS)) throw new IOException("Invalid directory");
    }

    // Enumerate actual files instead of trusting names in the manifest.
    private static String inventory(Path source, Path copy, String database) throws IOException {
        directory(source);
        if (!Files.isRegularFile(source.resolve("database.meta"), NOFOLLOW_LINKS))
            throw new IOException("Missing metadata");
        var manifest = new StringBuilder("YEKDB-1 " + database + "\n");
        try (var paths = Files.walk(source)) {
            for (Path file : paths.sorted().toList()) {
                if (file.equals(source)) continue;
                Path relative = source.relativize(file);
                Path target = copy == null ? null : copy.resolve(relative);
                String name = relative.toString().replace(File.separatorChar, '/');
                if (name.contains("\n") || name.contains("\r")) throw new IOException("Unsafe filename");
                if (Files.isDirectory(file, NOFOLLOW_LINKS)) {
                    if (copy != null) Files.createDirectory(target);
                    manifest.append("dir ").append(name).append('\n');
                } else {
                    if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw new IOException("Unexpected file type");
                    if (copy != null) Files.copy(file, target, NOFOLLOW_LINKS);
                    manifest.append(digest(file)).append(' ').append(Files.size(file)).append(' ')
                            .append(name).append('\n');
                }
            }
        }
        return manifest.toString();
    }

    static void run(Path root, Request request) throws IOException {
        String db = request.database();
        Path vault = root.resolve(".backups");
        if (Files.notExists(vault, NOFOLLOW_LINKS)) Files.createDirectory(vault);
        directory(vault);
        Path archive = vault.resolve(request.label());
        Path live = root.resolve(db);
        Path destination = request.restore() ? live : archive;
        if (!Files.notExists(destination, NOFOLLOW_LINKS)) throw new IOException("Destination already exists");
        Path stage = Files.createTempDirectory(vault, ".stage-");
        try {
            Path payload = archive.resolve("files");
            if (request.restore()) {
                directory(archive);
                Path manifest = archive.resolve("manifest.sha256");
                if (!Files.isRegularFile(manifest, NOFOLLOW_LINKS)) throw new IOException("Missing manifest");
                String expected = Files.readString(manifest);
                Path restored = Files.createDirectory(stage.resolve(db));
                if (!inventory(payload, restored, db).equals(expected)
                        || !inventory(restored, null, db).equals(expected))
                    throw new IOException("Backup verification failed");
                new DatabaseManager(stage).useDatabase(db);
                Files.move(restored, live, StandardCopyOption.ATOMIC_MOVE);
            } else {
                Path files = Files.createDirectory(stage.resolve("files"));
                String expected = inventory(live, files, db);
                if (!inventory(files, null, db).equals(expected)) throw new IOException("Copy verification failed");
                Files.writeString(stage.resolve("manifest.sha256"), expected);
                Files.move(stage, archive, StandardCopyOption.ATOMIC_MOVE);
            }
        } finally {
            if (Files.exists(stage, NOFOLLOW_LINKS)) {
                try (var paths = Files.walk(stage)) {
                    for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
                }
            }
        }
    }
}
