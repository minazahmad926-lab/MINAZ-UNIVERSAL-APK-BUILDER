package com.example.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAllProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE projectId = :projectId")
    fun observeProject(projectId: String): Flow<ProjectEntity?>

    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    suspend fun getAllProjects(): List<ProjectEntity>

    @Query("SELECT * FROM projects WHERE projectId = :projectId")
    suspend fun getProject(projectId: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProject(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE projectId = :projectId")
    suspend fun deleteProject(projectId: String)
}

@Dao
interface ScanResultDao {
    @Query("SELECT * FROM scan_results WHERE projectId = :projectId ORDER BY createdAt DESC LIMIT 1")
    fun observeLatestForProject(projectId: String): Flow<ScanResultEntity?>

    @Query("SELECT * FROM scan_results WHERE projectId = :projectId ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestForProject(projectId: String): ScanResultEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertScanResult(result: ScanResultEntity)
}

@Dao
interface ToolchainDao {
    @Query("SELECT * FROM toolchains ORDER BY componentName ASC, componentVersion DESC")
    fun observeAllToolchains(): Flow<List<ToolchainEntity>>

    @Query("SELECT * FROM toolchains")
    suspend fun getAllToolchains(): List<ToolchainEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertToolchain(toolchain: ToolchainEntity)

    @Query("DELETE FROM toolchains WHERE toolchainId = :toolchainId")
    suspend fun deleteToolchain(toolchainId: String)
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY updatedAt DESC")
    fun observeAllDownloads(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE downloadId = :downloadId")
    suspend fun getDownload(downloadId: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE status = 'DOWNLOADING'")
    suspend fun getActiveDownloads(): List<DownloadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDownload(download: DownloadEntity)

    @Query("DELETE FROM downloads WHERE downloadId = :downloadId")
    suspend fun deleteDownload(downloadId: String)
}

@Dao
interface BuildDao {
    @Query("SELECT * FROM builds ORDER BY startTime DESC")
    fun observeAllBuilds(): Flow<List<BuildEntity>>

    @Query("SELECT * FROM builds WHERE projectId = :projectId ORDER BY startTime DESC")
    fun observeBuildsForProject(projectId: String): Flow<List<BuildEntity>>

    @Query("SELECT * FROM builds WHERE buildId = :buildId")
    fun observeBuild(buildId: String): Flow<BuildEntity?>

    @Query("SELECT * FROM builds WHERE buildId = :buildId")
    suspend fun getBuild(buildId: String): BuildEntity?

    @Query("SELECT * FROM builds WHERE projectId = :projectId AND buildVariant = :variant AND buildStatus = 'SUCCEEDED' AND endTime IS NOT NULL ORDER BY endTime DESC LIMIT 1")
    suspend fun getLatestSucceededBuild(projectId: String, variant: String): BuildEntity?

    @Query("SELECT * FROM builds WHERE buildStatus IN ('CREATED', 'VALIDATING', 'READY', 'BUILDING', 'VALIDATING_ARTIFACT', 'CANCELLING')")
    suspend fun getInterruptedBuilds(): List<BuildEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBuild(build: BuildEntity)
}

@Dao
interface BuildLogDao {
    @Query("SELECT * FROM build_logs WHERE buildId = :buildId ORDER BY logId ASC")
    fun observeLogsForBuild(buildId: String): Flow<List<BuildLogEntity>>

    @Query("SELECT * FROM build_logs WHERE buildId = :buildId ORDER BY logId ASC")
    suspend fun getLogsForBuild(buildId: String): List<BuildLogEntity>

    @Insert
    suspend fun insertLog(log: BuildLogEntity)

    @Insert
    suspend fun insertLogs(logs: List<BuildLogEntity>)
}

@Dao
interface ArtifactDao {
    @Query("SELECT * FROM artifacts ORDER BY createdAt DESC")
    fun observeAllArtifacts(): Flow<List<ArtifactEntity>>

    @Query("SELECT * FROM artifacts WHERE buildId = :buildId")
    suspend fun getArtifactsForBuild(buildId: String): List<ArtifactEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertArtifact(artifact: ArtifactEntity)

    @Query("DELETE FROM artifacts WHERE artifactId = :artifactId")
    suspend fun deleteArtifact(artifactId: String)
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM settings")
    fun observeAllSettings(): Flow<List<SettingsEntity>>

    @Query("SELECT settingValue FROM settings WHERE settingKey = :key")
    suspend fun getValue(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSetting(setting: SettingsEntity)
}
