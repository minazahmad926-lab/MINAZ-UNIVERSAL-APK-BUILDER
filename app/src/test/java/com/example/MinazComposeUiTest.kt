package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.example.ai.AiAnalysisUiState
import com.example.core.database.ArtifactEntity
import com.example.core.database.BuildLogEntity
import com.example.core.database.ProjectEntity
import com.example.core.database.ToolchainEntity
import com.example.core.domain.BuildPlan
import com.example.core.domain.BuildRequirementsReport
import com.example.core.domain.BuildState
import com.example.core.domain.BuildSystem
import com.example.core.domain.ProjectCapabilityAssessment
import com.example.core.domain.ProjectCapabilityTier
import com.example.core.domain.ProjectScanReport
import com.example.core.domain.ProjectType
import com.example.core.domain.RequirementItem
import com.example.core.domain.RequirementStatus
import com.example.core.domain.ToolchainManifestItem
import com.example.core.security.ScriptSecurityReport
import com.example.engine.LiveBuildStatus
import com.example.feature.projectimport.GitRefType
import com.example.ui.artifacts.ApkLibraryAndSigningScreen
import com.example.ui.console.BuildConsoleScreen
import com.example.ui.dashboard.DashboardScreen
import com.example.ui.projects.ProjectsScreen
import com.example.ui.requirements.RequirementsAndDownloadsScreen
import com.example.ui.settings.SettingsAndHistoryScreen
import com.example.ui.theme.MinazTheme
import com.example.viewmodel.DiskCleanupPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MinazComposeUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `dashboard renders hero banner and opens new project dialog`() {
        var createdName: String? = null
        composeTestRule.setContent {
            MinazTheme(darkTheme = true) {
                DashboardScreen(
                    projects = emptyList(),
                    builds = emptyList(),
                    capabilities = null,
                    onImportZip = {},
                    onImportFolder = {},
                    onImportGit = { _, _ -> },
                    onCreateProject = { name, _, _, _ -> createdName = name },
                    onOpenProject = {},
                    onNavigateToolchains = {},
                    onNavigateApks = {},
                    onNavigateHistory = {},
                    onNavigateSettings = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("MINAZ Universal APK Builder").assertIsDisplayed()

        composeTestRule.onNodeWithTag("new_project_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Create Android Gradle Project").assertIsDisplayed()

        composeTestRule.onNodeWithTag("confirm_create_project_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals("SampleMobileApp", createdName)
    }

    @Test
    fun `dashboard git dialog selects tag ref type`() {
        var capturedRefType: GitRefType? = null
        var capturedRef: String? = null
        composeTestRule.setContent {
            MinazTheme(darkTheme = true) {
                DashboardScreen(
                    projects = emptyList(),
                    builds = emptyList(),
                    capabilities = null,
                    onImportZip = {},
                    onImportFolder = {},
                    onImportGit = { _, _ -> },
                    onImportGitWithRef = { _, ref, type ->
                        capturedRef = ref
                        capturedRefType = type
                    },
                    onCreateProject = { _, _, _, _ -> },
                    onOpenProject = {},
                    onNavigateToolchains = {},
                    onNavigateApks = {},
                    onNavigateHistory = {},
                    onNavigateSettings = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("git_import_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("git_ref_tag").performClick()
        composeTestRule.onNodeWithTag("git_url_input").performTextReplacement("https://github.com/owner/repo")
        composeTestRule.onNodeWithTag("confirm_git_import_button").performClick()
        composeTestRule.waitForIdle()

        assertEquals(GitRefType.TAG, capturedRefType)
        assertEquals("v1.0.0", capturedRef)
    }

    @Test
    fun `projects screen displays scan report capability matrix and closes read-only file preview dialog`() {
        val project = ProjectEntity(
            projectId = "p-ui",
            projectName = "DemoApp",
            projectRoot = "/tmp/demo",
            projectType = "Android Gradle Project",
            buildSystem = "Gradle",
            lastScannedAt = 100L,
            lastBuiltAt = null,
            createdAt = 100L,
            updatedAt = 100L
        )
        val scan = ProjectScanReport(
            projectId = "p-ui",
            projectName = "DemoApp",
            projectRoot = "/tmp/demo",
            detectedTypes = listOf(ProjectType.ANDROID_GRADLE),
            primaryType = ProjectType.ANDROID_GRADLE,
            confidencePercent = 98,
            buildSystem = BuildSystem.GRADLE,
            modules = emptyList(),
            sourceLanguages = listOf("Kotlin"),
            fileCount = 8,
            totalSizeBytes = 12_000L,
            gradleVersion = "8.11.1",
            agpVersion = "8.7.3",
            kotlinVersion = "2.0.21",
            javaVersion = "17",
            compileSdk = "35",
            targetSdk = "35",
            minSdk = "26",
            buildToolsVersion = null,
            ndkVersion = null,
            cmakeVersion = null,
            flutterSdkConstraint = null,
            nodeVersionConstraint = null,
            dependencies = emptyList(),
            plugins = emptyList(),
            signingConfigs = emptyList(),
            supportedVariants = listOf("Debug", "Release"),
            warnings = emptyList(),
            errors = emptyList(),
            securityReport = ScriptSecurityReport(emptyList(), emptyList(), emptyList(), false),
            scannedAt = 100L,
            projectHash = "abcdef1234567890abcdef",
            capabilityAssessment = ProjectCapabilityAssessment(
                tier = ProjectCapabilityTier.ON_DEVICE_BUILDABLE,
                canBuildOnDevice = true,
                adapterStatus = "ON_DEVICE_READY",
                reason = "Standard Gradle Android project."
            )
        )
        var closedDialog = false
        composeTestRule.setContent {
            MinazTheme(darkTheme = true) {
                ProjectsScreen(
                    projects = listOf(project),
                    selectedProjectId = "p-ui",
                    scanReport = scan,
                    projectFiles = listOf("app/build.gradle.kts", "settings.gradle.kts"),
                    selectedFilePreview = "settings.gradle.kts" to "rootProject.name = \"DemoApp\"",
                    onSelectProject = {},
                    onRescanProject = {},
                    onDeleteProject = {},
                    onOpenFile = {},
                    onCloseFile = { closedDialog = true },
                    onOpenRequirements = {},
                    onOpenBuildConsole = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("rootProject.name = \"DemoApp\"").assertIsDisplayed()
        composeTestRule.onNodeWithText("Close").performClick()
        composeTestRule.waitForIdle()
        assertTrue(closedDialog)
        composeTestRule.onNodeWithTag("projects_list").performScrollToNode(hasText("Scan Report: DemoApp"))
        composeTestRule.onNodeWithText("Scan Report: DemoApp").assertIsDisplayed()
        composeTestRule.onNodeWithTag("projects_list").performScrollToNode(hasText("Project Capability Matrix"))
        composeTestRule.onNodeWithText("Project Capability Matrix").assertIsDisplayed()
    }

    @Test
    fun `build console filters logs and export logs button invokes callback`() {
        var exportedLogs = false
        val plan = BuildPlan(
            planId = "plan-1",
            projectId = "p-1",
            projectName = "DemoApp",
            buildAdapterName = "Gradle Android Adapter",
            buildVariant = "Debug",
            buildType = "debug",
            gradleTasks = listOf(":app:assembleDebug"),
            commandLine = listOf("./gradlew", ":app:assembleDebug"),
            environmentVariables = emptyMap(),
            expectedOutputGlob = "app/build/outputs/apk/debug/*.apk",
            estimatedStorageMb = 350,
            checks = emptyList(),
            risks = emptyList(),
            canExecuteOnThisDevice = false,
            blockingReason = "SELinux blocks execve"
        )

        composeTestRule.setContent {
            MinazTheme(darkTheme = true) {
                BuildConsoleScreen(
                    scanReport = null,
                    buildPlan = plan,
                    liveStatus = LiveBuildStatus(state = BuildState.FAILED),
                    logs = listOf(
                        BuildLogEntity(1L, "b-1", "INFO", "Configuring project", 1L),
                        BuildLogEntity(2L, "b-1", "ERROR", "Task failed with OOM", 2L)
                    ),
                    errorReports = emptyList(),
                    proposals = emptyList(),
                    lastAppliedPatch = null,
                    aiState = AiAnalysisUiState.Idle,
                    onSelectVariant = {},
                    onStartApprovedBuild = {},
                    onCancelBuild = {},
                    onRunAiAnalysis = {},
                    onApplyPatch = {},
                    onRollbackPatch = {},
                    onExportLogs = { exportedLogs = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("log_filter_error").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("1/2 redacted log line(s)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("export_logs_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(exportedLogs)
    }

    @Test
    fun `apk library build again and delete artifact buttons invoke callbacks`() {
        var builtAgain = false
        var deletedId: String? = null
        val artifact = ArtifactEntity(
            artifactId = "art-1",
            buildId = "b-1",
            artifactName = "app-debug.apk",
            artifactPath = "/tmp/app-debug.apk",
            artifactType = "APK",
            packageName = "com.example.demo",
            versionName = "1.0",
            versionCode = 1L,
            artifactSize = 20480L,
            sha256 = "abc",
            signatureStatus = "VERIFIED_V2_V3",
            createdAt = 100L
        )
        composeTestRule.setContent {
            MinazTheme(darkTheme = true) {
                ApkLibraryAndSigningScreen(
                    artifacts = listOf(artifact),
                    inspectedApk = null,
                    keystoreFiles = emptyList(),
                    unlockedKeystores = emptyList(),
                    onPickApkToInspect = {},
                    onInspectArtifact = {},
                    onShareApk = {},
                    onExportApk = {},
                    onInstallApk = {},
                    onCopySha256 = {},
                    onCreateKeystore = { _, _, _, _, _ -> },
                    onPickKeystoreToImport = {},
                    onUnlockKeystore = { _, _ -> },
                    onBuildAgain = { builtAgain = true },
                    onDeleteArtifact = { deletedId = it.artifactId }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("delete_apk_art-1").performClick()
        composeTestRule.onNodeWithTag("build_again_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals("art-1", deletedId)
        assertTrue(builtAgain)
    }

    @Test
    fun `settings screen shows disk preview telemetry switch and diagnostic export`() {
        var clearedCache = false
        var exportedDiagnostics = false
        var telemetryToggled: Boolean? = null
        composeTestRule.setContent {
            MinazTheme(darkTheme = true) {
                SettingsAndHistoryScreen(
                    builds = emptyList(),
                    themeMode = "dark",
                    onSetThemeMode = {},
                    onBackupDatabase = {},
                    onClearDownloadCache = { clearedCache = true },
                    onSelectBuild = {},
                    diskCleanupPreview = DiskCleanupPreview(12, 240, 20, 4, 2),
                    optInTelemetry = false,
                    onSetOptInTelemetry = { telemetryToggled = it },
                    onExportDiagnostics = { exportedDiagnostics = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("telemetry_optin_switch").performClick()
        composeTestRule.onNodeWithTag("export_diagnostics_button").performClick()
        composeTestRule.onNodeWithTag("clear_cache_button").performClick()
        composeTestRule.onNodeWithTag("settings_list").performScrollToNode(hasText("Disk Usage & Cleanup Preview (278 MB)"))
        composeTestRule.onNodeWithText("Disk Usage & Cleanup Preview (278 MB)").assertIsDisplayed()
        composeTestRule.waitForIdle()
        assertEquals(true, telemetryToggled)
        assertTrue(exportedDiagnostics)
        assertTrue(clearedCache)
    }

    @Test
    fun `requirements screen approves batch download of all missing tools`() {
        val missing = listOf(
            ToolchainManifestItem(
                id = "gradle-8.11.1",
                componentName = "Gradle Distribution",
                version = "8.11.1",
                componentType = "GRADLE",
                architecture = "noarch (JVM)",
                downloadUrl = "https://services.gradle.org/distributions/gradle-8.11.1-bin.zip",
                expectedSha256 = "",
                estimatedSizeBytes = 136_000_000L,
                requiredStorageMb = 280,
                license = "Apache-2.0",
                compatibilityNotes = "Supports AGP 8.7",
                isBionicCompatibleOnStockAndroid = true
            ),
            ToolchainManifestItem(
                id = "cmdline-tools-latest",
                componentName = "Android SDK Command-line Tools",
                version = "13114758",
                componentType = "CMDLINE_TOOLS",
                architecture = "linux-noarch-jvm",
                downloadUrl = "https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip",
                expectedSha256 = "",
                estimatedSizeBytes = 152_000_000L,
                requiredStorageMb = 320,
                license = "Android SDK",
                compatibilityNotes = "Provides sdkmanager",
                isBionicCompatibleOnStockAndroid = true
            )
        )
        val reqs = BuildRequirementsReport(
            projectId = "p-1",
            projectName = "DemoApp",
            projectType = ProjectType.ANDROID_GRADLE,
            projectRoot = "/tmp/demo",
            buildSystem = BuildSystem.GRADLE,
            items = listOf(
                RequirementItem(
                    componentName = "Gradle Distribution",
                    requiredVersion = "8.11.1",
                    installedVersion = null,
                    status = RequirementStatus.MISSING,
                    isMandatory = true,
                    estimatedDownloadMb = 130,
                    estimatedStorageMb = 260,
                    architecture = "noarch",
                    source = "services.gradle.org",
                    license = "Apache-2.0",
                    notes = "Required"
                )
            ),
            totalEstimatedDownloadMb = 288,
            totalEstimatedStorageMb = 600,
            compatibilityWarnings = emptyList(),
            buildRisks = emptyList(),
            signingRequirements = "Debug",
            supportedVariants = listOf("Debug")
        )
        var approvedBatch: List<ToolchainManifestItem> = emptyList()

        composeTestRule.setContent {
            MinazTheme(darkTheme = true) {
                RequirementsAndDownloadsScreen(
                    requirements = reqs,
                    capabilities = null,
                    manifestItems = missing,
                    installedToolchains = emptyList(),
                    downloads = emptyList(),
                    activeProgress = emptyMap(),
                    missingDownloadableTools = missing,
                    onApproveDownload = {},
                    onApproveBatchDownload = { approvedBatch = it },
                    onCancelDownload = {},
                    onRemoveToolchain = {},
                    onRefreshProbe = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("download_all_missing_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Approve All Missing Tools (2)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("confirm_batch_download_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(2, approvedBatch.size)
    }

    @Test
    fun `toolchains tab allows deleting any installed tool with confirmation`() {
        val manifest = listOf(
            ToolchainManifestItem(
                id = "gradle-8.11.1",
                componentName = "Gradle Distribution",
                version = "8.11.1",
                componentType = "GRADLE",
                architecture = "noarch (JVM)",
                downloadUrl = "https://services.gradle.org/distributions/gradle-8.11.1-bin.zip",
                expectedSha256 = "",
                estimatedSizeBytes = 136_000_000L,
                requiredStorageMb = 280,
                license = "Apache-2.0",
                compatibilityNotes = "Supports AGP 8.7",
                isBionicCompatibleOnStockAndroid = true
            )
        )
        val installed = ToolchainEntity(
            toolchainId = "gradle-8.11.1",
            componentName = "Gradle Distribution",
            componentVersion = "8.11.1",
            componentType = "GRADLE",
            architecture = "noarch (JVM)",
            installationPath = "/tmp/toolchains/gradle/8.11.1",
            sourceUrl = "https://services.gradle.org/distributions/gradle-8.11.1-bin.zip",
            checksum = "abc",
            verificationStatus = "VERIFIED_SHA256",
            installationStatus = "INSTALLED",
            installedAt = 100L
        )
        var deletedToolchain: ToolchainEntity? = null

        composeTestRule.setContent {
            MinazTheme(darkTheme = true) {
                RequirementsAndDownloadsScreen(
                    requirements = null,
                    capabilities = null,
                    manifestItems = manifest,
                    installedToolchains = listOf(installed),
                    downloads = emptyList(),
                    activeProgress = emptyMap(),
                    missingDownloadableTools = emptyList(),
                    onApproveDownload = {},
                    onCancelDownload = {},
                    onRemoveToolchain = { deletedToolchain = it },
                    onRefreshProbe = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tab_toolchains").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("delete_catalog_gradle-8.11.1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Delete Downloaded Toolchain?").assertIsDisplayed()
        composeTestRule.onNodeWithTag("confirm_delete_toolchain_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals("gradle-8.11.1", deletedToolchain?.toolchainId)
    }
}
