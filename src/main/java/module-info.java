/**
 * Generates time-ordered UUIDs using the version 7 layout of
 * <a href="https://www.rfc-editor.org/rfc/rfc9562.html#section-5.7">RFC 9562</a>.
 *
 * <p>Applications on the module path can add the following directive to
 * {@code module-info.java}.</p>
 * <pre>{@code
 * requires io.github.robsonkades.uuidv7;
 * }</pre>
 *
 * @see io.github.robsonkades.uuidv7.UUIDv7
 * @see io.github.robsonkades.uuidv7.UUIDv7Generator
 */
module io.github.robsonkades.uuidv7 {
    exports io.github.robsonkades.uuidv7;
}
