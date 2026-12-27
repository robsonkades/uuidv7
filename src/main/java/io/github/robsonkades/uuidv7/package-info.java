/**
 * Provides UUID version 7 generators for Java 17 and later.
 *
 * <p>Start with {@link io.github.robsonkades.uuidv7.UUIDv7#randomUUID()}
 * for a database key or event ID. Use
 * {@link io.github.robsonkades.uuidv7.UUIDv7Generator} to keep a separate
 * sequence in a single-threaded worker.</p>
 *
 * <p>The first 48 bits contain Unix epoch milliseconds. For a known UUIDv7,
 * {@code id.getMostSignificantBits() >>> 16} retrieves this value. For
 * external input, first check {@code id.version() == 7} and
 * {@code id.variant() == 2}. A monotonic generator can retain a logical
 * timestamp during clock rollback.</p>
 *
 * <p>Ordering refers to unsigned, big-endian byte order, which also matches
 * lexicographic order of canonical lowercase strings. Each monotonic
 * sequence advances independently. All modes expose a timestamp, so keep
 * authentication credentials separate from these identifiers.</p>
 *
 * @see io.github.robsonkades.uuidv7.UUIDv7
 * @see io.github.robsonkades.uuidv7.UUIDv7Generator
 * @see <a href="https://www.rfc-editor.org/rfc/rfc9562.html#section-5.7">RFC 9562, UUIDv7 layout</a>
 */
package io.github.robsonkades.uuidv7;
