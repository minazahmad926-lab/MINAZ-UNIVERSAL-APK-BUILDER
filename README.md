# MINAZ Universal APK Builder

Android-native mobile build automation platform built with Kotlin, Jetpack Compose, Material 3, Room, OkHttp, and Firebase AI Logic.

## Implemented Capabilities

- **Project Import**: Storage Access Framework `.zip` import (with Zip Slip & Zip Bomb protection), SAF folder tree import, HTTPS Git repository archive cloning, and on-device Android Gradle starter project generator.
- **Read-Only Project Scanner**: Parses `settings.gradle(.kts)`, `build.gradle(.kts)`, `gradle-wrapper.properties`, `libs.versions.toml`, `pubspec.yaml`, `package.json`, `CMakeLists.txt`, and `ProjectSettings/ProjectVersion.txt`.
- **Requirements & Compatibility Graph**: Derives required JDK, Gradle, AGP, SDK Platform, Build-Tools, NDK, CMake, Flutter, and Node.js requirements; flags `INCOMPATIBLE`, `MISSING`, `UNKNOWN`, and `UNSUPPORTED` items honestly.
- **Toolchain Manager**: Verified HTTPS downloads with HTTP Range resume, SHA-256 verification, atomic staging, and explicit Download Approval dialog.
- **Environment Validator & Build Engine**: Live hardware/OS probe (ABI, RAM, storage, SELinux W^X, Java binary execution), pre-flight `BuildPlan`, Security Gate approval, `BuildExecutionService` (`ForegroundService`), real `ProcessBuilder` execution, log streaming, and cancellation.
- **Error Analyzer & Safe Patching**: Evidence-based `BuildErrorClassifier`, optional Firebase AI Logic (`gemini-4-hydrogen` + `gemini-3.5-flash-lite` failover) advisory analysis, diff preview approval, pre-patch backup, and rollback.
- **APK Validator & Signing Manager**: ZIP/DEX/binary `AndroidManifest.xml` (AXML) parser, v1 JAR & v2/v3 APK Signature Block inspector, SHA-256 hashing, SAF export, `FileProvider` sharing, package installer launch, and AndroidKeyStore-protected PKCS12/JKS keystore management.

## Building & Testing

```bash
gradle assembleDebug
gradle :app:testDebugUnitTest
```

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
