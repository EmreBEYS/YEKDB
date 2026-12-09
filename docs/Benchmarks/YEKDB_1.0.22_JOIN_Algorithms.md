# YEKDB 1.0.22 JOIN Algorithm Benchmark

Measured on 2026-12-09 (Europe/Istanbul) with Temurin Java 21.0.11 on the release verification host.
`JoinAlgorithmBenchmarkTest` joins 500 distinct integer keys against 500 matching keys, discards one
warm-up run and reports the median of seven measured iterations.

| Algorithm | Median | Output rows |
| --- | ---: | ---: |
| Nested loop | 50.833 ms | 500 |
| Index nested loop | 0.631 ms | 500 |
| Hash JOIN | 0.541 ms | 500 |

For this equality workload, hash JOIN was about 94 times faster than nested loop and index nested
loop was about 81 times faster. These numbers are host- and JVM-specific smoke measurements, not a
cross-machine performance guarantee. Correctness assertions run together with the timing loop.
