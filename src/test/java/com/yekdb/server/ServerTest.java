package com.yekdb.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import com.yekdb.client.YekdbClient;
import static com.yekdb.wire.Wire.BUSY;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ServerTest {
    @TempDir Path data;

    static class Peer implements AutoCloseable {
        final YekdbClient client;

        Peer(YekdbServer server) throws IOException {
            client = new YekdbClient("127.0.0.1", server.port(), "admin", "test-password");
        }

        String sql(String sql) throws IOException { return client.execute(sql).rows().toString(); }
        void fails(String sql, int code) {
            assertEquals(code, assertThrows(YekdbClient.ServerError.class, () -> sql(sql)).code());
        }
        public void close() throws IOException { client.close(); }
    }

    @Test void disconnectRollsBackWhileAnotherConnectionStaysOpen() throws Exception {
        try (var server = new YekdbServer(0, data, "test-password"); var reader = new Peer(server)) {
            reader.sql("CREATE DATABASE shared");
            reader.sql("USE DATABASE shared");
            reader.sql("CREATE TABLE items (id INT)");
            try (var writer = new Peer(server)) {
                writer.sql("USE DATABASE shared");
                writer.sql("BEGIN");
                writer.sql("INSERT INTO items (id) VALUES (54321)");
            }
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (true) {
                try {
                    assertFalse(reader.sql("SELECT * FROM items").contains("54321"));
                    break;
                } catch (YekdbClient.ServerError busy) {
                    if (busy.code() != BUSY || System.nanoTime() > deadline) throw busy;
                    Thread.sleep(10);
                }
            }
        }
    }

    @Test void transactionsBelongToConnections() throws Exception {
        try (var server = new YekdbServer(0, data, "test-password");
             var a = new Peer(server); var b = new Peer(server)) {
            a.sql("CREATE DATABASE firstdb");
            a.sql("USE DATABASE firstdb");
            a.sql("CREATE TABLE items (id INT)");
            a.sql("BEGIN");
            a.sql("INSERT INTO items (id) VALUES (98765)");
            b.sql("USE DATABASE firstdb");
            b.fails("COMMIT", BUSY);
            b.fails("SELECT * FROM items", BUSY);
            b.sql("CREATE DATABASE secondDb");
            b.sql("USE DATABASE secondDb");
            b.sql("CREATE TABLE items (id INT)");
            assertFalse(b.sql("SELECT * FROM items").contains("98765"));
            a.fails("USE DATABASE secondDb", com.yekdb.wire.Wire.SQL_ERROR);
            a.sql("COMMIT");
            b.sql("USE DATABASE firstdb");
            assertTrue(b.sql("SELECT * FROM items").contains("98765"));
            a.sql("BEGIN");
            a.sql("INSERT INTO items (id) VALUES (12345)");
            server.close();
        }
        try (var server = new YekdbServer(0, data, "test-password"); var c = new Peer(server)) {
            c.sql("USE DATABASE firstdb");
            String rows = c.sql("SELECT * FROM items");
            assertTrue(rows.contains("98765"));
            assertFalse(rows.contains("12345"));
        }
    }
}
