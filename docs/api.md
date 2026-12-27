# API reference

This page covers the exported package `io.github.robsonkades.uuidv7` in version 1.4.0.
The tables group methods by sequence and output. **1.3.0** marks signatures already
available in 1.3.0. **1.4.0** marks additions in this release.
All arguments are required. Array writers return `void`.

## UUIDv7

All methods are static and thread-safe. Callers own the output arrays and must prevent
concurrent access to overlapping ranges during a write.

### Fast sequence

These methods advance the calling thread's fast, non-cryptographic sequence. Each nonempty
batch reads the clock once. Values increase in unsigned byte order.

| Method                                    | Result or write                | Availability |
|-------------------------------------------|--------------------------------|--------------|
| `randomUUID()`                            | New `UUID`                     | 1.3.0        |
| `randomUUIDString()`                      | New ID as a canonical `String` | 1.3.0        |
| `randomUUIDAscii(byte[] dst, int offset)` | 36 ASCII bytes                 | 1.4.0        |
| `fill(long[] dst, int offset, int count)` | `2 * count` longs              | 1.3.0        |
| `fill(byte[] dst, int offset, int count)` | `16 * count` bytes             | 1.3.0        |

### Secure entropy

Both modes draw from buffered `SecureRandom` output. The monotonic methods share one
sequence per calling thread, separate from the fast sequence. They use a bounded step
of 1 to 1024. The unordered methods use 74 fresh random payload bits per UUID and leave
the monotonic sequence unchanged.

| Method                                        | Result or write                  | Availability |
|-----------------------------------------------|----------------------------------|--------------|
| `secureMonotonicUUID()`                       | New monotonic `UUID`             | 1.3.0        |
| `secureRandomUUID()`                          | Alias of `secureMonotonicUUID()` | 1.3.0        |
| `secureMonotonicUUID(byte[] dst, int offset)` | New monotonic ID in 16 bytes     | 1.4.0        |
| `secureUnorderedUUID()`                       | New unordered `UUID`             | 1.3.0        |
| `secureUnorderedUUID(byte[] dst, int offset)` | New unordered ID in 16 bytes     | 1.4.0        |

### Existing UUIDs

These methods accept any UUID version. They preserve the supplied bits and leave all
generator state unchanged.

| Method                                          | Write           | Availability |
|-------------------------------------------------|-----------------|--------------|
| `writeBytes(UUID uuid, byte[] dst, int offset)` | 16 binary bytes | 1.4.0        |
| `writeAscii(UUID uuid, byte[] dst, int offset)` | 36 ASCII bytes  | 1.4.0        |

## UUIDv7Generator

The static factory creates a caller-owned fast sequence. Instances are **not thread-safe**.
Each instance orders all of its own outputs independently of the static factories and
other instances. See [one sequence per worker](usage.md#keep-one-sequence-per-worker).

| Method                                    | Result or write                | Availability |
|-------------------------------------------|--------------------------------|--------------|
| `create()` (static)                       | New `UUIDv7Generator`          | 1.3.0        |
| `next()`                                  | New `UUID`                     | 1.3.0        |
| `nextString()`                            | New ID as a canonical `String` | 1.3.0        |
| `nextAscii(byte[] dst, int offset)`       | 36 ASCII bytes                 | 1.4.0        |
| `fill(long[] dst, int offset, int count)` | `2 * count` longs              | 1.3.0        |
| `fill(byte[] dst, int offset, int count)` | `16 * count` bytes             | 1.3.0        |

## Output layout and bounds

- `offset` is a zero-based index into `dst`, measured in bytes for `byte[]` and longs for
  `long[]`. `count` always counts UUIDs.
- Binary records contain the most significant 64 bits followed by the least significant
  64 bits. Byte arrays store both halves in big-endian order.
- Canonical text has 32 lowercase hexadecimal digits and four hyphens in groups of
  `8-4-4-4-12` digits. ASCII methods write exactly 36 bytes with no terminator.
- A zero count accepts offsets from zero through `dst.length` inclusive. It checks the
  range, skips the clock read and consumes no IDs.

## Errors

Array methods validate the destination range before writing or advancing a sequence.

| Exception                   | Condition                                                                                                |
|-----------------------------|----------------------------------------------------------------------------------------------------------|
| `NullPointerException`      | The destination or UUID to encode is null.                                                               |
| `ArithmeticException`       | The batch length calculation, `count * 2` or `count * 16`, overflows an `int`.                           |
| `IndexOutOfBoundsException` | The offset or computed length is negative, or the range exceeds the array.                               |
| `IllegalStateException`     | The clock exceeds the 48-bit timestamp range, or a monotonic counter overflows at the maximum timestamp. |

Timestamp exhaustion during a batch can leave a written prefix. Discard the incomplete
batch. Already reserved or emitted values stay consumed.

## Cached clock

`UUIDv7.CACHED_CLOCK_PROPERTY` (1.3.0) names the JVM system property
`io.github.robsonkades.uuidv7.cachedClock`. It defaults to `false`. Only `true`,
ignoring case, enables the cache. Set the option before the first clock access.

```text
-Dio.github.robsonkades.uuidv7.cachedClock=true
```

The property is read once per loaded copy of the library. All generators in that copy
use the selected clock. The default calls `System.currentTimeMillis()`. The cached
clock uses a daemon that requests a 0.5 ms pause between updates. Scheduling delays
and JVM pauses leave **no fixed upper bound on timestamp staleness**.

`UUIDv7.shutdownCachedClock()` (added in **1.4.0**, returns `void`) permanently switches that
copy back to the system clock and signals the daemon to stop. It does not wait for
termination or reset generator state. Repeated calls are safe. Call it before unloading
a private copy that uses the cache. A shared copy affects all its consumers.

See [ordering and randomness](ordering.md) for the effects of clock rollback and
[local Javadoc](README.md#build-from-source) for individual method contracts.
