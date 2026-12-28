import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import com.yekdb.query.executor.QueryExecutor;
import java.nio.file.*;
import java.util.*;

/** Compile this same source against each release. Use an empty working directory. */
public class Compare {
    static void check(QueryExecutor q, String sql, int rows) {
        var result = q.execute(sql);
        if (!result.isSuccess() || result.getRows().size() != rows)
            throw new AssertionError(sql + " " + result);
    }

    static double time(Runnable block, int n) {
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) block.run();
        return (System.nanoTime() - start) / 1e6 / n;
    }

    static double[] run(Path root) throws Exception {
        var manager = new DatabaseManager(root);
        try (var q = new QueryExecutor(manager, new StorageQueryDataSource(manager))) {
            check(q,"CREATE DATABASE bench",0);
            check(q,"USE DATABASE bench",0);
            check(q,"CREATE TABLE items (id INT)",0);
            check(q,"CREATE TABLE refs (id INT)",0);
            for (int i=0; i<8; i++) check(q,"INSERT INTO refs (id) VALUES ("+i+")",0);
            double insert = time(() -> {
                check(q,"BEGIN",0);
                for (int i=0; i<100; i++) check(q,"INSERT INTO items (id) VALUES ("+i+")",0);
                check(q,"COMMIT",0);
            },1);
            check(q,"CREATE INDEX idx_items ON items (id)",0);
            double point = time(() -> check(q,"SELECT * FROM items WHERE id = 42",1),30);
            double range = time(() -> check(q,"SELECT * FROM items WHERE id BETWEEN 20 AND 39",20),20);
            double join = time(() -> check(q,"SELECT items.id FROM items INNER JOIN refs ON items.id = refs.id",8),10);
            return new double[]{insert,point,range,join};
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createDirectories(Path.of(args[0]));
        int rounds = Integer.parseInt(args[1]);
        if (rounds < 1 || rounds % 2 == 0) throw new IllegalArgumentException("Use an odd round count");
        run(Files.createTempDirectory(root,"warmup"));
        double[][] samples = new double[4][rounds];
        for (int i=0; i<rounds; i++) {
            double[] values = run(Files.createTempDirectory(root,"run"));
            for (int k=0; k<4; k++) samples[k][i] = values[k];
            System.out.println("sample_ms=" + Arrays.toString(values));
        }
        for (double[] values : samples) {
            Arrays.sort(values);
            System.out.printf(Locale.ROOT,"%.4f ", values[rounds/2]);
        }
        System.out.println();
    }
}
