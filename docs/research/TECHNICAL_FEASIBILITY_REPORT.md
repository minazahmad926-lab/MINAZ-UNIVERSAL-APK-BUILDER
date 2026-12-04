# Technical Feasibility Report — MINAZ Universal APK Builder

## 1. Executive Summary

MINAZ Universal APK Builder targets on-device scanning, toolchain resolution, build environment validation, build execution, error classification, APK validation, and APK delivery on Android ARM64 devices (API 26+).

This report evaluates the technical feasibility of executing real Android build toolchains directly on unrooted stock Android devices without violating Android OS security boundaries or Google Play policies.

## 2. Core Findings by Area

### 2.1 Process Execution & SELinux W^X Restrictions (Android 10+ / API 29+)
- **Android 8–9 (API 26–28)**: Apps can invoke downloaded native ARM64 binaries inside `filesDir` via `ProcessBuilder` provided execute bits (`chmod 0755`) are set.
- **Android 10+ (API 29+)**: Apps targeting `targetSdk >= 29` are subject to SELinux `app_data_file` `execute_no_trans` restrictions. Attempting to `execve()` an ELF binary stored in writable app data (`filesDir` or `cacheDir`) fails with `EACCES (Permission denied)`.
- **Permitted Execution Paths on Stock Android**:
  1. Native binaries packaged inside the APK's `jniLibs/arm64-v8a/` directory (installed into read-only `applicationInfo.nativeLibraryDir`, labeled `apk_data_file` / `system_lib_file`).
  2. Pure JVM/DEX bytecode executed through `/system/bin/dalvikvm` or `app_process` when compatible, subject to Play policy rules against Dynamic Code Loading (DCL) from remote sources.
  3. External terminal/build host environments where the device explicitly permits native toolchain execution or ADB/Termux-style packaged native libraries.
- **Architectural Implication**: MINAZ Universal APK Builder MUST run a live `ProcessBuilder` capability probe during Build Environment Validation (`EnvironmentValidator`) rather than assuming downloaded toolchains can execute on every OS version. When OS W^X policy blocks execution of a downloaded binary, the validator and build engine must report the exact `EACCES` / SELinux restriction honestly and never simulate a build.

### 2.2 JDK & Gradle Compatibility on ARM64 Android
- **JDK 17 / JDK 21**: Standard Linux `aarch64` glibc builds (e.g., Eclipse Temurin) require `glibc` (`ld-linux-aarch64.so.1`), whereas Android uses **Bionic libc**. Running a glibc JDK directly on stock Android fails unless compiled against Bionic libc or wrapped with a Bionic-compatible userspace compatibility layer.
- **Gradle Daemon & Memory**: Gradle + Kotlin compiler (`kotlinc`) + `aapt2` + `d8` typically require 1.5 GB – 4.0 GB of available RAM. Devices with `< 3 GB` total RAM or strict `lmkd` (Low Memory Killer Daemon) limits risk OOM termination during DEX/R8 tasks.
- **Recommended Strategy**:
  - Probe real device RAM (`ActivityManager.MemoryInfo`), free internal storage (`StatFs`), ABI (`Build.SUPPORTED_ABIS`), and `java -version` execution capability before approving any build.
  - Default Gradle memory flags to conservative mobile-safe limits (`-Xmx1024m -XX:MaxMetaspaceSize=384m --no-daemon`) when running on mobile devices.

### 2.3 Storage Access & File Operations
- Android Storage Access Framework (`OpenDocument`, `OpenDocumentTree`) provides zero-permission user-consented access to `.zip` archives and project folders without broad `READ_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE` permissions.
- Imported projects are copied/extracted into isolated app-private workspace directories (`filesDir/workspaces/<projectId>`) with strict Zip Slip path traversal prevention (`canonicalPath.startsWith(canonicalDestDir + File.separator)`).

### 2.4 Background Execution & Thermal Constraints
- Builds can exceed several minutes. Android kills background work on UI-only coroutines when the app is backgrounded.
- **Solution**: Run downloads and builds inside a `ForegroundService` (`android:foregroundServiceType="dataSync"`) with a persistent progress notification, cancel action, and Room state persistence (`BuildEntity`, `BuildLogEntity`) so state survives Activity recreation.

### 2.5 Secondary Build Targets (Flutter, React Native, NDK/CMake, Unity)
- **Flutter**: Requires ARM64 Bionic-compatible Dart/Flutter SDK and Gradle Android embedding. Unsupported on stock Android unless an ARM64 Bionic-compatible Flutter toolchain is installed and executable.
- **React Native**: Requires Node.js ARM64 Bionic binary for Metro bundling + Gradle for Android packaging.
- **NDK / CMake**: Requires ARM64-hosted Clang/LLD/CMake binaries compiled for Android Bionic. Standard Linux x86_64 NDK host binaries cannot run on ARM64 Android.
- **Unity**: Requires the proprietary Unity Editor CLI (`Unity.exe` / Linux x86_64 Editor) to export the Android Gradle project; standalone Android mobile devices cannot run the Unity Editor. MINAZ supports Unity-exported Android Gradle projects when exported, and explicitly marks raw Unity projects as requiring external Unity Editor export.

### 2.6 APK Signing & Validation
- Keystore creation, PKCS12/BKS management, and certificate inspection are 100% natively supported on Android via `java.security.KeyStore`, `KeyPairGenerator`, and `AndroidKeyStore` AES-256-GCM credential wrapping.
- APK validation (ZIP integrity, `classes.dex` presence, binary `AndroidManifest.xml` AXML parsing, APK Signature Scheme v2/v3 block & JAR `META-INF` certificate inspection, SHA-256 hashing) is 100% natively supported on Android.

## 3. Conclusion

An Android-native build automation platform is feasible for project import, static scanning, compatibility graph analysis, verified toolchain management, environment probing, real `ProcessBuilder` execution where host/OS execution permits, AI-assisted error classification, real APK validation, keystore security, and APK delivery — provided that OS W^X restrictions, Bionic libc ABI constraints, and device resource limits are checked transparently and never masked by simulated builds.
