# UUIDv7

[![Maven Central](https://img.shields.io/maven-central/v/io.github.robsonkades/uuidv7)](https://central.sonatype.com/artifact/io.github.robsonkades/uuidv7)
[![Build status](https://github.com/robsonkades/uuidv7/actions/workflows/maven.yml/badge.svg)](https://github.com/robsonkades/uuidv7/actions/workflows/maven.yml)
[![Javadoc](https://javadoc.io/badge2/io.github.robsonkades/uuidv7/javadoc.svg)](https://javadoc.io/doc/io.github.robsonkades/uuidv7)
[![MIT license](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

Generate [UUID version 7](https://www.rfc-editor.org/rfc/rfc9562.html#section-5.7) identifiers
for database keys, events and messages on **Java 17+**. The library has no runtime dependencies
beyond the JDK. Get a `java.util.UUID`, a canonical string or a batch in a reusable array.

## Install

### Maven

Add this dependency to the `<dependencies>` section of `pom.xml`.

```xml
<dependency>
  <groupId>io.github.robsonkades</groupId>
  <artifactId>uuidv7</artifactId>
  <version>1.4.0</version>
</dependency>
```

### Gradle Kotlin DSL

With Maven Central enabled, add the dependency to `build.gradle.kts`.

```kotlin
dependencies {
    implementation("io.github.robsonkades:uuidv7:1.4.0")
}
```

On the module path, add `requires io.github.robsonkades.uuidv7;` to `module-info.java`.

## Generate your first UUID

```java
import io.github.robsonkades.uuidv7.UUIDv7;

import java.util.UUID;

public class Example {
    public static void main(String[] args) {
        UUID id = UUIDv7.randomUUID();
        System.out.println(id);
        System.out.println(id.version());
    }
}
```

The first line is a UUID such as `017f22e2-79b0-7cc3-98c4-dc0c0c07398f`. The second is `7`.
Use `id.toString()` to format that same ID. Calling `UUIDv7.randomUUIDString()` generates a new one.

## Choose a generator

| When you need                       | Use                               | Ordering                     |
|-------------------------------------|-----------------------------------|------------------------------|
| A database key or event ID          | `UUIDv7.randomUUID()`             | Fast sequence per thread     |
| A new ID as lowercase text          | `UUIDv7.randomUUIDString()`       | Same fast sequence           |
| A batch in a `byte[]` or `long[]`   | `UUIDv7.fill(dst, offset, count)` | Same fast sequence           |
| A sequence owned by one worker      | `UUIDv7Generator.create()`        | Per instance                 |
| Securely seeded, increasing IDs     | `UUIDv7.secureMonotonicUUID()`    | Separate sequence per thread |
| 74 fresh random payload bits per ID | `UUIDv7.secureUnorderedUUID()`    | Unordered                    |

The static methods are thread-safe. Keep each `UUIDv7Generator` confined to one worker.
Ordered sequences increase even during clock rollback. There is **no global order** across
threads, generators or processes.

`UUIDv7.secureRandomUUID()` is an alias for `secureMonotonicUUID()`. Within one logical
millisecond, each step adds only 1 to 1024 to the counter. All modes expose a timestamp.
Keep authentication tokens separate from UUIDs.

## Documentation

- [Usage examples](docs/usage.md) cover binary batches, ASCII output, parsing and timestamps.
- [API reference](docs/api.md) lists buffer sizes, errors, clock settings and methods added in 1.4.0.
- [Ordering and randomness](docs/ordering.md) explains clock rollback and virtual threads.
- [Benchmark results](docs/benchmarks.md) cover throughput, allocation and how to reproduce the runs.

See the [documentation index](docs/README.md) for build instructions and local Javadoc.
