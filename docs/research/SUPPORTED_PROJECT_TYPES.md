# Supported Project Types & Build Adapters

| Project Type | Detection Signals | Primary Adapter | Support Status on Mobile | Notes |
| :--- | :--- | :--- | :--- | :--- |
| **Android Gradle (Kotlin / Java / Compose / XML)** | `settings.gradle(.kts)` + `com.android.application` / `com.android.library` | `GradleBuildAdapter` | **Primary Target** | Full scan, variant/flavor discovery, dependency analysis, compatibility check, and real process execution when compatible Bionic JDK + SDK + Gradle are present. |
| **Android Multi-Module Gradle** | `include(...)` modules in `settings.gradle(.kts)` | `GradleBuildAdapter` | **Supported** | Discovers all `:app` and library modules and derives `:app:assemble<Variant>` tasks. |
| **Flutter (Android host)** | `pubspec.yaml` + `android/` directory | `FlutterBuildAdapter` | **Adapter Implemented (Conditional Runtime)** | Scans `pubspec.yaml`, Dart constraints, and `android/` Gradle config. Requires ARM64 Bionic Flutter/Dart SDK to compile on-device. |
| **React Native (Android host)** | `package.json` with `react-native` + `android/` directory | `ReactNativeBuildAdapter` | **Adapter Implemented (Conditional Runtime)** | Scans `package.json`, Node.js/npm/yarn/pnpm lockfiles, and `android/` Gradle config. Requires ARM64 Bionic Node.js + Gradle. |
| **Native C/C++ (NDK / CMake)** | `CMakeLists.txt` or `Android.mk` + `externalNativeBuild` | `NdkCmakeBuildAdapter` | **Adapter Implemented (Conditional Runtime)** | Scans NDK version, CMake version, and `abiFilters`. Requires ARM64 Bionic NDK/CMake host binaries. |
| **Unity Android** | `ProjectSettings/ProjectVersion.txt` or `Assets/` + `Temp/gradleOut` | `UnityBuildAdapter` | **Exported Gradle Supported; Raw Unity Blocked** | Unity-exported Android Gradle projects are compiled via Gradle. Raw Unity projects cannot run Unity Editor on mobile and are blocked with clear instructions. |
| **Custom / Extensible Adapter** | Custom adapter manifest/descriptor | `CustomBuildAdapter` | **Plugin API Defined** | Custom build scripts require explicit user security approval before any execution. |
| **Unknown Project** | Missing recognizable build descriptors | `Unsupported` | **Blocked Honestly** | Reported as `UNKNOWN` with scanned file summary; never misclassified. |
