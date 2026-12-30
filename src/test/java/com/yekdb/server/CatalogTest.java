package com.yekdb.server;

import com.yekdb.client.YekdbClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.List;
import static com.yekdb.wire.Wire.*;
import static org.junit.jupiter.api.Assertions.*;

class CatalogTest {
    @TempDir Path data;

    @Test void discoveryTracksPermissionsAndTransactions() throws Exception {
        try (var server = new YekdbServer(0, data, "test");
             var admin = new YekdbClient("127.0.0.1",server.port(),"admin","test")) {
            assertTrue(admin.execute("SHOW CATALOG").rows().isEmpty());
            assertThrows(YekdbClient.ServerError.class, () -> admin.execute("SHOW TABLES"));
            admin.execute("CREATE DATABASE internaldb");
            admin.execute("CREATE DATABASE demo");
            admin.execute("USE DATABASE demo");
            admin.execute("CREATE TABLE items (id INT, title STRING)");
            admin.execute("CREATE TABLE hidden (id INT)");
            assertEquals(List.of(List.of("demo"),List.of("internaldb")),admin.execute("show  databases ;").rows());
            admin.execute("CREATE USER alice IDENTIFIED BY 'test'");
            admin.execute("CREATE ROLE readers");
            admin.execute("GRANT readers TO alice");
            try (var alice = new YekdbClient("127.0.0.1",server.port(),"alice","test")) {
                assertTrue(alice.execute("SHOW DATABASES").rows().isEmpty());
                admin.execute("GRANT CONNECT ON DATABASE demo TO readers");
                assertEquals(List.of(List.of("demo")),alice.execute("SHOW DATABASES").rows());
                alice.execute("USE DATABASE demo");
                assertTrue(alice.execute("SHOW TABLES").rows().isEmpty());
                admin.execute("GRANT SELECT ON TABLE demo.items TO readers");
                assertEquals(List.of(List.of("items")),alice.execute("SHOW TABLES;").rows());
                assertEquals(List.of(
                    List.of("DATABASE","demo","","","","true","false"),
                    List.of("TABLE","demo","items","","","",""),
                    List.of("COLUMN","demo","items","id","INT","",""),
                    List.of("COLUMN","demo","items","title","STRING","","")
                ),alice.execute("SHOW CATALOG").rows());
                admin.execute("BEGIN");
                assertEquals(BUSY,assertThrows(YekdbClient.ServerError.class,()->alice.execute("SHOW CATALOG")).code());
                assertEquals("true",admin.execute("SHOW CATALOG").rows().getFirst().get(6));
                admin.execute("ROLLBACK");
                admin.execute("REVOKE SELECT ON TABLE demo.items FROM readers");
                assertTrue(alice.execute("SHOW TABLES").rows().isEmpty());
                admin.execute("GRANT INSERT ON DATABASE demo TO alice");
                assertEquals(2,alice.execute("SHOW TABLES").rows().size());
                admin.execute("REVOKE CONNECT ON DATABASE demo FROM readers");
                assertTrue(alice.execute("SHOW CATALOG").rows().isEmpty());
                assertEquals(DENIED,assertThrows(YekdbClient.ServerError.class,()->alice.execute("SHOW TABLES")).code());
            }
        }
    }
}
