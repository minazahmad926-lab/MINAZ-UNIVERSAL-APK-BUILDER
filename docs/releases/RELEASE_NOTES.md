# Release Notes — MINAZ Universal APK Builder v1.0

## Included Features
- **Safe Project Intake**: SAF `.zip` import (Zip Slip + compression-ratio Zip Bomb guarded + cancellation), SAF folder tree import, Git HTTPS cloning with branch/tag/commit ref selection, duplicate conflict backup/overwrite dialog, and starter Android Gradle project creation.
- **Read-Only Project Scanner & Intelligence**: Multi-technology scanner for Android Gradle (single & multi-module), Flutter, React Native, NDK/CMake, and Unity projects with `libs.versions.toml` parsing, convention plugins, SBOM license hints, duplicate resource scan, task discovery, deterministic `projectHash`, and build script security audit.
- **Honest Capability Matrix & Compatibility Resolver**: Exact AGP <-> Gradle <-> JDK matrix, manifest SHA-256 seals, and capability tier classification without unsafe Gradle fallbacks.
- **Verified Toolchain Manager**: Fail-closed SHA-256 verification, `.tar.gz` (`TarSecurity`) and `.zip` (`ZipSecurity`) safe extraction, `ElfInspector` Bionic vs. glibc checks, atomic rollback swaps, local archive import, and single/batch deletion.
- **Serialized Build Engine & Crash Recovery**: `Mutex`-serialized `BuildOrchestrator`, non-blocking `Channel` log batching, hard timeout watchdog, `/proc` descendant tree kill, memory/thermal probes, grounded ETA, relaunch stale-state reconciliation, and `BuildExecutionService` foreground service (`dataSync`) with Cancel action.
- **Error Analyzer & Safe Patching**: Offline deterministic `BuildErrorClassifier` with `Line N:` citations, optional Firebase AI Logic (`gemini-4-hydrogen` + `gemini-3.5-flash-lite` failover) advisory diffs with citations/confidence, user-approved `.bak` patching, and rollback.
- **Cryptographic APK Validator, Keystore Manager & Diagnostics**: Binary AXML manifest parser, v1 JAR & v2/v3 APK Signature Block `Signature.verify` + cert SHA-256 fingerprint, ABI/size breakdown, installed-package collision warnings, `CharArray` zero-wipe in `SigningManager`, disk cleanup preview, opt-in telemetry, and diagnostic bundle export.

## Known Limitations
- On stock Android API 29+, SELinux W^X blocks `execve()` on ELF binaries stored in `filesDir`, and standard upstream `aarch64` Linux JDK/Build-Tools tarballs link against `glibc` rather than Android `Bionic`. `EnvironmentValidator` and `ElfInspector` probe and report these constraints honestly before execution.
- Raw Unity projects require external Unity Editor export to Android Gradle format before building.
- Physical ARM64 device execution, live remote HTTPS toolchain downloads, and remote GitHub/GitLab CI runner execution must be verified on target hardware/runners.
