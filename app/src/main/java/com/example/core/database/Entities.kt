package com.example.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "projects",
    indices = [Index(value = ["projectRoot"], unique = true)]
)
data class ProjectEntity(
    @PrimaryKey val projectId: String,
    val projectName: String,
    val projectRoot: String,
    val projectType: String,
    val buildSystem: String,
    val lastScannedAt: Long?,
    val lastBuiltAt: Long?,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "scan_results",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["projectId"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["projectId"])]
)
data class ScanResultEntity(
    @PrimaryKey val scanId: String,
    val projectId: String,
    val scanStatus: String,
    val detectedModules: String,
    val detectedBuildSystem: String,
    val detectedToolchains: String,
    val scanWarnings: String,
    val scanErrors: String,
    val createdAt: Long
)

@Entity(
    tableName = "toolchains",
    indices = [Index(value = ["componentName", "componentVersion"], unique = true)]
)
data class ToolchainEntity(
    @PrimaryKey val toolchainId: String,
    val componentName: String,
    val componentVersion: String,
    val componentType: String,
    val architecture: String,
    val installationPath: String,
    val sourceUrl: String,
    val checksum: String,
    val verificationStatus: String,
    val installationStatus: String,
    val installedAt: Long?
)

@Entity(
    tableName = "downloads",
    indices = [Index(value = ["componentId"])]
)
data class DownloadEntity(
    @PrimaryKey val downloadId: String,
    val componentId: String,
    val downloadUrl: String,
    val destinationPath: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val checksum: String,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "builds",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["projectId"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["projectId"]), Index(value = ["startTime"])]
)
data class BuildEntity(
    @PrimaryKey val buildId: String,
    val projectId: String,
    val buildAdapter: String,
    val buildVariant: String,
    val buildType: String,
    val buildStatus: String,
    val buildPlan: String,
    val startTime: Long,
    val endTime: Long?,
    val exitCode: Int?,
    val errorSummary: String?
)

@Entity(
    tableName = "build_logs",
    foreignKeys = [
        ForeignKey(
            entity = BuildEntity::class,
            parentColumns = ["buildId"],
            childColumns = ["buildId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["buildId"])]
)
data class BuildLogEntity(
    @PrimaryKey(autoGenerate = true) val logId: Long = 0,
    val buildId: String,
    val logLevel: String,
    val logMessage: String,
    val timestamp: Long
)

@Entity(
    tableName = "artifacts",
    foreignKeys = [
        ForeignKey(
            entity = BuildEntity::class,
            parentColumns = ["buildId"],
            childColumns = ["buildId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["buildId"])]
)
data class ArtifactEntity(
    @PrimaryKey val artifactId: String,
    val buildId: String,
    val artifactName: String,
    val artifactPath: String,
    val artifactType: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val artifactSize: Long,
    val sha256: String,
    val signatureStatus: String,
    val createdAt: Long
)

@Entity(tableName = "settings")
data class SettingsEntity(
    @PrimaryKey val settingKey: String,
    val settingValue: String,
    val updatedAt: Long
)
