# Testing & Verification Report

## Latest Verified Run
- Command: `gradle :app:testDebugUnitTest :app:assembleDebug --max-workers=2`
- Lint Command: `gradle :app:lintDebug --max-workers=2`
- Result: **31/31 tests passed** (0 failures, 0 errors, 0 skipped), `lintDebug` passed, and `app/build/outputs/apk/debug/app-debug.apk` built cleanly.

### Core Unit & Security Tests (`MinazCoreTest.kt` — 13 tests)
1. `zip security blocks path traversal attack`: Verifies `ZipSecurity.safeExtract` rejects `../../evil.txt` Zip Slip traversal.
2. `tar security extracts valid tar gz with executable bit and blocks traversal and symlink escape`: Verifies POSIX `.tar.gz` extraction preserves `+x` bits while blocking `../` traversal and `/etc/passwd` symlink escapes.
3. `elf inspector distinguishes bionic vs glibc aarch64 executables`: Verifies ELF64 `PT_INTERP` parsing detects `/system/bin/linker64` vs `/lib/ld-linux-aarch64.so.1`.
4. `secret redactor strips passwords and tokens`: Verifies `SecretRedactor.redact` strips `storePassword` and `Bearer` tokens.
5. `scanner detects version catalog convention plugins sbom and project hash`: Verifies TOML `group`/`name`/`version` resolution, convention plugin detection, SBOM entries, `projectHash`, and insecure HTTP repo warnings.
6. `compatibility resolver enforces exact agp gradle jdk matrix and manifest seal`: Verifies AGP 8.x/9.x Gradle/JDK bounds and tampered-URL manifest seal rejection.
7. `requirements analyzer flags incompatible gradle wrapper for agp`: Verifies Gradle 7.4 vs AGP 8.7.3 is flagged `INCOMPATIBLE`.
8. `build state machine enforces valid transitions`: Verifies `BuildState.canTransitionTo` guards invalid transitions.
9. `error classifier identifies missing sdk and memory errors with line citations`: Verifies `citedLogLines` (`Line N:`) accuracy.
10. `error classifier generates deterministic proposals for memory gradle wrapper and sdk`: Verifies `gradle.properties`, `gradle-wrapper.properties`, and verified-SDK `local.properties` proposals.
11. `build script risk analyzer flags remote script exec and hardcoded credentials`: Verifies security finding categories.
12. `build adapter registry selects proper adapter and honest capability matrix`: Verifies `UnsupportedProjectAdapter` and `SCAN_ONLY_EXTERNAL_EXPORT` / `UNSUPPORTED_UNKNOWN` capability tiers.
13. `apk validator rejects unsigned or incomplete zip and reports abi and size breakdown`: Verifies `UNSIGNED` detection, `supportedAbis`, and native library size breakdown.

### Robolectric Integration Tests (`ExampleRobolectricTest.kt` — 9 tests)
14. `read string from context`: Verifies `app_name` resolves to `Minaz Builder`.
15. `room database persists and queries projects`: Verifies Room `ProjectDao` insert and `Flow` query.
16. `signing manager creates valid pkcs12 keystore inspects certificate and wipes char array`: Verifies PKCS12 creation/reload and in-place `\u0000` wiping of password `CharArray`s.
17. `project importer detects duplicates backs up before overwrite and scanner analyzes it`: Verifies project creation, duplicate detection (`DuplicateConflict`), and backup directory creation before overwrite.
18. `safe patch manager applies patch creates backup rolls back and blocks traversal`: Verifies `.bak` backup, apply, rollback, and `../` path traversal rejection.
19. `toolchain manager enforces fail closed checksum and atomic rollback on swap failure`: Verifies blank-checksum rejection and `installWithRollback` restoration on swap failure.
20. `toolchain manager resolves missing project tools and deletes installed toolchains cleanly`: Verifies missing requirement mapping and `removeInstalledToolchain` cleanup.
21. `build orchestrator serializes builds and cancels running process tree cleanly`: Verifies `Mutex` build rejection (`exitCode == -4`), live `/bin/sh` child process spawning, cancellation (`BuildState.CANCELLED`), and mutex release.
22. `repository reconciles stale interrupted builds and active downloads on relaunch`: Verifies `reconcileInterruptedOperations()` marks interrupted builds `FAILED` (`exitCode == -5`) and downloads `PAUSED_ON_RELAUNCH`.

### Robolectric Compose UI Tests (`MinazComposeUiTest.kt` — 8 tests)
23. `dashboard renders hero banner and opens new project dialog`: Verifies Dashboard rendering and New Project dialog creation callback.
24. `dashboard git dialog selects tag ref type`: Verifies Git dialog branch/tag/commit chip switching and confirm callback.
25. `projects screen displays scan report capability matrix and closes read-only file preview dialog`: Verifies file preview dialog dismissal and `Project Capability Matrix` rendering.
26. `build console filters logs and export logs button invokes callback`: Verifies `ERROR` log filter (`1/2 redacted log line(s)`) and SAF export callback.
27. `apk library build again and delete artifact buttons invoke callbacks`: Verifies artifact delete and `Build Again` navigation callbacks.
28. `settings screen shows disk preview telemetry switch and diagnostic export`: Verifies opt-in telemetry switch, diagnostic export, cache clear, and Disk Usage Preview card.
29. `requirements screen approves batch download of all missing tools`: Verifies batch approval confirmation dialog.
30. `toolchains tab allows deleting any installed tool with confirmation`: Verifies toolchain deletion confirmation dialog.

### Template Baseline (`ExampleUnitTest.kt` — 1 test)
31. `addition_isCorrect`: Baseline JUnit sanity check.

## Hardware / External Environment Limitations
- Physical ARM64 Android device runtime checks (live SELinux W^X enforcement, `proot` execution, hardware thermal throttling, APK installer launch, live HTTPS toolchain downloads, Firebase AI Logic cloud calls, and remote GitHub/GitLab CI runners) were not executed inside this Linux container.
- Release APK/AAB signing requires configuring `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` in the build environment.
