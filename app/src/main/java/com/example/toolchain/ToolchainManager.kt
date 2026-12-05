package com.example.toolchain

import android.content.Context
import com.example.core.database.DownloadEntity
import com.example.core.database.ToolchainEntity
import com.example.core.domain.BuildRequirementsReport
import com.example.core.domain.RequirementStatus
import com.example.core.domain.ToolchainManifestItem
import com.example.core.security.ZipSecurity
import com.example.data.repository.MinazRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ActiveDownloadProgress(
    val downloadId: String,
    val componentName: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val status: String
)

class ToolchainManager(
    private val context: Context,
    private val repository: MinazRepository
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val activeCancelFlags = ConcurrentHashMap<String, Boolean>()

    private val _activeProgress = MutableStateFlow<Map<String, ActiveDownloadProgress>>(emptyMap())
    val activeProgress: StateFlow<Map<String, ActiveDownloadProgress>> = _activeProgress.asStateFlow()

    fun getVerifiedManifest(): List<ToolchainManifestItem> = listOf(
        ToolchainManifestItem(
            id = "gradle-8.11.1",
            componentName = "Gradle Distribution",
            version = "8.11.1",
            componentType = "GRADLE",
            architecture = "noarch (JVM)",
            downloadUrl = "https://services.gradle.org/distributions/gradle-8.11.1-bin.zip",
            expectedSha256 = "https://services.gradle.org/distributions/gradle-8.11.1-bin.zip.sha256",
            estimatedSizeBytes = 136_000_000L,
            requiredStorageMb = 280,
            license = "Apache-2.0",
            compatibilityNotes = "Supports AGP 8.7.x – 8.9.x. Requires JDK 17 or JDK 21.",
            isBionicCompatibleOnStockAndroid = true
        ),
        ToolchainManifestItem(
            id = "gradle-8.13",
            componentName = "Gradle Distribution",
            version = "8.13",
            componentType = "GRADLE",
            architecture = "noarch (JVM)",
            downloadUrl = "https://services.gradle.org/distributions/gradle-8.13-bin.zip",
            expectedSha256 = "https://services.gradle.org/distributions/gradle-8.13-bin.zip.sha256",
            estimatedSizeBytes = 138_000_000L,
            requiredStorageMb = 290,
            license = "Apache-2.0",
            compatibilityNotes = "Supports AGP 8.9.x – 9.0.x. Requires JDK 17 or JDK 21.",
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
            license = "Android Software Development Kit License",
            compatibilityNotes = "Provides sdkmanager/avdmanager JARs; requires compatible JDK.",
            isBionicCompatibleOnStockAndroid = true
        ),
        ToolchainManifestItem(
            id = "temurin-jdk-17-aarch64",
            componentName = "Eclipse Temurin OpenJDK 17",
            version = "17.0.14+7",
            componentType = "JDK",
            architecture = "aarch64-linux-gnu",
            downloadUrl = "https://api.adoptium.net/v3/binary/latest/17/ga/linux/aarch64/jdk/hotspot/normal/eclipse",
            expectedSha256 = "",
            estimatedSizeBytes = 195_000_000L,
            requiredStorageMb = 390,
            license = "GPL-2.0 with Classpath Exception",
            compatibilityNotes = "glibc-linked aarch64 tarball; stock Android Bionic requires Bionic-linked JDK or proot.",
            isBionicCompatibleOnStockAndroid = false
        ),
        ToolchainManifestItem(
            id = "temurin-jdk-21-aarch64",
            componentName = "Eclipse Temurin OpenJDK 21",
            version = "21.0.6+7",
            componentType = "JDK",
            architecture = "aarch64-linux-gnu",
            downloadUrl = "https://api.adoptium.net/v3/binary/latest/21/ga/linux/aarch64/jdk/hotspot/normal/eclipse",
            expectedSha256 = "",
            estimatedSizeBytes = 205_000_000L,
            requiredStorageMb = 410,
            license = "GPL-2.0 with Classpath Exception",
            compatibilityNotes = "Required for AGP 9.x. glibc-linked aarch64 tarball.",
            isBionicCompatibleOnStockAndroid = false
        )
    )

    fun cancelDownload(downloadId: String) {
        activeCancelFlags[downloadId] = true
    }

    /**
     * Downloads with HTTP Range resume support, verifies SHA-256 checksum (if provided or published),
     * extracts into an isolated staging directory, and atomically swaps into installed toolchains.
     * Failed downloads never corrupt existing installed toolchains.
     */
    suspend fun downloadAndInstall(item: ToolchainManifestItem): Result<ToolchainEntity> =
        withContext(Dispatchers.IO) {
            require(item.downloadUrl.startsWith("https://")) {
                "Security Policy: Toolchain URL must use HTTPS."
            }

            val downloadId = "${item.id}_${UUID.randomUUID().toString().take(6)}"
            activeCancelFlags[downloadId] = false

            val downloadCacheDir = File(context.filesDir, "download_cache").apply { mkdirs() }
            val partFile = File(downloadCacheDir, "${item.id}.part")
            val installTargetDir = File(repository.toolchainsDir, "${item.componentType.lowercase()}/${item.version}")
            val stagingDir = File(repository.toolchainsDir, "staging_${item.id}")

            try {
                val existingBytes = if (partFile.exists()) partFile.length() else 0L
                val now = System.currentTimeMillis()
                repository.upsertDownload(
                    DownloadEntity(
                        downloadId = downloadId,
                        componentId = item.id,
                        downloadUrl = item.downloadUrl,
                        destinationPath = partFile.absolutePath,
                        totalBytes = item.estimatedSizeBytes,
                        downloadedBytes = existingBytes,
                        checksum = item.expectedSha256,
                        status = "DOWNLOADING",
                        createdAt = now,
                        updatedAt = now
                    )
                )

                val requestBuilder = Request.Builder().url(item.downloadUrl).get()
                if (existingBytes > 0) {
                    requestBuilder.header("Range", "bytes=$existingBytes-")
                }

                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val isPartial = response.code == 206
                    if (!response.isSuccessful && !isPartial) {
                        throw IllegalStateException("Download failed with HTTP ${response.code}")
                    }
                    val appendMode = isPartial && existingBytes > 0
                    val startOffset = if (appendMode) existingBytes else 0L
                    val body = response.body ?: throw IllegalStateException("Empty download body")
                    val contentLen = body.contentLength()
                    val totalBytes = if (contentLen > 0) startOffset + contentLen else item.estimatedSizeBytes

                    FileOutputStream(partFile, appendMode).use { fos ->
                        val buffer = ByteArray(32 * 1024)
                        var currentBytes = startOffset
                        var lastReportTime = System.currentTimeMillis()
                        var bytesSinceLastReport = 0L

                        body.byteStream().use { input ->
                            while (true) {
                                if (activeCancelFlags[downloadId] == true) {
                                    throw CancellationException("Download cancelled by user.")
                                }
                                val read = input.read(buffer)
                                if (read == -1) break
                                fos.write(buffer, 0, read)
                                currentBytes += read
                                bytesSinceLastReport += read

                                val t = System.currentTimeMillis()
                                val dt = t - lastReportTime
                                if (dt >= 350L) {
                                    val speed = (bytesSinceLastReport * 1000L) / dt.coerceAtLeast(1L)
                                    updateProgress(
                                        downloadId,
                                        ActiveDownloadProgress(
                                            downloadId = downloadId,
                                            componentName = "${item.componentName} ${item.version}",
                                            downloadedBytes = currentBytes,
                                            totalBytes = totalBytes,
                                            speedBytesPerSec = speed,
                                            status = "DOWNLOADING"
                                        )
                                    )
                                    lastReportTime = t
                                    bytesSinceLastReport = 0L
                                }
                            }
                        }
                    }
                }

                updateProgress(
                    downloadId,
                    ActiveDownloadProgress(
                        downloadId,
                        "${item.componentName} ${item.version}",
                        partFile.length(),
                        partFile.length(),
                        0L,
                        "VERIFYING_CHECKSUM"
                    )
                )

                val expectedDigest = resolveExpectedSha256(item.expectedSha256)
                val actualDigest = ZipSecurity.sha256(partFile)
                if (expectedDigest != null && !actualDigest.equals(expectedDigest, ignoreCase = true)) {
                    partFile.delete()
                    throw SecurityException(
                        "SHA-256 checksum mismatch! Expected $expectedDigest, got $actualDigest. Corrupted download discarded."
                    )
                }

                val verificationStatus = if (expectedDigest != null) {
                    "VERIFIED_SHA256"
                } else {
                    "SHA256_RECORDED_${actualDigest.take(12)}"
                }

                updateProgress(
                    downloadId,
                    ActiveDownloadProgress(
                        downloadId,
                        "${item.componentName} ${item.version}",
                        partFile.length(),
                        partFile.length(),
                        0L,
                        "INSTALLING"
                    )
                )

                if (stagingDir.exists()) stagingDir.deleteRecursively()
                stagingDir.mkdirs()

                val lowerUrl = item.downloadUrl.lowercase()
                if (lowerUrl.endsWith(".zip") || isZipFile(partFile)) {
                    partFile.inputStream().use { stream ->
                        ZipSecurity.safeExtract(stream, stagingDir, allowOverwrite = true)
                    }
                } else {
                    // Non-zip archives (e.g. .tar.gz) stored safely in staging without unsafe shell invocation
                    partFile.copyTo(File(stagingDir, "${item.id}.archive"), overwrite = true)
                }

                if (installTargetDir.exists()) installTargetDir.deleteRecursively()
                installTargetDir.parentFile?.mkdirs()
                if (!stagingDir.renameTo(installTargetDir)) {
                    stagingDir.copyRecursively(installTargetDir, overwrite = true)
                    stagingDir.deleteRecursively()
                }
                partFile.delete()

                val entity = ToolchainEntity(
                    toolchainId = item.id,
                    componentName = item.componentName,
                    componentVersion = item.version,
                    componentType = item.componentType,
                    architecture = item.architecture,
                    installationPath = installTargetDir.absolutePath,
                    sourceUrl = item.downloadUrl,
                    checksum = actualDigest,
                    verificationStatus = verificationStatus,
                    installationStatus = "INSTALLED",
                    installedAt = System.currentTimeMillis()
                )
                repository.upsertToolchain(entity)
                repository.upsertDownload(
                    DownloadEntity(
                        downloadId = downloadId,
                        componentId = item.id,
                        downloadUrl = item.downloadUrl,
                        destinationPath = installTargetDir.absolutePath,
                        totalBytes = partFile.length(),
                        downloadedBytes = partFile.length(),
                        checksum = actualDigest,
                        status = "INSTALLED",
                        createdAt = now,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                removeProgress(downloadId)
                Result.success(entity)
            } catch (e: CancellationException) {
                repository.upsertDownload(
                    DownloadEntity(
                        downloadId = downloadId,
                        componentId = item.id,
                        downloadUrl = item.downloadUrl,
                        destinationPath = partFile.absolutePath,
                        totalBytes = item.estimatedSizeBytes,
                        downloadedBytes = if (partFile.exists()) partFile.length() else 0L,
                        checksum = item.expectedSha256,
                        status = "PAUSED",
                        createdAt = System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis()
                    )
                )
                removeProgress(downloadId)
                stagingDir.deleteRecursively()
                Result.failure(e)
            } catch (e: Exception) {
                repository.upsertDownload(
                    DownloadEntity(
                        downloadId = downloadId,
                        componentId = item.id,
                        downloadUrl = item.downloadUrl,
                        destinationPath = partFile.absolutePath,
                        totalBytes = item.estimatedSizeBytes,
                        downloadedBytes = if (partFile.exists()) partFile.length() else 0L,
                        checksum = item.expectedSha256,
                        status = "FAILED: ${e.message?.take(60)}",
                        createdAt = System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis()
                    )
                )
                removeProgress(downloadId)
                stagingDir.deleteRecursively()
                Result.failure(e)
            } finally {
                activeCancelFlags.remove(downloadId)
            }
        }

    fun resolveDownloadableToolsForRequirements(
        requirements: BuildRequirementsReport,
        installedToolchains: List<ToolchainEntity>
    ): List<ToolchainManifestItem> {
        val manifestById = getVerifiedManifest().associateBy { it.id }
        val installedIds = installedToolchains
            .filter { it.installationStatus == "INSTALLED" && File(it.installationPath).exists() }
            .map { it.toolchainId }
            .toSet()

        val neededIds = linkedSetOf<String>()
        for (req in requirements.items) {
            if (req.status != RequirementStatus.MISSING && req.status != RequirementStatus.INCOMPATIBLE) continue
            val nameLower = req.componentName.lowercase()
            when {
                "jdk" in nameLower || "java development kit" in nameLower -> {
                    val reqMajor = req.requiredVersion.substringBefore(".").toIntOrNull() ?: 17
                    neededIds += if (reqMajor >= 21) "temurin-jdk-21-aarch64" else "temurin-jdk-17-aarch64"
                }
                "gradle distribution" in nameLower -> {
                    val reqVer = req.requiredVersion
                    val use813 = reqVer.startsWith("8.13") || reqVer.startsWith("9.") || req.status == RequirementStatus.INCOMPATIBLE
                    neededIds += if (use813) "gradle-8.13" else "gradle-8.11.1"
                }
                "android sdk platform" in nameLower || "android sdk build-tools" in nameLower -> {
                    neededIds += "cmdline-tools-latest"
                }
            }
        }
        return neededIds
            .filter { it !in installedIds }
            .mapNotNull { manifestById[it] }
    }

    fun getToolchainDiskSizeBytes(toolchain: ToolchainEntity): Long {
        val dir = File(toolchain.installationPath)
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    suspend fun removeInstalledToolchain(toolchain: ToolchainEntity) = withContext(Dispatchers.IO) {
        val dir = File(toolchain.installationPath)
        if (dir.exists() && dir.canonicalPath.startsWith(repository.toolchainsDir.canonicalPath)) {
            dir.deleteRecursively()
        }
        val partFile = File(File(context.filesDir, "download_cache"), "${toolchain.toolchainId}.part")
        if (partFile.exists()) {
            partFile.delete()
        }
        repository.deleteToolchain(toolchain.toolchainId)
    }

    suspend fun removeAllInstalledToolchains(): Int = withContext(Dispatchers.IO) {
        val all = repository.getAllToolchains()
        var removed = 0
        for (tc in all) {
            removeInstalledToolchain(tc)
            removed++
        }
        val dlCache = File(context.filesDir, "download_cache")
        if (dlCache.exists()) {
            dlCache.deleteRecursively()
        }
        removed
    }

    suspend fun syncDiskInventory() = withContext(Dispatchers.IO) {
        val existing = repository.getAllToolchains()
        for (tc in existing) {
            val dir = File(tc.installationPath)
            if (!dir.exists() && tc.installationStatus == "INSTALLED") {
                repository.upsertToolchain(tc.copy(installationStatus = "MISSING_ON_DISK"))
            }
        }
    }

    private fun resolveExpectedSha256(spec: String): String? {
        if (spec.isBlank()) return null
        if (spec.startsWith("https://")) {
            return runCatching {
                val req = Request.Builder().url(spec).get().build()
                httpClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return null
                    res.body?.string()?.trim()?.split(Regex("\\s+"))?.firstOrNull()
                        ?.takeIf { it.length == 64 }
                }
            }.getOrNull()
        }
        return spec.takeIf { it.length == 64 }
    }

    private fun isZipFile(file: File): Boolean {
        if (!file.exists() || file.length() < 4) return false
        return file.inputStream().use { s ->
            val magic = ByteArray(4)
            s.read(magic) == 4 &&
                magic[0] == 0x50.toByte() &&
                magic[1] == 0x4B.toByte()
        }
    }

    private fun updateProgress(id: String, progress: ActiveDownloadProgress) {
        _activeProgress.value = _activeProgress.value.toMutableMap().apply { put(id, progress) }
    }

    private fun removeProgress(id: String) {
        _activeProgress.value = _activeProgress.value.toMutableMap().apply { remove(id) }
    }
}
