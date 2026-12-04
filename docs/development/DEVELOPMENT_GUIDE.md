# Development Guide — MINAZ Universal APK Builder

## Project Structure
- `app/src/main/java/com/example/`:
  - `MainActivity.kt` & `MinazApplication.kt` (Composition Root + `AppContainer` + Firebase App Check initialization)
  - `core/database/` (`MinazDatabase`, Room DAOs, and 8 relational entities)
  - `core/domain/` (`Models.kt` — `BuildState`, `ProjectScanReport`, `BuildRequirementsReport`, `BuildPlan`, `ApkValidationReport`, `RepairProposal`)
  - `core/security/` (`AppCheckHelper.kt`, `SecureCredentialStore.kt`, `ZipSecurity.kt`, `SecretRedactor.kt`, `BuildScriptRiskAnalyzer.kt`)
  - `data/repository/` (`MinazRepository.kt`)
  - `domain/validator/` (`EnvironmentValidator.kt` — hardware/OS capability probe and pre-flight `BuildPlan` generator)
  - `engine/` (`BuildAdapters.kt` + `BuildOrchestrator.kt` — `ProcessBuilder` execution and build state machine)
  - `feature/projectimport/` (`ProjectImporter.kt` — SAF ZIP, SAF directory tree, Git HTTPS archive, new Gradle project scaffolding)
  - `feature/projectscan/` (`ProjectScanner.kt` — read-only project analyzer + build script security audit)
  - `feature/requirements/` (`RequirementsAnalyzer.kt` — toolchain requirement resolution)
  - `feature/erroranalysis/` (`BuildErrorClassifier.kt`, `SafePatchManager.kt`)
  - `feature/apkdelivery/` (`ApkValidator.kt`, `SigningManager.kt`, `ApkDeliveryManager.kt`)
  - `toolchain/` (`ToolchainManager.kt` — HTTP Range resumable downloader + SHA-256 verification)
  - `platform/` (`BuildExecutionService.kt` — Foreground Service `dataSync`)
  - `ai/` (`AiErrorAnalyzer.kt` — Firebase AI Logic `gemini-4-hydrogen` / `gemini-3.5-flash-lite` advisory root-cause analyzer)
  - `viewmodel/` (`MinazViewModel.kt`)
  - `ui/` (`DashboardScreen`, `ProjectsScreen`, `RequirementsAndDownloadsScreen`, `BuildConsoleScreen`, `ApkLibraryAndSigningScreen`, `SettingsAndHistoryScreen`)

## Build & Test Commands
- Run all unit, security, Room, and Robolectric Compose UI tests:
  ```bash
  gradle :app:testDebugUnitTest
  ```
- Build signed debug APK (`app/build/outputs/apk/debug/app-debug.apk`):
  ```bash
  gradle assembleDebug
  ```
- Note: Do **not** create `local.properties` or commit signing keystores (`my-upload-key.jks`, `STORE_PASSWORD`, `KEY_PASSWORD`).
