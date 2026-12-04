package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.ai.AiAnalysisUiState
import com.example.core.database.BuildLogEntity
import com.example.core.database.ProjectEntity
import com.example.core.domain.BuildPlan
import com.example.core.domain.BuildState
import com.example.core.domain.BuildSystem
import com.example.core.domain.ProjectScanReport
import com.example.core.domain.ProjectType
import com.example.core.security.ScriptSecurityReport
import com.example.engine.LiveBuildStatus
import com.example.ui.artifacts.ApkLibraryAndSigningScreen
import com.example.ui.build.BuildConsoleScreen
import com.example.ui.dashboard.DashboardScreen
import com.example.ui.projects.ProjectsScreen
import com.example.ui.settings.SettingsAndHistoryScreen
import com.example.ui.theme.MinazTheme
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
    fun `projects screen displays scan report and closes read-only file preview dialog`() {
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
            scannedAt = 100L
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
        composeTestRule.onNodeWithText("Scan Report: DemoApp").assertIsDisplayed()
        composeTestRule.onNodeWithText("rootProject.name = \"DemoApp\"").assertIsDisplayed()
        composeTestRule.onNodeWithText("Close").performClick()
        composeTestRule.waitForIdle()
        assertTrue(closedDialog)
    }

    @Test
    fun `build console export logs button invokes callback`() {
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
                    logs = listOf(BuildLogEntity(1L, "b-1", "INFO", "Task failed", 1L)),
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
        composeTestRule.onNodeWithTag("export_logs_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(exportedLogs)
    }

    @Test
    fun `apk library build again button invokes callback`() {
        var builtAgain = false
        composeTestRule.setContent {
            MinazTheme(darkTheme = true) {
                ApkLibraryAndSigningScreen(
                    artifacts = emptyList(),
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
                    onBuildAgain = { builtAgain = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("build_again_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(builtAgain)
    }

    @Test
    fun `settings screen clear cache button invokes callback`() {
        var clearedCache = false
        composeTestRule.setContent {
            MinazTheme(darkTheme = true) {
                SettingsAndHistoryScreen(
                    builds = emptyList(),
                    themeMode = "dark",
                    onSetThemeMode = {},
                    onBackupDatabase = {},
                    onClearDownloadCache = { clearedCache = true },
                    onSelectBuild = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("clear_cache_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(clearedCache)
    }
}
