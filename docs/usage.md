# Generate, encode and read UUIDv7 values

Use Java 17+ and the [1.4.0 dependency](../README.md#install).
Each example stands alone. Save it under
the public class name with a `.java` extension, or paste the method body into your application
with the listed imports.

## Put a batch after a record header

Reserve 16 bytes per UUID. The offset is a byte index and the count is the number of IDs.
This example leaves the first four bytes available for a record header and reads the
first ID back in the default big-endian byte order of `ByteBuffer`.

```java
import io.github.robsonkades.uuidv7.UUIDv7;

import java.nio.ByteBuffer;
import java.util.UUID;

public class BinaryBatch {
    public static void main(String[] args) {
        int header = 4;
        int count = 256;
        byte[] record = new byte[header + 16 * count];
        UUIDv7.fill(record, header, count);

        ByteBuffer input = ByteBuffer.wrap(record, header, 16 * count);
        UUID first = new UUID(input.getLong(), input.getLong());
        System.out.println(first.version() == 7 && first.variant() == 2);
    }
}
```

The check prints `true`. Use a count of `1` for one binary ID. In a loop, reuse the array
only after the consumer has finished reading it. `fill` writes directly into the array.
The `ByteBuffer` and `UUID` in this example are for reading the result.

## Keep one sequence per worker

Create a generator once per worker. Keep all access on that thread. The instance methods
share a sequence, so the first pair in this batch follows `previous`.

```java
import io.github.robsonkades.uuidv7.UUIDv7Generator;

import java.util.UUID;

public class WorkerIds {
    public static void main(String[] args) {
        UUIDv7Generator generator = UUIDv7Generator.create();
        String previous = generator.nextString();
        long[] pairs = new long[2 * 32];
        generator.fill(pairs, 0, 32);

        UUID first = new UUID(pairs[0], pairs[1]);
        System.out.println(previous.compareTo(first.toString()) < 0);
    }
}
```

The check prints `true`. For ID number `i` starting at zero, the two halves occupy
`pairs[2 * i]` and `pairs[2 * i + 1]`. For concurrent callers, use the static
`UUIDv7.fill` methods and give each caller its own destination range.

## Validate text and extract the timestamp

Use `UUID.fromString` to parse a string. For a protocol that requires canonical lowercase
UUIDv7 text, check the version, variant and exact round trip. The following example uses
the [RFC 9562 test vector](https://www.rfc-editor.org/rfc/rfc9562.html#appendix-A.6).

```java
import java.util.UUID;

public class ReadTimestamp {
    static long epochMillis(String text) {
        UUID id = UUID.fromString(text);
        if (id.version() != 7 || id.variant() != 2 || !id.toString().equals(text)) {
            throw new IllegalArgumentException("Expected a canonical lowercase UUIDv7");
        }
        return id.getMostSignificantBits() >>> 16;
    }

    public static void main(String[] args) {
        System.out.println(epochMillis("017f22e2-79b0-7cc3-98c4-dc0c0c07398f"));
    }
}
```

This prints `1645557742000`. Uppercase text fails the exact round-trip check. For a known
UUIDv7 object, the unsigned shift alone gives the embedded milliseconds. During a clock
rollback, this can be a [logical timestamp](ordering.md#when-the-clock-stops-or-moves-backwards).

## Write the same ID in binary and ASCII

Use `writeBytes` and `writeAscii` when two fields must represent the same
ID. Each call to a generation method consumes a new value.

```java
import io.github.robsonkades.uuidv7.UUIDv7;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public class EncodeRecord {
    public static void main(String[] args) {
        UUID id = UUIDv7.secureUnorderedUUID();
        byte[] record = new byte[16 + 36];
        UUIDv7.writeBytes(id, record, 0);
        UUIDv7.writeAscii(id, record, 16);

        ByteBuffer binary = ByteBuffer.wrap(record, 0, 16);
        UUID decoded = new UUID(binary.getLong(), binary.getLong());
        String text = new String(record, 16, 36, StandardCharsets.US_ASCII);
        System.out.println(id.equals(decoded) && id.toString().equals(text));
    }
}
```

The check prints `true`. If you only need a new fast ID as text, use
`UUIDv7.randomUUIDAscii(record, 16)` to write it directly. For a new binary ID with a
fresh random payload, use `UUIDv7.secureUnorderedUUID(record, 0)`. See the
[API reference](api.md) for the remaining output options.
