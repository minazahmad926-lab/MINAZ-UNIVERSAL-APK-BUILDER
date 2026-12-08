package com.example.data.repository

import android.content.Context
import com.example.core.database.ArtifactEntity
import com.example.core.database.BuildEntity
import com.example.core.database.BuildLogEntity
import com.example.core.database.DownloadEntity
import com.example.core.database.MinazDatabase
import com.example.core.database.ProjectEntity
import com.example.core.database.ScanResultEntity
import com.example.core.database.SettingsEntity
import com.example.core.database.ToolchainEntity
import kotlinx.coroutines.flow.Flow
import java.io.File

class MinazRepository(
    private val context: Context,
    private val db: MinazDatabase = MinazDatabase.getInstance(context)
) {
    private val projectDao = db.projectDao()
    private val scanResultDao = db.scanResultDao()
    private val toolchainDao = db.toolchainDao()
    private val downloadDao = db.downloadDao()
    private val buildDao = db.buildDao()
    private val buildLogDao = db.buildLogDao()
    private val artifactDao = db.artifactDao()
    private val settingsDao = db.settingsDao()

    val workspacesDir: File
        get() = File(context.filesDir, "workspaces").apply { mkdirs() }

    val toolchainsDir: File
        get() = File(context.filesDir, "toolchains").apply { mkdirs() }

    val apksDir: File
        get() = File(context.filesDir, "apks").apply { mkdirs() }

    val backupsDir: File
        get() = File(context.filesDir, "backups").apply { mkdirs() }

    fun observeProjects(): Flow<List<ProjectEntity>> = projectDao.observeAllProjects()
    suspend fun getAllProjects(): List<ProjectEntity> = projectDao.getAllProjects()
    fun observeProject(projectId: String): Flow<ProjectEntity?> = projectDao.observeProject(projectId)
    suspend fun getProject(projectId: String): ProjectEntity? = projectDao.getProject(projectId)
    suspend fun upsertProject(project: ProjectEntity) = projectDao.upsertProject(project)
    suspend fun deleteProject(projectId: String) {
        val project = projectDao.getProject(projectId)
        projectDao.deleteProject(projectId)
        if (project != null) {
            val dir = File(project.projectRoot)
            if (dir.exists() && dir.canonicalPath.startsWith(workspacesDir.canonicalPath)) {
                dir.deleteRecursively()
            }
        }
    }

    fun observeLatestScan(projectId: String): Flow<ScanResultEntity?> = scanResultDao.observeLatestForProject(projectId)
    suspend fun getLatestScan(projectId: String): ScanResultEntity? = scanResultDao.getLatestForProject(projectId)
    suspend fun insertScanResult(scan: ScanResultEntity) = scanResultDao.insertScanResult(scan)

    fun observeToolchains(): Flow<List<ToolchainEntity>> = toolchainDao.observeAllToolchains()
    suspend fun getAllToolchains(): List<ToolchainEntity> = toolchainDao.getAllToolchains()
    suspend fun upsertToolchain(toolchain: ToolchainEntity) = toolchainDao.upsertToolchain(toolchain)
    suspend fun deleteToolchain(toolchainId: String) = toolchainDao.deleteToolchain(toolchainId)

    fun observeDownloads(): Flow<List<DownloadEntity>> = downloadDao.observeAllDownloads()
    suspend fun getDownload(downloadId: String): DownloadEntity? = downloadDao.getDownload(downloadId)
    suspend fun getActiveDownloads(): List<DownloadEntity> = downloadDao.getActiveDownloads()
    suspend fun upsertDownload(download: DownloadEntity) = downloadDao.upsertDownload(download)
    suspend fun deleteDownload(downloadId: String) = downloadDao.deleteDownload(downloadId)

    fun observeBuilds(): Flow<List<BuildEntity>> = buildDao.observeAllBuilds()
    fun observeBuildsForProject(projectId: String): Flow<List<BuildEntity>> = buildDao.observeBuildsForProject(projectId)
    fun observeBuild(buildId: String): Flow<BuildEntity?> = buildDao.observeBuild(buildId)
    suspend fun getBuild(buildId: String): BuildEntity? = buildDao.getBuild(buildId)
    suspend fun getLatestSucceededBuild(projectId: String, variant: String): BuildEntity? =
        buildDao.getLatestSucceededBuild(projectId, variant)
    suspend fun upsertBuild(build: BuildEntity) = buildDao.upsertBuild(build)

    suspend fun reconcileInterruptedOperations(): Pair<Int, Int> {
        val now = System.currentTimeMillis()
        val interruptedBuilds = buildDao.getInterruptedBuilds()
        interruptedBuilds.forEach { b ->
            buildDao.upsertBuild(
                b.copy(
                    buildStatus = "FAILED",
                    endTime = b.endTime ?: now,
                    exitCode = b.exitCode ?: -5,
                    errorSummary = b.errorSummary ?: "Interrupted by unexpected app termination or process kill (reconciled on relaunch)."
                )
            )
        }
        val activeDls = downloadDao.getActiveDownloads()
        activeDls.forEach { dl ->
            downloadDao.upsertDownload(
                dl.copy(status = "PAUSED_ON_RELAUNCH", updatedAt = now)
            )
        }
        return interruptedBuilds.size to activeDls.size
    }

    fun observeLogsForBuild(buildId: String): Flow<List<BuildLogEntity>> = buildLogDao.observeLogsForBuild(buildId)
    suspend fun getLogsForBuild(buildId: String): List<BuildLogEntity> = buildLogDao.getLogsForBuild(buildId)
    suspend fun insertLog(log: BuildLogEntity) = buildLogDao.insertLog(log)
    suspend fun insertLogs(logs: List<BuildLogEntity>) = buildLogDao.insertLogs(logs)

    fun observeArtifacts(): Flow<List<ArtifactEntity>> = artifactDao.observeAllArtifacts()
    suspend fun getArtifactsForBuild(buildId: String): List<ArtifactEntity> = artifactDao.getArtifactsForBuild(buildId)
    suspend fun upsertArtifact(artifact: ArtifactEntity) = artifactDao.upsertArtifact(artifact)
    suspend fun deleteArtifact(artifactId: String) = artifactDao.deleteArtifact(artifactId)

    suspend fun deleteArtifactAndFile(artifact: ArtifactEntity) {
        val f = File(artifact.artifactPath)
        if (f.exists() && f.canonicalPath.startsWith(apksDir.canonicalPath)) {
            f.delete()
        }
        artifactDao.deleteArtifact(artifact.artifactId)
    }

    fun observeSettings(): Flow<List<SettingsEntity>> = settingsDao.observeAllSettings()
    suspend fun getSetting(key: String): String? = settingsDao.getValue(key)
    suspend fun setSetting(key: String, value: String) = settingsDao.upsertSetting(
        SettingsEntity(settingKey = key, settingValue = value, updatedAt = System.currentTimeMillis())
    )

    fun createFileBackup(projectId: String, targetFile: File): File {
        val stamp = System.currentTimeMillis()
        val projectBackupDir = File(backupsDir, projectId).apply { mkdirs() }
        val backupFile = File(projectBackupDir, "${targetFile.name}.$stamp.bak")
        targetFile.copyTo(backupFile, overwrite = true)
        return backupFile
    }

    fun createDirectoryBackup(projectId: String, sourceDir: File): File {
        val stamp = System.currentTimeMillis()
        val projectBackupDir = File(backupsDir, "workspace_${projectId}_$stamp")
        if (sourceDir.exists()) {
            sourceDir.copyRecursively(projectBackupDir, overwrite = true)
        } else {
            projectBackupDir.mkdirs()
        }
        return projectBackupDir
    }

    fun restoreBackup(backupFile: File, targetFile: File) {
        if (backupFile.exists()) {
            backupFile.copyTo(targetFile, overwrite = true)
        }
    }

    fun backupDatabaseTo(destination: File): Boolean = MinazDatabase.backupDatabase(context, destination)
}
