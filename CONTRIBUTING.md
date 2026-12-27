# Contributing to UUIDv7

Bug reports, documentation fixes, reproducible examples and code changes are welcome. Please read
the [code of conduct](CODE_OF_CONDUCT.md) before participating.

## Choose a starting point

Search [existing issues](https://github.com/robsonkades/uuidv7/issues) for related work. If you find a match, add a
reproduction or a test case. Otherwise, [open an issue](https://github.com/robsonkades/uuidv7/issues/new) for a bug,
feature request or documentation problem.

For a bug, include the library version or commit, JDK build, operating system, expected result and actual result.
For ordering problems, include the generator method, whether calls shared an instance and which threads made them.

Small fixes can go straight to a pull request. For changes to the public API, UUID layout, ordering guarantees or
entropy source, opening an issue first helps others identify compatibility risks.

### Private reports

Keep suspected vulnerabilities out of public issues and pull requests. Follow the
[security reporting instructions](SECURITY.md#reporting-a-vulnerability) to contact the maintainer privately.

For a conduct concern, follow the [private reporting instructions](CODE_OF_CONDUCT.md#reporting-a-concern).

## Build and test

Fork the repository, clone your fork and create a branch from the latest `master`. Use **JDK 17 or later** and
**Maven**. Run commands from the repository root. Local verification skips artifact signing and requires no
publishing credentials.

| Goal | Command |
|---|---|
| Run the unit tests | `mvn test` |
| Run the tests and build the library, sources and Javadoc | `mvn -B -ntp verify "-Dgpg.skip=true"` |
| Generate HTML Javadoc | `mvn -q javadoc:javadoc` |
| Build the benchmark JAR | `mvn -B -ntp -Pbenchmarks -DskipTests package` |

The [build workflow](.github/workflows/maven.yml) checks JDK 17, 21 and 25. Use JDK 21 or later to exercise
virtual-thread tests. The [documentation index](docs/README.md) explains how to use the local build.

## Make a focused change

- Follow [`.editorconfig`](.editorconfig). Keep the library compatible with Java 17 and free of runtime dependencies
  beyond the JDK.
- Add JUnit Jupiter tests under `src/test/java` for changed behavior. For a bug fix, show that the test fails before
  the fix and passes afterward.
- For generator changes, check the affected [ordering and randomness guarantees](docs/ordering.md). Exercise repeated
  timestamps, clock rollback and counter overflow where relevant. For buffer writes, check nonzero offsets, invalid
  ranges and the bytes immediately outside the destination.
- For performance claims, use the [JMH benchmarks](docs/benchmarks.md). Compare the same workload before and after
  the change. Include the JDK, CPU, thread count, clock setting, throughput or latency, and allocation per operation.
- Update public Javadoc, the [API reference](docs/api.md) and [examples](docs/usage.md) when their contracts change.
  Identify examples that require a source build.

## Open a pull request

Target `master` and describe the problem, the change and how to verify it. Link any related issue. Run the verification
command for code changes and include the results or explain what prevented a check. For documentation-only edits,
preview the affected pages and follow the links.

Review the diff for unrelated changes, generated files, credentials and production data. Keep release tags and
publishing steps separate from contribution builds.

