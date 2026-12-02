# YEKDB v1.0.17 Checkpoint Recovery Benchmark

Measured on 2026-12-02 (Europe/Istanbul) with Java 21 on the release verification host.

## Method

- Workload: 128 physical updates of the same 4096-byte page.
- Comparison: identical data/WAL workload without a checkpoint versus a full checkpoint immediately
  before shutdown.
- Recovery measurement: wall-clock time around `StorageEngine.initialize()` and the recovery
  manager's analyzed-record count.
- Repetitions: seven per variant, alternating execution order; the median is reported.
- Harness: `CheckpointRecoveryBenchmark` in the test sources.

## Results

| Metric | Before checkpoint | After checkpoint | Reduction |
|---|---:|---:|---:|
| Median WAL records analyzed | 128 | 1 | 99.219% |
| Median recovery initialization | 6.608 ms | 2.281 ms | 65.473% |

The after-checkpoint WAL contains the required checkpoint anchor. These results describe this host
and workload; they are not claimed as general production throughput figures.
