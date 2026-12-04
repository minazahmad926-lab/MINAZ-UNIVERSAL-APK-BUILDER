# Changelog — MINAZ Universal APK Builder

## [1.0.0]
### Added
- **Project Intake & File Explorer**: SAF ZIP extraction (with Zip Slip & Zip Bomb protection), SAF folder tree import, Git HTTPS archive cloning, starter Android Gradle project creation, and read-only project file index & viewer.
- **Read-Only Project Scanner & Security Audit**: Multi-technology scanner for Android Gradle, Multi-Module Gradle, Flutter, React Native, NDK/CMake, and Unity projects with build script risk scanning.
- **Requirements & Toolchain Manager**: AGP/Gradle/JDK/SDK compatibility resolver, verified download manifest with HTTP Range resume, SHA-256 checksum verification, atomic staging, and cache cleanup controls.
- **Environment Validator & Build Engine**: Live ABI/RAM/storage/SELinux W^X/Java execution probe, pre-flight `BuildPlan`, Security Gate approval, `BuildExecutionService` foreground service, real `ProcessBuilder` execution, redacted log streaming, and SAF `.txt` log export.
- **Error Analysis & Safe Patching**: Evidence-based `BuildErrorClassifier`, deterministic repair proposals (`gradle.properties` memory tuning, `gradle-wrapper.properties` upgrade, `local.properties` SDK path when verified SDK installed), Firebase AI Logic (`gemini-4-hydrogen` + `gemini-3.5-flash-lite` failover) advisory analysis, diff approval, `.bak` backup, and rollback.
- **APK Validator, Signing Manager & Delivery**: Binary `AndroidManifest.xml` (AXML) parser, DEX check, v1/v2/v3 signature inspector, SHA-256 copy, SAF export, `FileProvider` sharing, package installer launch, AndroidKeyStore AES-256-GCM encrypted PKCS12/JKS keystore management, and quick "Build Again" navigation.
