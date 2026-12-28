package com.yekdb.server;

import com.yekdb.client.YekdbClient;
import com.yekdb.cli.command.*;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class OperationsTest {
    @Test void boundedRedactedLog() {
        var ops = new Operations(1);
        ops.record(1, "SELECT", 1, true);
        assertTrue(ops.show("SHOW SLOW QUERIES", List.of(), null).getRows().isEmpty());
        for (int i = 0; i < 110; i++) ops.record(i, "CREATE USER a IDENTIFIED BY 'secret'", 2_000_000, true);
        var rows = ops.show("SHOW SLOW QUERIES", List.of(), null).getRows();
        assertEquals(100, rows.size());
        assertEquals("10", rows.getFirst().getValue(1));
        assertEquals("CREATE", rows.getFirst().getValue(2));
        assertEquals(TerminalCommandType.BUFFERS, new TerminalCommandParser().parse("\\buffers").getType());
    }

    @Test void snapshots(@TempDir Path root) throws Exception {
        try (var server = new YekdbServer(0, root, "secret");
             var a = new YekdbClient("127.0.0.1", server.port(), "admin", "secret");
             var b = new YekdbClient("127.0.0.1", server.port(), "admin", "secret")) {
            a.execute("CREATE DATABASE demo");
            a.execute("USE DATABASE demo");
            a.execute("CREATE TABLE items (id INT)");
            a.execute("INSERT INTO items (id) VALUES (12)");
            a.execute("CHECKPOINT");
            assertFalse(a.execute("SHOW CHECKPOINTS").rows().isEmpty());
            assertFalse(a.execute("SHOW WAL").rows().isEmpty());
            a.execute("BEGIN");
            assertEquals(2, b.execute("SHOW SESSIONS").rows().size());
            assertEquals(1, b.execute("SHOW TRANSACTIONS").rows().size());
            for (String key : List.of("HEALTH", "LOCKS", "DEADLOCKS", "BUFFER POOL", "SLOW QUERIES"))
                assertFalse(b.execute("SHOW " + key).summary().columns().isEmpty());
            a.execute("ROLLBACK");
            assertTrue(b.execute("SHOW TRANSACTIONS").rows().isEmpty());
            a.execute("CREATE USER analyst IDENTIFIED BY 'password'");
            try (var guest = new YekdbClient("127.0.0.1", server.port(), "analyst", "password")) {
                assertEquals(4250, assertThrows(YekdbClient.ServerError.class, () -> guest.execute("SHOW HEALTH")).code());
                assertEquals(4250, assertThrows(YekdbClient.ServerError.class,
                        () -> guest.execute("BACKUP DATABASE demo TO 'copy'")).code());
            }
        }
    }
}
