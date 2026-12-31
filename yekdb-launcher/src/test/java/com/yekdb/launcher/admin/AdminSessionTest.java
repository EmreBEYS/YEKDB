package com.yekdb.launcher.admin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AdminSessionTest {
    @Test
    void structureFollowsActiveDatabaseAndSupportsColumnSearch(@TempDir Path folder) throws Exception {
        try (var session = new AdminSession()) {
            session.local(folder);
            session.execute("CREATE DATABASE market;");
            session.execute("USE DATABASE market;");
            session.execute("CREATE TABLE products (id INT, name STRING, price INT);");
            var data = session.catalog();
            assertEquals("market", data.selected());
            var columns = data.tables().get("products");
            assertEquals(List.of("id", "name", "price"), columns.stream().map(ColumnInfo::name).toList());
            assertEquals("INT", columns.getLast().type());
            assertTrue(columns.getLast().matches("ric"));
            assertFalse(columns.getLast().matches("int"));
            session.execute("CREATE DATABASE archive;");
            session.execute("USE DATABASE archive;");
            assertTrue(session.catalog().tables().isEmpty());
        }
    }
}
