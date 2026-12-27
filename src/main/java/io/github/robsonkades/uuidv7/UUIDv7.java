package io.github.robsonkades.uuidv7;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.security.SecureRandom;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Thread-safe factories and encoders for UUID version 7.
 *
 * <p>Use the fast sequence for database keys, event IDs and batches.
 * To encode one ID in two formats, call {@link #randomUUID()} once,
 * then pass the result to {@link #writeBytes(UUID, byte[], int)} and
 * {@link #writeAscii(UUID, byte[], int)}.</p>
 * <pre>{@code
 * UUID id = UUIDv7.randomUUID();
 * byte[] record = new byte[16 + 36];
 * UUIDv7.writeBytes(id, record, 0);
 * UUIDv7.writeAscii(id, record, 16);
 * }</pre>
 *
 * <h2>Ordering and randomness</h2>
 * <ul>
 *   <li>{@link #randomUUID()}, {@link #randomUUIDString()},
 *   {@link #randomUUIDAscii(byte[], int)} and both {@code fill} overloads
 *   share a fast, non-cryptographic sequence.</li>
 *   <li>{@link #secureMonotonicUUID()}, its binary overload and
 *   {@link #secureRandomUUID()} share a separate sequence with
 *   {@link SecureRandom} seeds and bounded random increments.</li>
 *   <li>{@link #secureUnorderedUUID()} and its binary overload draw
 *   74 fresh random payload bits per UUID and provide no ordering.</li>
 * </ul>
 * <p>Within each monotonic sequence, successive values from one calling
 * thread strictly increase in unsigned byte order, even if the clock
 * moves backwards. Counter exhaustion advances the logical timestamp
 * by one millisecond. There is no total order across threads, sequences
 * or processes. All modes expose a timestamp. Do not use these identifiers
 * as bearer tokens.</p>
 *
 * <h2>Concurrency and buffers</h2>
 * <p>Platform threads use thread-local state. Virtual threads on Java 21+
 * share a fixed set of states protected by locks. Calls can block on a
 * shared state or an entropy provider. Give each writer exclusive access
 * to its destination range until the call returns. Array methods check
 * the range before generating or writing a value.</p>
 *
 * <h2>Clock</h2>
 * <p>The default clock is {@link System#currentTimeMillis()}. The optional
 * {@link #CACHED_CLOCK_PROPERTY cached clock} trades timestamp freshness
 * for fewer calls to the system clock.</p>
 *
 * @see UUIDv7Generator
 * @see <a href="https://www.rfc-editor.org/rfc/rfc9562.html#section-5.7">RFC 9562, UUIDv7 layout</a>
 */
public final class UUIDv7 {

    static final long TIMESTAMP_MASK = 0x0000FFFFFFFFFFFFL;
    static final int RAND_A_MASK = 0x0FFF;
    static final long RAND_B_MASK = 0x3FFFFFFFFFFFFFFFL;

    /**
     * Seed mask for the monotonic {@code rand_b} counter. Per RFC 9562
     * Section 6.2, the two most significant counter bits start at zero,
     * leaving room for at least 2^60 unit increments. Secure monotonic
     * steps may consume more than one counter position.
     */
    static final long RAND_B_SEED_MASK = RAND_B_MASK >>> 2;

    /**
     * System property that enables a shared cached clock, disabled by default.
     * Set {@value} to {@code true} before the first clock access. The library
     * reads the property once using {@link Boolean#getBoolean(String)}.
     *
     * <p>The daemon requests a pause of 0.5 ms between updates. Scheduling
     * delays and JVM pauses leave timestamp staleness unbounded. This setting
     * affects every generator in the same loaded copy of the library.</p>
     *
     * @see #shutdownCachedClock()
     */
    public static final String CACHED_CLOCK_PROPERTY = "io.github.robsonkades.uuidv7.cachedClock";

    private static final long VERSION_BITS = 0x0000000000007000L;
    private static final long VARIANT_BITS = 0x8000000000000000L;
    private static final long SPLITMIX64_GAMMA = 0x9E3779B97F4A7C15L;

    static final VarHandle LONG_BE =
            MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle INT_BE =
            MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);

    private static final ThreadLocal<GeneratorState> FAST_STATE =
            ThreadLocal.withInitial(UUIDv7::newGeneratorState);

    private static final ThreadLocal<SecureGeneratorState> SECURE_STATE =
            ThreadLocal.withInitial(SecureGeneratorState::new);

    private UUIDv7() {
    }

    /**
     * Generates the next UUIDv7 in the calling thread's fast sequence.
     * The counter advances by one within a logical millisecond, so successive
     * values are predictable.
     *
     * @return a new UUIDv7
     * @throws IllegalStateException if the timestamp exceeds 48 bits or the
     *                               counter overflows at the maximum timestamp
     * @see #fill(byte[], int, int)
     * @see #secureUnorderedUUID()
     */
    public static UUID randomUUID() {
        long unixTsMs = currentUnixTimestamp();
        if (VirtualThreads.current()) {
            return FastStripes.next(unixTsMs);
        }
        return FAST_STATE.get().next(unixTsMs);
    }

    /**
     * Generates the next fast UUIDv7 and formats it with {@link UUID#toString()}.
     *
     * @return a canonical 36-character lowercase UUID string including hyphens
     * @throws IllegalStateException if the timestamp exceeds 48 bits or the
     *                               counter overflows at the maximum timestamp
     * @see #randomUUIDAscii(byte[], int)
     */
    public static String randomUUIDString() {
        long unixTsMs = currentUnixTimestamp();
        if (VirtualThreads.current()) {
            return FastStripes.nextString(unixTsMs);
        }
        GeneratorState state = FAST_STATE.get();
        state.advance(unixTsMs);
        return toCanonicalString(state.msb(), state.lsb());
    }

    /**
     * Writes the next value of the {@link #randomUUID()} sequence directly
     * as 36 lowercase ASCII bytes, including hyphens, without a terminator.
     *
     * @param dst    destination array
     * @param offset index of the first byte to write
     * @throws NullPointerException      if {@code dst} is null
     * @throws IndexOutOfBoundsException if the 36-byte range is outside {@code dst}
     * @throws IllegalStateException     if the timestamp exceeds 48 bits or the
     *                                   counter overflows at the maximum timestamp
     * @see #writeAscii(UUID, byte[], int)
     * @since 1.4.0
     */
    public static void randomUUIDAscii(byte[] dst, int offset) {
        Objects.checkFromIndexSize(offset, 36, dst.length);
        long unixTsMs = currentUnixTimestamp();
        if (VirtualThreads.current()) {
            FastStripes.stripe().format(unixTsMs, dst, offset);
        } else {
            GeneratorState state = FAST_STATE.get();
            state.advance(unixTsMs);
            writeAscii(state.msb(), state.lsb(), dst, offset);
        }
    }

    /**
     * Encodes an existing UUID of any version as 36 lowercase ASCII bytes,
     * including hyphens, without a terminator. Leaves all sequences unchanged.
     *
     * @param uuid   value to encode
     * @param dst    destination array
     * @param offset index of the first byte to write
     * @throws NullPointerException      if {@code uuid} or {@code dst} is null
     * @throws IndexOutOfBoundsException if the 36-byte range is outside {@code dst}
     * @see #writeBytes(UUID, byte[], int)
     * @since 1.4.0
     */
    public static void writeAscii(UUID uuid, byte[] dst, int offset) {
        Objects.checkFromIndexSize(offset, 36, dst.length);
        writeAscii(uuid.getMostSignificantBits(), uuid.getLeastSignificantBits(), dst, offset);
    }

    /**
     * Writes {@code count} successive UUIDs from the fast sequence as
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
    public static void fill(long[] dst, int offset, int count) {
        Objects.checkFromIndexSize(offset, Math.multiplyExact(count, 2), dst.length);
        if (count == 0) {
            return;
        }
        long unixTsMs = currentUnixTimestamp();
        if (VirtualThreads.current()) {
            FastStripes.fill(dst, offset, count, unixTsMs);
            return;
        }
        FAST_STATE.get().fill(dst, offset, count, unixTsMs);
    }

    /**
     * Writes {@code count} successive UUIDs from the fast sequence as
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
    public static void fill(byte[] dst, int offset, int count) {
        Objects.checkFromIndexSize(offset, Math.multiplyExact(count, 16), dst.length);
        if (count == 0) {
            return;
        }
        long unixTsMs = currentUnixTimestamp();
        if (VirtualThreads.current()) {
            FastStripes.fill(dst, offset, count, unixTsMs);
            return;
        }
        FAST_STATE.get().fill(dst, offset, count, unixTsMs);
    }

    /**
     * Compatibility alias for {@link #secureMonotonicUUID()}. Both names
     * advance the same sequence with bounded random increments. For a fresh
     * 74-bit payload on each call, use {@link #secureUnorderedUUID()}.
     *
     * @return the next UUIDv7 in the secure monotonic sequence
     * @throws IllegalStateException if the timestamp exceeds 48 bits or the
     *                               counter overflows at the maximum timestamp
     */
    public static UUID secureRandomUUID() {
        return secureMonotonicUUID();
    }

    /**
     * Generates the next UUIDv7 in the calling thread's secure monotonic
     * sequence using buffered {@link SecureRandom} output.
     *
     * <p>Within one logical millisecond, each step adds 1 to 1024 to the
     * counter. Unless it overflows, the immediately following value from
     * that state has at most 1024 possibilities. Other virtual threads
     * sharing the state can consume intervening values.</p>
     *
     * @return a new UUIDv7 with a securely seeded counter
     * @throws IllegalStateException if the timestamp exceeds 48 bits or the
     *                               counter overflows at the maximum timestamp
     * @see #secureMonotonicUUID(byte[], int)
     * @see #secureUnorderedUUID()
     */
    public static UUID secureMonotonicUUID() {
        long unixTsMs = currentUnixTimestamp();
        if (VirtualThreads.current()) {
            return SecureStripes.next(unixTsMs);
        }
        return SECURE_STATE.get().next(unixTsMs);
    }

    /**
     * Writes the next value of the {@link #secureMonotonicUUID()} sequence
     * directly as 16 big-endian bytes. The same bounded increments apply.
     *
     * @param dst    destination array
     * @param offset index of the first byte to write
     * @throws NullPointerException      if {@code dst} is null
     * @throws IndexOutOfBoundsException if the 16-byte range is outside {@code dst}
     * @throws IllegalStateException     if the timestamp exceeds 48 bits or the
     *                                   counter overflows at the maximum timestamp
     * @since 1.4.0
     */
    public static void secureMonotonicUUID(byte[] dst, int offset) {
        Objects.checkFromIndexSize(offset, 16, dst.length);
        long unixTsMs = currentUnixTimestamp();
        if (VirtualThreads.current()) {
            SecureStripes.stripe().generate(unixTsMs, false, dst, offset);
        } else {
            SecureGeneratorState state = SECURE_STATE.get();
            state.advance(unixTsMs);
            writeBytes(state.msb(), state.lsb(), dst, offset);
        }
    }

    /**
     * Generates a UUIDv7 with 74 fresh payload bits from buffered
     * {@link SecureRandom} output. The timestamp follows the configured
     * clock, including backward jumps. This method leaves the monotonic
     * sequences unchanged.
     *
     * @return a UUIDv7 with a freshly randomized payload and no ordering guarantee
     * @throws IllegalStateException if the timestamp exceeds 48 bits
     * @see #secureUnorderedUUID(byte[], int)
     */
    public static UUID secureUnorderedUUID() {
        long unixTsMs = currentUnixTimestamp();
        if (VirtualThreads.current()) {
            return SecureStripes.stripe().nextUnordered(unixTsMs);
        }
        return SECURE_STATE.get().nextUnordered(unixTsMs);
    }

    /**
     * Writes a new {@link #secureUnorderedUUID()} directly as 16 big-endian
     * bytes. Each value has 74 fresh payload bits and no ordering guarantee.
     *
     * @param dst    destination array
     * @param offset index of the first byte to write
     * @throws NullPointerException      if {@code dst} is null
     * @throws IndexOutOfBoundsException if the 16-byte range is outside {@code dst}
     * @throws IllegalStateException     if the timestamp exceeds 48 bits
     * @since 1.4.0
     */
    public static void secureUnorderedUUID(byte[] dst, int offset) {
        Objects.checkFromIndexSize(offset, 16, dst.length);
        long unixTsMs = currentUnixTimestamp();
        if (VirtualThreads.current()) {
            SecureStripes.stripe().generate(unixTsMs, true, dst, offset);
        } else {
            SecureGeneratorState state = SECURE_STATE.get();
            int start = state.take(SecureGeneratorState.PAYLOAD_BYTES);
            writeBytes(state.unorderedMsb(unixTsMs, start), state.unorderedLsb(start), dst, offset);
        }
    }

    /**
     * Encodes an existing UUID of any version as 16 big-endian bytes, most
     * significant half first. Leaves all sequences unchanged.
     *
     * @param uuid   value to encode
     * @param dst    destination array
     * @param offset index of the first byte to write
     * @throws NullPointerException      if {@code uuid} or {@code dst} is null
     * @throws IndexOutOfBoundsException if the 16-byte range is outside {@code dst}
     * @see #writeAscii(UUID, byte[], int)
     * @since 1.4.0
     */
    public static void writeBytes(UUID uuid, byte[] dst, int offset) {
        Objects.checkFromIndexSize(offset, 16, dst.length);
        writeBytes(uuid.getMostSignificantBits(), uuid.getLeastSignificantBits(), dst, offset);
    }

    private static void writeBytes(long msb, long lsb, byte[] dst, int offset) {
        LONG_BE.set(dst, offset, msb);
        LONG_BE.set(dst, offset + 8, lsb);
    }

    static UUID assemble(long unixTsMs, int randA, long randB) {
        long timestamp = normalizeTimestamp(unixTsMs);
        long msb = (timestamp << 16) | VERSION_BITS | (randA & RAND_A_MASK);
        long lsb = VARIANT_BITS | (randB & RAND_B_MASK);
        return new UUID(msb, lsb);
    }

    static long extractUnixTimestamp(UUID uuid) {
        return (uuid.getMostSignificantBits() >>> 16) & TIMESTAMP_MASK;
    }

    static int extractRandA(UUID uuid) {
        return (int) (uuid.getMostSignificantBits() & RAND_A_MASK);
    }

    static long extractRandB(UUID uuid) {
        return uuid.getLeastSignificantBits() & RAND_B_MASK;
    }

    static int compareUnsigned(UUID left, UUID right) {
        int msb = Long.compareUnsigned(left.getMostSignificantBits(), right.getMostSignificantBits());
        if (msb != 0) {
            return msb;
        }
        return Long.compareUnsigned(left.getLeastSignificantBits(), right.getLeastSignificantBits());
    }

    static GeneratorState newGeneratorState() {
        // Mix the sequence value so neighboring generators do not start one
        // SplitMix64 step apart. No entropy-provider calls on this path after
        // Seeder initialization.
        return new GeneratorState(mix64(Seeder.NEXT.getAndAdd(SPLITMIX64_GAMMA)));
    }

    /**
     * Reads and normalizes the current wall-clock millisecond. This is the only
     * place where normalization happens on the hot path; the generator states
     * trust that their input is already within the 48-bit range.
     */
    static long currentUnixTimestamp() {
        return normalizeTimestamp(WallClock.now());
    }

    private static long normalizeTimestamp(long unixTsMs) {
        if (unixTsMs < 0L) {
            return 0L;
        }
        if (unixTsMs > TIMESTAMP_MASK) {
            throw new IllegalStateException("UUIDv7 timestamp exceeds 48-bit Unix epoch range: " + unixTsMs);
        }
        return unixTsMs;
    }

    private static long mix64(long value) {
        long z = value;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /**
     * Formats {@code (msb, lsb)} as the canonical lowercase UUID string through
     * the JDK implementation. HotSpot can eliminate the temporary UUID when it
     * does not escape.
     */
    static String toCanonicalString(long msb, long lsb) {
        return new UUID(msb, lsb).toString();
    }

    static void writeAscii(long msb, long lsb, byte[] dst, int offset) {
        writeHex(msb >>> 32, dst, offset, 8);
        dst[offset + 8] = '-';
        writeHex(msb >>> 16, dst, offset + 9, 4);
        dst[offset + 13] = '-';
        writeHex(msb, dst, offset + 14, 4);
        dst[offset + 18] = '-';
        writeHex(lsb >>> 48, dst, offset + 19, 4);
        dst[offset + 23] = '-';
        writeHex(lsb, dst, offset + 24, 12);
    }

    private static void writeHex(long value, byte[] dst, int offset, int digits) {
        for (int i = digits - 2; i >= 0; i -= 2) {
            Hex.SHORT_BE.set(dst, offset + i, Hex.PAIRS[(int) value & 0xff]);
            value >>>= 8;
        }
    }

    // Initialized only by callers writing directly to ASCII buffers.
    private static final class Hex {
        static final VarHandle SHORT_BE =
                MethodHandles.byteArrayViewVarHandle(short[].class, ByteOrder.BIG_ENDIAN);
        static final short[] PAIRS = new short[256];

        static {
            String digits = "0123456789abcdef";
            for (int i = 0; i < PAIRS.length; i++) {
                PAIRS[i] = (short) ((digits.charAt(i >>> 4) << 8) | digits.charAt(i & 15));
            }
        }
    }

    private static void writeBatch(long[] dst, int offset, int count, long msb, long firstLsb) {
        for (int i = 0; i < count; i++) {
            dst[offset++] = msb;
            dst[offset++] = firstLsb + i;
        }
    }

    private static void writeBatch(byte[] dst, int offset, int count, long msb, long firstLsb) {
        for (int i = 0; i < count; i++) {
            LONG_BE.set(dst, offset, msb);
            LONG_BE.set(dst, offset + 8, firstLsb + i);
            offset += 16;
        }
    }

    private static int stripeCount() {
        int target = Runtime.getRuntime().availableProcessors() * 4;
        int size = 1;
        while (size < target) {
            size <<= 1;
        }
        return size;
    }

    /**
     * Holder for the shared seed sequence. Kept in its own class so that
     * GraalVM native image initializes it at run time; a build-time-initialized
     * seed would bake the same SplitMix64 sequence into every process started
     * from the same image.
     */
    private static final class Seeder {
        static final AtomicLong NEXT = new AtomicLong(new SecureRandom().nextLong());
    }

    /**
     * Permanently switches this loaded copy of the library to the system
     * clock and signals the optional daemon to stop. The call returns
     * without waiting for the thread to exit. Repeated calls are safe.
     *
     * <p>Call this before unloading a private copy of the library if the
     * cached clock is enabled. All generators sharing that copy observe
     * the change. Existing monotonic sequences retain their state.</p>
     *
     * @see #CACHED_CLOCK_PROPERTY
     * @since 1.4.0
     */
    public static void shutdownCachedClock() {
        if (WallClock.CACHE != null) {
            WallClock.CACHE.close();
        }
    }

    private static final class WallClock {
        static final Ticker CACHE = Boolean.getBoolean(CACHED_CLOCK_PROPERTY) ? Ticker.start() : null;

        static long now() {
            return CACHE == null ? System.currentTimeMillis() : CACHE.now();
        }
    }

    static final class Ticker implements AutoCloseable {
        private static final long STOPPED = Long.MIN_VALUE;
        private final AtomicLong millis = new AtomicLong(System.currentTimeMillis());
        final Thread thread;

        private Ticker() {
            thread = new Thread(null, this::run, "uuidv7-clock-ticker", 0, false);
            thread.setContextClassLoader(null);
            thread.setDaemon(true);
        }

        static Ticker start() {
            Ticker ticker = new Ticker();
            ticker.thread.start();
            return ticker;
        }

        long now() {
            long value = millis.get();
            return value == STOPPED ? System.currentTimeMillis() : value;
        }

        private void run() {
            try {
                long previous = millis.get();
                while (previous != STOPPED && !thread.isInterrupted()) {
                    long next = System.currentTimeMillis();
                    // Only this daemon updates time. Never overwrite a concurrent close.
                    if (!millis.compareAndSet(previous, next)) {
                        break;
                    }
                    previous = next;
                    LockSupport.parkNanos(500_000L);
                }
            } finally {
                millis.set(STOPPED);
            }
        }

        @Override
        public void close() {
            if (millis.getAndSet(STOPPED) != STOPPED) {
                thread.interrupt();
            }
        }
    }

    /**
     * Reflective probe for {@code Thread.isVirtual()} so the library can run on
     * Java 17 while still detecting virtual threads on Java 21+. The method
     * handle is resolved once. Inlining depends on the runtime and call site.
     */
    private static final class VirtualThreads {
        static final MethodHandle IS_VIRTUAL = lookupIsVirtual();

        private static MethodHandle lookupIsVirtual() {
            try {
                return MethodHandles.publicLookup()
                        .findVirtual(Thread.class, "isVirtual", MethodType.methodType(boolean.class));
            } catch (NoSuchMethodException | IllegalAccessException e) {
                return null;
            }
        }

        static boolean current() {
            MethodHandle isVirtual = IS_VIRTUAL;
            if (isVirtual == null) {
                return false;
            }
            try {
                return (boolean) isVirtual.invokeExact(Thread.currentThread());
            } catch (Throwable t) {
                throw new IllegalStateException("Thread.isVirtual() probe failed", t);
            }
        }
    }

    /**
     * Striped generator pool used by virtual threads. Creating one state per
     * virtual thread would allocate and reseed on effectively every request in
     * thread-per-request servers, so virtual threads share a fixed pool of
     * padded states indexed by thread id, each guarded by a virtual-thread
     * friendly {@link ReentrantLock}.
     */
    private static final class FastStripes {
        static final FastStripe[] STRIPES = createStripes();
        static final int MASK = STRIPES.length - 1;

        private static FastStripe[] createStripes() {
            FastStripe[] stripes = new FastStripe[stripeCount()];
            for (int i = 0; i < stripes.length; i++) {
                stripes[i] = new FastStripe();
            }
            return stripes;
        }

        static FastStripe stripe() {
            return STRIPES[(int) mix64(Thread.currentThread().getId()) & MASK];
        }

        static UUID next(long unixTsMs) {
            return stripe().next(unixTsMs);
        }

        static String nextString(long unixTsMs) {
            return stripe().format(unixTsMs, null, 0);
        }

        static void fill(long[] dst, int offset, int count, long unixTsMs) {
            stripe().fill(dst, offset, count, unixTsMs);
        }

        static void fill(byte[] dst, int offset, int count, long unixTsMs) {
            stripe().fill(dst, offset, count, unixTsMs);
        }
    }

    static final class FastStripe {

        final ReentrantLock lock = new ReentrantLock();
        final GeneratorState state = newGeneratorState();

        UUID next(long unixTsMs) {
            long msb;
            long lsb;
            lock.lock();
            try {
                state.advance(unixTsMs);
                msb = state.msb();
                lsb = state.lsb();
            } finally {
                lock.unlock();
            }
            return new UUID(msb, lsb);
        }

        private String format(long unixTsMs, byte[] dst, int offset) {
            long msb;
            long lsb;
            lock.lock();
            try {
                state.advance(unixTsMs);
                msb = state.msb();
                lsb = state.lsb();
            } finally {
                lock.unlock();
            }
            if (dst == null) {
                return toCanonicalString(msb, lsb);
            }
            writeAscii(msb, lsb, dst, offset);
            return null;
        }

        void fill(long[] dst, int offset, int count, long unixTsMs) {
            if (count == 0) {
                return;
            }
            long msb;
            long firstLsb;
            lock.lock();
            try {
                if (!state.tryReserve(count, unixTsMs)) {
                    // Rollover can change the MSB within the batch.
                    state.fill(dst, offset, count, unixTsMs);
                    return;
                }
                msb = state.msb();
                firstLsb = state.lsb() - (count - 1L);
            } finally {
                lock.unlock();
            }
            writeBatch(dst, offset, count, msb, firstLsb);
        }

        void fill(byte[] dst, int offset, int count, long unixTsMs) {
            if (count == 0) {
                return;
            }
            long msb;
            long firstLsb;
            lock.lock();
            try {
                if (!state.tryReserve(count, unixTsMs)) {
                    state.fill(dst, offset, count, unixTsMs);
                    return;
                }
                msb = state.msb();
                firstLsb = state.lsb() - (count - 1L);
            } finally {
                lock.unlock();
            }
            writeBatch(dst, offset, count, msb, firstLsb);
        }
    }

    /**
     * Striped pool for the secure generator, used by virtual threads. This
     * bounds the number of {@link SecureRandom} instances to the stripe count
     * instead of one per virtual thread.
     */
    private static final class SecureStripes {
        static final SecureStripe[] STRIPES = createStripes();
        static final int MASK = STRIPES.length - 1;

        private static SecureStripe[] createStripes() {
            SecureStripe[] stripes = new SecureStripe[stripeCount()];
            for (int i = 0; i < stripes.length; i++) {
                stripes[i] = new SecureStripe();
            }
            return stripes;
        }

        static UUID next(long unixTsMs) {
            return stripe().next(unixTsMs);
        }

        static SecureStripe stripe() {
            return STRIPES[(int) mix64(Thread.currentThread().getId()) & MASK];
        }
    }

    static final class SecureStripe {

        final ReentrantLock lock = new ReentrantLock();
        private final Condition refilled = lock.newCondition();
        private final SecureGeneratorState state;
        // Under lock: null while a single producer owns the detached buffer.
        private byte[] spare = new byte[SecureGeneratorState.BUFFER_SIZE];
        private boolean ready;

        SecureStripe() {
            this(new SecureGeneratorState());
        }

        SecureStripe(SecureGeneratorState state) {
            this.state = state;
        }

        UUID nextUnordered(long unixTsMs) {
            return generate(unixTsMs, true, null, 0);
        }

        UUID next(long unixTsMs) {
            return generate(unixTsMs, false, null, 0);
        }

        // A null destination requests the object form. Snapshot both words
        // under the same lock, then construct or write the result after release.
        private UUID generate(long unixTsMs, boolean unordered, byte[] dst, int offset) {
            long msb;
            long lsb;
            lock.lock();
            try {
                if (state.position > SecureGeneratorState.BUFFER_SIZE - 2 * SecureGeneratorState.PAYLOAD_BYTES) {
                    prepareEntropy(unixTsMs, unordered);
                }
                if (unordered) {
                    int start = state.take(SecureGeneratorState.PAYLOAD_BYTES);
                    msb = state.unorderedMsb(unixTsMs, start);
                    lsb = state.unorderedLsb(start);
                } else {
                    state.advance(unixTsMs);
                    msb = state.msb();
                    lsb = state.lsb();
                }
            } finally {
                lock.unlock();
            }
            if (dst == null) {
                return new UUID(msb, lsb);
            }
            writeBytes(msb, lsb, dst, offset);
            return null;
        }

        // Start the next block while callers can still use the current tail.
        // Recheck the logical time and counter after every release of the lock.
        private void prepareEntropy(long unixTsMs, boolean unordered) {
            while (state.position > SecureGeneratorState.BUFFER_SIZE - 2 * SecureGeneratorState.PAYLOAD_BYTES) {
                if (!ready && spare != null) {
                    byte[] block = spare;
                    spare = null;
                    lock.unlock();
                    boolean success = false;
                    try {
                        state.fillEntropy(block);
                        success = true;
                    } finally {
                        lock.lock();
                        spare = block;
                        ready = success;
                        refilled.signalAll();
                    }
                }
                int required = SecureGeneratorState.PAYLOAD_BYTES;
                if (!unordered && unixTsMs <= state.lastUnixTsMs) {
                    // A counter rollover may also need a new seed.
                    required = (state.increments == 1 ? 5 : 0)
                            + (RAND_B_MASK - state.randB < 1024 ? SecureGeneratorState.PAYLOAD_BYTES : 0);
                }
                if (state.position <= SecureGeneratorState.BUFFER_SIZE - required) {
                    return;
                }
                if (ready) {
                    byte[] old = state.entropy;
                    state.entropy = spare;
                    state.position = 0;
                    spare = old;
                    ready = false;
                    return;
                }
                refilled.awaitUninterruptibly();
            }
        }
    }

    /**
     * Leading cache-line padding for {@link GeneratorState}. Generator states
     * are thread-confined, but compacting garbage collectors may relocate two
     * states from different threads onto the same 64-byte cache line, turning
     * every {@code randB} write into cross-core coherence traffic. The
     * padding (48 bytes before the state, 56 after) aims to reduce this risk.
     * Field offsets, alignment and cache-line isolation are VM and hardware dependent.
     */
    abstract static class GeneratorStatePrePad {
        long pp00, pp01, pp02, pp03, pp04, pp05;
    }

    abstract static class GeneratorStateFields extends GeneratorStatePrePad {
        long lastUnixTsMs = -1L;
        long splitMix64State;
        // An int can occupy the gap at offset 12 before the leading padding.
        long randA;
        long randB;
    }

    /**
     * Per-thread state for the high-throughput generator.
     *
     * <p>The invariants are:</p>
     * <ul>
     *   <li>{@code lastUnixTsMs} is the logical timestamp used for the next UUID
     *   and is always within the 48-bit range.</li>
     *   <li>{@code randA} is randomized whenever the logical timestamp advances
     *   and always fits in 12 bits.</li>
     *   <li>{@code randB} acts as a monotonic counter while the logical timestamp
     *   remains unchanged, is reseeded with its two most significant bits clear
     *   (RFC 9562 Section 6.2), and always fits in 62 bits.</li>
     * </ul>
     *
     * <p>The state is intentionally thread-confined. That removes the need for
     * atomics or locks on the platform thread hot path. Virtual threads
     * access a shared state only under its stripe lock.</p>
     */
    static final class GeneratorState extends GeneratorStateFields {

        long tp00, tp01, tp02, tp03, tp04, tp05, tp06;

        GeneratorState(long seed) {
            this.splitMix64State = seed;
        }

        GeneratorState(long seed, long lastUnixTsMs, int randA, long randB) {
            this.splitMix64State = seed;
            this.lastUnixTsMs = lastUnixTsMs;
            this.randA = randA & RAND_A_MASK;
            this.randB = randB & RAND_B_MASK;
        }

        /**
         * Produce the next UUID for the supplied (already normalized)
         * wall-clock millisecond.
         */
        UUID next(long unixTsMs) {
            advance(unixTsMs);
            return new UUID(msb(), lsb());
        }

        /**
         * Advance the state for the supplied wall-clock millisecond. If time
         * advances, the random fields are reseeded for the new timestamp. If
         * time stays the same or moves backwards, the previous logical
         * timestamp is kept and the monotonic counter advances instead, so the
         * next value remains greater than the previous one produced by this
         * state instance.
         */
        void advance(long unixTsMs) {
            if (unixTsMs > lastUnixTsMs) {
                lastUnixTsMs = unixTsMs;
                reseed();
            } else {
                incrementCounter();
            }
        }

        /**
         * Reserves a positive-sized batch within one logical millisecond.
         * On success, state describes the last reserved value. On failure,
         * state is unchanged and the caller must handle counter rollover.
         * A freshly seeded counter has enough headroom for any positive int.
         */
        boolean tryReserve(int count, long unixTsMs) {
            if (unixTsMs <= lastUnixTsMs && RAND_B_MASK - randB < count) {
                return false;
            }
            advance(unixTsMs);
            randB += count - 1L;
            return true;
        }

        void fill(long[] dst, int offset, int count, long unixTsMs) {
            if (count == 0) {
                return;
            }
            if (tryReserve(count, unixTsMs)) {
                writeBatch(dst, offset, count, msb(), lsb() - (count - 1L));
                return;
            }
            int idx = offset;
            for (int i = 0; i < count; i++) {
                advance(unixTsMs);
                dst[idx] = msb();
                dst[idx + 1] = lsb();
                idx += 2;
            }
        }

        void fill(byte[] dst, int offset, int count, long unixTsMs) {
            if (count == 0) {
                return;
            }
            if (count == 1) {
                advance(unixTsMs);
                writeBytes(msb(), lsb(), dst, offset);
                return;
            }
            if (tryReserve(count, unixTsMs)) {
                writeBatch(dst, offset, count, msb(), lsb() - (count - 1L));
                return;
            }
            int idx = offset;
            for (int i = 0; i < count; i++) {
                advance(unixTsMs);
                LONG_BE.set(dst, idx, msb());
                LONG_BE.set(dst, idx + 8, lsb());
                idx += 16;
            }
        }

        /**
         * No masking needed: the class invariants guarantee every field is
         * already within its RFC 9562 range.
         */
        long msb() {
            return (lastUnixTsMs << 16) | VERSION_BITS | randA;
        }

        long lsb() {
            return VARIANT_BITS | randB;
        }

        /**
         * Reinitialize the random portion for a new logical timestamp.
         *
         * <p>The fast generator uses SplitMix64 output as a per-thread source of
         * high-quality mixed bits. This is a throughput-oriented choice rather
         * than a cryptographic one. The counter seed keeps its two most
         * significant bits clear per RFC 9562 Section 6.2 so that same-millisecond
         * headroom is always at least 2^60.</p>
         */
        private void reseed() {
            randA = nextLong() & RAND_A_MASK;
            randB = nextLong() & RAND_B_SEED_MASK;
        }

        /**
         * Advance the same-timestamp monotonic state.
         *
         * <p>The seeded headroom makes this branch unreachable in practice; it
         * is kept for rigor. On overflow, the generator moves to the next
         * logical millisecond instead of wrapping {@code randB}, which would
         * knowingly violate the monotonicity and uniqueness assumptions for
         * values produced by this state instance.</p>
         */
        private void incrementCounter() {
            if (randB == RAND_B_MASK) {
                if (lastUnixTsMs == TIMESTAMP_MASK) {
                    throw new IllegalStateException("UUIDv7 counter overflow at maximum representable timestamp");
                }
                lastUnixTsMs++;
                reseed();
                return;
            }
            randB++;
        }

        private long nextLong() {
            splitMix64State += SPLITMIX64_GAMMA;
            return mix64(splitMix64State);
        }
    }

    /**
     * Per-thread state for the secure generator.
     *
     * <p>This state machine mirrors {@link GeneratorState} but draws its bits
     * from {@link SecureRandom}, both to seed a new timestamp and to choose a
     * positive random increment while the timestamp remains unchanged. That
     * follows the RFC 9562 "monotonic random" style more closely than
     * incrementing by one.</p>
     *
     * <p>Entropy is fetched from the provider in 512-byte blocks and buffered,
     * which amortizes the provider cost and its internal lock over dozens of
     * UUIDs; the earlier design paid a full {@code nextLong()} round-trip per
     * UUID. A payload consumes ten bytes and four increments share five
     * bytes. Each draw reserves its entire slice before reading it.</p>
     */
    static final class SecureGeneratorState {

        private static final int BUFFER_SIZE = 512;
        private static final int PAYLOAD_BYTES = 10;

        private SecureRandom secureRandom;
        private byte[] entropy = new byte[BUFFER_SIZE];
        private int position = BUFFER_SIZE;
        // A leading 1 marks the end, including for an all-zero group.
        private long increments = 1;

        private long lastUnixTsMs = -1L;
        private int randA;
        private long randB;

        SecureGeneratorState() {
            // Initialize the provider on first use, outside stripe pool initialization.
        }

        SecureGeneratorState(SecureRandom secureRandom) {
            this.secureRandom = Objects.requireNonNull(secureRandom);
        }

        SecureGeneratorState(SecureRandom secureRandom, long lastUnixTsMs, int randA, long randB) {
            this(secureRandom);
            this.lastUnixTsMs = lastUnixTsMs;
            this.randA = randA & RAND_A_MASK;
            this.randB = randB & RAND_B_MASK;
        }

        UUID nextUnordered(long unixTsMs) {
            int offset = take(PAYLOAD_BYTES);
            return new UUID(unorderedMsb(unixTsMs, offset), unorderedLsb(offset));
        }

        private long unorderedMsb(long unixTsMs, int offset) {
            return (unixTsMs << 16) | VERSION_BITS | readRandA(offset);
        }

        private long unorderedLsb(int offset) {
            return VARIANT_BITS | (readRandB(offset) & RAND_B_MASK);
        }

        private int readRandA(int offset) {
            return ((entropy[offset] & 0x0f) << 8) | (entropy[offset + 1] & 0xff);
        }

        private long readRandB(int offset) {
            return (long) LONG_BE.get(entropy, offset + 2);
        }

        /**
         * Produce the next UUID for the supplied (already normalized)
         * wall-clock millisecond using a {@link SecureRandom}-backed state
         * transition.
         */
        UUID next(long unixTsMs) {
            advance(unixTsMs);
            return new UUID(msb(), lsb());
        }

        void advance(long unixTsMs) {
            if (unixTsMs > lastUnixTsMs) {
                reseed(unixTsMs);
            } else {
                incrementCounter();
            }
        }

        long msb() {
            return (lastUnixTsMs << 16) | VERSION_BITS | randA;
        }

        long lsb() {
            return VARIANT_BITS | randB;
        }

        /**
         * Reinitialize the UUIDv7 random fields for a new logical timestamp.
         * The counter seed keeps its two most significant bits clear per
         * RFC 9562 Section 6.2.
         */
        private void reseed(long unixTsMs) {
            // A provider failure must leave the previous logical timestamp intact.
            int offset = take(PAYLOAD_BYTES);
            randA = readRandA(offset);
            randB = readRandB(offset) & RAND_B_SEED_MASK;
            lastUnixTsMs = unixTsMs;
        }

        /**
         * Advance the secure monotonic state.
         *
         * <p>The increment is a positive random value instead of a fixed step.
         * This keeps same-millisecond UUIDs ordered, but limits the next value
         * to 1024 candidates for consecutive outputs from the same state and
         * logical timestamp, unless the counter overflows.
         * If the increment would
         * overflow {@code randB}, the generator rolls forward to the next logical
         * millisecond and reseeds.</p>
         */
        private void incrementCounter() {
            long increment = nextSecure10Bits() + 1L;

            if (RAND_B_MASK - randB < increment) {
                if (lastUnixTsMs == TIMESTAMP_MASK) {
                    throw new IllegalStateException("UUIDv7 counter overflow at maximum representable timestamp");
                }
                reseed(lastUnixTsMs + 1);
                return;
            }
            randB += increment;
        }

        private int take(int bytes) {
            if (position > BUFFER_SIZE - bytes) {
                refill();
            }
            int offset = position;
            position += bytes;
            return offset;
        }

        private int nextSecure10Bits() {
            long group = increments;
            if (group == 1) {
                int offset = take(5);
                group = (1L << 40) | ((entropy[offset] & 0xffL) << 32)
                        | Integer.toUnsignedLong((int) INT_BE.get(entropy, offset + 1));
            }
            increments = group >>> 10;
            return (int) group & 0x03ff;
        }

        private void refill() {
            position = BUFFER_SIZE; // Invalidate the tail even if the provider throws.
            fillEntropy(entropy);
            position = 0;
        }

        private void fillEntropy(byte[] block) {
            if (secureRandom == null) {
                secureRandom = new SecureRandom();
            }
            secureRandom.nextBytes(block);
        }
    }
}
