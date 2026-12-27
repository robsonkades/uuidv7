package io.github.robsonkades.uuidv7;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UUIDv7StateTest {

    @Test
    void batchesMatchScalarSequenceAcrossClockChangesAndCounterRollover() {
        for (long counter : new long[]{0, UUIDv7.RAND_B_MASK - 4, UUIDv7.RAND_B_MASK}) {
            for (long observed : new long[]{99, 100, 101}) {
                for (int count : new int[]{0, 1, 4, 5, 256}) {
                    UUIDv7.GeneratorState scalar = new UUIDv7.GeneratorState(123, 100, 7, counter);
                    UUIDv7.GeneratorState longsState = new UUIDv7.GeneratorState(123, 100, 7, counter);
                    UUIDv7.GeneratorState bytesState = new UUIDv7.GeneratorState(123, 100, 7, counter);
                    long[] longs = new long[2 * count + 2];
                    byte[] bytes = new byte[16 * count + 2];
                    Arrays.fill(longs, -1L);
                    Arrays.fill(bytes, (byte) -1);
                    longsState.fill(longs, 1, count, observed);
                    bytesState.fill(bytes, 1, count, observed);
                    ByteBuffer buffer = ByteBuffer.wrap(bytes);
                    buffer.position(1);
                    for (int i = 0; i < count; i++) {
                        UUID expected = scalar.next(observed);
                        assertEquals(expected, new UUID(longs[1 + 2 * i], longs[2 + 2 * i]));
                        assertEquals(expected, new UUID(buffer.getLong(), buffer.getLong()));
                    }
                    assertEquals(-1L, longs[0]);
                    assertEquals(-1L, longs[longs.length - 1]);
                    assertEquals((byte) -1, bytes[0]);
                    assertEquals((byte) -1, bytes[bytes.length - 1]);
                    UUID next = scalar.next(observed);
                    assertEquals(next, longsState.next(observed));
                    assertEquals(next, bytesState.next(observed));
                }
            }
        }
    }

    @Test
    void maximumTimestampExhaustionKeepsWrittenPrefixAndDoesNotWrap() {
        for (boolean binary : new boolean[]{false, true}) {
            UUIDv7.GeneratorState state = new UUIDv7.GeneratorState(
                    123, UUIDv7.TIMESTAMP_MASK, 7, UUIDv7.RAND_B_MASK - 1);
            long[] longs = new long[4];
            byte[] bytes = new byte[32];
            assertThrows(
                    IllegalStateException.class, () -> {
                        if (binary) {
                            state.fill(bytes, 0, 2, UUIDv7.TIMESTAMP_MASK);
                        } else {
                            state.fill(longs, 0, 2, UUIDv7.TIMESTAMP_MASK);
                        }
                    }
            );
            UUID expected = UUIDv7.assemble(UUIDv7.TIMESTAMP_MASK, 7, UUIDv7.RAND_B_MASK);
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            assertEquals(
                    expected, binary ? new UUID(buffer.getLong(), buffer.getLong())
                            : new UUID(longs[0], longs[1])
            );
            assertEquals(0, binary ? buffer.getLong() : longs[2]);
            assertEquals(0, binary ? buffer.getLong() : longs[3]);
            assertThrows(IllegalStateException.class, () -> state.next(UUIDv7.TIMESTAMP_MASK));
        }
    }

    @Test
    void reservationFailureLeavesStateUnchanged() {
        UUIDv7.GeneratorState state = new UUIDv7.GeneratorState(123, 100, 7, UUIDv7.RAND_B_MASK - 4);
        assertFalse(state.tryReserve(5, 99));
        assertEquals(UUIDv7.assemble(100, 7, UUIDv7.RAND_B_MASK - 3), state.next(99));
        assertTrue(state.tryReserve(3, 99));
        assertEquals(UUIDv7.RAND_B_MASK, state.randB);
        assertTrue(state.tryReserve(Integer.MAX_VALUE, 101));
        assertEquals(101, state.lastUnixTsMs);
        assertTrue(state.randB <= UUIDv7.RAND_B_MASK);
    }

    @Test
    void monotonicStateHandlesFrozenClockRollbackAndRecovery() {
        UUIDv7.GeneratorState fast = new UUIDv7.GeneratorState(123);
        UUIDv7.SecureGeneratorState secure = new UUIDv7.SecureGeneratorState(new PatternRandom(new byte[16]));
        UUID lastFast = null;
        UUID lastSecure = null;
        long logical = 0;
        for (long observed : new long[]{100, 100, 100, 50, 99, 100, 101, 200}) {
            logical = Math.max(logical, observed);
            UUID nextFast = fast.next(observed);
            UUID nextSecure = secure.next(observed);
            assertEquals(logical, UUIDv7.extractUnixTimestamp(nextFast));
            assertEquals(logical, UUIDv7.extractUnixTimestamp(nextSecure));
            if (lastFast != null) {
                assertTrue(UUIDv7.compareUnsigned(lastFast, nextFast) < 0);
                assertTrue(UUIDv7.compareUnsigned(lastSecure, nextSecure) < 0);
            }
            lastFast = nextFast;
            lastSecure = nextSecure;
        }
    }

    @Test
    void unorderedModeUsesAll74BitsAndRefreshesAcrossBufferBoundaries() {
        byte[] pattern = new byte[512];
        for (int i = 0; i < 51; i += 2) {
            Arrays.fill(pattern, 10 * i, 10 * i + 10, (byte) -1);
        }
        PatternRandom random = new PatternRandom(pattern);
        UUIDv7.SecureGeneratorState state = new UUIDv7.SecureGeneratorState(random);
        for (int i = 0; i < 103; i++) {
            long observed = 102 - i;
            UUID uuid = state.nextUnordered(observed);
            boolean ones = (i % 51) % 2 == 0;
            assertEquals(
                    UUIDv7.assemble(
                            observed, ones ? UUIDv7.RAND_A_MASK : 0,
                            ones ? UUIDv7.RAND_B_MASK : 0
                    ), uuid
            );
            assertEquals(1 + i / 51, random.refills);
        }
        assertEquals(3, random.refills);
    }

    @Test
    void unorderedPayloadMapsEachRandomBitExactlyOnce() {
        // With just one source bit set, every payload bit must be reachable
        // exactly once. Six source bits are masked out by the field widths.
        Set<UUID> payloads = new HashSet<>();
        for (int bit = 0; bit < 80; bit++) {
            byte[] input = new byte[10];
            input[bit / 8] = (byte) (1 << (bit % 8));
            UUIDv7.SecureGeneratorState state = new UUIDv7.SecureGeneratorState(new PatternRandom(input));
            UUID value = state.nextUnordered(42);
            assertEquals(7, value.version());
            assertEquals(2, value.variant());
            assertEquals(42, UUIDv7.extractUnixTimestamp(value));
            int setBits = Integer.bitCount(UUIDv7.extractRandA(value)) + Long.bitCount(UUIDv7.extractRandB(value));
            if (setBits != 0) {
                assertEquals(1, setBits);
                assertTrue(payloads.add(value));
            }
        }
        assertEquals(74, payloads.size());
    }

    @Test
    void unorderedCallsLeaveMonotonicTimestampAndCounterIntact() {
        UUIDv7.SecureGeneratorState state = new UUIDv7.SecureGeneratorState(new PatternRandom(new byte[16]));
        UUID first = state.next(100);
        for (int i = 0; i < 40; i++) {
            assertEquals(200, UUIDv7.extractUnixTimestamp(state.nextUnordered(200)));
        }
        UUID next = state.next(99);
        assertEquals(first.getMostSignificantBits(), next.getMostSignificantBits());
        assertEquals(first.getLeastSignificantBits() + 1, next.getLeastSignificantBits());
    }

    @Test
    void unorderedPayloadRefillsWhenOnlyTwoEntropyBytesRemain() {
        byte[] pattern = new byte[16];
        Arrays.fill(pattern, (byte) -1);
        PatternRandom random = new PatternRandom(pattern);
        UUIDv7.SecureGeneratorState state = new UUIDv7.SecureGeneratorState(random);
        state.next(100); // 10 bytes for initial seeding
        for (int i = 0; i < 400; i++) {
            state.next(100); // 500 bytes for increments
        }
        assertEquals(1, random.refills);
        assertEquals(
                UUIDv7.assemble(99, UUIDv7.RAND_A_MASK, UUIDv7.RAND_B_MASK),
                state.nextUnordered(99)
        );
        assertEquals(2, random.refills);
    }

    @Test
    void incrementsUseAllFourTenBitGroupsAcrossRefills() {
        // Four distinct groups, including the two endpoints, packed into five bytes.
        byte[] bytes = new byte[512];
        for (int i = 0; i < 510; i += 5) {
            bytes[i] = (byte) 0xff;
            bytes[i + 1] = (byte) 0xc0;
            bytes[i + 2] = 0x10;
            bytes[i + 3] = 0x08;
            bytes[i + 4] = 0;
        }
        PatternRandom random = new PatternRandom(bytes);
        UUIDv7.SecureGeneratorState state = new UUIDv7.SecureGeneratorState(random, 100, 0, 0);
        int[] increments = {1, 3, 2, 1024};
        long counter = 0;
        for (int i = 0; i < 820; i++) {
            counter += increments[i % 4];
            assertEquals(counter, UUIDv7.extractRandB(state.next(100)));
            assertEquals(1 + i / 408, random.refills);
        }
    }

    @Test
    void packedIncrementsSurviveAnInterleavedUnorderedRefill() {
        byte[] pattern = new byte[512];
        pattern[2] = 0x10;
        pattern[3] = 0x08;
        PatternRandom random = new PatternRandom(pattern);
        UUIDv7.SecureGeneratorState state = new UUIDv7.SecureGeneratorState(random, 100, 7, 0);
        assertEquals(1, UUIDv7.extractRandB(state.next(100)));
        for (int i = 0; i < 51; i++) {
            state.nextUnordered(101);
        }
        assertEquals(2, random.refills);
        assertEquals(UUIDv7.assemble(100, 7, 4), state.next(99));
        assertEquals(UUIDv7.assemble(100, 7, 6), state.next(99));
    }

    @Test
    void failedSeedDoesNotCommitTimestampOrExposePartialEntropy() {
        SecureRandom failing = new SecureRandom() {
            private boolean first = true;

            @Override
            public void nextBytes(byte[] bytes) {
                if (first) {
                    first = false;
                    bytes[0] = 1;
                    throw new IllegalStateException("provider failed");
                }
                Arrays.fill(bytes, (byte) -1);
            }
        };
        UUIDv7.SecureGeneratorState state = new UUIDv7.SecureGeneratorState(failing);
        assertThrows(IllegalStateException.class, () -> state.next(100));
        assertEquals(UUIDv7.assemble(100, UUIDv7.RAND_A_MASK, UUIDv7.RAND_B_SEED_MASK), state.next(100));
    }

    @Test
    void timestampNormalizationPreservesRepresentableBoundaries() {
        assertEquals(0, UUIDv7.extractUnixTimestamp(UUIDv7.assemble(-1, 0, 0)));
        assertEquals(
                UUIDv7.TIMESTAMP_MASK,
                UUIDv7.extractUnixTimestamp(UUIDv7.assemble(UUIDv7.TIMESTAMP_MASK, 0, 0))
        );
        assertThrows(
                IllegalStateException.class,
                () -> UUIDv7.assemble(UUIDv7.TIMESTAMP_MASK + 1, 0, 0)
        );
    }

    @Test
    void secureIncrementBoundariesAndOverflowAreDeterministic() {
        for (int value : new int[]{0, 255}) {
            byte[] pattern = new byte[16];
            Arrays.fill(pattern, (byte) value);
            int increment = value == 0 ? 1 : 1024;
            UUIDv7.SecureGeneratorState state = new UUIDv7.SecureGeneratorState(
                    new PatternRandom(pattern), 100, 7, UUIDv7.RAND_B_MASK - increment);
            assertEquals(UUIDv7.RAND_B_MASK, UUIDv7.extractRandB(state.next(100)));
            UUID rolled = state.next(99);
            assertEquals(101, UUIDv7.extractUnixTimestamp(rolled));
            assertTrue(UUIDv7.extractRandB(rolled) <= UUIDv7.RAND_B_SEED_MASK);
            UUIDv7.SecureGeneratorState exhausted = new UUIDv7.SecureGeneratorState(
                    new PatternRandom(pattern), UUIDv7.TIMESTAMP_MASK, 7, UUIDv7.RAND_B_MASK);
            assertThrows(IllegalStateException.class, () -> exhausted.next(UUIDv7.TIMESTAMP_MASK));
        }
    }

    @Test
    void securePublicAliasesShareAnOrderedSequence() {
        UUID first = UUIDv7.secureRandomUUID();
        UUID second = UUIDv7.secureMonotonicUUID();
        UUID unordered = UUIDv7.secureUnorderedUUID();
        UUID third = UUIDv7.secureRandomUUID();
        assertTrue(UUIDv7.compareUnsigned(first, second) < 0);
        assertTrue(UUIDv7.compareUnsigned(second, third) < 0);
        assertEquals(7, unordered.version());
        assertEquals(2, unordered.variant());
    }

    @Test
    void bufferOutputsPreserveTheCallingThreadsSequences() {
        checkBufferOutputs();
        UUIDv7Generator generator = UUIDv7Generator.create();
        UUID first = generator.next();
        byte[] ascii = new byte[36];
        generator.nextAscii(ascii, 0);
        UUID second = UUID.fromString(new String(ascii, StandardCharsets.US_ASCII));
        assertTrue(UUIDv7.compareUnsigned(first, second) < 0);
        assertTrue(UUIDv7.compareUnsigned(second, generator.next()) < 0);
        assertThrows(IndexOutOfBoundsException.class, () -> generator.nextAscii(ascii, 1));
    }

    private static void checkBufferOutputs() {
        byte[] dst = new byte[38];
        Arrays.fill(dst, (byte) -1);
        UUID first = UUIDv7.randomUUID();
        UUIDv7.randomUUIDAscii(dst, 1);
        String text = new String(dst, 1, 36, StandardCharsets.US_ASCII);
        UUID ascii = UUID.fromString(text);
        assertEquals(ascii.toString(), text);
        assertTrue(UUIDv7.compareUnsigned(first, ascii) < 0);
        assertTrue(UUIDv7.compareUnsigned(ascii, UUIDv7.randomUUID()) < 0);
        assertEquals(-1, dst[0]);
        assertEquals(-1, dst[37]);

        Arrays.fill(dst, (byte) -1);
        UUID previous = UUIDv7.secureRandomUUID();
        UUIDv7.secureMonotonicUUID(dst, 1);
        UUIDv7.secureUnorderedUUID(dst, 17);
        ByteBuffer reader = ByteBuffer.wrap(dst, 1, 32);
        UUID ordered = new UUID(reader.getLong(), reader.getLong());
        UUID unordered = new UUID(reader.getLong(), reader.getLong());
        assertEquals(7, ordered.version());
        assertEquals(2, ordered.variant());
        assertEquals(7, unordered.version());
        assertEquals(2, unordered.variant());
        assertTrue(UUIDv7.compareUnsigned(previous, ordered) < 0);
        assertTrue(UUIDv7.compareUnsigned(ordered, UUIDv7.secureMonotonicUUID()) < 0);
        assertEquals(-1, dst[0]);
        assertEquals(-1, dst[33]);
    }

    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void virtualThreadsExerciseAllGenerationContracts() throws Exception {
        ExecutorService executor;
        try {
            executor = (ExecutorService) Executors.class
                    .getMethod("newVirtualThreadPerTaskExecutor").invoke(null);
        } catch (NoSuchMethodException e) {
            Assumptions.assumeTrue(false, "requires Java 21+");
            return;
        }
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < 128; t++) {
                futures.add(executor.submit(() -> {
                    UUID previous = UUIDv7.randomUUID();
                    long[] longs = new long[32];
                    UUIDv7.fill(longs, 0, 16);
                    for (int i = 0; i < 16; i++) {
                        UUID current = new UUID(longs[2 * i], longs[2 * i + 1]);
                        assertTrue(UUIDv7.compareUnsigned(previous, current) < 0);
                        previous = current;
                    }
                    byte[] bytes = new byte[256];
                    UUIDv7.fill(bytes, 0, 16);
                    ByteBuffer buffer = ByteBuffer.wrap(bytes);
                    for (int i = 0; i < 16; i++) {
                        UUID current = new UUID(buffer.getLong(), buffer.getLong());
                        assertTrue(UUIDv7.compareUnsigned(previous, current) < 0);
                        previous = current;
                    }
                    assertTrue(UUIDv7.compareUnsigned(
                            previous,
                            UUID.fromString(UUIDv7.randomUUIDString())
                    ) < 0);
                    securePublicAliasesShareAnOrderedSequence();
                    checkBufferOutputs();
                }));
            }
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @Timeout(10)
    void secureStripeCanUseLastPayloadDuringSlowRefill() throws Exception {
        CountDownLatch filling = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        SecureRandom source = new SecureRandom() {
            int fills;

            @Override
            public void nextBytes(byte[] bytes) {
                Arrays.fill(bytes, (byte) ++fills);
                if (fills == 2) {
                    filling.countDown();
                    try {
                        assertTrue(release.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(e);
                    }
                }
            }
        };
        UUIDv7.SecureStripe stripe = new UUIDv7.SecureStripe(new UUIDv7.SecureGeneratorState(source));
        for (int i = 0; i < 50; i++) {
            stripe.nextUnordered(100);
        }
        var pool = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(2));
        try {
            Future<UUID> producer = pool.submit(() -> stripe.nextUnordered(100));
            assertTrue(filling.await(2, TimeUnit.SECONDS));
            Future<UUID> tail = pool.submit(() -> stripe.next(101));
            assertEquals(UUIDv7.assemble(101, 0x101, 0x0101010101010101L), tail.get(2, TimeUnit.SECONDS));
            release.countDown();
            assertEquals(UUIDv7.assemble(100, 0x202, 0x0202020202020202L), producer.get(2, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void failedStripeRefillDiscardsPartialOutputAndAllowsRetry() {
        SecureRandom source = new SecureRandom() {
            int fills;

            @Override
            public void nextBytes(byte[] bytes) {
                if (++fills == 1) {
                    bytes[0] = 0x0f;
                    throw new IllegalStateException("provider failed");
                }
                Arrays.fill(bytes, (byte) 0);
            }
        };
        UUIDv7.SecureStripe stripe = new UUIDv7.SecureStripe(new UUIDv7.SecureGeneratorState(source));
        assertThrows(IllegalStateException.class, () -> stripe.next(100));
        assertFalse(stripe.lock.isLocked());
        assertEquals(UUIDv7.assemble(99, 0, 0), stripe.next(99));
    }

    @Test
    @Timeout(15)
    void sharedSecureStripeKeepsPayloadsDisjointUnderContention() throws Exception {
        SecureRandom sequence = new SecureRandom() {
            long next;

            @Override
            public void nextBytes(byte[] bytes) {
                ByteBuffer block = ByteBuffer.wrap(bytes);
                while (block.remaining() >= 10) {
                    block.putShort((short) 0).putLong(++next);
                }
            }
        };
        UUIDv7.SecureStripe stripe = new UUIDv7.SecureStripe(new UUIDv7.SecureGeneratorState(sequence));
        int threads = 8;
        int count = 2048;
        var pool = new ThreadPoolExecutor(threads, threads, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(threads));
        CountDownLatch start = new CountDownLatch(1);
        Set<Long> seen = ConcurrentHashMap.newKeySet();
        try {
            List<Future<?>> workers = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                workers.add(pool.submit(() -> {
                    assertTrue(start.await(2, TimeUnit.SECONDS));
                    for (int i = 0; i < count; i++) {
                        long payload = UUIDv7.extractRandB(stripe.nextUnordered(100));
                        assertTrue(payload > 0 && payload <= threads * count);
                        assertTrue(seen.add(payload));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> worker : workers) {
                worker.get(10, TimeUnit.SECONDS);
            }
            assertEquals(threads * count, seen.size());
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void stripeReleasesLockOnTimestampExhaustion() {
        for (boolean binary : new boolean[]{false, true}) {
            UUIDv7.FastStripe stripe = new UUIDv7.FastStripe();
            stripe.state.lastUnixTsMs = UUIDv7.TIMESTAMP_MASK;
            stripe.state.randB = UUIDv7.RAND_B_MASK - 1;
            assertThrows(
                    IllegalStateException.class, () -> {
                        if (binary) {
                            stripe.fill(new byte[32], 0, 2, UUIDv7.TIMESTAMP_MASK);
                        } else {
                            stripe.fill(new long[4], 0, 2, UUIDv7.TIMESTAMP_MASK);
                        }
                    }
            );
            assertFalse(stripe.lock.isLocked());
        }
    }

    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void concurrentMixedBatchesOnOneStripeStayUniqueAndOrderedPerCaller() throws Exception {
        UUIDv7.FastStripe stripe = new UUIDv7.FastStripe();
        // Force the shared slow path before exercising reservations.
        stripe.state.lastUnixTsMs = 100;
        stripe.state.randB = UUIDv7.RAND_B_MASK - 2;
        int threads = 8;
        int rounds = 100;
        int batch = 32;
        Set<UUID> seen = ConcurrentHashMap.newKeySet();
        CountDownLatch start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    UUID previous = null;
                    long[] longs = new long[batch * 2];
                    byte[] bytes = new byte[batch * 16];
                    for (int r = 0; r < rounds; r++) {
                        boolean binary = r % 2 == 0;
                        if (binary) {
                            stripe.fill(bytes, 0, batch, 100);
                        } else {
                            stripe.fill(longs, 0, batch, 100);
                        }
                        ByteBuffer buffer = ByteBuffer.wrap(bytes);
                        for (int i = 0; i < batch; i++) {
                            UUID next = binary ? new UUID(buffer.getLong(), buffer.getLong())
                                    : new UUID(longs[2 * i], longs[2 * i + 1]);
                            assertEquals(7, next.version());
                            assertEquals(2, next.variant());
                            if (previous != null) {
                                assertTrue(UUIDv7.compareUnsigned(previous, next) < 0);
                            }
                            assertTrue(seen.add(next));
                            previous = next;
                        }
                        UUID single = stripe.next(100);
                        assertTrue(UUIDv7.compareUnsigned(previous, single) < 0);
                        assertTrue(seen.add(single));
                        previous = single;
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(threads * rounds * (batch + 1), seen.size());
    }

    private static final class PatternRandom extends SecureRandom {
        private final byte[] pattern;
        private int position;
        private int refills;

        PatternRandom(byte[] pattern) {
            this.pattern = pattern;
        }

        @Override
        public void nextBytes(byte[] bytes) {
            refills++;
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] = pattern[position++ % pattern.length];
            }
        }
    }
}
