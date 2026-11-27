# QuickJS

Version: 2026-06-04. Upstream: https://bellard.org/quickjs/

Source archive: https://bellard.org/quickjs/quickjs-2026-06-04.tar.xz

SHA-256: `b376e839b322978313d929fd20663b11ba58b75df5a46c126dd19ea2fa70ad2a`. MIT license: [LICENSE](LICENSE).

The engine C files and headers are unmodified. The CLI, quickjs-libc (filesystem/process APIs) and module loader are not linked. Our bridge is in ../sourceQuickJs/. Build with the Apple SDK using the Gradle target-specific task; no prebuilt binary or network download is needed during builds.
