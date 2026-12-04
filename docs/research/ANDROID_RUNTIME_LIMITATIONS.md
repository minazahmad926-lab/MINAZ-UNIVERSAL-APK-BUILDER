# Android Runtime Limitations for On-Device APK Compilation

## 1. SELinux `app_data_file` W^X Enforcement (API 29+)
- Apps targeting Android 10 (API 29) and higher cannot call `execve()` on binaries placed in writable internal directories (`context.filesDir`, `context.cacheDir`, `getExternalFilesDir()`).
- Kernel/SELinux denies `execute_no_trans` even when `File.setExecutable(true)` succeeds.
- Only read-only binaries packaged inside `applicationInfo.nativeLibraryDir` (`lib/*.so`) or system binaries (`/system/bin/dalvikvm`, `/system/bin/sh`) may be executed directly by the app process.

## 2. C Standard Library Mismatch (Bionic vs. glibc)
- Standard Linux `aarch64` toolchain tarballs (Adoptium OpenJDK, official Android SDK `commandlinetools`, NDK) are dynamically linked against `glibc` (`/lib/ld-linux-aarch64.so.1`).
- Android uses Bionic libc (`/system/bin/linker64`). Executing an unpatched glibc binary on stock Android returns `No such file or directory` because `/lib/ld-linux-aarch64.so.1` does not exist.

## 3. Memory & Low Memory Killer Daemon (lmkd)
- Background or foreground compilation processes share the device's physical RAM with Android SystemUI and background apps.
- Devices with `<= 3 GB` total RAM or `< 1.2 GB` available RAM frequently trigger `lmkd` SIGKILL (`exitCode = 137`) during Gradle Kotlin compilation or D8 dexing.
- MINAZ enforces a pre-flight RAM check and surfaces a clear `LOW_MEMORY` warning or blocker before launching builds.

## 4. Storage Requirements
- A typical Gradle build cache + JDK + Android SDK Platform + Build-Tools + project intermediate outputs requires `1.5 GB – 4.0 GB` of free internal storage.
- `EnvironmentValidator` inspects `StatFs(filesDir.absolutePath).availableBytes` before downloading toolchains or starting builds.

## 5. Background Execution & Thermal Throttling
- Android 14+ (API 34+) restricts background processes and requires explicit `foregroundServiceType="dataSync"` for long-running downloads and builds.
- Sustained multi-core compilation causes CPU thermal throttling on mobile SoCs; `BuildService` limits Gradle worker threads (`--max-workers=2`) by default on mobile.

## 6. Google Play Policy Constraints
- **No Dynamic Code Loading (DCL)**: Downloading executable `.dex`, `.jar`, `.so`, or `.apk` payloads at runtime for execution inside the app violates Google Play System Integrity rules.
- **Zero-Permission Media/File Access**: Use Storage Access Framework (`OpenDocument`, `OpenDocumentTree`) instead of broad storage permissions (`READ_EXTERNAL_STORAGE`, `MANAGE_EXTERNAL_STORAGE`).
- **Package Installer**: Installing a built APK via `Intent.ACTION_VIEW` / `FileProvider` requires `REQUEST_INSTALL_PACKAGES` only when direct on-device APK installation is triggered by the user, and users can always Share or Export the APK via SAF without that permission.
