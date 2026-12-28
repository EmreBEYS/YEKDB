package com.yekdb.server;

import com.yekdb.client.YekdbClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.io.IOException;

import static com.yekdb.wire.Wire.*;
import static org.junit.jupiter.api.Assertions.*;

class AuthorizationTest {
    @TempDir Path data;

    private static YekdbClient login(YekdbServer server, String user, String password) throws IOException {
        return new YekdbClient("127.0.0.1", server.port(), user, password);
    }

    private static void denied(YekdbClient client, String sql) {
        assertEquals(DENIED, assertThrows(YekdbClient.ServerError.class, () -> client.execute(sql)).code());
    }

    @Test void requiresCredentials() throws Exception {
        assertThrows(IOException.class, () -> new YekdbServer(0, data, null));
        try (var server = new YekdbServer(0, data, "bootstrap")) {
            assertEquals(AUTH_FAILED, assertThrows(YekdbClient.ServerError.class,
                    () -> login(server, "admin", "wrong")).code());
            assertEquals(AUTH_FAILED, assertThrows(YekdbClient.ServerError.class,
                    () -> login(server, null, null)).code());
        }
    }

    @Test void liveGrantsAndRestart() throws Exception {
        try (var server = new YekdbServer(0, data, "bootstrap");
             var admin = login(server, "admin", "bootstrap")) {
            admin.execute("CREATE DATABASE demo");
            admin.execute("USE DATABASE demo");
            admin.execute("CREATE TABLE items (id INT)");
            admin.execute("CREATE TABLE other (id INT)");
            admin.execute("CREATE USER alice IDENTIFIED BY 'secret-pass'");
            admin.execute("CREATE ROLE readers");
            admin.execute("GRANT readers TO alice");
            try (var alice = login(server, "alice", "secret-pass")) {
                denied(alice, "USE DATABASE demo");
                denied(alice, "CREATE ROLE owner");
                denied(alice, "GRANT CONNECT ON DATABASE demo TO alice");
                admin.execute("GRANT CONNECT ON DATABASE demo TO readers");
                alice.execute("USE DATABASE demo");
                denied(alice, "SELECT * FROM items");
                admin.execute("GRANT SELECT ON TABLE demo.items TO readers");
                alice.execute("SELECT * FROM items");
                denied(alice, "SELECT * FROM other");
                denied(alice, "SELECT * FROM items INNER JOIN other ON items.id = other.id");
                denied(alice, "INSERT INTO items (id) VALUES (1)");
                denied(alice, "DROP TABLE items");
                admin.execute("REVOKE SELECT ON TABLE demo.items FROM readers");
                denied(alice, "SELECT * FROM items");
                admin.execute("GRANT SELECT ON DATABASE demo TO alice");
                alice.execute("SELECT * FROM other");
                admin.execute("REVOKE readers FROM alice");
                denied(alice, "SELECT * FROM other");
                admin.execute("GRANT readers TO alice");
            }
        }
        String contents = Files.readString(data.resolve(".yekdb-access"));
        assertFalse(contents.contains("secret-pass"));
        assertFalse(contents.contains("bootstrap"));
        try (var server = new YekdbServer(0, data, null);
             var alice = login(server, "alice", "secret-pass")) {
            alice.execute("USE DATABASE demo");
            alice.execute("SELECT * FROM items");
            denied(alice, "DELETE FROM items");
        }
    }
}
