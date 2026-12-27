package io.github.robsonkades.uuidv7;

import java.util.Objects;
import java.util.UUID;

/**
 * Caller-owned, non-cryptographic UUIDv7 generator for a single worker.
 *
 * <p><strong>Instances are not thread-safe.</strong> Confine each instance
 * to one thread or synchronize all access externally. Concurrent use
 * without synchronization can produce duplicates or break ordering.
 * For thread-safe static generation, use {@link UUIDv7#randomUUID()}.</p>
 *
 * <p>Each instance owns one fast sequence, separate from other instances
 * and the static factories. All output methods advance that sequence.
 * Successive values strictly increase in unsigned byte order, including
 * during clock rollback. Counter overflow advances the logical time by
 * one millisecond. This class uses the clock configured by
 * {@link UUIDv7#CACHED_CLOCK_PROPERTY}.</p>
 *
 * <pre>{@code
 * UUIDv7Generator generator = UUIDv7Generator.create();
 * UUID first = generator.next();
 * byte[] batch = new byte[16 * 64];
 * generator.fill(batch, 0, 64);
 * String last = generator.nextString();
 * }</pre>
 *
 * @see UUIDv7
 */
public final class UUIDv7Generator {

    private final UUIDv7.GeneratorState state;

    private UUIDv7Generator(UUIDv7.GeneratorState state) {
        this.state = state;
    }

    /**
     * Creates a separate fast sequence. Reuse the instance across calls
     * to preserve its ordering and avoid repeated initialization.
     *
     * @return a new generator for use by a single caller
     */
    public static UUIDv7Generator create() {
        return new UUIDv7Generator(UUIDv7.newGeneratorState());
    }

    /**
     * Generates the next UUIDv7 in this instance's sequence.
     *
     * @return a new UUIDv7
     * @throws IllegalStateException if the timestamp exceeds 48 bits or the
     *                               counter overflows at the maximum timestamp
     */
    public UUID next() {
        return state.next(UUIDv7.currentUnixTimestamp());
    }

    /**
     * Generates the next UUIDv7 and formats it with {@link UUID#toString()}.
     *
     * @return a canonical 36-character lowercase UUID string including hyphens
     * @throws IllegalStateException if the timestamp exceeds 48 bits or the
     *                               counter overflows at the maximum timestamp
     * @see #nextAscii(byte[], int)
     */
    public String nextString() {
        state.advance(UUIDv7.currentUnixTimestamp());
        return UUIDv7.toCanonicalString(state.msb(), state.lsb());
    }

    /**
     * Writes the next UUIDv7 directly as 36 lowercase ASCII bytes,
     * including hyphens, without a terminator. Checks the destination
     * range before advancing the sequence.
     *
     * @param dst    destination array
     * @param offset index of the first byte to write
     * @throws NullPointerException      if {@code dst} is null
     * @throws IndexOutOfBoundsException if the 36-byte range is outside {@code dst}
     * @throws IllegalStateException     if the timestamp exceeds 48 bits or the
     *                                   counter overflows at the maximum timestamp
     * @see UUIDv7#writeAscii(UUID, byte[], int)
     * @since 1.4.0
     */
    public void nextAscii(byte[] dst, int offset) {
        Objects.checkFromIndexSize(offset, 36, dst.length);
        state.advance(UUIDv7.currentUnixTimestamp());
        UUIDv7.writeAscii(state.msb(), state.lsb(), dst, offset);
    }

    /**
     * Writes {@code count} successive values from this instance as
     * pairs of longs, most significant bits first. The offset counts longs.
     * Each pair can be passed directly to {@link UUID#UUID(long, long)}.
     *
     * <p>A nonempty batch reads the clock once. A zero count checks the
     * offset and leaves the sequence unchanged. If the logical timestamp
     * range runs out mid-batch, a prefix may already have been written.</p>
     *
     * @param dst    destination array
     * @param offset index of the first long to write
     * @param count  number of UUIDs to generate
     * @throws NullPointerException      if {@code dst} is null
     * @throws ArithmeticException       if {@code 2 * count} overflows an {@code int}
     * @throws IndexOutOfBoundsException if {@code count} is negative or the
     *                                   range {@code [offset, offset + 2 * count)} is outside {@code dst}
     * @throws IllegalStateException     if the timestamp exceeds 48 bits or the
     *                                   counter overflows at the maximum timestamp
     * @see #fill(byte[], int, int)
     */
    public void fill(long[] dst, int offset, int count) {
        Objects.checkFromIndexSize(offset, Math.multiplyExact(count, 2), dst.length);
        if (count == 0) {
            return;
        }
        state.fill(dst, offset, count, UUIDv7.currentUnixTimestamp());
    }

    /**
     * Writes {@code count} successive values from this instance as
     * 16-byte big-endian records. The offset counts bytes.
     * Use {@code count = 1} for a single binary UUID.
     *
     * <p>A nonempty batch reads the clock once. A zero count checks the
     * offset and leaves the sequence unchanged. If the logical timestamp
     * range runs out mid-batch, a prefix may already have been written.</p>
     *
     * @param dst    destination array
     * @param offset index of the first byte to write
     * @param count  number of UUIDs to generate
     * @throws NullPointerException      if {@code dst} is null
     * @throws ArithmeticException       if {@code 16 * count} overflows an {@code int}
     * @throws IndexOutOfBoundsException if {@code count} is negative or the
     *                                   range {@code [offset, offset + 16 * count)} is outside {@code dst}
     * @throws IllegalStateException     if the timestamp exceeds 48 bits or the
     *                                   counter overflows at the maximum timestamp
     * @see #fill(long[], int, int)
     */
    public void fill(byte[] dst, int offset, int count) {
        Objects.checkFromIndexSize(offset, Math.multiplyExact(count, 16), dst.length);
        if (count == 0) {
            return;
        }
        state.fill(dst, offset, count, UUIDv7.currentUnixTimestamp());
    }
}
