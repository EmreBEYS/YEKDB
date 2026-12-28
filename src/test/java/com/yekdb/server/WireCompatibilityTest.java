package com.yekdb.server;

import com.yekdb.client.YekdbClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.net.Socket;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class WireCompatibilityTest {
    @TempDir Path data;

    @Test void rawV1Conversation() throws Exception {
        try (var server = new YekdbServer(0, data, "test-password");
             var socket = new Socket("127.0.0.1", server.port())) {
            socket.setSoTimeout(5000);
            var in = new DataInputStream(socket.getInputStream());
            var out = new DataOutputStream(socket.getOutputStream());
            out.write(new byte[]{89,69,75,68,0,1});
            assertEquals(7, in.readUnsignedByte());
            out.writeByte(7);
            out.writeInt(5);
            out.writeBytes("admin");
            out.writeInt(13);
            out.writeBytes("test-password");
            assertArrayEquals(new byte[]{1,0,1}, in.readNBytes(3));
            out.writeByte(2);
            out.writeInt(18);
            out.writeBytes("CREATE DATABASE db");
            assertEquals(3, in.readUnsignedByte());
            assertEquals(0, in.readInt());
            assertEquals(5, in.readUnsignedByte());
            assertEquals(0, in.readInt());
            in.skipNBytes(in.readInt());
            out.writeByte(2);
            out.writeInt(8388609);
            assertEquals(6, in.readUnsignedByte());
            assertEquals(1002, in.readInt());
            in.skipNBytes(in.readInt());
            assertEquals(-1, in.read());
        }
    }

    @Test void incompatibleVersion() throws Exception {
        try (var server = new YekdbServer(0, data, "test-password");
             var socket = new Socket("127.0.0.1", server.port())) {
            socket.setSoTimeout(5000);
            socket.getOutputStream().write(new byte[]{89,69,75,68,0,2});
            var in = new DataInputStream(socket.getInputStream());
            assertEquals(6, in.readUnsignedByte());
            assertEquals(1001, in.readInt());
            in.skipNBytes(in.readInt());
            assertEquals(-1, in.read());
        }
    }

    @Test void metadataUnicodeNullAndBatches() throws Exception {
        try (var server = new YekdbServer(0, data, "test-password");
             var client = new YekdbClient("127.0.0.1", server.port(), "admin", "test-password")) {
            client.execute("CREATE DATABASE demo");
            client.execute("USE DATABASE demo");
            client.execute("CREATE TABLE items (id INT, label STRING)");
            assertEquals(2001, assertThrows(YekdbClient.ServerError.class,
                    () -> client.execute("SELECT * FROM missing")).code());
            var empty = client.execute("SELECT * FROM items");
            assertEquals(List.of(new YekdbClient.Column("id", "INT"),
                    new YekdbClient.Column("label", "STRING")), empty.summary().columns());
            assertTrue(empty.rows().isEmpty());
            for (int i = 0; i < 257; i++) {
                String label = i == 0 ? "NULL" : "'İzmir 🚀'";
                assertEquals(1, client.execute("INSERT INTO items (id, label) VALUES (" +
                        i + ", " + label + ")").summary().affectedRows());
            }
            var sizes = new ArrayList<Integer>();
            var ids = new HashSet<String>();
            var summary = client.stream("SELECT * FROM items", batch -> {
                sizes.add(batch.size());
                for (var row : batch) {
                    assertTrue(ids.add(row.get(0)));
                    assertEquals(row.get(0).equals("0") ? null : "İzmir 🚀", row.get(1));
                }
            });
            assertEquals(List.of(128, 128, 1), sizes);
            assertEquals(257, ids.size());
            assertEquals(empty.summary().columns(), summary.columns());
        }
    }
}
