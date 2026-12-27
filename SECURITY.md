# UUIDv7 security

## Reporting a vulnerability

Email [robsonkades@outlook.com](mailto:robsonkades@outlook.com?subject=UUIDv7%20security%20report) privately with the
subject **UUIDv7 security report**. Keep vulnerability details out of public issues, pull requests and benchmark logs.

Include the affected library version or commit, JDK build, generator method, expected behavior and security impact.
If possible, provide a minimal reproduction using synthetic data. Mention the thread model, clock setting and
randomness provider if they affect the result. Remove credentials, production identifiers and private data.

## Before deployment

Authorize access to each resource independently of its UUID. Every UUIDv7 exposes a millisecond timestamp.
Use separate credentials for authentication, password resets and bearer tokens.
See [RFC 9562, Security Considerations](https://www.rfc-editor.org/rfc/rfc9562.html#section-8).

- The fast generator and `UUIDv7Generator` use a predictable counter within a logical millisecond.
- `secureMonotonicUUID()` and its alias `secureRandomUUID()` use securely seeded counters. Within the same logical
  millisecond, the next step from a state is between 1 and 1024.
- `secureUnorderedUUID()` draws 74 fresh random payload bits for each UUID. The timestamp remains visible.

Review [ordering and randomness](docs/ordering.md) before choosing a generator. Avoid starting multiple processes
from a snapshot that contains initialized generator state. Restoring the same state can repeat a sequence.
