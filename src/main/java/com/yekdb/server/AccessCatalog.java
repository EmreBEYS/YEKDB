package com.yekdb.server;

import com.yekdb.query.command.*;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.regex.Pattern;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** One catalog per server data root. Publish changes only after atomic replacement. */
final class AccessCatalog {
    static final class Denied extends RuntimeException {
        Denied() { super("Permission denied"); }
    }

    private static final String ID = "([A-Za-z_][A-Za-z_0-9]{0,62})";
    private static Pattern syntax(String regex) {
        return Pattern.compile(regex.replace(" ", "\\s+") + ";?", Pattern.CASE_INSENSITIVE);
    }
    private static final Pattern USER = syntax("CREATE USER " + ID + " IDENTIFIED BY '((?:[^']++|'')+)'");
    private static final Pattern ROLE = syntax("CREATE ROLE " + ID);
    private static final Pattern MEMBER = syntax("(GRANT|REVOKE) " + ID + " (TO|FROM) " + ID);
    private static final Pattern RIGHT = syntax("(GRANT|REVOKE) (CONNECT|SELECT|UPDATE|INSERT|DELETE) ON "
            + "(DATABASE|TABLE) " + ID + "(?:\\." + ID + ")? (TO|FROM) " + ID);
    private static final Pattern ADMIN = Pattern.compile("(?is)^(GRANT|REVOKE|CREATE\\s+(USER|ROLE))\\b.*");
    private final Path file;
    private Properties state = new Properties();

    AccessCatalog(Path root, String bootstrap) throws IOException {
        file = root.resolve(".yekdb-access");
        if (Files.notExists(file)) {
            if (bootstrap == null || bootstrap.isBlank())
                throw new IOException("Set YEKDB_ADMIN_PASSWORD for first startup");
            Properties initial = new Properties();
            initial.setProperty("user.admin", encode(bootstrap));
            save(initial);
        } else {
            try (var input = Files.newInputStream(file)) { state.load(input); }
            if (!state.containsKey("user.admin")) throw new IOException("Invalid access catalog");
        }
    }

    private static byte[] hash(String password, byte[] salt) {
        var key = new PBEKeySpec(password.toCharArray(), salt, 600_000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally { key.clearPassword(); }
    }

    private static String encode(String password) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        var hex = HexFormat.of();
        return "pbkdf2-sha256:600000:" + hex.formatHex(salt) + ":" + hex.formatHex(hash(password, salt));
    }

    boolean authenticate(String user, String password) {
        if (user.length() > 63 || password.length() > 1024) return false;
        Properties snapshot;
        synchronized (this) { snapshot = state; }
        String stored = snapshot.getProperty("user." + user);
        String[] parts = (stored == null ? snapshot.getProperty("user.admin") : stored).split(":");
        var hex = HexFormat.of();
        return MessageDigest.isEqual(hash(password, hex.parseHex(parts[2])), hex.parseHex(parts[3]))
                && stored != null;
    }

    private void save(Properties next) throws IOException {
        Path tmp = Files.createTempFile(file.getParent(), ".access-", ".tmp");
        try {
            try (var out = Files.newOutputStream(tmp)) { next.store(out, "YEKDB access v1"); }
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            state = next;
        } finally { Files.deleteIfExists(tmp); }
    }

    private static void require(boolean condition) {
        if (!condition) throw new Denied();
    }

    private static void change(Properties next, String verb, String preposition, String key) {
        if (verb.equalsIgnoreCase("GRANT") && preposition.equalsIgnoreCase("TO"))
            next.setProperty(key, "1");
        else if (verb.equalsIgnoreCase("REVOKE") && preposition.equalsIgnoreCase("FROM"))
            next.remove(key);
        else throw new IllegalArgumentException("Invalid grant syntax");
    }

    synchronized boolean manage(String actor, String sql) {
        sql = sql.strip();
        if (!ADMIN.matcher(sql).matches()) return false;
        require(actor.equals("admin"));
        var next = (Properties) state.clone();
        var user = USER.matcher(sql);
        var role = ROLE.matcher(sql);
        var member = MEMBER.matcher(sql);
        var right = RIGHT.matcher(sql);
        if (user.matches()) {
            String name = user.group(1);
            String password = user.group(2).replace("''", "'");
            require(!exists(name) && !password.isBlank() && password.length() <= 1024);
            next.setProperty("user." + name, encode(password));
        } else if (role.matches()) {
            require(!exists(role.group(1)));
            next.setProperty("role." + role.group(1), "1");
        } else if (member.matches()) {
            require(state.containsKey("role." + member.group(2)) && state.containsKey("user." + member.group(4)));
            change(next, member.group(1), member.group(3), "member." + member.group(4) + "." + member.group(2));
        } else if (right.matches()) {
            String op = right.group(2).toUpperCase(Locale.ROOT);
            String table = right.group(5);
            require(exists(right.group(7)) && (table != null) == right.group(3).equalsIgnoreCase("TABLE"));
            require(table == null || !op.equals("CONNECT"));
            String resource = right.group(4) + (table == null ? "" : "." + table);
            change(next, right.group(1), right.group(6), "allow." + right.group(7) + "." + op + "." + resource);
        } else throw new IllegalArgumentException("Invalid account or permission statement");
        try { save(next); }
        catch (IOException e) { throw new IllegalStateException("Cannot save permissions"); }
        return true;
    }

    private boolean exists(String name) {
        return state.containsKey("user." + name) || state.containsKey("role." + name);
    }

    private boolean allowed(String user, String op, String resource) {
        String suffix = "." + op + "." + resource;
        if (state.containsKey("allow." + user + suffix)) return true;
        String prefix = "member." + user + ".";
        for (String key : state.stringPropertyNames())
            if (key.startsWith(prefix) && state.containsKey("allow." + key.substring(prefix.length()) + suffix))
                return true;
        return false;
    }

    private void table(String user, String db, String op, String table) {
        require(allowed(user, op, db) || allowed(user, op, db + "." + table));
    }

    synchronized boolean visibleDatabase(String actor, String db) {
        return actor.equals("admin") || allowed(actor, "CONNECT", db);
    }

    synchronized boolean visibleTable(String actor, String db, String name) {
        if (actor.equals("admin")) return true;
        if (!visibleDatabase(actor, db)) return false;
        for (String op : List.of("SELECT", "INSERT", "UPDATE", "DELETE"))
            if (allowed(actor, op, db) || allowed(actor, op, db + "." + name)) return true;
        return false;
    }

    synchronized void check(String actor, String db, Command command) {
        if (actor.equals("admin") || command instanceof RollbackTransactionCommand) return;
        if (command instanceof UseDatabaseCommand use) {
            require(allowed(actor, "CONNECT", use.getDatabaseName()));
            return;
        }
        require(db != null && allowed(actor, "CONNECT", db));
        switch (command) {
            case SelectCommand select -> {
                table(actor, db, "SELECT", select.getTableName());
                for (var join : select.getJoins()) table(actor, db, "SELECT", join.getTableName());
            }
            case InsertCommand insert -> table(actor, db, "INSERT", insert.getTableName());
            case UpdateCommand update -> table(actor, db, "UPDATE", update.getTableName());
            case DeleteCommand delete -> table(actor, db, "DELETE", delete.getTableName());
            case BeginTransactionCommand begin -> { }
            case CommitTransactionCommand commit -> { }
            default -> throw new Denied();
        }
    }
}
