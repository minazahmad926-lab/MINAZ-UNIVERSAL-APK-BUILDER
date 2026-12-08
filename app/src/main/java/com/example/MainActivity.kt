package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.core.security.configureAppCheck
import com.example.ui.artifacts.ApkLibraryAndSigningScreen
import com.example.ui.console.BuildConsoleScreen
import com.example.ui.dashboard.DashboardScreen
import com.example.ui.projects.ProjectsScreen
import com.example.ui.requirements.RequirementsAndDownloadsScreen
import com.example.ui.settings.SettingsAndHistoryScreen
import com.example.ui.theme.MinazTheme
import com.example.viewmodel.MinazViewModel
import java.io.File

object NavRoutes {
    const val DASHBOARD = "dashboard"
    const val PROJECTS = "projects"
    const val TOOLCHAINS = "toolchains"
    const val BUILD = "build"
    const val ARTIFACTS = "artifacts"
    const val SETTINGS = "settings"
}

private data class NavTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val tag: String
)

private val primaryTabs = listOf(
    NavTab(NavRoutes.DASHBOARD, "Home", Icons.Default.Dashboard, "nav_home"),
    NavTab(NavRoutes.PROJECTS, "Projects", Icons.Default.Folder, "nav_projects"),
    NavTab(NavRoutes.TOOLCHAINS, "Tools", Icons.Default.CloudDownload, "nav_tools"),
    NavTab(NavRoutes.BUILD, "Build", Icons.Default.Build, "nav_build"),
    NavTab(NavRoutes.ARTIFACTS, "APKs", Icons.Default.VerifiedUser, "nav_apks")
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before UI or ViewModels.
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            val vm: MinazViewModel = viewModel()
            val themeMode by vm.themeMode.collectAsStateWithLifecycle()
            val darkTheme = when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }

            MinazTheme(darkTheme = darkTheme) {
                MinazAppShell(vm = vm)
            }
        }
    }
}

