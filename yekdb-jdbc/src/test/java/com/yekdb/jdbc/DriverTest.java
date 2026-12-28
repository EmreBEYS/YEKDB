package com.yekdb.jdbc;

import com.yekdb.server.YekdbServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.sql.*;
import static org.junit.jupiter.api.Assertions.*;

class DriverTest {
    @Test void roundTrip(@TempDir Path data) throws Exception {
        try (var server = new YekdbServer(0, data)) {
            String url = "jdbc:yekdb://127.0.0.1:" + server.port();
            try (var init = DriverManager.getConnection(url)) {
                init.createStatement().execute("CREATE DATABASE demo");
            }
            try (var c = DriverManager.getConnection(url + "/demo"); var s = c.createStatement()) {
                s.execute("CREATE TABLE items (id INT, label STRING)");
                c.setAutoCommit(false);
                var p = c.prepareStatement("INSERT INTO items (id, label) VALUES (?, ?)");
                assertThrows(SQLException.class, p::executeUpdate);
                p.setInt(1, 1);
                p.setString(2, "O'Brien?");
                assertEquals(1, p.executeUpdate());
                c.commit();
                p.setInt(1, 2);
                p.setNull(2, Types.VARCHAR);
                p.executeUpdate();
                c.rollback();
                c.setAutoCommit(true);
                var r = s.executeQuery("SELECT * FROM items");
                assertTrue(r.next());
                assertEquals(1, r.getInt(1));
                assertEquals("O'Brien?", r.getString("label"));
                assertFalse(r.next());
                s.close();
                assertTrue(r.isClosed());
                assertThrows(SQLException.class, c::commit);
            }
        }
    }
}
