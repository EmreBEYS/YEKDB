package com.yekdb.server;

import com.yekdb.client.YekdbClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PhysicalBackupTest {
    @TempDir Path root;

    @Test void fixedGrammar() {
        assertNull(PhysicalBackup.parse("BACKUP DATABASE demo TO '../escape'"));
        assertThrows(IllegalArgumentException.class, () -> PhysicalBackup.parse("RESTORE DATABASE demo TO 'copy'"));
        assertTrue(PhysicalBackup.parse("restore database demo from 'copy';").restore());
    }

    @Test void restoreAndRejectCorruption() throws Exception {
        try (var server = new YekdbServer(0, root, "test-password");
             var c = new YekdbClient("127.0.0.1", server.port(), "admin", "test-password")) {
            c.execute("CREATE DATABASE demo");
            c.execute("USE DATABASE demo");
            c.execute("CREATE TABLE items (id INT)");
            c.execute("INSERT INTO items (id) VALUES (42)");
            c.execute("CREATE INDEX idx_items ON items (id)");
            c.execute("BEGIN");
            assertThrows(YekdbClient.ServerError.class, () -> c.execute("BACKUP DATABASE demo TO 'copy'"));
            c.execute("ROLLBACK");
            c.execute("BACKUP DATABASE demo TO 'copy'");
            assertThrows(YekdbClient.ServerError.class, () -> c.execute("BACKUP DATABASE demo TO 'copy'"));
            c.execute("CREATE DATABASE scratch");
            c.execute("USE DATABASE scratch");
            assertThrows(YekdbClient.ServerError.class, () -> c.execute("RESTORE DATABASE demo FROM 'copy'"));
            c.execute("DROP DATABASE demo");
            Path meta = root.resolve(".backups/copy/files/database.meta");
            byte[] original = Files.readAllBytes(meta);
            Files.writeString(meta, "broken");
            assertThrows(YekdbClient.ServerError.class, () -> c.execute("RESTORE DATABASE demo FROM 'copy'"));
            assertFalse(Files.exists(root.resolve("demo")));
            Files.write(meta, original);
            c.execute("RESTORE DATABASE demo FROM 'copy'");
            c.execute("USE DATABASE demo");
            assertEquals(List.of(List.of("42")), c.execute("SELECT * FROM items WHERE id = 42").rows());
        }
    }
}
