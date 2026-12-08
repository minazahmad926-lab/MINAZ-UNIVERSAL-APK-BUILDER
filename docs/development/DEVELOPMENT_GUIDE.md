# Development Guide — MINAZ Universal APK Builder

## Project Structure
- `app/src/main/java/com/example/`:
  - `MainActivity.kt` & `MinazApplication.kt` (Composition Root + `AppContainer` + Firebase App Check initialization)
  - `core/database/` (`MinazDatabase`, Room DAOs, and 8 relational entities)
  - `core/domain/` (`Models.kt` — `BuildState`, `BuildPhase`, `ProjectCapabilityAssessment`, `ProjectIntelligenceSummary`, `ProjectScanReport`, `BuildRequirementsReport`, `BuildPlan`, `ApkValidationReport`, `RepairProposal`)
  - `core/security/` (`AppCheckHelper.kt`, `SecureCredentialStore.kt`, `ZipSecurity.kt`, `TarSecurity.kt`, `ElfInspector.kt`, `SecretRedactor.kt`, `BuildScriptRiskAnalyzer.kt`)
  - `data/repository/` (`MinazRepository.kt` — reactive queries, crash-recovery reconciliation, backup & artifact cleanup)
  - `domain/validator/` (`EnvironmentValidator.kt` — hardware/OS/ELF/thermal capability probe and pre-flight `BuildPlan` generator)
  - `engine/` (`BuildAdapters.kt` + `BuildOrchestrator.kt` — capability matrix, `Mutex` serialization, `ProcessBuilder` runner, `/proc` tree kill, batched logs)
  - `feature/projectimport/` (`ProjectImporter.kt` — SAF ZIP/folder, Git branch/tag/commit HTTPS archive, duplicate backup/overwrite, starter project generator)
  - `feature/projectscan/` (`ProjectScanner.kt` — read-only project analyzer, TOML catalog, convention plugins, SBOM, `projectHash`, script risk audit)
  - `feature/requirements/` (`RequirementsAnalyzer.kt` — toolchain compatibility & requirement resolution)
  - `feature/erroranalysis/` (`BuildErrorClassifier.kt`, `SafePatchManager.kt`)
  - `feature/apkdelivery/` (`ApkValidator.kt`, `SigningManager.kt`, `ApkDeliveryManager.kt`)
  - `toolchain/` (`ToolchainCompatibilityResolver.kt`, `ToolchainManager.kt` — fail-closed SHA-256 verification, atomic swaps, local import, integrity checks)
  - `platform/` (`BuildExecutionService.kt` — Foreground Service `dataSync` with cancel action)
  - `ai/` (`AiErrorAnalyzer.kt` — Firebase AI Logic `gemini-4-hydrogen` / `gemini-3.5-flash-lite` advisory analyzer with line citations)
  - `viewmodel/` (`MinazViewModel.kt`)
  - `ui/` (`DashboardScreen`, `ProjectsScreen`, `RequirementsAndDownloadsScreen`, `BuildConsoleScreen`, `ApkLibraryAndSigningScreen`, `SettingsAndHistoryScreen`)

## Build, Lint & Test Commands
- Run static lint, all unit/Robolectric/Compose UI tests, and build Debug APK:
  ```bash
  gradle :app:lintDebug :app:testDebugUnitTest :app:assembleDebug --max-workers=2
  ```
- Output artifact: `app/build/outputs/apk/debug/app-debug.apk`
- Note: Requires Temurin JDK 21, Android SDK `platforms;android-36.1`, and `build-tools;36.0.0`. Do **not** create `local.properties` or commit signing keystores (`my-upload-key.jks`, `STORE_PASSWORD`, `KEY_PASSWORD`).
