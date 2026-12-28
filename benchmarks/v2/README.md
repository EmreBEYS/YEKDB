# Reproducing the V2 benchmark

Use Java 21 and Maven. Run from the repository root on an idle host, keep the same
heap and storage, and use new directories. Collect the full output for both versions.
The published v1.0.12 tag declares artifact version 1.0.0. Select its classes by
source revision rather than relying on the JAR name.

```sh
git worktree add --detach ../yekdb-baseline v1.0.12
mvn -f ../yekdb-baseline/pom.xml clean verify
mvn clean verify
java -Xms128m -Xmx256m -cp ../yekdb-baseline/target/classes benchmarks/v2/Compare.java target/perf-v1 5
java -Xms128m -Xmx256m -cp target/classes benchmarks/v2/Compare.java target/perf-v2 5
java -Xms128m -Xmx256m -cp target/classes benchmarks/v2/Soak.java 300 target
java -cp "target/classes:target/test-classes" com.yekdb.benchmark.ReleaseGate target
```

On Windows use a semicolon between classpath entries. To run a one-hour soak change
300 to 3600. Keep the database directories for inspection. Each trial uses a fresh
directory. Compare prints individual samples and medians in milliseconds, in order
of 100-row transaction, point, range and join. A warmup iteration is excluded.
The soak checks overlapping transactions on separate databases and performs one
rolled-back insert per ten iterations. A failed read or unexpected error fails the run.

ReleaseGate runs the buffer and forced-halt checks without timing arguments.
For a latency check append eight numbers after target, the four candidate medians
followed by four approved **same-host V2** medians in the same order.
It fails above 125% of any baseline or on invalid measurements. Never compare a
sample to itself for acceptance. Keep timing checks off shared CI machines.
A hit ratio below 99% on this fixed workload or any recovery error fails CI.
See [measurement details](../../docs/Benchmarks/V2.md).
