# Validation — Baam 0.1.0

Date: 2027-01-01. Results below describe this workspace run, not a production certification.

## Server

- Toolchain for final Linux binaries: Go 1.27.5, downloaded from the official Go distribution and checked against the official SHA-256 metadata.
- `go vet ./...`: passed.
- `go test -race -cover ./...`: passed. `internal/app` statement coverage: 58.7%; CLI package coverage: 23.8%. CLI runtime paths were also checked by the separate binary smoke test below.
- Integration suite against real PostgreSQL 17.6: passed.
- Integration suite against real MariaDB 11.4.5: passed, using utf8mb4/InnoDB tables.
- `govulncheck ./...` after dependency upgrades: **No vulnerabilities found.** This is a point-in-time known-vulnerability database check, not an independent security audit or proof that all code is vulnerability-free.
- Test coverage includes cursor pagination, cross-user access denial, idempotent sends, encrypted persistence, editing/hidden deletion, invitation privacy and acceptance, channel permissions, protected owner role, role limits and session revocation, voting uniqueness, story contact/block visibility, four-image limits, media forwarding permissions, authenticated HTTP ranges, ciphertext tamper rejection, WebSocket events and durable inbox creation.
- Retention tests exercise messages-only, files-only, both, preview, physical file removal, active-avatar protection and protection of a file referenced by a recent message.
- Report reason encryption and admin-only report reads are tested. Environment-file parsing preserves literal dollar signs and Persian text.

## Executable artifacts

- Linux amd64 and arm64 binaries were cross-built with `CGO_ENABLED=0`, `-trimpath`, `-buildvcs=false` and version 0.1.0.
- ELF inspection confirms both are statically linked. amd64 `version` and `keygen` commands ran successfully; generated keys decode to 32 bytes.
- The final amd64 binary was run against real PostgreSQL. Migration, administrator creation, login, private group creation, Persian text message, arbitrary binary document upload, authorized byte-range download (206), and bounded history pagination passed.
- arm64 was built and its ELF architecture checked; it was not executed on arm64 hardware.
- Installer/release scripts pass `bash -n`. The installer was not executed against the host operating system, and Nginx/TLS configs were not deployed.

## Android

- Both `assembleFossDebug` and `assembleGmsDebug` built successfully with JDK 21, Gradle 9.4.1, AGP 9.2.0 and Android API 37.
- `lintFossDebug` and `lintGmsDebug` passed without errors. 18 nonblocking lint warnings remain per flavor (newer dependency/plugin versions and KTX style); there are no lint errors.
- minSdk is 23, compileSdk and targetSdk are 37.
- The FOSS flavor does not include Firebase Messaging/Google Play Services dependencies. GMS registration is optional and requires the developer's public Firebase project settings at build time plus server-side private credentials.
- APK signature verification passed using both v1 and v2 schemes; v1 verification reports the usual unsigned META-INF metadata warnings.
- APKs are debug-signed review builds. A production signing key is not included.
- No physical-device, emulator, Compose UI instrumentation or end-to-end Android-to-server test was performed. Compatibility across all Android 6–17 devices, OEM battery policies, TLS root stores and media codecs remains to be tested.
- No real Firebase service account/device-token delivery test was performed.

## Operational boundaries

No load test or million-connection result is claimed. Ubuntu 24.04/26.04 installation, Docker image builds, reverse-proxy deployment, certificate issuance/renewal, backup restoration and failure recovery require operator testing. The app uses server-side AES-GCM encryption at rest; it is not E2EE. Instant background notifications without a platform push provider are not guaranteed. The binary archive does not contain a database server, Ubuntu package repository, Nginx or TLS certificates.
