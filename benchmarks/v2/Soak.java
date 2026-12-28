import com.yekdb.server.YekdbServer;
import com.yekdb.client.YekdbClient;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Two overlapping transactions on independent databases. Every read is checked. */
public class Soak {
    public static void main(String[] args) throws Exception {
        int seconds = Integer.parseInt(args[0]);
        if (seconds < 1) throw new IllegalArgumentException("Positive duration required");
        Path root = Files.createTempDirectory(Path.of(args[1]), "soak");
        String secret = UUID.randomUUID().toString();
        try (var server = new YekdbServer(0, root, secret);
             var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CyclicBarrier(2);
            var futures = new ArrayList<Future<Long>>();
            for (String db : List.of("firstdb", "seconddb")) {
                futures.add(pool.submit(() -> {
                    try (var c = new YekdbClient("127.0.0.1", server.port(), "admin", secret)) {
                        c.execute("CREATE DATABASE " + db);
                        c.execute("USE DATABASE " + db);
                        c.execute("CREATE TABLE items (id INT)");
                        c.execute("INSERT INTO items (id) VALUES (7)");
                        c.execute("BEGIN");
                        start.await(30, TimeUnit.SECONDS);
                        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
                        long n = 0;
                        do {
                            if (n > 0) c.execute("BEGIN");
                            if (!c.execute("SELECT * FROM items").rows().equals(List.of(List.of("7"))))
                                throw new AssertionError("Incorrect committed state");
                            if (n % 10 == 0) {
                                c.execute("INSERT INTO items (id) VALUES (9)");
                                c.execute("ROLLBACK");
                            } else c.execute("COMMIT");
                            n++;
                        } while (System.nanoTime() < end);
                        if (!c.execute("SELECT * FROM items").rows().equals(List.of(List.of("7"))))
                            throw new AssertionError("Rollback failed");
                        System.out.println(db + " transactions=" + n);
                        System.out.println("health=" + c.execute("SHOW HEALTH").rows());
                        return n;
                    }
                }));
            }
            long total = 0;
            for (var job : futures) total += job.get(seconds + 60L, TimeUnit.SECONDS);
            System.out.println("seconds=" + seconds + " transactions=" + total + " tx_per_second=" + total/(double)seconds);
        }
    }
}
