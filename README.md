# MINAZ Universal APK Builder

Android-native mobile build automation platform built with Kotlin, Jetpack Compose, Material 3, Room, OkHttp, and Firebase AI Logic.

## Implemented Capabilities

- **Safe Project Intake**: Storage Access Framework `.zip` import (Zip Slip + compression-ratio Zip Bomb guarded + progress/cancellation), SAF folder tree import, Git HTTPS cloning with branch/tag/commit ref selection, duplicate project conflict detection with pre-overwrite backup/rollback, and an on-device starter Android Gradle project generator.
- **Read-Only Project Scanner & Intelligence**: Parses `settings.gradle(.kts)`, `build.gradle(.kts)`, `gradle-wrapper.properties`, `libs.versions.toml` (versions, libraries, plugins), `build-logic`/`buildSrc` convention plugins, dependency SBOM/license hints, duplicate resources, Gradle tasks/variants/flavors, `pubspec.yaml`, `package.json`, `CMakeLists.txt`, and `ProjectSettings/ProjectVersion.txt`, computing a deterministic `projectHash`.
- **Honest Capability Matrix & Compatibility Resolver**: Enforces an exact AGP <-> Gradle <-> JDK compatibility matrix (`ToolchainCompatibilityResolver`), checks host ARM64 SDK availability before claiming on-device execution, and classifies projects into explicit capability tiers (`On-Device Buildable`, `Adapter Blocked`, `Scan Only — External Desktop Export Required`, or `Unsupported`) without falling back unknown repos to Gradle.
- **Verified Toolchain Manager**: Fail-closed SHA-256 verification (direct hex, `.sha256`, Adoptium v3 JSON, Google `repository2-3.xml`), canonical manifest seals, safe `.tar.gz` (`TarSecurity` with symlink/traversal/executable mode guards) & `.zip` (`ZipSecurity`) extraction, ELF64/32 `PT_INTERP` Bionic vs. glibc inspection (`ElfInspector`), atomic rollback swaps, local archive import, and per-tool or batch deletion.
- **Serialized Build Engine & Recovery**: `BuildOrchestrator` serializes active builds with a `Mutex`, drains merged streams via non-blocking readers & batched Room logging, enforces hard timeouts and `/proc` descendant process-tree termination, surfaces memory/thermal warnings and grounded ETA from prior succeeded builds, reconciles interrupted builds/downloads on app relaunch, and binds `BuildExecutionService` (`dataSync` Foreground Service with Cancel action).
- **Deterministic + Advisory AI Error Analysis & Safe Patching**: Offline regex `BuildErrorClassifier` with exact `Line N:` citations runs first, followed by optional Firebase AI Logic (`gemini-4-hydrogen` + `gemini-3.5-flash-lite` failover) returning advisory patch diffs and confidence scores; patches require user approval, backup before overwrite, and one-tap rollback.
- **Cryptographic APK Validator, Keystore Manager & Telemetry**: Parses binary `AndroidManifest.xml`, ABIs, DEX entries, v1 JAR & v2/v3 APK Signing Block (`Signature.verify` + certificate SHA-256 fingerprint), APK size breakdown, duplicate resource entries, and installed-package version/signer collision warnings; wipes `CharArray` passwords with `\u0000` in `finally` blocks after PKCS12/JKS operations; provides disk cleanup previews, opt-in telemetry, and redacted diagnostic bundle export.

## Building, Linting & Testing

```bash
gradle :app:lintDebug :app:testDebugUnitTest :app:assembleDebug --max-workers=2
```

- Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`
- CI workflows: `.github/workflows/android.yml` (GitHub Actions) and `.gitlab-ci.yml` (GitLab CI), both running `:app:lintDebug :app:testDebugUnitTest assembleDebug` on Temurin JDK 21 with Android SDK 36.1.

## Documentation

- `docs/research/TECHNICAL_FEASIBILITY_REPORT.md`
- `docs/research/TOOLCHAIN_COMPATIBILITY_MATRIX.md`
- `docs/research/ANDROID_RUNTIME_LIMITATIONS.md`
- `docs/research/SUPPORTED_PROJECT_TYPES.md`
- `docs/security/SECURITY_REQUIREMENTS.md`
- `docs/architecture/ARCHITECTURE.md`
- `docs/development/DEVELOPMENT_GUIDE.md`
- `docs/testing/TESTING_REPORT.md`
- `docs/releases/RELEASE_NOTES.md`
- `docs/releases/CHANGELOG.md`
