# Benchmark archive for September 5, 2026

This record preserves the original README measurements at commit `081abb1`. The runs
predate the current entropy packing, virtual-thread refill and direct output changes.
Use the [benchmark guide](benchmarks.md) for the current source and reproduction commands.

## Environment

| Setting              | Value                                                                                     |
|----------------------|-------------------------------------------------------------------------------------------|
| Processor            | Intel Core i7-13700K, 16 cores and 24 logical processors                                  |
| OS                   | Windows 11 Pro 10.0.26200                                                                 |
| JVM                  | Temurin OpenJDK 25.0.4.1+1-LTS, `-Xms1g -Xmx1g`                                           |
| Clock                | System clock, caching disabled                                                            |
| JMH                  | Two forks, five 1 s warmup and five 1 s measurement iterations, `-prof gc`                |
| Comparison libraries | `com.github.f4b6a3:uuid-creator:6.1.1` and `com.fasterxml.uuid:java-uuid-generator:5.2.0` |

The ± values are the half-widths of the 99.9% confidence intervals reported by JMH.
In throughput columns, K, M and B mean thousand, million and billion. In allocation
columns, B means bytes.

## Single-thread throughput

| Implementation                |                Throughput | Amortized cost |     Allocation |
|-------------------------------|--------------------------:|---------------:|---------------:|
| `optimizedFillLongBatch`      |   4.449 B ± 29.8 M UUID/s |  0.225 ns/UUID |      ≈0 B/UUID |
| `optimizedFillByteBatch`      |   4.030 B ± 33.4 M UUID/s |  0.248 ns/UUID |      ≈0 B/UUID |
| `optimizedFast`               |    260.1 M ± 3.9 M UUID/s |   3.84 ns/UUID |   32.00 B/UUID |
| `optimizedGeneratorInstance`  |    257.6 M ± 2.9 M UUID/s |   3.88 ns/UUID |   32.00 B/UUID |
| `legacyThreadLocalRandom`     |  172.7 M ± 117.3 M UUID/s |   5.79 ns/UUID |   32.00 B/UUID |
| `optimizedFastString`         | 123.7 M ± 1.1 M strings/s | 8.08 ns/string | 80.00 B/string |
| `fastUuidToString`            | 123.6 M ± 2.2 M strings/s | 8.09 ns/string | 80.00 B/string |
| `optimizedSecure`             |    118.4 M ± 6.0 M UUID/s |   8.45 ns/UUID |   32.78 B/UUID |
| `jugEpoch`                    |     74.5 M ± 0.7 M UUID/s |  13.42 ns/UUID |   32.00 B/UUID |
| `uuidCreatorFast`             |     34.5 M ± 1.1 M UUID/s |  29.02 ns/UUID |   80.00 B/UUID |
| `secureUnordered`             |     27.3 M ± 0.4 M UUID/s |  36.59 ns/UUID |   38.25 B/UUID |
| `naiveSecureRandomByteBuffer` |    4.06 M ± 0.10 M UUID/s |  246.6 ns/UUID |  240.00 B/UUID |
| `uuidCreator`                 |    3.70 M ± 0.07 M UUID/s |  270.6 ns/UUID |  293.65 B/UUID |

The two `fill` benchmarks reuse arrays for 256 IDs per invocation. Their costs are
averages per ID across a batch. JMH reported normalized allocation near its displayed
resolution. The two string paths used the JDK formatter.

`optimizedSecure` measures the monotonic alias. `secureUnordered` draws a fresh random
payload on every call. `legacyThreadLocalRandom` has no rollback handling or monotonic
sequence. `naiveSecureRandomByteBuffer` combines `SecureRandom`, a 16-byte array and
`ByteBuffer`. `jugEpoch` uses Java UUID Generator. The `uuidCreator` methods use UUID Creator.

## Aggregate throughput with eight threads

| Implementation             |    Aggregate throughput | vs single-thread |   Allocation |
|----------------------------|------------------------:|-----------------:|-------------:|
| `contendedOptimizedFast`   | 1.018 B ± 31.5 M UUID/s |            3.91x | 32.00 B/UUID |
| `contendedUuidCreatorFast` |   25.0 M ± 1.6 M UUID/s |            0.73x | 96.29 B/UUID |
| `contendedJugEpoch`        |    9.8 M ± 4.5 M UUID/s |            0.13x | 32.28 B/UUID |

