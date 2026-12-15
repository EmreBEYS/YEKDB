package com.yekdb.transaction;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import com.yekdb.query.executor.QueryExecutor;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Standalone smoke benchmark: java -cp target/classes;target/test-classes com.yekdb.transaction.SnapshotBenchmark */
public final class SnapshotBenchmark {
    static QueryExecutor session(Path path) {
        var db = new DatabaseManager(path);
        return new QueryExecutor(db, new StorageQueryDataSource(db));
    }
    public static void main(String[] args) throws Exception {
        System.out.println("| Scenario | Operations | TPS | Mean ms | P95 ms | Aborts |");
        System.out.println("|---|---:|---:|---:|---:|---:|");
        snapshotAndVacuum();
        for (String mode : List.of("read-only", "mixed", "different-row", "same-row")) {
            Path path = Files.createTempDirectory("yekdb-bench-");
            try (var setup = session(path)) {
                setup.execute("CREATE DATABASE bench;");
                new TransactionManager().enableMvcc(path.resolve("bench"));
                setup.execute("USE DATABASE bench;");
                setup.execute("CREATE TABLE items (id INT, val INT);");
                for (int i=0;i<4;i++) setup.execute("INSERT INTO items (id, val) VALUES ("+i+", 0);");
                var times = Collections.synchronizedList(new ArrayList<Long>());
                var aborts = new AtomicInteger(); var barrier = new CyclicBarrier(4);
                long start = System.nanoTime();
                try (var pool = Executors.newFixedThreadPool(4)) {
                    List<Future<?>> futures = new ArrayList<>();
                    for (int i=0;i<4;i++) { final int id=i;
                        futures.add(pool.submit(() -> {
                            try (var sql = session(path)) {
                                sql.execute("USE DATABASE bench;"); barrier.await(10,TimeUnit.SECONDS);
                                for(int j=0;j<20;j++) {
                                    long t = System.nanoTime();
                                    try {
                                        sql.execute("BEGIN ISOLATION LEVEL REPEATABLE READ;");
                                        sql.execute("SELECT * FROM items;");
                                        if (!mode.equals("read-only") && (!mode.equals("mixed") || id < 2)) sql.execute("UPDATE items SET val = "+j+" WHERE id = "+(mode.equals("same-row")?0:id)+";");
                                        sql.execute("COMMIT;");
                                    } catch(RuntimeException error) {
                                        if (!String.valueOf(error.getMessage()).contains("conflict") && !String.valueOf(error.getMessage()).contains("lock")) throw error;
                                        aborts.incrementAndGet();
                                        try { sql.execute("ROLLBACK;"); } catch(RuntimeException ignored) { }
                                    }
                                    times.add(System.nanoTime()-t);
                                }
                            } catch(Exception e) { throw new RuntimeException(e); }
                        }));
                    }
                    for(var f:futures) f.get(60,TimeUnit.SECONDS);
                }
                double seconds=(System.nanoTime()-start)/1e9;
                times.sort(Long::compare);
                System.out.printf(Locale.ROOT,"| %s | %d | %.2f | %.3f | %.3f | %d |%n",mode,times.size(),times.size()/seconds,times.stream().mapToLong(Long::longValue).average().orElseThrow()/1e6,times.get((int)Math.ceil(times.size()*.95)-1)/1e6,aborts.get());
            }
        }
    }
    static int versions(Path path) throws Exception {
        var engine = new com.yekdb.storage.StorageEngine(path.resolve("bench/items.data"));
        try {
            engine.initialize();
            var records = new com.yekdb.storage.record.RecordManager(engine.getPageManager(), com.yekdb.storage.record.page.PageType.DATA);
            return records.getVersionChain(0).size();
        } finally { engine.shutdown(); }
    }
    static void snapshotAndVacuum() throws Exception {
        Path path=Files.createTempDirectory("yekdb-horizon-");
        try (var setup=session(path)) { setup.execute("CREATE DATABASE bench;"); }
        var manager=new TransactionManager(); manager.enableMvcc(path.resolve("bench"));
        long create=0, release=0; int peak=0;
        for(int i=0;i<50;i++) {
            long t=System.nanoTime(); manager.begin(); create+=System.nanoTime()-t;
            peak=Math.max(peak,manager.getActiveSnapshots().size());
            t=System.nanoTime();manager.commit();release+=System.nanoTime()-t;
        }
        System.out.printf(Locale.ROOT,"Snapshot create mean %.3f ms; commit/release mean %.3f ms; peak %d; final %d (50 durable transactions)%n",create/50e6,release/50e6,peak,manager.getActiveSnapshots().size());
        try(var writer=session(path);var reader=session(path)) {
            writer.execute("USE DATABASE bench;");
            writer.execute("CREATE TABLE items (id INT, val INT);");writer.execute("INSERT INTO items (id, val) VALUES (1, 0);");
            reader.execute("USE DATABASE bench;");reader.execute("BEGIN ISOLATION LEVEL REPEATABLE READ;");
            long start=System.nanoTime();
            for(int i=1;i<=20;i++) writer.execute("UPDATE items SET val = "+i+" WHERE id = 1;");
            double writeMs=(System.nanoTime()-start)/1e6;
            int before=versions(path);start=System.nanoTime();writer.execute("VACUUM items;");double pinnedMs=(System.nanoTime()-start)/1e6;
            int pinned=versions(path);
            if(!reader.execute("SELECT val FROM items;").getRows().getFirst().getValue(0).equals(0))throw new AssertionError("Pinned value lost");
            reader.execute("COMMIT;");start=System.nanoTime();writer.execute("VACUUM items;");double freeMs=(System.nanoTime()-start)/1e6;
            int after=versions(path);
            System.out.printf(Locale.ROOT,"Long reader: 20 writes %.3f ms; versions %d -> pinned vacuum %d -> released vacuum %d; vacuum pinned %.3f ms, released %.3f ms%n",writeMs,before,pinned,after,pinnedMs,freeMs);
            if(before!=21 || pinned!=21 || after!=1)throw new AssertionError("Unexpected vacuum horizon");
        }
    }}
