package com.yekdb.client;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** One request per input line. Supports both interactive sessions and redirected scripts. */
public final class ClientMain {
    private ClientMain() {}

    static String expand(String line) {
        return switch (line.strip().toLowerCase(Locale.ROOT)) {
            case "\\health" -> "SHOW HEALTH";
            case "\\sessions" -> "SHOW SESSIONS";
            case "\\transactions" -> "SHOW TRANSACTIONS";
            case "\\locks" -> "SHOW LOCKS";
            case "\\deadlocks" -> "SHOW DEADLOCKS";
            case "\\buffers" -> "SHOW BUFFER POOL";
            case "\\wal" -> "SHOW WAL";
            case "\\checkpoints" -> "SHOW CHECKPOINTS";
            case "\\slow" -> "SHOW SLOW QUERIES";
            default -> line;
        };
    }

    public static void main(String[] args) throws IOException {
        if (args.length > 1 || (args.length == 1 && args[0].equals("--help"))) {
            System.out.println("java -jar yekdb-client-2.0.0.jar [port]  (YEKDB_USER, YEKDB_PASSWORD)");
            return;
        }
        int port = args.length == 0 ? 7417 : Integer.parseInt(args[0]);
        String user = System.getenv("YEKDB_USER");
        String password = System.getenv("YEKDB_PASSWORD");
        var console = System.console();
        if (password == null && console != null) {
            char[] input = console.readPassword("Password: ");
            if (input != null) {
                password = new String(input);
                java.util.Arrays.fill(input, '\0');
            }
        }
        if (user == null || password == null) throw new IOException("Set YEKDB_USER and YEKDB_PASSWORD");
        try (var client = new YekdbClient("127.0.0.1", port, user, password)) {
            var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            while (true) {
                String line = console == null ? reader.readLine() : console.readLine("yekdb> ");
                if (line == null || line.strip().equals("\\q")) break;
                if (line.isBlank()) continue;
                try {
                    var result = client.execute(expand(line));
                    var columns = result.summary().columns();
                    if (!columns.isEmpty())
                        System.out.println(String.join("\t", columns.stream().map(YekdbClient.Column::name).toList()));
                    for (var row : result.rows()) System.out.println(String.join("\t", row));
                    System.out.println(result.summary().message());
                } catch (YekdbClient.ServerError e) {
                    if (console == null) throw e;
                    System.err.println(e.code() + " " + e.getMessage());
                }
            }
        }
    }
}
