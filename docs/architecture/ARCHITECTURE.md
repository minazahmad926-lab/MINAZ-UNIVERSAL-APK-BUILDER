# Architecture — MINAZ Universal APK Builder

## 1. Layer Breakdown

- **Presentation (`com.example.ui.*`, `com.example.viewmodel`)**: Jetpack Compose Material 3 screens (`DashboardScreen`, `ProjectsScreen`, `RequirementsAndDownloadsScreen`, `BuildConsoleScreen`, `ApkLibraryAndSigningScreen`, `SettingsAndHistoryScreen`) with adaptive `NavigationBar` / `NavigationRail`, `MinazViewModel`, and `StateFlow` UI bindings.
- **Domain (`com.example.core.domain`, `com.example.domain.validator`, `com.example.feature.requirements`)**: Domain models, 13-state validated `BuildState` machine, `RequirementsAnalyzer` compatibility graph, and `EnvironmentValidator` real device/ABI/RAM/storage/SELinux probing.
- **Data (`com.example.core.database`, `com.example.data.repository`)**: Room database (`MinazDatabase`) with 8 relational entities (`ProjectEntity`, `ScanResultEntity`, `ToolchainEntity`, `DownloadEntity`, `BuildEntity`, `BuildLogEntity`, `ArtifactEntity`, `SettingsEntity`) and reactive `Flow` DAOs wrapped by `MinazRepository`.
- **Build Engine (`com.example.engine`)**: `BuildAdapter` interface and implementations (`GradleBuildAdapter`, `FlutterBuildAdapter`, `ReactNativeBuildAdapter`, `NdkCmakeBuildAdapter`, `UnityBuildAdapter`, `CustomAdapterDescriptor`), plus `BuildOrchestrator` managing real `ProcessBuilder` lifecycles, streaming logs, timeouts, and cancellation.
- **Toolchain & Platform (`com.example.toolchain`, `com.example.platform`)**: `ToolchainManager` (resumable HTTPS downloads, SHA-256 verification, atomic staging) and `BuildExecutionService` (`ForegroundService` with `dataSync` type).
- **Security & AI (`com.example.core.security`, `com.example.ai`, `com.example.feature.apkdelivery`)**: `ZipSecurity`, `BuildScriptRiskAnalyzer`, `SecretRedactor`, `SecureCredentialStore` (AndroidKeyStore AES-256-GCM), `SigningManager`, `ApkValidator`, `SafePatchManager`, and `AiErrorAnalyzer` (Firebase AI Logic `gemini-4-hydrogen` + `gemini-3.5-flash-lite` failover).
