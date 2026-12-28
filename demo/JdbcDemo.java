import java.sql.*;
import java.util.UUID;

/** Run on a fresh demo server with admin credentials. No existing data is overwritten. */
public class JdbcDemo {
    public static void main(String[] args) throws Exception {
        int port = args.length == 0 ? 7417 : Integer.parseInt(args[0]);
        String db = "demo" + UUID.randomUUID().toString().replace("-", "");
        try (var c = DriverManager.getConnection("jdbc:yekdb://127.0.0.1:" + port,
                System.getenv("YEKDB_USER"), System.getenv("YEKDB_PASSWORD"));
             var s = c.createStatement()) {
            s.execute("CREATE DATABASE " + db);
            s.execute("USE DATABASE " + db);
            s.execute("CREATE TABLE items (id INT, label STRING)");
            c.setAutoCommit(false);
            try (var insert = c.prepareStatement("INSERT INTO items (id, label) VALUES (?, ?)")) {
                insert.setInt(1, 42);
                insert.setString(2, "YEKDB V2");
                insert.executeUpdate();
                c.commit();
                insert.setInt(1, 99);
                insert.executeUpdate();
                c.rollback();
            }
            c.setAutoCommit(true);
            try (var rows = s.executeQuery("SELECT * FROM items")) {
                if (!rows.next() || rows.getInt(1) != 42 || !"YEKDB V2".equals(rows.getString(2)) || rows.next())
                    throw new AssertionError("Unexpected committed rows");
            }
            s.execute("BACKUP DATABASE " + db + " TO '" + db + "'");
            System.out.println("JDBC OK " + db + " row=42 backup=" + db);
        }
    }
}