The scaling ratios compare each method with its single-thread result on this hybrid CPU.
These measurements do not isolate the causes of contention.

## Single-thread sample latency

| Implementation                |     Mean |    p99 |   p99.9 |   p99.99 |     Max |
|-------------------------------|---------:|-------:|--------:|---------:|--------:|
| `optimizedFast`               |  29.2 ns | 100 ns |  200 ns |  12.3 µs |  138 µs |
| `uuidCreatorFast`             |  60.3 ns | 100 ns |  1.0 µs |  27.4 µs |  283 µs |
| `jugEpoch`                    | 163.2 ns | 100 ns |  500 ns |  29.5 µs | 34.5 ms |
| `naiveSecureRandomByteBuffer` | 569.6 ns | 500 ns | 49.7 µs | 225.7 µs | 2.25 ms |

The timer had limited resolution at or below 100 ns on this run. The maxima include JVM
and OS effects. No scheduler, safepoint or flight recording data was collected to
attribute individual outliers.

## Short-lived virtual threads

Each invocation submits and joins 64 tasks. The JMH score counts tasks per second.
Derived throughput multiplies that score by IDs per task. Allocation includes futures,
task infrastructure, result collection and the destination array for batch generation.

| API               | IDs/task |           Tasks/s | Derived UUID/s | Allocation/task |
|-------------------|---------:|------------------:|---------------:|----------------:|
| `fast`            |        1 | 1.711 M ± 0.070 M |        1.711 M |         429.2 B |
| `fast`            |       10 | 1.696 M ± 0.040 M |         17.0 M |         430.6 B |
| `fast`            |    1,000 |  344.1 K ± 29.2 K |        344.1 M |       1,000.5 B |
| `fillByte`        |        1 | 1.737 M ± 0.061 M |        1.737 M |         461.1 B |
| `fillByte`        |       10 | 1.691 M ± 0.036 M |         16.9 M |         605.1 B |
| `fillByte`        |    1,000 | 1.414 M ± 0.095 M |        1.414 B |      16,445.6 B |
| `fillLong`        |        1 | 1.623 M ± 0.049 M |        1.623 M |         461.2 B |
| `fillLong`        |       10 | 1.626 M ± 0.041 M |         16.3 M |         605.3 B |
| `fillLong`        |    1,000 | 1.324 M ± 0.013 M |        1.324 B |      16,445.5 B |
| `secureMonotonic` |        1 | 1.618 M ± 0.025 M |        1.618 M |         430.7 B |
| `secureMonotonic` |       10 | 1.579 M ± 0.064 M |         15.8 M |         440.7 B |
| `secureMonotonic` |    1,000 |   320.7 K ± 7.4 K |        320.7 M |       1,576.5 B |
| `secureUnordered` |        1 | 1.618 M ± 0.022 M |        1.618 M |         436.4 B |
| `secureUnordered` |       10 | 1.519 M ± 0.016 M |         15.2 M |         516.0 B |
| `secureUnordered` |    1,000 |  157.2 K ± 20.6 K |        157.2 M |       8,141.1 B |

At 1,000 IDs per task, each batch includes a 16,000-byte payload in the destination array.

## Focused comparisons

The batch runs compared `db6c80d` with `081abb1` on the same machine, with two forks,
three warmup iterations, three measurement iterations and `-prof gc`. A separate run
with five iterations of each kind showed the same direction. The formatter comparison
measured replacement of the earlier manual string formatter.

| Change                                  |                     Before |                      After |                       Observed ratio |
|-----------------------------------------|---------------------------:|---------------------------:|-------------------------------------:|
| `fill(byte[])`, 256 UUIDs               |             1.122 B UUID/s |             2.461 B UUID/s |                                2.19x |
| `fill(long[])`, 256 UUIDs               |             1.471 B UUID/s |             2.728 B UUID/s |                                1.86x |
| Manual string formatter → JDK formatter | 49.5 M strings/s, 136 B/op | 122.5 M strings/s, 80 B/op | 2.47x throughput, 41% fewer bytes/op |

The processes ran sequentially. CPU placement and other changes between runs may
affect these ratios. They describe this machine and workload only.
