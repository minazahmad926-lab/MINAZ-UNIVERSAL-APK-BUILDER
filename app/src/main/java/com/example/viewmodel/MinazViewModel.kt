package com.example.viewmodel

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.MinazApplication
import com.example.ai.AiAnalysisUiState
import com.example.core.database.ArtifactEntity
import com.example.core.database.BuildEntity
import com.example.core.database.BuildLogEntity
import com.example.core.database.DownloadEntity
import com.example.core.database.ProjectEntity
import com.example.core.database.ScanResultEntity
import com.example.core.database.ToolchainEntity
import com.example.core.domain.ApkValidationReport
import com.example.core.domain.BuildErrorReport
import com.example.core.domain.BuildPlan
import com.example.core.domain.BuildRequirementsReport
import com.example.core.domain.DeviceRuntimeCapabilities
import com.example.core.domain.KeystoreInfo
import com.example.core.domain.ProjectScanReport
import com.example.core.domain.RepairProposal
import com.example.core.domain.ToolchainManifestItem
import com.example.core.security.SecretRedactor
import com.example.engine.LiveBuildStatus
import com.example.feature.apkdelivery.ApkDeliveryManager
import com.example.feature.apkdelivery.ApkValidator
import com.example.feature.erroranalysis.AppliedPatchRecord
import com.example.feature.erroranalysis.BuildErrorClassifier
import com.example.feature.erroranalysis.SafePatchManager
import com.example.feature.projectimport.ActiveImportProgress
import com.example.feature.projectimport.DuplicateImportConflict
import com.example.feature.projectimport.GitRefType
import com.example.feature.projectimport.ProjectImportOutcome
import com.example.platform.BuildExecutionService
import com.example.toolchain.ActiveDownloadProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

sealed interface PendingImportSource {
    data class Zip(val uri: Uri) : PendingImportSource
    data class Folder(val treeUri: Uri) : PendingImportSource
    data class Git(val url: String, val ref: String, val refType: GitRefType) : PendingImportSource
}

data class PendingDuplicateImportUi(
    val conflict: DuplicateImportConflict,
    val source: PendingImportSource
)

data class DiskCleanupPreview(
    val workspacesMb: Long,
    val toolchainsMb: Long,
    val apksMb: Long,
    val downloadCacheMb: Long,
    val backupsMb: Long
) {
    val totalMb: Long get() = workspacesMb + toolchainsMb + apksMb + downloadCacheMb + backupsMb
}

class MinazViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as MinazApplication
    private val container = app.container
    private val repo = container.repository

    val projects: StateFlow<List<ProjectEntity>> = repo.observeProjects()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val toolchains: StateFlow<List<ToolchainEntity>> = repo.observeToolchains()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloads: StateFlow<List<DownloadEntity>> = repo.observeDownloads()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val builds: StateFlow<List<BuildEntity>> = repo.observeBuilds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val artifacts: StateFlow<List<ArtifactEntity>> = repo.observeArtifacts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeDownloadProgress: StateFlow<Map<String, ActiveDownloadProgress>> =
        container.toolchainManager.activeProgress

    val activeImportProgress: StateFlow<ActiveImportProgress?> =
        container.projectImporter.activeImportProgress

    val liveBuildStatus: StateFlow<LiveBuildStatus> =
        container.buildOrchestrator.liveStatus

    private val _selectedProjectId = MutableStateFlow<String?>(null)
    val selectedProjectId: StateFlow<String?> = _selectedProjectId.asStateFlow()

    private val _selectedBuildId = MutableStateFlow<String?>(null)
    val selectedBuildId: StateFlow<String?> = _selectedBuildId.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val selectedBuildLogs: StateFlow<List<BuildLogEntity>> = _selectedBuildId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else repo.observeLogsForBuild(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeScanReport = MutableStateFlow<ProjectScanReport?>(null)
    val activeScanReport: StateFlow<ProjectScanReport?> = _activeScanReport.asStateFlow()

    private val _activeRequirements = MutableStateFlow<BuildRequirementsReport?>(null)
    val activeRequirements: StateFlow<BuildRequirementsReport?> = _activeRequirements.asStateFlow()

    private val _activeBuildPlan = MutableStateFlow<BuildPlan?>(null)
    val activeBuildPlan: StateFlow<BuildPlan?> = _activeBuildPlan.asStateFlow()

    private val _deviceCapabilities = MutableStateFlow<DeviceRuntimeCapabilities?>(null)
    val deviceCapabilities: StateFlow<DeviceRuntimeCapabilities?> = _deviceCapabilities.asStateFlow()

    private val _errorReports = MutableStateFlow<List<BuildErrorReport>>(emptyList())
    val errorReports: StateFlow<List<BuildErrorReport>> = _errorReports.asStateFlow()

    private val _repairProposals = MutableStateFlow<List<RepairProposal>>(emptyList())
    val repairProposals: StateFlow<List<RepairProposal>> = _repairProposals.asStateFlow()

    private val _lastAppliedPatch = MutableStateFlow<AppliedPatchRecord?>(null)
    val lastAppliedPatch: StateFlow<AppliedPatchRecord?> = _lastAppliedPatch.asStateFlow()

    private val _aiState = MutableStateFlow<AiAnalysisUiState>(AiAnalysisUiState.Idle)
    val aiState: StateFlow<AiAnalysisUiState> = _aiState.asStateFlow()

    private val _inspectedApk = MutableStateFlow<ApkValidationReport?>(null)
    val inspectedApk: StateFlow<ApkValidationReport?> = _inspectedApk.asStateFlow()

    private val _keystoreFiles = MutableStateFlow<List<File>>(emptyList())
    val keystoreFiles: StateFlow<List<File>> = _keystoreFiles.asStateFlow()

    private val _unlockedKeystores = MutableStateFlow<List<KeystoreInfo>>(emptyList())
    val unlockedKeystores: StateFlow<List<KeystoreInfo>> = _unlockedKeystores.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _themeMode = MutableStateFlow("system")
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _optInTelemetry = MutableStateFlow(false)
    val optInTelemetry: StateFlow<Boolean> = _optInTelemetry.asStateFlow()

    private val _includeLintTask = MutableStateFlow(false)
    val includeLintTask: StateFlow<Boolean> = _includeLintTask.asStateFlow()

    private val _approvedScriptHashes = MutableStateFlow<Set<String>>(emptySet())
    val approvedScriptHashes: StateFlow<Set<String>> = _approvedScriptHashes.asStateFlow()

    private val _pendingDuplicateImport = MutableStateFlow<PendingDuplicateImportUi?>(null)
    val pendingDuplicateImport: StateFlow<PendingDuplicateImportUi?> = _pendingDuplicateImport.asStateFlow()

    private val _diskCleanupPreview = MutableStateFlow<DiskCleanupPreview?>(null)
    val diskCleanupPreview: StateFlow<DiskCleanupPreview?> = _diskCleanupPreview.asStateFlow()

    private val _projectFiles = MutableStateFlow<List<String>>(emptyList())
    val projectFiles: StateFlow<List<String>> = _projectFiles.asStateFlow()

    private val _selectedFilePreview = MutableStateFlow<Pair<String, String>?>(null)
    val selectedFilePreview: StateFlow<Pair<String, String>?> = _selectedFilePreview.asStateFlow()

    private val _missingDownloadableTools = MutableStateFlow<List<ToolchainManifestItem>>(emptyList())
    val missingDownloadableTools: StateFlow<List<ToolchainManifestItem>> = _missingDownloadableTools.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val manifestItems: List<ToolchainManifestItem> = container.toolchainManager.getVerifiedManifest()

    init {
        refreshDeviceCapabilities()
        refreshKeystoreFiles()
        refreshDiskCleanupPreview()
        viewModelScope.launch {
            val (reconciledBuilds, pausedDls) = repo.reconcileInterruptedOperations()
            val reconciledTools = container.toolchainManager.syncDiskInventory()
            _themeMode.value = repo.getSetting("theme_mode") ?: "system"
            _optInTelemetry.value = repo.getSetting("opt_in_telemetry") == "true"
            _approvedScriptHashes.value = repo.getSetting("approved_script_hashes")
                ?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }?.toSet()
                ?: emptySet()

            if (reconciledBuilds > 0 || pausedDls > 0 || reconciledTools > 0) {
                emitMessage(
                    "Crash recovery: reconciled $reconciledBuilds stale build(s), $pausedDls paused download(s), and $reconciledTools missing toolchain(s)."
                )
            }
        }
    }

    fun emitMessage(msg: String) {
        _messages.tryEmit(msg)
    }

    fun setThemeMode(mode: String) {
        _themeMode.value = mode
        viewModelScope.launch { repo.setSetting("theme_mode", mode) }
    }

    fun setOptInTelemetry(enabled: Boolean) {
        _optInTelemetry.value = enabled
        viewModelScope.launch { repo.setSetting("opt_in_telemetry", enabled.toString()) }
        emitMessage(
            if (enabled) "Local diagnostic telemetry opt-in enabled." else "Diagnostic telemetry disabled."
        )
    }

    fun setIncludeLintTask(enabled: Boolean) {
        _includeLintTask.value = enabled
        val variant = _activeBuildPlan.value?.buildVariant ?: "Debug"
        prepareBuildPlan(variant)
    }

    fun approveScriptHash(projectHash: String) {
        if (projectHash.isBlank()) return
        val updated = _approvedScriptHashes.value + projectHash
        _approvedScriptHashes.value = updated
        viewModelScope.launch {
            repo.setSetting("approved_script_hashes", updated.joinToString(","))
        }
    }

    fun refreshDeviceCapabilities() {
        viewModelScope.launch(Dispatchers.IO) {
            val installed = repo.getAllToolchains()
            _deviceCapabilities.value = container.environmentValidator.probeDeviceCapabilities(installed)
        }
    }

    fun syncToolchainIntegrity() {
        viewModelScope.launch {
            val reconciled = container.toolchainManager.syncDiskInventory()
            refreshAfterToolchainMutation()
            refreshDiskCleanupPreview()
            emitMessage(
                if (reconciled == 0) "All installed toolchains passed disk integrity recheck."
                else "Flagged $reconciled toolchain(s) with missing or modified binaries on disk."
            )
        }
    }

    fun refreshKeystoreFiles() {
        _keystoreFiles.value = container.signingManager.listSavedKeystoreFiles()
    }

    fun refreshDiskCleanupPreview() {
        viewModelScope.launch(Dispatchers.IO) {
            fun dirMb(dir: File): Long {
                if (!dir.exists()) return 0L
                val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                return bytes / (1024L * 1024L)
            }
            val stageBytes = app.cacheDir.listFiles()
                ?.filter { it.name.startsWith("import_stage_") || it.name.startsWith("git_") || it.name.startsWith("folder_stage_") }
                ?.sumOf { f -> f.walkTopDown().filter { it.isFile }.sumOf { it.length() } } ?: 0L
            val dlCacheMb = dirMb(File(app.filesDir, "download_cache")) + (stageBytes / (1024L * 1024L))
            _diskCleanupPreview.value = DiskCleanupPreview(
                workspacesMb = dirMb(repo.workspacesDir),
                toolchainsMb = dirMb(repo.toolchainsDir),
                apksMb = dirMb(repo.apksDir),
                downloadCacheMb = dlCacheMb,
                backupsMb = dirMb(repo.backupsDir)
            )
        }
    }

    fun selectProject(project: ProjectEntity) {
        _selectedProjectId.value = project.projectId
        scanProject(project)
    }

    fun cancelActiveImport() {
        container.projectImporter.cancelActiveImport()
        emitMessage("Import cancelled.")
    }

    fun dismissDuplicateConflict() {
        _pendingDuplicateImport.value = null
    }

    fun confirmDuplicateOverwrite() {
        val pending = _pendingDuplicateImport.value ?: return
        _pendingDuplicateImport.value = null
        val targetId = pending.conflict.existingProject.projectId
        when (val src = pending.source) {
            is PendingImportSource.Zip -> importZipUri(src.uri, overwriteProjectId = targetId)
            is PendingImportSource.Folder -> importFolderTreeUri(src.treeUri, overwriteProjectId = targetId)
            is PendingImportSource.Git -> importGitUrl(src.url, src.ref, src.refType, overwriteProjectId = targetId)
        }
    }

    fun importZipUri(uri: Uri, overwriteProjectId: String? = null) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                when (val outcome = container.projectImporter.importZipWithSafetyCheck(uri, overwriteProjectId)) {
                    is ProjectImportOutcome.Imported -> {
                        val res = outcome.result
                        _selectedProjectId.value = res.project.projectId
                        scanProjectInternal(res.project)
                        refreshDiskCleanupPreview()
                        val backupNote = if (res.backedUpWorkspacePath != null) " (prior workspace backed up)" else ""
                        emitMessage("Imported ${res.project.projectName} (${res.importedFileCount} files)$backupNote.")
                    }
                    is ProjectImportOutcome.DuplicateConflict -> {
                        _pendingDuplicateImport.value = PendingDuplicateImportUi(
                            conflict = outcome.conflict,
                            source = PendingImportSource.Zip(uri)
                        )
                    }
                }
            }.onFailure {
                emitMessage("ZIP import failed: ${it.message}")
            }
            _isBusy.value = false
        }
    }

    fun importFolderTreeUri(treeUri: Uri, overwriteProjectId: String? = null) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                when (val outcome = container.projectImporter.importFolderWithSafetyCheck(treeUri, overwriteProjectId)) {
                    is ProjectImportOutcome.Imported -> {
                        val res = outcome.result
                        _selectedProjectId.value = res.project.projectId
                        scanProjectInternal(res.project)
                        refreshDiskCleanupPreview()
                        emitMessage("Imported folder ${res.project.projectName} (${res.importedFileCount} files).")
                    }
                    is ProjectImportOutcome.DuplicateConflict -> {
                        _pendingDuplicateImport.value = PendingDuplicateImportUi(
                            conflict = outcome.conflict,
                            source = PendingImportSource.Folder(treeUri)
                        )
                    }
                }
            }.onFailure {
                emitMessage("Folder import failed: ${it.message}")
            }
            _isBusy.value = false
        }
    }

    fun importGitUrl(
        url: String,
        ref: String,
        refType: GitRefType = GitRefType.BRANCH,
        overwriteProjectId: String? = null
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                when (val outcome = container.projectImporter.importFromGitWithSafetyCheck(url, ref, refType, overwriteProjectId)) {
                    is ProjectImportOutcome.Imported -> {
                        val res = outcome.result
                        _selectedProjectId.value = res.project.projectId
                        scanProjectInternal(res.project)
                        refreshDiskCleanupPreview()
                        emitMessage("Cloned ${res.project.projectName} [${refType.label}: $ref] (${res.importedFileCount} files).")
                    }
                    is ProjectImportOutcome.DuplicateConflict -> {
                        _pendingDuplicateImport.value = PendingDuplicateImportUi(
                            conflict = outcome.conflict,
                            source = PendingImportSource.Git(url, ref, refType)
                        )
                    }
                }
            }.onFailure {
                emitMessage("Git import failed: ${it.message}")
            }
            _isBusy.value = false
        }
    }

    fun createNewProject(appName: String, packageName: String, useCompose: Boolean, minSdk: Int) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                val res = container.projectImporter.createNewAndroidGradleProject(appName, packageName, useCompose, minSdk)
                _selectedProjectId.value = res.project.projectId
                scanProjectInternal(res.project)
                refreshDiskCleanupPreview()
                emitMessage("Created Android project ${res.project.projectName}.")
            }.onFailure {
                emitMessage("Project creation failed: ${it.message}")
            }
            _isBusy.value = false
        }
    }

    fun scanProject(project: ProjectEntity) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                scanProjectInternal(project)
            }.onFailure {
                emitMessage("Scan failed: ${it.message}")
            }
            _isBusy.value = false
        }
    }

    private suspend fun scanProjectInternal(project: ProjectEntity) {
        val report = container.projectScanner.scanProject(
            projectId = project.projectId,
            projectName = project.projectName,
            rootDir = File(project.projectRoot)
        )
        _activeScanReport.value = report
        _projectFiles.value = listProjectRelativeFiles(File(project.projectRoot))
        _selectedFilePreview.value = null

        val now = System.currentTimeMillis()
        repo.upsertProject(
            project.copy(
                projectType = report.primaryType.displayName,
                buildSystem = report.buildSystem.displayName,
                lastScannedAt = now,
                updatedAt = now
            )
        )
        repo.insertScanResult(
            ScanResultEntity(
                scanId = UUID.randomUUID().toString(),
                projectId = project.projectId,
                scanStatus = if (report.errors.isEmpty()) "COMPLETED" else "FAILED",
                detectedModules = report.modules.joinToString(", ") { it.gradlePath },
                detectedBuildSystem = report.buildSystem.displayName,
                detectedToolchains = listOfNotNull(
                    report.agpVersion?.let { "AGP:$it" },
                    report.gradleVersion?.let { "Gradle:$it" },
                    report.kotlinVersion?.let { "Kotlin:$it" },
                    report.compileSdk?.let { "SDK:$it" }
                ).joinToString(" | "),
                scanWarnings = report.warnings.joinToString("\n"),
                scanErrors = report.errors.joinToString("\n"),
                createdAt = now
            )
        )

        val installed = repo.getAllToolchains()
        val reqs = container.requirementsAnalyzer.analyze(report, installed)
        _activeRequirements.value = reqs
        _missingDownloadableTools.value = container.toolchainManager.resolveDownloadableToolsForRequirements(reqs, installed)

        val caps = container.environmentValidator.probeDeviceCapabilities(installed)
        _deviceCapabilities.value = caps
        val defaultVariant = report.supportedVariants.firstOrNull() ?: "Debug"
        _activeBuildPlan.value = container.environmentValidator.validateAndCreateBuildPlan(
            scan = report,
            requirements = reqs,
            selectedVariant = defaultVariant,
            installedToolchains = installed,
            capabilities = caps,
            includeLintTask = _includeLintTask.value
        )
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            repo.deleteProject(projectId)
            if (_selectedProjectId.value == projectId) {
                _selectedProjectId.value = null
                _activeScanReport.value = null
                _activeRequirements.value = null
                _activeBuildPlan.value = null
                _missingDownloadableTools.value = emptyList()
                _projectFiles.value = emptyList()
                _selectedFilePreview.value = null
            }
            refreshDiskCleanupPreview()
            emitMessage("Project removed from workspace.")
        }
    }

    fun prepareBuildPlan(variant: String) {
        val scan = _activeScanReport.value ?: return
        val reqs = _activeRequirements.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val installed = repo.getAllToolchains()
            val caps = container.environmentValidator.probeDeviceCapabilities(installed)
            _deviceCapabilities.value = caps
            _activeBuildPlan.value = container.environmentValidator.validateAndCreateBuildPlan(
                scan = scan,
                requirements = reqs,
                selectedVariant = variant,
                installedToolchains = installed,
                capabilities = caps,
                includeLintTask = _includeLintTask.value
            )
        }
    }

    fun downloadAndInstallToolchain(item: ToolchainManifestItem) {
        viewModelScope.launch {
            BuildExecutionService.start(app, "Downloading Toolchain", "${item.componentName} ${item.version}")
            val result = container.toolchainManager.downloadAndInstall(item)
            BuildExecutionService.stop(app)

            result.onSuccess { entity ->
                emitMessage("Installed ${entity.componentName} ${entity.componentVersion} (${entity.verificationStatus}).")
                refreshAfterToolchainMutation()
                refreshDiskCleanupPreview()
            }.onFailure { err ->
                emitMessage("Toolchain installation failed: ${err.message}")
            }
        }
    }

    fun downloadAllMissingToolchains(items: List<ToolchainManifestItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            var installedCount = 0
            var failedItem: Pair<ToolchainManifestItem, Throwable>? = null
            BuildExecutionService.start(app, "Downloading Required Tools", "0/${items.size} toolchains")
            try {
                for ((index, item) in items.withIndex()) {
                    val pct = ((index * 100) / items.size).coerceIn(0, 99)
                    BuildExecutionService.start(
                        app,
                        "Downloading Required Tools (${index + 1}/${items.size})",
                        "${item.componentName} ${item.version}",
                        progress = pct
                    )
                    val result = container.toolchainManager.downloadAndInstall(item)
                    if (result.isSuccess) {
                        installedCount++
                    } else {
                        failedItem = item to (result.exceptionOrNull() ?: IllegalStateException("Download failed"))
                        break
                    }
                }
            } finally {
                BuildExecutionService.stop(app)
            }
            refreshAfterToolchainMutation()
            refreshDiskCleanupPreview()
            if (failedItem == null) {
                emitMessage("Downloaded and verified all $installedCount required toolchain(s).")
            } else {
                val (item, err) = failedItem
                emitMessage(
                    "Installed $installedCount/${items.size} tool(s). Stopped at ${item.componentName}: ${err.message}"
                )
            }
        }
    }

    fun importLocalToolchainUri(uri: Uri, componentType: String = "JDK", versionLabel: String = "bionic-17") {
        viewModelScope.launch {
            val name = resolveFileName(uri) ?: "local_toolchain.tar.gz"
            val result = container.toolchainManager.importLocalToolchainArchive(uri, name, componentType, versionLabel)
            result.onSuccess { entity ->
                emitMessage("Imported ${entity.componentName} (${entity.verificationStatus}).")
                refreshAfterToolchainMutation()
                refreshDiskCleanupPreview()
            }.onFailure { err ->
                emitMessage("Local toolchain import failed: ${err.message}")
            }
        }
    }

    fun cancelDownload(downloadId: String) {
        container.toolchainManager.cancelDownload(downloadId)
        emitMessage("Download paused/cancelled.")
    }

    fun removeToolchain(tc: ToolchainEntity) {
        viewModelScope.launch {
            container.toolchainManager.removeInstalledToolchain(tc)
            refreshAfterToolchainMutation()
            refreshDiskCleanupPreview()
            emitMessage("Deleted ${tc.componentName} ${tc.componentVersion} and freed storage.")
        }
    }

    fun removeAllToolchains() {
        viewModelScope.launch {
            val count = container.toolchainManager.removeAllInstalledToolchains()
            refreshAfterToolchainMutation()
            refreshDiskCleanupPreview()
            emitMessage("Deleted $count installed toolchain(s) and cleared download cache.")
        }
    }

    fun getToolchainDiskSizeBytes(tc: ToolchainEntity): Long =
        container.toolchainManager.getToolchainDiskSizeBytes(tc)

    private suspend fun refreshAfterToolchainMutation() {
        refreshDeviceCapabilities()
        val projId = _selectedProjectId.value
        if (projId != null) {
            repo.getProject(projId)?.let { scanProjectInternal(it) }
        } else {
            val installed = repo.getAllToolchains()
            _activeRequirements.value?.let { reqs ->
                _missingDownloadableTools.value =
                    container.toolchainManager.resolveDownloadableToolsForRequirements(reqs, installed)
            }
        }
    }

    fun startApprovedBuild(plan: BuildPlan) {
        val scan = _activeScanReport.value ?: return
        if (scan.projectHash.isNotBlank()) {
            approveScriptHash(scan.projectHash)
        }
        viewModelScope.launch {
            _errorReports.value = emptyList()
            _repairProposals.value = emptyList()
            _aiState.value = AiAnalysisUiState.Idle

            BuildExecutionService.start(app, "Building APK", "${plan.projectName} (${plan.buildVariant})")
            val buildEntity = container.buildOrchestrator.executeBuild(plan, File(scan.projectRoot))
            BuildExecutionService.stop(app)

            _selectedBuildId.value = buildEntity.buildId
            refreshDiskCleanupPreview()
            if (buildEntity.buildStatus == "SUCCEEDED") {
                val createdArtifacts = repo.getArtifactsForBuild(buildEntity.buildId)
                createdArtifacts.firstOrNull()?.let { art ->
                    _inspectedApk.value = ApkValidator.validate(File(art.artifactPath), app)
                }
                emitMessage("APK built and validated successfully.")
            } else {
                val logs = repo.getLogsForBuild(buildEntity.buildId).map { it.logMessage }
                val classified = BuildErrorClassifier.classify(logs, buildEntity.errorSummary)
                _errorReports.value = classified
                _repairProposals.value = BuildErrorClassifier.generateDeterministicProposals(
                    projectRoot = File(scan.projectRoot),
                    reports = classified,
                    installedAndroidHome = resolveInstalledAndroidHome()
                )
                emitMessage("Build ${buildEntity.buildStatus.lowercase()}: ${buildEntity.errorSummary ?: "Check logs"}")
            }
        }
    }

    fun cancelActiveBuild() {
        container.buildOrchestrator.cancelActiveBuild()
    }

    fun selectBuildForInspection(build: BuildEntity) {
        _selectedBuildId.value = build.buildId
        viewModelScope.launch {
            val logs = repo.getLogsForBuild(build.buildId).map { it.logMessage }
            val classified = if (build.buildStatus == "FAILED") {
                BuildErrorClassifier.classify(logs, build.errorSummary)
            } else emptyList()
            _errorReports.value = classified
            val scan = _activeScanReport.value
            _repairProposals.value = if (scan != null && classified.isNotEmpty()) {
                BuildErrorClassifier.generateDeterministicProposals(
                    projectRoot = File(scan.projectRoot),
                    reports = classified,
                    installedAndroidHome = resolveInstalledAndroidHome()
                )
            } else {
                emptyList()
            }
            _aiState.value = AiAnalysisUiState.Idle
        }
    }

    private suspend fun resolveInstalledAndroidHome(): File? {
        val platformTc = repo.getAllToolchains().firstOrNull {
            it.componentType == "ANDROID_PLATFORM" && it.installationStatus == "INSTALLED"
        } ?: return null
        return File(platformTc.installationPath).parentFile?.takeIf { it.isDirectory }
    }

    fun runAiErrorAnalysis() {
        val buildId = _selectedBuildId.value ?: return
        val scan = _activeScanReport.value
        viewModelScope.launch {
            _aiState.value = AiAnalysisUiState.Loading
            try {
                val build = repo.getBuild(buildId)
                val logs = repo.getLogsForBuild(buildId).map { it.logMessage }
                val projectDir = File(scan?.projectRoot ?: app.filesDir.absolutePath)
                val (result, proposal) = container.aiErrorAnalyzer.analyzeBuildFailure(
                    projectName = scan?.projectName ?: "Android Project",
                    projectRoot = projectDir,
                    logs = logs,
                    errorSummary = build?.errorSummary,
                    onStreamProgress = { partial ->
                        _aiState.value = AiAnalysisUiState.Streaming(partial)
                    }
                )
                _aiState.value = AiAnalysisUiState.Success(result, proposal)
                if (proposal != null) {
                    _repairProposals.value = (_repairProposals.value + proposal).distinctBy { it.proposalId }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _aiState.value = AiAnalysisUiState.Error(
                    e.localizedMessage ?: "AI Error Analysis failed."
                )
            }
        }
    }

    fun applyApprovedRepairPatch(proposal: RepairProposal) {
        val scan = _activeScanReport.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val record = SafePatchManager.applyApprovedPatch(
                    repository = repo,
                    projectId = scan.projectId,
                    projectRoot = File(scan.projectRoot),
                    proposal = proposal
                )
                _lastAppliedPatch.value = record
                repo.getProject(scan.projectId)?.let { scanProjectInternal(it) }
                refreshDiskCleanupPreview()
                emitMessage("Applied approved patch to ${proposal.targetRelativePath}. Backup saved.")
            }.onFailure {
                emitMessage("Patch failed: ${it.message}")
            }
        }
    }

    fun rollbackLastPatch() {
        val record = _lastAppliedPatch.value ?: return
        val projId = _selectedProjectId.value
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                SafePatchManager.rollbackPatch(repo, record)
                _lastAppliedPatch.value = null
                if (projId != null) {
                    repo.getProject(projId)?.let { scanProjectInternal(it) }
                }
                emitMessage("Rolled back patch and restored original file.")
            }.onFailure {
                emitMessage("Rollback failed: ${it.message}")
            }
        }
    }

    fun inspectApkFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val name = resolveFileName(uri) ?: "inspected.apk"
                val dest = File(repo.apksDir, "inspected_${System.currentTimeMillis()}_$name")
                app.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException("Unable to read selected APK.")

                val report = ApkValidator.validate(dest, app)
                _inspectedApk.value = report
                refreshDiskCleanupPreview()
                emitMessage("Inspected ${report.fileName}: ${report.signatureStatus}")
            }.onFailure {
                emitMessage("APK inspection failed: ${it.message}")
            }
        }
    }

    fun inspectArtifact(artifact: ArtifactEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            _inspectedApk.value = ApkValidator.validate(File(artifact.artifactPath), app)
        }
    }

    fun deleteArtifact(artifact: ArtifactEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.deleteArtifactAndFile(artifact)
            if (_inspectedApk.value?.filePath == artifact.artifactPath) {
                _inspectedApk.value = null
            }
            refreshDiskCleanupPreview()
            emitMessage("Deleted APK ${artifact.artifactName} from local retention.")
        }
    }

    fun createKeystore(fileName: String, alias: String, commonName: String, org: String, password: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val pwdChars = password.toCharArray()
            runCatching {
                val info = container.signingManager.createPkcs12Keystore(
                    fileName = fileName,
                    alias = alias,
                    commonName = commonName,
                    organization = org,
                    storePassword = pwdChars
                )
                refreshKeystoreFiles()
                _unlockedKeystores.value = (_unlockedKeystores.value + info).distinctBy { "${it.filePath}:${it.alias}" }
                emitMessage("Created PKCS12 keystore (${info.alias}) with AndroidKeyStore protection.")
            }.onFailure {
                emitMessage("Keystore creation failed: ${it.message}")
            }
            pwdChars.fill('\u0000')
        }
    }

    fun importKeystoreUri(uri: Uri, password: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val pwdChars = password.toCharArray()
            runCatching {
                val name = resolveFileName(uri) ?: "imported_keystore.jks"
                val infos = container.signingManager.importKeystoreFromUri(uri, name, pwdChars)
                refreshKeystoreFiles()
                _unlockedKeystores.value = (_unlockedKeystores.value + infos).distinctBy { "${it.filePath}:${it.alias}" }
                emitMessage("Imported keystore with ${infos.size} alias(es).")
            }.onFailure {
                emitMessage("Keystore import failed: ${it.message}")
            }
            pwdChars.fill('\u0000')
        }
    }

    fun unlockKeystoreFile(file: File, password: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val pwdChars = password.toCharArray()
            runCatching {
                val infos = container.signingManager.inspectKeystore(file, pwdChars)
                _unlockedKeystores.value = (_unlockedKeystores.value + infos).distinctBy { "${it.filePath}:${it.alias}" }
                emitMessage("Unlocked ${file.name} (${infos.size} alias).")
            }.onFailure {
                emitMessage("Unlock failed: ${it.message}")
            }
            pwdChars.fill('\u0000')
        }
    }

    fun exportDatabaseBackup(destUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val temp = File(app.cacheDir, "minaz_db_backup.db")
                check(repo.backupDatabaseTo(temp)) { "Database file not yet initialized." }
                temp.inputStream().use { input ->
                    app.contentResolver.openOutputStream(destUri)?.use { output ->
                        input.copyTo(output)
                    }
                }
                temp.delete()
                emitMessage("Database backup exported cleanly.")
            }.onFailure {
                emitMessage("Backup export failed: ${it.message}")
            }
        }
    }

    fun exportDiagnosticBundleToUri(destUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val caps = _deviceCapabilities.value
                    ?: container.environmentValidator.probeDeviceCapabilities(repo.getAllToolchains())
                val root = JSONObject().apply {
                    put("app", "MINAZ Universal APK Builder")
                    put("telemetryOptIn", _optInTelemetry.value)
                    put("deviceModel", caps.deviceModel)
                    put("androidApiLevel", caps.androidApiLevel)
                    put("primaryAbi", caps.primaryAbi)
                    put("availableRamMb", caps.availableRamMb)
                    put("freeStorageMb", caps.freeStorageMb)
                    put("thermalStatus", caps.thermalStatus)
                    put("selinuxBlocksDataDirExec", caps.selinuxBlocksDataDirExec)
                    put("javaElfSummary", caps.javaElfSummary ?: "none")
                    put("prootAvailable", caps.prootPath != null)
                    put("installedToolchains", JSONArray().apply {
                        repo.getAllToolchains().forEach { tc ->
                            put(JSONObject().apply {
                                put("id", tc.toolchainId)
                                put("version", tc.componentVersion)
                                put("status", tc.installationStatus)
                                put("verification", tc.verificationStatus)
                            })
                        }
                    })
                    val latestBuild = _selectedBuildId.value?.let { repo.getBuild(it) }
                    if (latestBuild != null) {
                        put("selectedBuild", JSONObject().apply {
                            put("status", latestBuild.buildStatus)
                            put("variant", latestBuild.buildVariant)
                            put("exitCode", latestBuild.exitCode)
                            put("errorSummary", SecretRedactor.redact(latestBuild.errorSummary.orEmpty()))
                        })
                    }
                }
                val payload = SecretRedactor.redact(root.toString(2))
                app.contentResolver.openOutputStream(destUri)?.use { out ->
                    out.write(payload.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException("Unable to open destination URI.")
                emitMessage("Redacted local diagnostic bundle exported.")
            }.onFailure {
                emitMessage("Diagnostic export failed: ${it.message}")
            }
        }
    }

    fun shareApk(file: File) = ApkDeliveryManager.shareApk(app, file)
    fun installApk(file: File): Boolean = ApkDeliveryManager.installApk(app, file)
    fun copySha256(sha: String) {
        ApkDeliveryManager.copyToClipboard(app, "APK SHA-256", sha)
        emitMessage("SHA-256 copied to clipboard.")
    }

    fun exportApkToUri(apkFile: File, destUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bytes = ApkDeliveryManager.exportApkToSafUri(app, apkFile, destUri)
                emitMessage("Exported APK ($bytes bytes).")
            }.onFailure {
                emitMessage("Export failed: ${it.message}")
            }
        }
    }

    fun openProjectFile(relativePath: String) {
        val scan = _activeScanReport.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val root = File(scan.projectRoot)
                val target = File(root, relativePath)
                require(target.canonicalPath.startsWith(root.canonicalPath + File.separator)) {
                    "Access denied outside project root."
                }
                val content = if (target.length() > 128_000L) {
                    target.readText().take(128_000) + "\n\n... [Truncated at 128 KB]"
                } else {
                    target.readText()
                }
                _selectedFilePreview.value = relativePath to content
            }.onFailure {
                emitMessage("Cannot open file: ${it.message}")
            }
        }
    }

    fun closeProjectFile() {
        _selectedFilePreview.value = null
    }

    fun exportSelectedBuildLogsToUri(destUri: Uri) {
        val buildId = _selectedBuildId.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val logs = repo.getLogsForBuild(buildId)
                val payload = logs.joinToString("\n") { "[${it.logLevel}] ${it.logMessage}" }
                app.contentResolver.openOutputStream(destUri)?.use { out ->
                    out.write(payload.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException("Unable to open destination URI.")
                emitMessage("Exported ${logs.size} redacted log line(s).")
            }.onFailure {
                emitMessage("Log export failed: ${it.message}")
            }
        }
    }

    fun clearDownloadCache() {
        viewModelScope.launch(Dispatchers.IO) {
            var freedBytes = 0L
            val dlCache = File(app.filesDir, "download_cache")
            if (dlCache.exists()) {
                dlCache.walkTopDown().filter { it.isFile }.forEach { freedBytes += it.length() }
                dlCache.deleteRecursively()
            }
            app.cacheDir.listFiles()?.forEach { file ->
                if (file.name.startsWith("import_stage_") || file.name.startsWith("git_") || file.name.startsWith("folder_stage_")) {
                    file.walkTopDown().filter { it.isFile }.forEach { freedBytes += it.length() }
                    file.deleteRecursively()
                }
            }
            refreshDiskCleanupPreview()
            emitMessage("Cleared ${freedBytes / 1024} KB from download & import cache.")
        }
    }

    private fun listProjectRelativeFiles(rootDir: File): List<String> {
        if (!rootDir.isDirectory) return emptyList()
        return rootDir.walkTopDown()
            .onEnter { dir -> dir.name !in setOf(".git", ".gradle", "build", "node_modules") }
            .filter { it.isFile }
            .map { it.relativeTo(rootDir).path }
            .sorted()
            .take(80)
            .toList()
    }

    private fun resolveFileName(uri: Uri): String? {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return uri.lastPathSegment
    }
}
