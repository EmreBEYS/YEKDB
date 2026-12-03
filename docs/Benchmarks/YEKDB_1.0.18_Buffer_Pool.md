# YEKDB v1.0.18 Buffer Pool Disk-Access Benchmark

## Workload

`BufferPoolDiskAccessBenchmark` creates 64 physical pages, resets the buffer metrics, and performs
10,000 deterministic reads over an eight-page hot working set. Buffer capacity is eight frames.
The uncached baseline is one physical page read per request.

## Result

Measured on the release verification host on 2026-12-03:

| Metric | Uncached baseline | v1.0.18 buffer pool |
|---|---:|---:|
| Logical reads | 10,000 | 10,000 |
| Physical page reads | 10,000 | 8 |
| Cache hits | 0 | 9,992 |
| Cache misses | 10,000 | 8 |
| Hit ratio | 0% | 99.92% |
| Physical-read reduction | — | 99.92% |

The measured buffered loop completed in 14.856 ms. Timing is informational and host-dependent;
the physical I/O counters are the primary comparison.

## Reproduction

Run the core test compilation, then execute
`com.yekdb.storage.buffer.BufferPoolDiskAccessBenchmark` with `target/test-classes` and
`target/classes` on the classpath.
