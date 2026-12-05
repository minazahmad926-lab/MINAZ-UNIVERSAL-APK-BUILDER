# Testing & Verification Report

## Automated Test Suites (`gradle :app:testDebugUnitTest`)

### Core Unit & Security Tests (`MinazCoreTest.kt`)
1. **`zip security blocks path traversal attack`**: Verifies `ZipSecurity.safeExtract` rejects `../../evil.txt` Zip Slip traversal with `ZipSecurityException`.
2. **`secret redactor strips passwords and tokens`**: Verifies `SecretRedactor.redact` strips `storePassword` and `Bearer` tokens.
3. **`scanner detects android gradle project and script risks read-only`**: Verifies `ProjectScanner` parses `settings.gradle.kts`, `gradle-wrapper.properties`, `build.gradle.kts`, and flags insecure `http://` Maven repositories.
4. **`requirements analyzer flags incompatible gradle wrapper for agp`**: Verifies `RequirementsAnalyzer` detects Gradle 7.4 vs AGP 8.7.3 incompatibility as `INCOMPATIBLE`.
5. **`build state machine enforces valid transitions`**: Verifies `BuildState.canTransitionTo` guards against invalid state jumps such as `CREATED -> SUCCEEDED`.
6. **`error classifier identifies missing sdk and memory errors`**: Verifies `BuildErrorClassifier.classify` detects `MISSING_SDK` and `MEMORY` categories from log evidence.
7. **`error classifier generates deterministic proposals for memory gradle wrapper and sdk`**: Verifies `BuildErrorClassifier.generateDeterministicProposals` builds `gradle.properties`, `gradle-wrapper.properties`, and (only when a verified SDK directory exists) `local.properties` proposals.
8. **`build script risk analyzer flags remote script exec and hardcoded credentials`**: Verifies `BuildScriptRiskAnalyzer.analyze` detects `Remote Script Inclusion`, `Arbitrary Command Execution`, and `Hardcoded Signing Credential`.
9. **`build adapter registry selects proper adapter per project type`**: Verifies `BuildAdapterRegistry.selectAdapter` routes Flutter, React Native, NDK/CMake, Unity, and Android Gradle projects to the matching adapter.
10. **`apk validator rejects unsigned or incomplete zip`**: Verifies `ApkValidator.validate` rejects APKs missing `classes.dex` and valid signatures.

### Robolectric Integration Tests (`ExampleRobolectricTest.kt`)
11. **`read string from context`**: Verifies `app_name` resolves to `Minaz Builder`.
12. **`room database persists and queries projects`**: Verifies Room `ProjectDao` insert and reactive `Flow` query.
13. **`signing manager creates valid pkcs12 keystore and inspects certificate`**: Verifies RSA 2048 keypair + RFC 5280 ASN.1 DER self-signed X.509 certificate + PKCS12 storage and reload inspection.
14. **`project importer creates real android gradle project and scanner detects it`**: Verifies `ProjectImporter.createNewAndroidGradleProject` and `ProjectScanner` integration.
15. **`safe patch manager applies patch creates backup rolls back and blocks traversal`**: Verifies `.bak` backup creation, atomic apply, rollback restoration, and `../` traversal rejection.
16. **`toolchain manager resolves missing project tools and deletes installed toolchains cleanly`**: Verifies `ToolchainManager.resolveDownloadableToolsForRequirements` maps scanned project requirements to missing manifest tools and `removeInstalledToolchain` deletes extracted files, `.part` cache, and Room entries.

### Robolectric Compose UI Tests (`MinazComposeUiTest.kt`)
17. **`dashboard renders hero banner and opens new project dialog`**: Verifies Dashboard rendering and New Project dialog creation callback.
18. **`projects screen displays scan report and closes read-only file preview dialog`**: Verifies Project Scanner report rendering and read-only file preview modal dismissal.
19. **`build console export logs button invokes callback`**: Verifies Live Build Console `Export Logs` button triggers SAF export.
20. **`apk library build again button invokes callback`**: Verifies APK Library `Build Again` action button triggers navigation callback.
21. **`settings screen clear cache button invokes callback`**: Verifies Settings `Clear Download & Import Cache` action button triggers cleanup.
22. **`requirements screen approves batch download of all missing tools`**: Verifies `Approve & Download All Missing` card + Batch Approval confirmation dialog invokes `onApproveBatchDownload` with all missing tools.
23. **`toolchains tab allows deleting any installed tool with confirmation`**: Verifies deleting an installed toolchain from Catalog/Inventory triggers confirmation and `onRemoveToolchain`.

### Template Baseline (`ExampleUnitTest.kt`)
24. **`addition_isCorrect`**: Baseline JUnit sanity check.

## Hardware / External Environment Limitations
- Physical ARM64 Android device runtime tests (real SELinux W^X behavior, APK installer prompt, and live network calls to Firebase AI Logic / Gradle distribution servers) were not executed in this headless container environment.
- Release APK/AAB signing requires configuring `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` in the build environment.
