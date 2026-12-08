package com.example.toolchain

import android.content.Context
import android.net.Uri
import android.os.Build
import com.example.core.database.DownloadEntity
import com.example.core.database.ToolchainEntity
import com.example.core.domain.BuildRequirementsReport
import com.example.core.domain.RequirementStatus
import com.example.core.domain.ToolchainManifestItem
import com.example.core.security.ElfInspector
import com.example.core.security.ElfLibcType
import com.example.core.security.TarSecurity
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
import org.json.JSONArray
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

data class ResolvedRemotePackage(
    val downloadUrl: String,
    val sha256Hex: String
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
        ToolchainCompatibilityResolver.createVerifiedGradleItem("8.9"),
        ToolchainCompatibilityResolver.createVerifiedGradleItem("8.10.2"),
        ToolchainCompatibilityResolver.createVerifiedGradleItem("8.11.1"),
        ToolchainCompatibilityResolver.createVerifiedGradleItem("8.13"),
        ToolchainCompatibilityResolver.createVerifiedGradleItem("9.0.0"),
        ToolchainCompatibilityResolver.createVerifiedGradleItem("9.3.1"),
        ToolchainCompatibilityResolver.sealManifestItem(
            ToolchainManifestItem(
                id = "cmdline-tools-latest",
                componentName = "Android SDK Command-line Tools",
                version = "13114758",
                componentType = "CMDLINE_TOOLS",
                architecture = "linux-noarch-jvm",
                downloadUrl = "https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip",
                expectedSha256 = "google-repo:https://dl.google.com/android/repository/repository2-3.xml|commandlinetools-linux-11076708_latest.zip",
                estimatedSizeBytes = 152_000_000L,
                requiredStorageMb = 320,
                license = "Android Software Development Kit License",
                compatibilityNotes = "Provides sdkmanager/avdmanager JARs; requires compatible JDK.",
                isBionicCompatibleOnStockAndroid = true
            )
        ),
        ToolchainCompatibilityResolver.sealManifestItem(
            ToolchainManifestItem(
                id = "temurin-jdk-17-aarch64",
                componentName = "Eclipse Temurin OpenJDK 17",
                version = "17.0.14+7",
                componentType = "JDK",
                architecture = "aarch64-linux-gnu",
                downloadUrl = "https://api.adoptium.net/v3/binary/latest/17/ga/linux/aarch64/jdk/hotspot/normal/eclipse",
                expectedSha256 = "adoptium:https://api.adoptium.net/v3/assets/latest/17/ga?architecture=aarch64&image_type=jdk&os=linux&vendor=eclipse",
                estimatedSizeBytes = 195_000_000L,
                requiredStorageMb = 390,
                license = "GPL-2.0 with Classpath Exception",
                compatibilityNotes = "glibc-linked aarch64 tarball (.tar.gz); requires proot sysroot on stock Android Bionic unless replaced with a Bionic JDK.",
                isBionicCompatibleOnStockAndroid = false
            )
        ),
        ToolchainCompatibilityResolver.sealManifestItem(
            ToolchainManifestItem(
                id = "temurin-jdk-21-aarch64",
                componentName = "Eclipse Temurin OpenJDK 21",
                version = "21.0.6+7",
                componentType = "JDK",
                architecture = "aarch64-linux-gnu",
                downloadUrl = "https://api.adoptium.net/v3/binary/latest/21/ga/linux/aarch64/jdk/hotspot/normal/eclipse",
                expectedSha256 = "adoptium:https://api.adoptium.net/v3/assets/latest/21/ga?architecture=aarch64&image_type=jdk&os=linux&vendor=eclipse",
                estimatedSizeBytes = 205_000_000L,
                requiredStorageMb = 410,
                license = "GPL-2.0 with Classpath Exception",
                compatibilityNotes = "Required for AGP 9.x. glibc-linked aarch64 tarball (.tar.gz); requires proot on stock Android Bionic.",
                isBionicCompatibleOnStockAndroid = false
            )
        )
    )

    fun cancelDownload(downloadId: String) {
        activeCancelFlags[downloadId] = true
    }

    /**
     * Downloads with HTTPS + Range resume, verifies manifest seal & fail-closed SHA-256 digest,
     * extracts ZIP or POSIX .tar.gz archives into staging, validates ELF/binary layout, and
     * performs atomic swap with automatic rollback of any pre-existing installation on failure.
     */
    suspend fun downloadAndInstall(item: ToolchainManifestItem): Result<ToolchainEntity> =
        withContext(Dispatchers.IO) {
            if (!ToolchainCompatibilityResolver.verifyManifestSeal(item)) {
                return@withContext Result.failure(
                    SecurityException("Toolchain manifest integrity seal failed for ${item.id}.")
                )
            }
            require(item.downloadUrl.startsWith("https://")) {
                "Security Policy: Toolchain URL must use HTTPS."
            }

            val downloadId = "${item.id}_${UUID.randomUUID().toString().take(6)}"
            activeCancelFlags[downloadId] = false

            val downloadCacheDir = File(context.filesDir, "download_cache").apply { mkdirs() }
            val partFile = File(downloadCacheDir, "${item.id}.part")
            val installTargetDir = File(repository.toolchainsDir, "${item.componentType.lowercase()}/${item.version}")
            val stagingDir = File(repository.toolchainsDir, "staging_${item.id}_${System.currentTimeMillis()}")
            val rollbackDir = File(repository.toolchainsDir, "${item.componentType.lowercase()}/${item.version}.rollback_${System.currentTimeMillis()}")

            try {
                updateProgress(
                    downloadId,
                    ActiveDownloadProgress(downloadId, "${item.componentName} ${item.version}", 0L, item.estimatedSizeBytes, 0L, "RESOLVING_CHECKSUM")
                )

                // Fail-closed: resolve verified SHA-256 digest & exact download URL before trusting archive
                val resolvedPkg = resolveVerifiedPackageSpec(item)
                    ?: throw SecurityException(
                        "Fail-closed checksum policy: could not verify an authoritative SHA-256 checksum for ${item.componentName} ${item.version}."
                    )

                val existingBytes = if (partFile.exists()) partFile.length() else 0L
                val now = System.currentTimeMillis()
                repository.upsertDownload(
                    DownloadEntity(
                        downloadId = downloadId,
                        componentId = item.id,
                        downloadUrl = resolvedPkg.downloadUrl,
                        destinationPath = partFile.absolutePath,
                        totalBytes = item.estimatedSizeBytes,
                        downloadedBytes = existingBytes,
                        checksum = resolvedPkg.sha256Hex,
                        status = "DOWNLOADING",
                        createdAt = now,
                        updatedAt = now
                    )
                )

                val requestBuilder = Request.Builder().url(resolvedPkg.downloadUrl).get()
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

                val downloadedLength = partFile.length()
                updateProgress(
                    downloadId,
                    ActiveDownloadProgress(
                        downloadId,
                        "${item.componentName} ${item.version}",
                        downloadedLength,
                        downloadedLength,
                        0L,
                        "VERIFYING_SHA256"
                    )
                )

                val actualDigest = ZipSecurity.sha256(partFile)
                if (!actualDigest.equals(resolvedPkg.sha256Hex, ignoreCase = true)) {
                    partFile.delete()
                    throw SecurityException(
                        "Fail-closed SHA-256 mismatch! Expected ${resolvedPkg.sha256Hex}, got $actualDigest. Corrupted download purged."
                    )
                }

                updateProgress(
                    downloadId,
                    ActiveDownloadProgress(
                        downloadId,
                        "${item.componentName} ${item.version}",
                        downloadedLength,
                        downloadedLength,
                        0L,
                        "EXTRACTING"
                    )
                )

                if (stagingDir.exists()) stagingDir.deleteRecursively()
                stagingDir.mkdirs()

                extractArchiveSafely(
                    archiveFile = partFile,
                    stagingDir = stagingDir,
                    isCancelled = { activeCancelFlags[downloadId] == true }
                )

                val validationSummary = validateExtractedToolchain(item.componentType, stagingDir)
                val verificationStatus = buildString {
                    append("VERIFIED_SHA256")
                    if (validationSummary != null) append("|$validationSummary")
                }

                val entity = installWithRollback(
                    item = item,
                    stagingDir = stagingDir,
                    installTargetDir = installTargetDir,
                    rollbackDir = rollbackDir,
                    sourceUrl = resolvedPkg.downloadUrl,
                    sha256 = actualDigest,
                    verificationStatus = verificationStatus
                )

                partFile.delete()
                repository.upsertDownload(
                    DownloadEntity(
                        downloadId = downloadId,
                        componentId = item.id,
                        downloadUrl = resolvedPkg.downloadUrl,
                        destinationPath = installTargetDir.absolutePath,
                        totalBytes = downloadedLength,
                        downloadedBytes = downloadedLength,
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

    /**
     * Imports and validates a local user-supplied toolchain archive (.zip or .tar.gz) such as
     * an ARM64 Bionic OpenJDK build via SAF, computing SHA-256 and inspecting ELF PT_INTERP.
     */
    suspend fun importLocalToolchainArchive(
        uri: Uri,
        displayName: String,
        componentType: String,
        versionLabel: String
    ): Result<ToolchainEntity> = withContext(Dispatchers.IO) {
        val cleanVersion = versionLabel.replace(Regex("[^A-Za-z0-9._+-]"), "_").ifBlank { "custom" }
        val itemId = "local_${componentType.lowercase()}_$cleanVersion"
        val stagingArchive = File(context.cacheDir, "$itemId.archive")
        val stagingDir = File(repository.toolchainsDir, "staging_${itemId}_${System.currentTimeMillis()}")
        val installTargetDir = File(repository.toolchainsDir, "${componentType.lowercase()}/$cleanVersion")
        val rollbackDir = File(repository.toolchainsDir, "${componentType.lowercase()}/${cleanVersion}.rollback_${System.currentTimeMillis()}")

        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(stagingArchive).use { out ->
                    input.copyTo(out)
                }
            } ?: throw IllegalStateException("Unable to read selected toolchain archive.")

            val sha256 = ZipSecurity.sha256(stagingArchive)
            stagingDir.mkdirs()
            extractArchiveSafely(stagingArchive, stagingDir) { false }

            val summary = validateExtractedToolchain(componentType, stagingDir)
            val syntheticItem = ToolchainManifestItem(
                id = itemId,
                componentName = "Local $componentType ($displayName)",
                version = cleanVersion,
                componentType = componentType,
                architecture = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a",
                downloadUrl = "local://saf/$displayName",
                expectedSha256 = sha256,
                estimatedSizeBytes = stagingArchive.length(),
                requiredStorageMb = ((stagingArchive.length() * 2L) / (1024L * 1024L)).toInt().coerceAtLeast(10),
                license = "User-Supplied",
                compatibilityNotes = summary ?: "Local imported toolchain",
                isBionicCompatibleOnStockAndroid = summary?.contains("BIONIC", ignoreCase = true) == true
            )

            val entity = installWithRollback(
                item = syntheticItem,
                stagingDir = stagingDir,
                installTargetDir = installTargetDir,
                rollbackDir = rollbackDir,
                sourceUrl = syntheticItem.downloadUrl,
                sha256 = sha256,
                verificationStatus = "LOCAL_SHA256|$summary"
            )
            Result.success(entity)
        } catch (e: Exception) {
            stagingDir.deleteRecursively()
            Result.failure(e)
        } finally {
            stagingArchive.delete()
        }
    }

    /**
     * Extracts either ZIP or GZIP TAR archive into [stagingDir], ensuring all binaries are safe
     * and preserving executable bits.
     */
    fun extractArchiveSafely(
        archiveFile: File,
        stagingDir: File,
        isCancelled: () -> Boolean = { false }
    ) {
        when {
            isZipFile(archiveFile) -> {
                archiveFile.inputStream().use { stream ->
                    ZipSecurity.safeExtract(
                        inputStream = stream,
                        destDir = stagingDir,
                        allowOverwrite = true,
                        isCancelled = isCancelled
                    )
                }
            }
            isGzipFile(archiveFile) -> {
                TarSecurity.safeExtractTarGz(
                    tarGzFile = archiveFile,
                    destDir = stagingDir,
                    isCancelled = isCancelled
                )
            }
            else -> {
                throw SecurityException(
                    "Unsupported archive format for ${archiveFile.name}; expected verified ZIP or GZIP TAR (.tar.gz)."
                )
            }
        }
    }

    /**
     * Validates the expected directory layout of an extracted toolchain and inspects ELF headers for JDKs.
     */
    fun validateExtractedToolchain(componentType: String, rootDir: File): String? {
        return when (componentType.uppercase()) {
            "JDK" -> {
                val javaBin = findBinaryInExtractedDir(rootDir, "bin/java")
                    ?: throw IllegalStateException("Extracted JDK archive does not contain bin/java.")
                javaBin.setExecutable(true, false)
                findBinaryInExtractedDir(rootDir, "bin/javac")?.setExecutable(true, false)
                val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
                val elf = ElfInspector.inspectBinary(javaBin, primaryAbi)
                if (!elf.isElf) {
                    throw IllegalStateException("JDK bin/java is not a valid ELF executable: ${elf.summary}")
                }
                val libcTag = when (elf.libcType) {
                    ElfLibcType.BIONIC -> "BIONIC_${elf.architecture}"
                    ElfLibcType.GLIBC -> "GLIBC_${elf.architecture}_NEEDS_PROOT"
                    ElfLibcType.MUSL -> "MUSL_${elf.architecture}"
                    else -> "ELF_${elf.architecture}"
                }
                libcTag
            }
            "GRADLE" -> {
                val gradleBin = findBinaryInExtractedDir(rootDir, "bin/gradle")
                    ?: throw IllegalStateException("Extracted Gradle archive does not contain bin/gradle.")
                gradleBin.setExecutable(true, false)
                "GRADLE_BIN_OK"
            }
            "CMDLINE_TOOLS" -> {
                val sdkMgr = findBinaryInExtractedDir(rootDir, "bin/sdkmanager")
                    ?: findBinaryInExtractedDir(rootDir, "cmdline-tools/bin/sdkmanager")
                    ?: throw IllegalStateException("Extracted SDK cmdline-tools archive missing bin/sdkmanager.")
                sdkMgr.setExecutable(true, false)
                "SDKMANAGER_OK"
            }
            else -> null
        }
    }

    /**
     * Performs safe transactional swap (F-05):
     * 1. Moves existing installation to [rollbackDir]
     * 2. Moves [stagingDir] -> [installTargetDir]
     * 3. Persists Room record
     * 4. Only deletes [rollbackDir] after DB commit; restores [rollbackDir] on ANY failure.
     */
    suspend fun installWithRollback(
        item: ToolchainManifestItem,
        stagingDir: File,
        installTargetDir: File,
        rollbackDir: File,
        sourceUrl: String,
        sha256: String,
        verificationStatus: String
    ): ToolchainEntity {
        var movedOldToBackup = false
        installTargetDir.parentFile?.mkdirs()

        if (rollbackDir.exists()) rollbackDir.deleteRecursively()
        if (installTargetDir.exists()) {
            val renamed = installTargetDir.renameTo(rollbackDir)
            if (!renamed) {
                installTargetDir.copyRecursively(rollbackDir, overwrite = true)
                installTargetDir.deleteRecursively()
            }
            movedOldToBackup = true
        }

        try {
            if (!stagingDir.renameTo(installTargetDir)) {
                stagingDir.copyRecursively(installTargetDir, overwrite = true)
                stagingDir.deleteRecursively()
            }

            val entity = ToolchainEntity(
                toolchainId = item.id,
                componentName = item.componentName,
                componentVersion = item.version,
                componentType = item.componentType,
                architecture = item.architecture,
                installationPath = installTargetDir.absolutePath,
                sourceUrl = sourceUrl,
                checksum = sha256,
                verificationStatus = verificationStatus,
                installationStatus = "INSTALLED",
                installedAt = System.currentTimeMillis()
            )
            repository.upsertToolchain(entity)

            if (movedOldToBackup && rollbackDir.exists()) {
                rollbackDir.deleteRecursively()
            }
            return entity
        } catch (e: Exception) {
            if (installTargetDir.exists()) {
                installTargetDir.deleteRecursively()
            }
            if (movedOldToBackup && rollbackDir.exists()) {
                if (!rollbackDir.renameTo(installTargetDir)) {
                    rollbackDir.copyRecursively(installTargetDir, overwrite = true)
                    rollbackDir.deleteRecursively()
                }
            }
            throw e
        }
    }

    fun resolveDownloadableToolsForRequirements(
        requirements: BuildRequirementsReport,
        installedToolchains: List<ToolchainEntity>
    ): List<ToolchainManifestItem> {
        val catalog = getVerifiedManifest()
        val manifestById = catalog.associateBy { it.id }
        val installedIds = installedToolchains
            .filter { it.installationStatus == "INSTALLED" && File(it.installationPath).exists() }
            .map { it.toolchainId }
            .toSet()

        val result = linkedMapOf<String, ToolchainManifestItem>()
        val agpReq = requirements.items.firstOrNull { "android gradle plugin" in it.componentName.lowercase() }?.requiredVersion

        for (req in requirements.items) {
            if (req.status != RequirementStatus.MISSING && req.status != RequirementStatus.INCOMPATIBLE) continue
            val nameLower = req.componentName.lowercase()
            when {
                "jdk" in nameLower || "java development kit" in nameLower -> {
                    val reqMajor = req.requiredVersion.substringBefore(".").toIntOrNull() ?: 17
                    val id = if (reqMajor >= 21) "temurin-jdk-21-aarch64" else "temurin-jdk-17-aarch64"
                    manifestById[id]?.let { result[it.id] = it }
                }
                "gradle distribution" in nameLower -> {
                    val item = ToolchainCompatibilityResolver.resolveGradleManifestEntry(
                        requestedVersion = req.requiredVersion,
                        agpVersion = agpReq,
                        catalog = catalog
                    )
                    if (item != null) result[item.id] = item
                }
                "android sdk platform" in nameLower || "android sdk build-tools" in nameLower -> {
                    manifestById["cmdline-tools-latest"]?.let { result[it.id] = it }
                }
            }
        }
        return result.values.filter { it.id !in installedIds }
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

    suspend fun syncDiskInventory(): Int = withContext(Dispatchers.IO) {
        var reconciled = 0
        val existing = repository.getAllToolchains()
        for (tc in existing) {
            val dir = File(tc.installationPath)
            val missingDir = !dir.exists()
            val missingBinary = when (tc.componentType.uppercase()) {
                "JDK" -> findBinaryInExtractedDir(dir, "bin/java") == null
                "GRADLE" -> findBinaryInExtractedDir(dir, "bin/gradle") == null
                else -> false
            }
            if ((missingDir || missingBinary) && tc.installationStatus == "INSTALLED") {
                repository.upsertToolchain(tc.copy(installationStatus = "CORRUPT_OR_MISSING_ON_DISK"))
                reconciled++
            }
        }
        reconciled
    }

    fun resolveVerifiedPackageSpec(item: ToolchainManifestItem): ResolvedRemotePackage? {
        val spec = item.expectedSha256.trim()
        if (spec.isBlank()) return null

        // Direct 64-char hex digest
        if (Regex("^[0-9a-fA-F]{64}$").matches(spec)) {
            return ResolvedRemotePackage(item.downloadUrl, spec.lowercase())
        }

        // Direct HTTPS .sha256 sidecar (e.g. services.gradle.org)
        if (spec.startsWith("https://")) {
            val sha = fetchText(spec)
                ?.trim()
                ?.split(Regex("\\s+"))
                ?.firstOrNull()
                ?.takeIf { Regex("^[0-9a-fA-F]{64}$").matches(it) }
                ?: return null
            return ResolvedRemotePackage(item.downloadUrl, sha.lowercase())
        }

        // Adoptium v3 official JSON API returning exact package link + SHA-256 checksum
        if (spec.startsWith("adoptium:")) {
            val apiUrl = spec.removePrefix("adoptium:")
            val jsonText = fetchText(apiUrl) ?: return null
            return runCatching {
                val arr = JSONArray(jsonText)
                if (arr.length() == 0) return null
                val pkg = arr.getJSONObject(0).getJSONObject("binary").getJSONObject("package")
                val link = pkg.getString("link")
                val checksum = pkg.getString("checksum")
                if (!link.startsWith("https://") || !Regex("^[0-9a-fA-F]{64}$").matches(checksum)) {
                    null
                } else {
                    ResolvedRemotePackage(link, checksum.lowercase())
                }
            }.getOrNull()
        }

        // Google Android SDK XML repository2-3.xml archive SHA lookup
        if (spec.startsWith("google-repo:")) {
            val payload = spec.removePrefix("google-repo:")
            val repoUrl = payload.substringBefore("|")
            val archiveName = payload.substringAfter("|", "")
            if (!repoUrl.startsWith("https://") || archiveName.isBlank()) return null
            val xml = fetchText(repoUrl) ?: return null
            val sha = extractShaFromGoogleRepoXml(xml, archiveName) ?: return null
            return ResolvedRemotePackage(item.downloadUrl, sha)
        }

        return null
    }

    private fun extractShaFromGoogleRepoXml(xml: String, archiveFileName: String): String? {
        val idx = xml.indexOf(archiveFileName)
        if (idx < 0) return null
        val windowStart = (idx - 600).coerceAtLeast(0)
        val window = xml.substring(windowStart, (idx + 250).coerceAtMost(xml.length))
        val sha256Match = Regex("""<checksum\b[^>]*type=["']sha256["'][^>]*>([0-9a-fA-F]{64})</checksum>""")
            .findAll(window).lastOrNull()?.groupValues?.getOrNull(1)
        if (sha256Match != null) return sha256Match.lowercase()
        val genericMatch = Regex("""<checksum\b[^>]*>([0-9a-fA-F]{64})</checksum>""")
            .findAll(window).lastOrNull()?.groupValues?.getOrNull(1)
        return genericMatch?.lowercase()
    }

    private fun fetchText(url: String): String? {
        if (!url.startsWith("https://")) return null
        return runCatching {
            val req = Request.Builder().url(url).get().build()
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) null else res.body?.string()
            }
        }.getOrNull()
    }

    private fun findBinaryInExtractedDir(root: File, relPath: String): File? {
        if (!root.isDirectory) return null
        val direct = File(root, relPath)
        if (direct.isFile) return direct
        root.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                val nested = File(child, relPath)
                if (nested.isFile) return nested
            }
        }
        return null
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

    private fun isGzipFile(file: File): Boolean {
        if (!file.exists() || file.length() < 2) return false
        return file.inputStream().use { s ->
            val magic = ByteArray(2)
            s.read(magic) == 2 &&
                magic[0] == 0x1F.toByte() &&
                magic[1] == 0x8B.toByte()
        }
    }

    private fun updateProgress(id: String, progress: ActiveDownloadProgress) {
        _activeProgress.value = _activeProgress.value.toMutableMap().apply { put(id, progress) }
    }

    private fun removeProgress(id: String) {
        _activeProgress.value = _activeProgress.value.toMutableMap().apply { remove(id) }
    }
}
