# Release Notes — MINAZ Universal APK Builder v1.0

## Included Features
- **Project Intake**: SAF ZIP import (Zip Slip + Zip Bomb guarded), SAF folder tree import, HTTPS Git repository archive import, and starter Android Gradle project creation.
- **Read-Only Project Scanner**: Multi-technology detector for Android Gradle (single & multi-module), Flutter, React Native, NDK/CMake, and Unity projects with build script security audit.
- **Requirements Analyzer**: AGP/Gradle/JDK/SDK compatibility resolver distinguishing `Required`, `Optional`, `Already Installed`, `Missing`, `Incompatible`, `Unknown`, and `Unsupported`.
- **Toolchain Manager**: Resumable HTTPS downloader with SHA-256 verification, atomic staging, disk inventory sync, and mandatory Download Approval dialog.
- **Environment Validator & Build Engine**: Live RAM/storage/ABI/SELinux W^X/Java execution probe, pre-flight Build Plan, Security Gate approval, `BuildExecutionService` foreground service, real `ProcessBuilder` runner, log streaming, and cancellation.
- **Error Analyzer & Safe Patching**: Evidence-based `BuildErrorClassifier`, Firebase AI Logic (`gemini-4-hydrogen` + `gemini-3.5-flash-lite` failover) advisory analysis, diff preview approval, pre-patch backup, and rollback.
- **APK Validator & Keystore Manager**: ZIP/DEX/binary `AndroidManifest.xml` parser, v1 JAR & v2/v3 APK Signature Block inspector, SHA-256 copy, SAF export, `FileProvider` share, installer launch, and AndroidKeyStore-protected PKCS12/JKS keystore management.

## Known Limitations
- On stock Android API 29+, SELinux W^X blocks `execve()` on ELF binaries stored in `filesDir`, and standard upstream `aarch64` Linux JDK/Build-Tools tarballs link against `glibc` rather than Android `Bionic`. `EnvironmentValidator` probes and reports these constraints honestly before execution.
- Raw Unity projects require external Unity Editor export to Android Gradle format before building.
