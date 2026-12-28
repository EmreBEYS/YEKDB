# YEKDB JDBC (Java 21)

From the repository root run `mvn install` and `mvn -f yekdb-jdbc/pom.xml verify`.
Add the bundled yekdb-jdbc JAR from yekdb-jdbc/target to the application classpath.
DriverManager discovers the driver automatically. The default port is 7417.
Omit /demo to connect before creating a database.

```java
try (var c = DriverManager.getConnection("jdbc:yekdb://127.0.0.1:7417/demo",
        System.getenv("YEKDB_USER"), System.getenv("YEKDB_PASSWORD"));
     var q = c.prepareStatement("SELECT * FROM items WHERE id = ?")) {
    q.setInt(1, 42);
    try (var rows = q.executeQuery()) {
        while (rows.next()) System.out.println(rows.getString("label"));
    }
}
```

```java
try (var c = DriverManager.getConnection("jdbc:yekdb://127.0.0.1/demo",
        System.getenv("YEKDB_USER"), System.getenv("YEKDB_PASSWORD"))) {
    c.setAutoCommit(false);
    try (var s = c.createStatement()) {
        s.executeUpdate("INSERT INTO items (id, label) VALUES (42, 'demo')");
        c.commit();
    } catch (SQLException failure) {
        c.rollback();
        throw failure;
    }
}
```

This is a JDBC subset. Results are buffered, forward-only and read-only.
getObject returns nullable wire text. Use typed getters for conversion.
Parameters are rendered on the client using YEKDB string escaping.
Use JDBC methods for transaction control. Batches, generated keys and savepoints
are unsupported.
