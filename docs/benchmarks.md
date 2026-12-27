# Benchmark UUIDv7 generation

Use the Java Microbenchmark Harness (JMH) to compare the output paths you use in your
application. The [local measurements](#local-measurements) compare the 1.3.0 implementation
with a development build of 1.4.0. The [September 2026 archive](benchmarks-2026-09.md) covers an
older run with different settings and comparison libraries.

## Build and select benchmarks

Run these commands from the repository root with Maven and JDK 17 or later.
The virtual-thread suite requires Java 21+. The benchmark profile builds a separate
executable JAR with the comparison libraries.

```sh
mvn -B -ntp -Pbenchmarks -DskipTests package
java -jar target/benchmarks.jar -l
```

The list should include `UUIDv7Benchmark.optimizedFast` and
`UUIDv7VirtualThreadBenchmark.secureMonotonic`. Use the following commands in a POSIX
shell. Each writes a JSON report under `target/`. Preserve previous reports before
repeating a run.

### Compare platform thread counts

```sh
for threads in 1 8 max; do
  java -jar target/benchmarks.jar \
    'UUIDv7Benchmark[.](optimizedFast|optimizedSecure|secureUnordered)$' \
    -t "$threads" -f 3 -wi 3 -w 500ms -i 4 -r 500ms -prof gc \
    -rf json -rff "target/platform-$threads.json"
done
```

The score is aggregate UUIDs per second. `max` uses the available processor count
seen by the JVM. To test [clock caching](api.md#cached-clock), add
`-jvmArgsAppend "-Dio.github.robsonkades.uuidv7.cachedClock=true"` and compare timestamp
freshness separately.

### Compare writes to a reusable ASCII buffer

```sh
java -jar target/benchmarks.jar \
  'UUIDv7Benchmark[.](fastAscii|fastAsciiViaString)$' \
  -bm avgt -tu ns -t 1 -f 3 -wi 3 -w 400ms -i 4 -r 400ms -prof gc \
  -rf json -rff target/ascii.json
```

This reports average nanoseconds per operation. For binary writes, substitute
`'UUIDv7Benchmark[.](fillOne|fastViaUuid|monotonicBytes|monotonicViaUuid|unorderedBytes|unorderedViaUuid)$'`.
For `optimizedFillLongBatch` and `optimizedFillByteBatch`, JMH already normalizes by
256 IDs per invocation. Those numbers describe amortized batch costs.

### Measure short-lived virtual threads

```sh
java -jar target/benchmarks.jar \
  'UUIDv7VirtualThreadBenchmark[.](secureMonotonic|secureUnordered)$' \
  -p idsPerTask=1000 -t 1 -f 3 -wi 3 -w 500ms -i 4 -r 500ms -prof gc \
  -rf json -rff target/virtual.json
```

One JMH worker submits and joins 64 tasks per invocation. JMH reports **tasks/s**.
Multiply by `idsPerTask` to get UUIDs/s. Allocation includes task submission, scheduling,
checksum collection and joining. Use `-p idsPerTask=1,10,1000` to vary the work per task.

## Local measurements

The baseline is `v1.3.0` (`d2aa315`). The 1.4.0 development build (Source) includes packed secure increments,
refills outside the virtual-thread stripe lock and direct output methods. Both used
Windows, an Intel Core i7-13700K with 24 logical processors, Temurin 25.0.4.1+1-LTS,
`-Xms1g -Xmx1g`, the default system clock and JMH 1.37. The runs used the settings above.
The ± values are the half-widths of JMH's 99.9% confidence intervals. Allocations come
from `gc.alloc.rate.norm`.

### UUID objects on platform threads

Throughput is in **millions of UUIDs per second**. The last column gives bytes per UUID
for the baseline and source builds. Fast, monotonic and unordered correspond to
`optimizedFast`, `optimizedSecure` and `secureUnordered`.

| Threads | Mode      |           1.3.0 |         Source | B/UUID, 1.3.0 → source |
|--------:|-----------|----------------:|---------------:|-----------------------:|
|       1 | Fast      |  112.33 ± 11.61 |  128.04 ± 4.75 |          32.00 → 32.00 |
|       1 | Monotonic |    65.11 ± 4.55 |   78.50 ± 0.63 |          32.78 → 32.49 |
|       1 | Unordered |    14.82 ± 3.15 |   24.59 ± 0.69 |          38.25 → 35.92 |
|       8 | Fast      |  482.39 ± 95.71 | 528.75 ± 75.36 |          32.00 → 32.00 |
|       8 | Monotonic |   268.19 ± 7.13 | 374.47 ± 38.51 |          32.94 → 32.59 |
|       8 | Unordered |    86.59 ± 8.62 |  129.65 ± 7.25 |          39.50 → 36.71 |
|      24 | Fast      | 791.22 ± 238.22 | 642.20 ± 63.41 |          32.00 → 32.00 |
|      24 | Monotonic |  356.76 ± 47.17 | 450.13 ± 31.17 |          32.97 → 32.59 |
|      24 | Unordered |   100.58 ± 6.09 | 153.81 ± 13.19 |          39.50 → 36.71 |

Both secure paths showed higher throughput in these runs. **Fast generation at 24
threads may have regressed.** The intervals overlap. Four additional single-fork
runs per build without the profiler averaged 514.42 and 469.71 million UUIDs/s,
respectively, with wide variation between runs.

### ASCII output on one platform thread

| Source path                                    |  Average ns/op |   B/op |
|------------------------------------------------|---------------:|-------:|
| `randomUUIDAscii` into a reused array          | 17.086 ± 0.585 |     ≈0 |
| `randomUUIDString`, US-ASCII encoding and copy | 34.814 ± 1.480 | 112.00 |

Both paths produce 36 bytes in the same kind of destination. The second measurement
includes `String.getBytes` and `System.arraycopy`.

### Virtual threads with 1,000 UUIDs per task

| Mode             | 1.3.0, million UUIDs/s | Source, million UUIDs/s | B/task, 1.3.0 → source |
|------------------|-----------------------:|------------------------:|-----------------------:|
| Secure monotonic |          176.45 ± 9.39 |          181.97 ± 24.91 |    1,457.60 → 1,173.66 |
| Secure unordered |         101.36 ± 52.08 |           104.41 ± 3.60 |    8,019.52 → 5,224.53 |

Allocation per task fell in both workloads. The overlapping throughput intervals leave
the size and direction of any throughput change uncertain. Repeat the comparison on
the deployment JVM and CPU with the same clock, provider and task size.
