package com.yekdb.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.net.Socket;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ServerTest {
    @TempDir Path data;

    static class Peer implements AutoCloseable {
        final Socket socket;

        Peer(YekdbServer server) throws IOException {
            socket = new Socket("127.0.0.1", server.port());
            socket.setSoTimeout(5000);
        }

        String query(String sql, boolean ok) throws IOException {
            new DataOutputStream(socket.getOutputStream()).writeUTF(sql);
            var in = new DataInputStream(socket.getInputStream());
            boolean success = in.readBoolean();
            String text = in.readUTF();
            assertEquals(ok, success, sql + " " + text);
            return text;
        }

        String sql(String sql) throws IOException { return query(sql, true); }
        public void close() throws IOException { socket.close(); }
    }

    @Test void disconnectRollsBackWhileAnotherConnectionStaysOpen() throws Exception {
        try (var server = new YekdbServer(0, data); var reader = new Peer(server)) {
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
                } catch (AssertionError busy) {
                    if (!busy.getMessage().contains("Database busy") || System.nanoTime() > deadline) throw busy;
                    Thread.sleep(10);
                }
            }
        }
    }

    @Test void transactionsBelongToConnections() throws Exception {
        try (var server = new YekdbServer(0, data);
             var a = new Peer(server); var b = new Peer(server)) {
            a.sql("CREATE DATABASE firstdb");
            a.sql("USE DATABASE firstdb");
            a.sql("CREATE TABLE items (id INT)");
            a.sql("BEGIN");
            a.sql("INSERT INTO items (id) VALUES (98765)");
            b.sql("USE DATABASE firstdb");
            b.query("COMMIT", false);
            b.query("SELECT * FROM items", false);
            b.sql("CREATE DATABASE secondDb");
            b.sql("USE DATABASE secondDb");
            b.sql("CREATE TABLE items (id INT)");
            assertFalse(b.sql("SELECT * FROM items").contains("98765"));
            a.query("USE DATABASE secondDb", false);
            a.sql("COMMIT");
            b.sql("USE DATABASE firstdb");
            assertTrue(b.sql("SELECT * FROM items").contains("98765"));
            a.sql("BEGIN");
            a.sql("INSERT INTO items (id) VALUES (12345)");
            server.close();
        }
        try (var server = new YekdbServer(0, data); var c = new Peer(server)) {
            c.sql("USE DATABASE firstdb");
            String rows = c.sql("SELECT * FROM items");
            assertTrue(rows.contains("98765"));
            assertFalse(rows.contains("12345"));
        }
    }
}