@Composable
fun MinazAppShell(vm: MinazViewModel) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val projects by vm.projects.collectAsStateWithLifecycle()
    val selectedProjectId by vm.selectedProjectId.collectAsStateWithLifecycle()
    val scanReport by vm.activeScanReport.collectAsStateWithLifecycle()
    val requirements by vm.activeRequirements.collectAsStateWithLifecycle()
    val buildPlan by vm.activeBuildPlan.collectAsStateWithLifecycle()
    val capabilities by vm.deviceCapabilities.collectAsStateWithLifecycle()
    val toolchains by vm.toolchains.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val activeProgress by vm.activeDownloadProgress.collectAsStateWithLifecycle()
    val activeImportProgress by vm.activeImportProgress.collectAsStateWithLifecycle()
    val pendingDuplicateImport by vm.pendingDuplicateImport.collectAsStateWithLifecycle()
    val builds by vm.builds.collectAsStateWithLifecycle()
    val liveStatus by vm.liveBuildStatus.collectAsStateWithLifecycle()
    val logs by vm.selectedBuildLogs.collectAsStateWithLifecycle()
    val errorReports by vm.errorReports.collectAsStateWithLifecycle()
    val proposals by vm.repairProposals.collectAsStateWithLifecycle()
    val lastAppliedPatch by vm.lastAppliedPatch.collectAsStateWithLifecycle()
    val aiState by vm.aiState.collectAsStateWithLifecycle()
    val artifacts by vm.artifacts.collectAsStateWithLifecycle()
    val inspectedApk by vm.inspectedApk.collectAsStateWithLifecycle()
    val keystoreFiles by vm.keystoreFiles.collectAsStateWithLifecycle()
    val unlockedKeystores by vm.unlockedKeystores.collectAsStateWithLifecycle()
    val themeMode by vm.themeMode.collectAsStateWithLifecycle()
    val optInTelemetry by vm.optInTelemetry.collectAsStateWithLifecycle()
    val includeLintTask by vm.includeLintTask.collectAsStateWithLifecycle()
    val approvedScriptHashes by vm.approvedScriptHashes.collectAsStateWithLifecycle()
    val diskCleanupPreview by vm.diskCleanupPreview.collectAsStateWithLifecycle()
    val projectFiles by vm.projectFiles.collectAsStateWithLifecycle()
    val selectedFilePreview by vm.selectedFilePreview.collectAsStateWithLifecycle()
    val missingDownloadableTools by vm.missingDownloadableTools.collectAsStateWithLifecycle()

    var pendingExportApkFile by remember { mutableStateOf<File?>(null) }
    var pendingKeystorePassword by remember { mutableStateOf("") }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Gracefully continue whether granted or denied */ }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(Unit) {
        vm.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val zipPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.importZipUri(uri)
            navController.navigate(NavRoutes.PROJECTS)
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            vm.importFolderTreeUri(uri)
            navController.navigate(NavRoutes.PROJECTS)
        }
    }

    val localJdkLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.importLocalToolchainUri(uri, componentType = "JDK", versionLabel = "local-bionic")
        }
    }

    val apkInspectLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.inspectApkFromUri(uri)
    }

    val apkExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
        val file = pendingExportApkFile
        if (uri != null && file != null) {
            vm.exportApkToUri(file, uri)
        }
        pendingExportApkFile = null
    }

    val keystoreImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.importKeystoreUri(uri, pendingKeystorePassword)
            pendingKeystorePassword = ""
        }
    }

    val dbBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) vm.exportDatabaseBackup(uri)
    }

    val diagnosticsExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) vm.exportDiagnosticBundleToUri(uri)
    }

    val logsExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) vm.exportSelectedBuildLogsToUri(uri)
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination

    fun navigateTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 700.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(modifier = Modifier.navigationBarsPadding()) {
                        primaryTabs.forEach { tab ->
                            val selected = currentDest?.hierarchy?.any { it.route == tab.route } == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTab(tab.route) },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label, maxLines = 1) },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail {
                        primaryTabs.forEach { tab ->
                            val selected = currentDest?.hierarchy?.any { it.route == tab.route } == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTab(tab.route) },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = NavRoutes.DASHBOARD,
                        modifier = Modifier.widthIn(max = 900.dp).fillMaxSize()
                    ) {
                        composable(NavRoutes.DASHBOARD) {
                            DashboardScreen(
                                projects = projects,
                                builds = builds,
                                capabilities = capabilities,
                                onImportZip = {
                                    zipPickerLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                                },
                                onImportFolder = { folderPickerLauncher.launch(null) },
                                onImportGit = { url, branch ->
                                    vm.importGitUrl(url, branch)
                                    navigateTab(NavRoutes.PROJECTS)
                                },
                                onImportGitWithRef = { url, ref, refType ->
                                    vm.importGitUrl(url, ref, refType)
                                    navigateTab(NavRoutes.PROJECTS)
                                },
                                activeImportProgress = activeImportProgress,
                                onCancelImport = { vm.cancelActiveImport() },
                                onCreateProject = { name, pkg, compose, minSdk ->
                                    vm.createNewProject(name, pkg, compose, minSdk)
                                    navigateTab(NavRoutes.PROJECTS)
                                },
                                onOpenProject = { proj ->
                                    vm.selectProject(proj)
                                    navigateTab(NavRoutes.PROJECTS)
                                },
                                onNavigateToolchains = { navigateTab(NavRoutes.TOOLCHAINS) },
                                onNavigateApks = { navigateTab(NavRoutes.ARTIFACTS) },
                                onNavigateHistory = { navController.navigate(NavRoutes.SETTINGS) },
                                onNavigateSettings = { navController.navigate(NavRoutes.SETTINGS) }
                            )
                        }

                        composable(NavRoutes.PROJECTS) {
                            ProjectsScreen(
                                projects = projects,
                                selectedProjectId = selectedProjectId,
                                scanReport = scanReport,
                                projectFiles = projectFiles,
                                selectedFilePreview = selectedFilePreview,
                                missingToolsCount = missingDownloadableTools.size,
                                missingDownloadMb = missingDownloadableTools.sumOf {
                                    (it.estimatedSizeBytes / (1024 * 1024)).toInt()
                                },
                                onSelectProject = { vm.selectProject(it) },
                                onRescanProject = { vm.scanProject(it) },
                                onDeleteProject = { vm.deleteProject(it) },
                                onOpenFile = { vm.openProjectFile(it) },
                                onCloseFile = { vm.closeProjectFile() },
                                onOpenRequirements = { navigateTab(NavRoutes.TOOLCHAINS) },
                                onOpenBuildConsole = { navigateTab(NavRoutes.BUILD) }
                            )
                        }

                        composable(NavRoutes.TOOLCHAINS) {
                            RequirementsAndDownloadsScreen(
                                requirements = requirements,
                                capabilities = capabilities,
                                manifestItems = vm.manifestItems,
                                installedToolchains = toolchains,
                                downloads = downloads,
                                activeProgress = activeProgress,
                                missingDownloadableTools = missingDownloadableTools,
                                onApproveDownload = { vm.downloadAndInstallToolchain(it) },
                                onApproveBatchDownload = { vm.downloadAllMissingToolchains(it) },
                                onCancelDownload = { vm.cancelDownload(it) },
                                onRemoveToolchain = { vm.removeToolchain(it) },
                                onRemoveAllToolchains = { vm.removeAllToolchains() },
                                onRefreshProbe = { vm.refreshDeviceCapabilities() },
                                getToolchainDiskSizeBytes = { vm.getToolchainDiskSizeBytes(it) },
                                onImportLocalJdk = {
                                    localJdkLauncher.launch(arrayOf("application/gzip", "application/x-gzip", "application/zip", "*/*"))
                                },
                                onVerifyIntegrity = { vm.syncToolchainIntegrity() }
                            )
                        }

                        composable(NavRoutes.BUILD) {
                            val scriptApproved = scanReport?.projectHash?.let { it in approvedScriptHashes } ?: true
                            BuildConsoleScreen(
                                scanReport = scanReport,
                                buildPlan = buildPlan,
                                liveStatus = liveStatus,
                                logs = logs,
                                errorReports = errorReports,
                                proposals = proposals,
                                lastAppliedPatch = lastAppliedPatch,
                                aiState = aiState,
                                onSelectVariant = { vm.prepareBuildPlan(it) },
                                onStartApprovedBuild = { vm.startApprovedBuild(it) },
                                onCancelBuild = { vm.cancelActiveBuild() },
                                onRunAiAnalysis = { vm.runAiErrorAnalysis() },
                                onApplyPatch = { vm.applyApprovedRepairPatch(it) },
                                onRollbackPatch = { vm.rollbackLastPatch() },
                                onExportLogs = { logsExportLauncher.launch("minaz_build_logs.txt") },
                                includeLintTask = includeLintTask,
                                onToggleIncludeLint = { vm.setIncludeLintTask(it) },
                                isScriptHashApproved = scriptApproved
                            )
                        }

                        composable(NavRoutes.ARTIFACTS) {
                            ApkLibraryAndSigningScreen(
                                artifacts = artifacts,
                                inspectedApk = inspectedApk,
                                keystoreFiles = keystoreFiles,
                                unlockedKeystores = unlockedKeystores,
                                onPickApkToInspect = {
                                    apkInspectLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                                },
                                onInspectArtifact = { vm.inspectArtifact(it) },
                                onShareApk = { vm.shareApk(it) },
                                onExportApk = { file ->
                                    pendingExportApkFile = file
                                    apkExportLauncher.launch(file.name)
                                },
                                onInstallApk = { file ->
                                    val started = vm.installApk(file)
                                    if (!started) {
                                        vm.emitMessage("Grant 'Install unknown apps' permission in Settings, then retry.")
                                    }
                                },
                                onCopySha256 = { vm.copySha256(it) },
                                onCreateKeystore = { f, a, cn, o, p -> vm.createKeystore(f, a, cn, o, p) },
                                onPickKeystoreToImport = { pass ->
                                    pendingKeystorePassword = pass
                                    keystoreImportLauncher.launch(arrayOf("*/*"))
                                },
                                onUnlockKeystore = { file, pass -> vm.unlockKeystoreFile(file, pass) },
                                onBuildAgain = { navigateTab(NavRoutes.BUILD) },
                                onDeleteArtifact = { vm.deleteArtifact(it) }
                            )
                        }

                        composable(NavRoutes.SETTINGS) {
                            SettingsAndHistoryScreen(
                                builds = builds,
                                themeMode = themeMode,
                                onSetThemeMode = { vm.setThemeMode(it) },
                                onBackupDatabase = { dbBackupLauncher.launch("minaz_backup.db") },
                                onClearDownloadCache = { vm.clearDownloadCache() },
                                onSelectBuild = { build ->
                                    vm.selectBuildForInspection(build)
                                    navigateTab(NavRoutes.BUILD)
                                },
                                diskCleanupPreview = diskCleanupPreview,
                                optInTelemetry = optInTelemetry,
                                onSetOptInTelemetry = { vm.setOptInTelemetry(it) },
                                onExportDiagnostics = { diagnosticsExportLauncher.launch("minaz_diagnostics.json") }
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDuplicateImport?.let { pending ->
        AlertDialog(
            onDismissRequest = { vm.dismissDuplicateConflict() },
            title = { Text("Duplicate Project Detected") },
            text = {
                Text(
                    "Workspace already contains '${pending.conflict.existingProject.projectName}' " +
                        "(fingerprint ${pending.conflict.sourceFingerprint.take(12)}...). " +
                        "Back up the existing workspace and overwrite it with '${pending.conflict.incomingName}'?"
                )
            },
            confirmButton = {
                Button(
                    onClick = { vm.confirmDuplicateOverwrite() },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                    modifier = Modifier.testTag("confirm_duplicate_overwrite_button")
                ) {
                    Text("Backup & Overwrite")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { vm.dismissDuplicateConflict() }) {
                    Text("Cancel")
                }
            }
        )
    }
}
