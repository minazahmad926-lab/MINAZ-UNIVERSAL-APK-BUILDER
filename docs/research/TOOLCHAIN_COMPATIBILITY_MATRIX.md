# Toolchain Compatibility Matrix

## 1. AGP ↔ Gradle ↔ JDK ↔ Kotlin Compatibility

| AGP Version | Minimum Gradle | Required JDK | Recommended Kotlin | Compile SDK Support |
| :--- | :--- | :--- | :--- | :--- |
| 9.0.x – 9.1.x | 8.13 – 9.0+ | JDK 17 or JDK 21 | 2.1.x – 2.4.x | API 35 – 36 |
| 8.7.x – 8.9.x | 8.9 – 8.11.1 | JDK 17 or JDK 21 | 2.0.x – 2.1.x | API 34 – 35 |
| 8.3.x – 8.6.x | 8.4 – 8.7 | JDK 17 | 1.9.20 – 2.0.21 | API 34 – 35 |
| 8.0.x – 8.2.x | 8.0 – 8.2 | JDK 17 | 1.8.20 – 1.9.22 | API 33 – 34 |
| 7.3.x – 7.4.x | 7.4 – 7.5 | JDK 11 or JDK 17 | 1.7.x – 1.8.22 | API 33 |
| 7.0.x – 7.2.x | 7.0 – 7.3.3 | JDK 11 | 1.5.x – 1.7.x | API 31 – 32 |
| < 7.0 | < 7.0 | JDK 8 or JDK 11 | <= 1.5.x | <= API 30 |

## 2. Host Toolchain Binary Availability on Android ARM64

| Toolchain | Upstream Host Architecture | Libc Target | On-Device Stock Android Status |
| :--- | :--- | :--- | :--- |
| Gradle Distribution (`gradle-*-bin.zip`) | Pure JVM (noarch) | Requires JVM | **Compatible** (requires working ARM64 Bionic JDK) |
| Eclipse Temurin OpenJDK 17 / 21 (`aarch64-linux`) | `aarch64` | glibc | **Blocked on stock Bionic** unless Bionic-linked JDK is installed |
| Android SDK Platforms (`android-*.zip`) | Platform-independent (`android.jar`, resources) | N/A | **Compatible** (data/JAR assets only) |
| Android SDK Build-Tools (`aapt2`, `d8`, `apksigner`, `zipalign`) | `x86_64` Linux upstream | glibc | **x86_64 Incompatible** on ARM64; requires ARM64 Bionic build-tools |
| Android NDK (`android-ndk-r27*`) | `x86_64` Linux upstream | glibc | **Unsupported** on ARM64 mobile host |
| CMake (`cmake-*-linux-aarch64`) | `aarch64` | glibc | Requires ARM64 Bionic CMake build |
| Flutter SDK | `x86_64` / `aarch64` | glibc | Requires ARM64 Bionic Dart/Flutter build |
| Node.js | `aarch64` | glibc (Termux provides Bionic) | Requires ARM64 Bionic Node.js binary |
| Unity Editor | `x86_64` Desktop | Desktop OS | **Unsupported** on Android mobile (supports exported Gradle projects only) |

## 3. Compatibility Resolution Policy

1. Requirements are parsed directly from project files (`gradle-wrapper.properties`, `libs.versions.toml`, `build.gradle(.kts)`, `AndroidManifest.xml`, `pubspec.yaml`, `package.json`, `CMakeLists.txt`).
2. Missing version declarations are marked `UNKNOWN`, never guessed as latest.
3. Conflicts (e.g., AGP 8.5+ with JDK 11, or AGP 9.x with Gradle 7.x) are flagged as `INCOMPATIBLE` with an exact explanation and safe upgrade/alignment suggestion.
