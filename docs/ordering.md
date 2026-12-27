# Ordering and randomness

A UUIDv7 sorts first by its millisecond timestamp. Two workers can observe the same
millisecond and choose different starting points for the rest of the ID. Sorting their
IDs then gives a consistent order, but it cannot tell you which worker ran first.

## What the bits mean

[The UUIDv7 layout in RFC 9562](https://www.rfc-editor.org/rfc/rfc9562.html#section-5.7)
places the following fields in order from most to least significant.

| Field        | Bits | Meaning in this library                                         |
|--------------|-----:|-----------------------------------------------------------------|
| `unix_ts_ms` |   48 | Unix epoch milliseconds                                         |
| `ver`        |    4 | Version `7`                                                     |
| `rand_a`     |   12 | Random field, fixed within a monotonic logical millisecond      |
| `var`        |    2 | Binary `10`                                                     |
| `rand_b`     |   62 | Counter in ordered modes or fresh random bits in unordered mode |

The library uses millisecond precision. It does not encode a sub-millisecond clock
fraction. Unsigned comparison of the 16 big-endian bytes gives the same order as
lexicographic comparison of canonical lowercase UUID strings.

## What shares a sequence

On one thread, `randomUUID()`, `randomUUIDString()`, `randomUUIDAscii(...)` and both
`fill(...)` methods advance the same fast sequence. Calling a different output method
therefore gives you a different ID. To store two representations of one ID, use the
[existing UUID encoders](usage.md#write-the-same-id-in-binary-and-ascii).

Each `UUIDv7Generator` owns another fast sequence. The secure monotonic methods share
a separate sequence, including the `secureRandomUUID()` alias. The unordered methods
consume entropy without advancing either counter.

The ordering guarantee covers successive calls within one monotonic sequence for one
thread or one correctly confined instance. It does not extend to other threads, JVMs,
class loaders or restarts. Uniqueness across independent generators is probabilistic.
Cloning a running process can also copy initialized generator state. The JAR includes
GraalVM Native Image metadata requesting runtime initialization of the package.

## When the clock stops or moves backwards

For example, suppose the clock reports `1000`, `1000`, `998` and `1001` in successive
calls. With counter space available, an ordered generator emits timestamps `1000`,
`1000`, `1000` and `1001`. It advances the counter on the second and third calls.
The unordered mode follows all four readings, including `998`.

At a new logical millisecond, each ordered mode seeds `rand_b` with its top two bits
clear. The remaining space accommodates at least 2⁶⁰ unit increments. A larger step
consumes more of that space. If the next step exceeds the counter range, the generator
advances the logical millisecond and reseeds without waiting for the clock. This follows
the [counter guidance in RFC 9562](https://www.rfc-editor.org/rfc/rfc9562.html#section-6.2).

All generators map negative clock readings to zero. A timestamp above `2^48 - 1` or
a counter overflow at that maximum causes an [error](api.md#errors). With the optional
[cached clock](api.md#cached-clock), repeated observations can also reflect a delayed
daemon update.

## How the generators use entropy

The following details describe the current implementation. Buffer sizes and state
placement can change independently of the public ordering contract.

- **Fast.** A `SecureRandom` value initializes a shared seed sequence once per loaded
  copy. Each new generator takes a mixed seed. SplitMix64 supplies the starting fields
  for each logical millisecond. Consecutive counter values differ by one.
- **Secure monotonic.** Buffered `SecureRandom` output supplies both seeds and steps.
  The next step is between 1 and 1024. Without rollover, the very next ID from that
  state in the same logical millisecond has at most 1024 possibilities.
- **Secure unordered.** Every UUID draws 74 new payload bits. Within one millisecond,
  the next ID can sort before or after its predecessor.

Both secure modes use the same entropy buffer within a state. A seed or unordered
payload takes ten bytes. Four 10-bit steps share five bytes. A 512-byte block can
supply 51 payloads or 408 steps when used exclusively for that operation. A draw
that does not fit discards the remaining tail. Buffered random material remains
in memory between calls. All modes expose a timestamp and should be used as identifiers
only.

## How threads share work

Platform threads use thread-local state for the static APIs. Virtual threads on Java 21+
select a shared state by hashing their thread ID. Each pool has a power-of-two number
of slots, at least four times the processor count reported to the JVM when initialized.
Each slot has a lock. Threads sharing a slot can observe gaps between their own values.

A normal fast batch reserves a contiguous interval under the slot lock and writes
the output after releasing it. A batch crossing counter rollover falls back to
generating individual values under the lock. Batch generation creates no per-ID
objects. Initial state allocation and contention can still allocate memory.

A secure slot has a spare 512-byte buffer. One caller refills it outside the lock while
others can consume the active block. Callers that need the next block can wait. A
failed refill leaves partial provider output unpublished. The provider and slot locks
can both affect [measured performance](benchmarks.md).
