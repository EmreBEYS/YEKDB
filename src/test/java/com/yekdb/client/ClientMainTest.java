package com.yekdb.client;

import com.yekdb.server.YekdbServer;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ClientMainTest {
    @Test void aliasesPreserveSql() {
        assertEquals("SHOW HEALTH", ClientMain.expand("\\health"));
        assertEquals("SELECT 'ABC'", ClientMain.expand("SELECT 'ABC'"));
    }

    @Test void redirectedClient(@TempDir Path root) throws Exception {
        String secret = UUID.randomUUID().toString();
        try (var server = new YekdbServer(0, root, secret)) {
            var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                    ClientMain.class.getName(), Integer.toString(server.port())).redirectErrorStream(true);
            builder.environment().put("YEKDB_USER", "admin");
            builder.environment().put("YEKDB_PASSWORD", secret);
            var child = builder.start();
            try {
                try (var input = new PrintWriter(child.getOutputStream())) {
                    input.println("\\health");
                    input.println("\\sessions");
                    input.println("\\q");
                }
                assertTrue(child.waitFor(30, TimeUnit.SECONDS));
                String output = new String(child.getInputStream().readAllBytes());
                assertEquals(0, child.exitValue(), output);
                assertTrue(output.contains("hit_ratio") && output.contains("admin"), output);
                assertFalse(output.contains(secret));
            } finally { child.destroyForcibly(); }
        }
    }
}
