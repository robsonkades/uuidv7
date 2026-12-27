# UUIDv7 documentation

Start with [installation and your first UUID](../README.md#install) for Java 17 or later.
The examples use version 1.4.0. The [API reference](api.md) identifies methods added since 1.3.0.

## Use the library

- [Generate and encode IDs](usage.md) shows how to fill an array, preserve an ID across formats,
  validate text and read a timestamp.
- [API reference](api.md) lists the public methods by class, including offsets, exceptions and
  the [cached clock setting](api.md#cached-clock).
- [Ordering and randomness](ordering.md) explains what a sorted ID can tell you about event
  order, how virtual threads share state and when each mode draws random bits.
- [Javadoc for 1.4.0](https://javadoc.io/doc/io.github.robsonkades/uuidv7/1.4.0/index.html)
  covers the released Java API.

## Build from source

From the repository root, use Maven and JDK 17 or later. Use JDK 21+ to exercise the
virtual-thread tests. The [build workflow](../.github/workflows/maven.yml) runs on 17, 21 and 25.

```sh
mvn -B -ntp verify -Dgpg.skip=true
```

This runs the tests and builds the library, sources and Javadoc under `target/`.
The JAR name uses the version in [pom.xml](../pom.xml). To try a local build, put
the library JAR on the classpath and remove any other version of UUIDv7.

To generate just the HTML API documentation, run the following command and open
`target/site/apidocs/index.html`.

```sh
mvn -q javadoc:javadoc
```

## Measure performance

[Run the benchmarks](benchmarks.md) to compare output formats, thread counts and allocations.
The [September 2026 results](benchmarks-2026-09.md) preserve the original comparison with other
libraries and include the machine and JVM settings used for that run.
