package com.example.feature.projectimport

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.core.database.ProjectEntity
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
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class GitRefType(val label: String) {
    BRANCH("Branch"),
    TAG("Tag"),
    COMMIT("Commit")
}

data class ActiveImportProgress(
    val operation: String,
    val processedFiles: Int,
    val processedBytes: Long
)

data class ImportResult(
    val project: ProjectEntity,
    val importedFileCount: Int,
    val importedBytes: Long,
    val sourceFingerprint: String = "",
    val backedUpWorkspacePath: String? = null
)

data class DuplicateImportConflict(
    val existingProject: ProjectEntity,
    val incomingName: String,
    val sourceFingerprint: String
)

sealed interface ProjectImportOutcome {
    data class Imported(val result: ImportResult) : ProjectImportOutcome
    data class DuplicateConflict(val conflict: DuplicateImportConflict) : ProjectImportOutcome
}

class ProjectImporter(
    private val context: Context,
    private val repository: MinazRepository
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val cancelRequested = AtomicBoolean(false)

    private val _activeImportProgress = MutableStateFlow<ActiveImportProgress?>(null)
    val activeImportProgress: StateFlow<ActiveImportProgress?> = _activeImportProgress.asStateFlow()

    fun cancelActiveImport() {
        cancelRequested.set(true)
    }

    suspend fun importZipUri(uri: Uri, allowOverwrite: Boolean = false): ImportResult {
        return when (val out = importZipWithSafetyCheck(uri, overwriteProjectId = if (allowOverwrite) "*" else null)) {
            is ProjectImportOutcome.Imported -> out.result
            is ProjectImportOutcome.DuplicateConflict ->
                throw IllegalStateException("Project already exists: ${out.conflict.existingProject.projectName}")
        }
    }

    suspend fun importZipWithSafetyCheck(
        uri: Uri,
        overwriteProjectId: String? = null
    ): ProjectImportOutcome = withContext(Dispatchers.IO) {
        cancelRequested.set(false)
        val projectId = UUID.randomUUID().toString()
        val displayName = resolveDisplayName(uri)
            ?.removeSuffix(".zip")
            ?.takeIf { it.isNotBlank() }
            ?: "ImportedProject_${projectId.take(6)}"

        val stagingDir = File(context.cacheDir, "import_stage_$projectId")
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        stagingDir.mkdirs()

        try {
            _activeImportProgress.value = ActiveImportProgress("Extracting $displayName...", 0, 0L)
            val extractResult = context.contentResolver.openInputStream(uri)?.use { stream ->
                ZipSecurity.safeExtract(
                    inputStream = stream,
                    destDir = stagingDir,
                    allowOverwrite = true,
                    isCancelled = { cancelRequested.get() }
                )
            } ?: throw IllegalStateException("Unable to open selected ZIP archive.")

            val detectedRoot = detectWrappedProjectRoot(stagingDir)
            val fingerprint = computeDirectoryFingerprint(detectedRoot)
            _activeImportProgress.value = ActiveImportProgress(
                "Finalizing $displayName",
                extractResult.extractedFilesCount,
                extractResult.totalBytesExtracted
            )

            finalizeWorkspaceImport(
                candidateId = projectId,
                displayName = displayName,
                stagedRoot = detectedRoot,
                fileCount = extractResult.extractedFilesCount,
                totalBytes = extractResult.totalBytesExtracted,
                fingerprint = fingerprint,
                overwriteProjectId = overwriteProjectId
            )
        } finally {
            _activeImportProgress.value = null
            stagingDir.deleteRecursively()
        }
    }

    suspend fun importFolderTreeUri(treeUri: Uri): ImportResult {
        return when (val out = importFolderWithSafetyCheck(treeUri, overwriteProjectId = "*")) {
            is ProjectImportOutcome.Imported -> out.result
            is ProjectImportOutcome.DuplicateConflict ->
                throw IllegalStateException("Project already exists: ${out.conflict.existingProject.projectName}")
        }
    }

    suspend fun importFolderWithSafetyCheck(
        treeUri: Uri,
        overwriteProjectId: String? = null
    ): ProjectImportOutcome = withContext(Dispatchers.IO) {
        cancelRequested.set(false)
        val projectId = UUID.randomUUID().toString()
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val folderName = queryDocumentDisplayName(rootDocUri)
            ?.takeIf { it.isNotBlank() }
            ?: "FolderProject_${projectId.take(6)}"

        val stagingDir = File(context.cacheDir, "folder_stage_$projectId")
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        stagingDir.mkdirs()

        var fileCount = 0
        var totalBytes = 0L

        fun copyTreeRecursive(parentDocId: String, targetDir: File) {
            if (cancelRequested.get()) throw CancellationException("Folder import cancelled.")
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    if (cancelRequested.get()) throw CancellationException("Folder import cancelled.")
                    val childId = cursor.getString(idIdx)
                    val childName = cursor.getString(nameIdx) ?: continue
                    val mime = cursor.getString(mimeIdx) ?: ""

                    if (childName == "." || childName == ".." || childName.contains("/") || childName.contains("\\")) {
                        continue
                    }
                    if (childName == ".gradle" || (childName == "build" && mime == DocumentsContract.Document.MIME_TYPE_DIR)) {
                        continue
                    }

                    val childTarget = File(targetDir, childName)
                    if (!childTarget.canonicalPath.startsWith(stagingDir.canonicalPath + File.separator)) {
                        continue
                    }

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        childTarget.mkdirs()
                        copyTreeRecursive(childId, childTarget)
                    } else {
                        fileCount++
                        if (fileCount > MAX_SAF_FILES) {
                            throw IllegalStateException("Folder exceeds safety limit of $MAX_SAF_FILES files.")
                        }
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        context.contentResolver.openInputStream(docUri)?.use { input ->
                            val copied = FileOutputStream(childTarget).use { output -> input.copyTo(output) }
                            totalBytes += copied
                            if (totalBytes > MAX_SAF_BYTES) {
                                throw IllegalStateException("Folder exceeds safety limit of 2 GB.")
                            }
                        }
                        if (fileCount % 25 == 0) {
                            _activeImportProgress.value = ActiveImportProgress(
                                "Copying $folderName ($fileCount files)",
                                fileCount,
                                totalBytes
                            )
                        }
                    }
                }
            }
        }

        try {
            _activeImportProgress.value = ActiveImportProgress("Scanning folder $folderName...", 0, 0L)
            copyTreeRecursive(treeDocId, stagingDir)
            val fingerprint = computeDirectoryFingerprint(stagingDir)
            finalizeWorkspaceImport(
                candidateId = projectId,
                displayName = folderName,
                stagedRoot = stagingDir,
                fileCount = fileCount,
                totalBytes = totalBytes,
                fingerprint = fingerprint,
                overwriteProjectId = overwriteProjectId
            )
        } finally {
            _activeImportProgress.value = null
            stagingDir.deleteRecursively()
        }
    }

    suspend fun importFromGitHttpsUrl(
        rawUrl: String,
        ref: String = "main",
        refType: GitRefType = GitRefType.BRANCH
    ): ImportResult {
        return when (val out = importFromGitWithSafetyCheck(rawUrl, ref, refType, overwriteProjectId = "*")) {
            is ProjectImportOutcome.Imported -> out.result
            is ProjectImportOutcome.DuplicateConflict ->
                throw IllegalStateException("Project already exists: ${out.conflict.existingProject.projectName}")
        }
    }

    suspend fun importFromGitWithSafetyCheck(
        rawUrl: String,
        ref: String = "main",
        refType: GitRefType = GitRefType.BRANCH,
        overwriteProjectId: String? = null
    ): ProjectImportOutcome = withContext(Dispatchers.IO) {
        cancelRequested.set(false)
        val trimmed = rawUrl.trim().removeSuffix(".git").removeSuffix("/")
        require(trimmed.startsWith("https://")) {
            "Security Policy: Only HTTPS Git repository URLs are permitted."
        }

        val cleanRef = ref.trim().ifBlank { "main" }
        val archiveUrl = buildGitArchiveUrl(trimmed, cleanRef, refType)
        val projectId = UUID.randomUUID().toString()
        val repoDisplayName = trimmed.substringAfterLast("/").ifBlank { "GitProject" }
        val tempZip = File(context.cacheDir, "git_import_$projectId.zip")
        val stagingDir = File(context.cacheDir, "git_stage_$projectId")

        try {
            _activeImportProgress.value = ActiveImportProgress("Downloading $repoDisplayName ($cleanRef)...", 0, 0L)
            val request = Request.Builder().url(archiveUrl).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException(
                        "Repository archive download failed (HTTP ${response.code}). Verify URL and ${refType.label} '$cleanRef'."
                    )
                }
                val body = response.body ?: throw IllegalStateException("Empty HTTP response body.")
                FileOutputStream(tempZip).use { out ->
                    val buf = ByteArray(16 * 1024)
                    var downloaded = 0L
                    body.byteStream().use { input ->
                        while (true) {
                            if (cancelRequested.get()) throw CancellationException("Git download cancelled.")
                            val read = input.read(buf)
                            if (read == -1) break
                            if (downloaded + read > MAX_SAF_BYTES) {
                                throw IllegalStateException("Remote repository archive exceeds 2 GB safety limit.")
                            }
                            out.write(buf, 0, read)
                            downloaded += read
                        }
                    }
                }
            }

            _activeImportProgress.value = ActiveImportProgress("Extracting $repoDisplayName...", 0, tempZip.length())
            stagingDir.mkdirs()
            val extractResult = tempZip.inputStream().use { stream ->
                ZipSecurity.safeExtract(
                    inputStream = stream,
                    destDir = stagingDir,
                    allowOverwrite = true,
                    isCancelled = { cancelRequested.get() }
                )
            }

            val detectedRoot = detectWrappedProjectRoot(stagingDir)
            val fingerprint = computeDirectoryFingerprint(detectedRoot)
            finalizeWorkspaceImport(
                candidateId = projectId,
                displayName = repoDisplayName,
                stagedRoot = detectedRoot,
                fileCount = extractResult.extractedFilesCount,
                totalBytes = extractResult.totalBytesExtracted,
                fingerprint = fingerprint,
                overwriteProjectId = overwriteProjectId
            )
        } finally {
            _activeImportProgress.value = null
            tempZip.delete()
            stagingDir.deleteRecursively()
        }
    }

    /**
     * Checks existing projects by name or source fingerprint; backs up any existing workspace
     * cleanly before atomic overwrite and restores it on copy failure (F-07).
     */
    suspend fun finalizeWorkspaceImport(
        candidateId: String,
        displayName: String,
        stagedRoot: File,
        fileCount: Int,
        totalBytes: Long,
        fingerprint: String,
        overwriteProjectId: String? = null
    ): ProjectImportOutcome {
        val existingProjects = repository.getAllProjects()
        val duplicate = existingProjects.firstOrNull {
            it.projectName.equals(displayName, ignoreCase = true) ||
                File(it.projectRoot).let { dir -> dir.isDirectory && computeDirectoryFingerprint(dir) == fingerprint }
        }

        if (duplicate != null && overwriteProjectId != "*" && overwriteProjectId != duplicate.projectId) {
            return ProjectImportOutcome.DuplicateConflict(
                DuplicateImportConflict(
                    existingProject = duplicate,
                    incomingName = displayName,
                    sourceFingerprint = fingerprint
                )
            )
        }

        val targetProjectId = if (duplicate != null && overwriteProjectId == duplicate.projectId) {
            duplicate.projectId
        } else {
            candidateId
        }

        val destDir = if (duplicate != null && overwriteProjectId == duplicate.projectId) {
            File(duplicate.projectRoot)
        } else {
            File(repository.workspacesDir, sanitizeFolderName(displayName, targetProjectId))
        }

        var backupDir: File? = null
        if (destDir.exists()) {
            backupDir = repository.createDirectoryBackup(targetProjectId, destDir)
            destDir.deleteRecursively()
        }

        try {
            destDir.mkdirs()
            stagedRoot.copyRecursively(destDir, overwrite = true)
            val now = System.currentTimeMillis()
            val entity = ProjectEntity(
                projectId = targetProjectId,
                projectName = displayName,
                projectRoot = destDir.absolutePath,
                projectType = "PENDING_SCAN",
                buildSystem = "PENDING_SCAN",
                lastScannedAt = null,
                lastBuiltAt = duplicate?.lastBuiltAt,
                createdAt = duplicate?.createdAt ?: now,
                updatedAt = now
            )
            repository.upsertProject(entity)
            return ProjectImportOutcome.Imported(
                ImportResult(
                    project = entity,
                    importedFileCount = fileCount,
                    importedBytes = totalBytes,
                    sourceFingerprint = fingerprint,
                    backedUpWorkspacePath = backupDir?.absolutePath
                )
            )
        } catch (e: Exception) {
            if (backupDir != null && backupDir.exists()) {
                destDir.deleteRecursively()
                backupDir.copyRecursively(destDir, overwrite = true)
            }
            throw e
        }
    }

    suspend fun createNewAndroidGradleProject(
        appName: String,
        packageName: String,
        useCompose: Boolean = true,
        minSdk: Int = 26
    ): ImportResult = withContext(Dispatchers.IO) {
        val cleanName = appName.trim().ifBlank { "MyAndroidApp" }
        val cleanPkg = packageName.trim().lowercase().takeIf {
            Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$").matches(it)
        } ?: "com.minaz.generatedapp"

        val projectId = UUID.randomUUID().toString()
        val destDir = File(repository.workspacesDir, sanitizeFolderName(cleanName, projectId))
        destDir.mkdirs()

        val pkgPath = cleanPkg.replace('.', '/')
        val appDir = File(destDir, "app")
        val javaDir = File(appDir, "src/main/java/$pkgPath").apply { mkdirs() }
        val valuesDir = File(appDir, "src/main/res/values").apply { mkdirs() }
        val wrapperDir = File(destDir, "gradle/wrapper").apply { mkdirs() }

        File(destDir, "settings.gradle.kts").writeText(
            """
            pluginManagement {
                repositories {
                    google()
                    mavenCentral()
                    gradlePluginPortal()
                }
            }
            dependencyResolutionManagement {
                repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                repositories {
                    google()
                    mavenCentral()
                }
            }
            rootProject.name = "$cleanName"
            include(":app")
            """.trimIndent()
        )

        File(destDir, "build.gradle.kts").writeText(
            """
            plugins {
                id("com.android.application") version "8.7.3" apply false
                id("org.jetbrains.kotlin.android") version "2.0.21" apply false
            }
            """.trimIndent()
        )

        File(destDir, "gradle.properties").writeText(
            """
            org.gradle.jvmargs=-Xmx1024m -Dfile.encoding=UTF-8
            android.useAndroidX=true
            kotlin.code.style=official
            """.trimIndent()
        )

        File(wrapperDir, "gradle-wrapper.properties").writeText(
            """
            distributionBase=GRADLE_USER_HOME
            distributionPath=wrapper/dists
            distributionUrl=https\://services.gradle.org/distributions/gradle-8.11.1-bin.zip
            zipStoreBase=GRADLE_USER_HOME
            zipStorePath=wrapper/dists
            """.trimIndent()
        )

        File(appDir, "build.gradle.kts").writeText(
            """
            plugins {
                id("com.android.application")
                id("org.jetbrains.kotlin.android")
            }

            android {
                namespace = "$cleanPkg"
                compileSdk = 35

                defaultConfig {
                    applicationId = "$cleanPkg"
                    minSdk = $minSdk
                    targetSdk = 35
                    versionCode = 1
                    versionName = "1.0.0"
                }

                buildTypes {
                    release {
                        isMinifyEnabled = false
                    }
                }
                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_17
                    targetCompatibility = JavaVersion.VERSION_17
                }
                kotlinOptions {
                    jvmTarget = "17"
                }
                ${if (useCompose) "buildFeatures { compose = true }" else ""}
            }

            dependencies {
                implementation("androidx.core:core-ktx:1.15.0")
                implementation("androidx.appcompat:appcompat:1.7.0")
            }
            """.trimIndent()
        )

        File(appDir, "src/main/AndroidManifest.xml").writeText(
            """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application
                    android:allowBackup="true"
                    android:label="@string/app_name"
                    android:supportsRtl="true"
                    android:theme="@android:style/Theme.Material.Light.NoActionBar">
                    <activity
                        android:name=".MainActivity"
                        android:exported="true">
                        <intent-filter>
                            <action android:name="android.intent.action.MAIN" />
                            <category android:name="android.intent.category.LAUNCHER" />
                        </intent-filter>
                    </activity>
                </application>
            </manifest>
            """.trimIndent()
        )

        File(valuesDir, "strings.xml").writeText(
            """
            <resources>
                <string name="app_name">$cleanName</string>
            </resources>
            """.trimIndent()
        )

        File(javaDir, "MainActivity.kt").writeText(
            """
            package $cleanPkg

            import android.app.Activity
            import android.os.Bundle
            import android.widget.TextView

            class MainActivity : Activity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    val label = TextView(this).apply {
                        text = "$cleanName"
                        textSize = 22f
                        setPadding(48, 96, 48, 48)
                    }
                    setContentView(label)
                }
            }
            """.trimIndent()
        )

        var filesCount = 0
        var bytesCount = 0L
        destDir.walkTopDown().filter { it.isFile }.forEach {
            filesCount++
            bytesCount += it.length()
        }

        val fingerprint = computeDirectoryFingerprint(destDir)
        val now = System.currentTimeMillis()
        val entity = ProjectEntity(
            projectId = projectId,
            projectName = cleanName,
            projectRoot = destDir.absolutePath,
            projectType = "PENDING_SCAN",
            buildSystem = "PENDING_SCAN",
            lastScannedAt = null,
            lastBuiltAt = null,
            createdAt = now,
            updatedAt = now
        )
        repository.upsertProject(entity)
        ImportResult(entity, filesCount, bytesCount, sourceFingerprint = fingerprint)
    }

    fun computeDirectoryFingerprint(rootDir: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val files = rootDir.walkTopDown()
            .onEnter { it.name !in setOf(".git", ".gradle", "build", "node_modules") }
            .filter { it.isFile }
            .sortedBy { it.relativeTo(rootDir).path }
            .take(500)
            .toList()
        for (file in files) {
            val rel = file.relativeTo(rootDir).path
            md.update(rel.toByteArray(Charsets.UTF_8))
            md.update(file.length().toString().toByteArray(Charsets.UTF_8))
            if (file.length() <= 64_000L) {
                md.update(file.readBytes())
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun buildGitArchiveUrl(baseHttps: String, ref: String, refType: GitRefType): String = when {
        baseHttps.endsWith(".zip") -> baseHttps
        "github.com/" in baseHttps -> when (refType) {
            GitRefType.BRANCH -> "$baseHttps/archive/refs/heads/$ref.zip"
            GitRefType.TAG -> "$baseHttps/archive/refs/tags/$ref.zip"
            GitRefType.COMMIT -> "$baseHttps/archive/$ref.zip"
        }
        "gitlab.com/" in baseHttps -> {
            val repoName = baseHttps.substringAfterLast("/")
            "$baseHttps/-/archive/$ref/$repoName-$ref.zip"
        }
        else -> throw IllegalArgumentException(
            "Provide a direct HTTPS .zip archive URL or a GitHub/GitLab HTTPS repository URL."
        )
    }

    private fun detectWrappedProjectRoot(stagingDir: File): File {
        val buildMarkers = setOf(
            "settings.gradle",
            "settings.gradle.kts",
            "build.gradle",
            "build.gradle.kts",
            "pubspec.yaml",
            "package.json",
            "CMakeLists.txt"
        )
        val topEntries = stagingDir.listFiles()?.filter { it.name != "__MACOSX" } ?: emptyList()
        if (topEntries.any { it.isFile && it.name in buildMarkers }) {
            return stagingDir
        }
        if (topEntries.size == 1 && topEntries.first().isDirectory) {
            return topEntries.first()
        }
        return stagingDir
    }

    private fun sanitizeFolderName(name: String, projectId: String): String {
        val clean = name.replace(Regex("[^A-Za-z0-9_-]"), "_").take(28).ifBlank { "project" }
        return "${clean}_${projectId.take(6)}"
    }

    private fun resolveDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return uri.lastPathSegment
    }

    private fun queryDocumentDisplayName(docUri: Uri): String? {
        context.contentResolver.query(
            docUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return null
    }

    companion object {
        const val MAX_SAF_FILES = 50_000
        const val MAX_SAF_BYTES = 2L * 1024L * 1024L * 1024L
    }
}
