import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Run with Java 21 from the repository root after both Maven builds. */
public class PackageSmoke {
    private static final String JAVA = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    private static final String PASSWORD = UUID.randomUUID().toString();

    private static void run(Path root, String sql, String expected, String... args) throws Exception {
        var command = new ArrayList<String>();
        command.add(JAVA);
        command.addAll(List.of(args));
        Path output = Files.createTempFile(root, "client", ".log");
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().put("YEKDB_USER", "admin");
        builder.environment().put("YEKDB_PASSWORD", PASSWORD);
        var child = builder.start();
        try {
            try (var input = new PrintWriter(child.getOutputStream())) { input.print(sql); }
            if (!child.waitFor(60, TimeUnit.SECONDS)) throw new AssertionError("Client timed out");
            String text = Files.readString(output);
            if (child.exitValue() != 0 || !text.contains(expected)) throw new AssertionError(text);
            System.out.print(text);
        } finally { child.destroyForcibly(); }
    }

    public static void main(String[] args) throws Exception {
        var pom = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(Path.of("pom.xml").toFile());
        String version = javax.xml.xpath.XPathFactory.newInstance().newXPath()
                .evaluate("/project/version", pom).strip();
        if (!version.matches("[0-9]+[.][0-9]+[.][0-9]+")) throw new IllegalArgumentException("Invalid Maven version");
        Path root = Files.createTempDirectory(Path.of("target"), "smoke");
        Path log = root.resolve("server.log");
        var builder = new ProcessBuilder(JAVA, "-jar", "target/yekdb-server-" + version + ".jar",
                "--port", "0", "--data", root.resolve("data").toString())
                .redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().put("YEKDB_ADMIN_PASSWORD", PASSWORD);
        var server = builder.start();
        try {
            String port = null;
            for (int i=0; i<300 && server.isAlive(); i++) {
                String text = Files.readString(log);
                var match = java.util.regex.Pattern.compile("127\\.0\\.0\\.1:(\\d+) ").matcher(text);
                if (match.find()) { port = match.group(1); break; }
                Thread.sleep(100);
            }
            if (port == null) throw new AssertionError(Files.readString(log));
            run(root, "\\health\n\\sessions\n\\q\n", "hit_ratio", "-jar", "target/yekdb-client-" + version + ".jar", port);
            run(root, "", "JDBC OK", "-cp", "yekdb-jdbc/target/yekdb-jdbc-" + version + ".jar", "demo/JdbcDemo.java", port);
            run(root, """
                    CREATE DATABASE original
                    USE DATABASE original
                    CREATE TABLE items (id INT)
                    INSERT INTO items (id) VALUES (98765)
                    BACKUP DATABASE original TO 'safe'
                    CREATE DATABASE scratch
                    USE DATABASE scratch
                    DROP DATABASE original
                    RESTORE DATABASE original FROM 'safe'
                    USE DATABASE original
                    SELECT * FROM items
                    """, "\n98765", "-jar", "target/yekdb-client-" + version + ".jar", port);
        } finally {
            server.destroy();
            if (!server.waitFor(10, TimeUnit.SECONDS)) server.destroyForcibly();
        }
    }
}
