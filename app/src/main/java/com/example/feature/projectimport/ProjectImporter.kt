package com.example.feature.projectimport

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.core.database.ProjectEntity
import com.example.core.security.ZipSecurity
import com.example.data.repository.MinazRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ImportResult(
    val project: ProjectEntity,
    val importedFileCount: Int,
    val importedBytes: Long
)

class ProjectImporter(
    private val context: Context,
    private val repository: MinazRepository
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun importZipUri(uri: Uri, allowOverwrite: Boolean = false): ImportResult =
        withContext(Dispatchers.IO) {
            val projectId = UUID.randomUUID().toString()
            val displayName = resolveDisplayName(uri)
                ?.removeSuffix(".zip")
                ?.takeIf { it.isNotBlank() }
                ?: "ImportedProject_${projectId.take(6)}"

            val stagingDir = File(context.cacheDir, "import_stage_$projectId")
            if (stagingDir.exists()) stagingDir.deleteRecursively()
            stagingDir.mkdirs()

            try {
                val extractResult = context.contentResolver.openInputStream(uri)?.use { stream ->
                    ZipSecurity.safeExtract(stream, stagingDir, allowOverwrite = allowOverwrite)
                } ?: throw IllegalStateException("Unable to open selected ZIP archive.")

                val detectedRoot = detectWrappedProjectRoot(stagingDir)
                val destDir = File(repository.workspacesDir, sanitizeFolderName(displayName, projectId))
                if (destDir.exists() && !allowOverwrite) {
                    throw IllegalStateException("Workspace directory already exists: ${destDir.name}")
                }
                if (destDir.exists()) destDir.deleteRecursively()
                detectedRoot.copyRecursively(destDir, overwrite = allowOverwrite)

                val now = System.currentTimeMillis()
                val entity = ProjectEntity(
                    projectId = projectId,
                    projectName = displayName,
                    projectRoot = destDir.absolutePath,
                    projectType = "PENDING_SCAN",
                    buildSystem = "PENDING_SCAN",
                    lastScannedAt = null,
                    lastBuiltAt = null,
                    createdAt = now,
                    updatedAt = now
                )
                repository.upsertProject(entity)
                ImportResult(entity, extractResult.extractedFilesCount, extractResult.totalBytesExtracted)
            } finally {
                stagingDir.deleteRecursively()
            }
        }

    suspend fun importFolderTreeUri(treeUri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val projectId = UUID.randomUUID().toString()
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val folderName = queryDocumentDisplayName(rootDocUri)
            ?.takeIf { it.isNotBlank() }
            ?: "FolderProject_${projectId.take(6)}"

        val destDir = File(repository.workspacesDir, sanitizeFolderName(folderName, projectId))
        if (destDir.exists()) destDir.deleteRecursively()
        destDir.mkdirs()

        var fileCount = 0
        var totalBytes = 0L

        fun copyTreeRecursive(parentDocId: String, targetDir: File) {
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
                    val childId = cursor.getString(idIdx)
                    val childName = cursor.getString(nameIdx) ?: continue
                    val mime = cursor.getString(mimeIdx) ?: ""

                    // Prevent path traversal via malicious document display names
                    if (childName == "." || childName == ".." || childName.contains("/") || childName.contains("\\")) {
                        continue
                    }
                    // Skip heavyweight local build caches from imported folders
                    if (childName == ".gradle" || childName == "build" && mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        continue
                    }

                    val childTarget = File(targetDir, childName)
                    if (!childTarget.canonicalPath.startsWith(destDir.canonicalPath + File.separator)) {
                        continue
                    }

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        childTarget.mkdirs()
                        copyTreeRecursive(childId, childTarget)
                    } else {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        context.contentResolver.openInputStream(docUri)?.use { input ->
                            FileOutputStream(childTarget).use { output ->
                                totalBytes += input.copyTo(output)
                            }
                            fileCount++
                        }
                    }
                }
            }
        }

        copyTreeRecursive(treeDocId, destDir)

        val now = System.currentTimeMillis()
        val entity = ProjectEntity(
            projectId = projectId,
            projectName = folderName,
            projectRoot = destDir.absolutePath,
            projectType = "PENDING_SCAN",
            buildSystem = "PENDING_SCAN",
            lastScannedAt = null,
            lastBuiltAt = null,
            createdAt = now,
            updatedAt = now
        )
        repository.upsertProject(entity)
        ImportResult(entity, fileCount, totalBytes)
    }

    suspend fun importFromGitHttpsUrl(rawUrl: String, branch: String = "main"): ImportResult =
        withContext(Dispatchers.IO) {
            val trimmed = rawUrl.trim().removeSuffix(".git").removeSuffix("/")
            require(trimmed.startsWith("https://")) {
                "Security Policy: Only HTTPS Git repository URLs are permitted."
            }

            val cleanBranch = branch.trim().ifBlank { "main" }
            val archiveUrl = when {
                trimmed.endsWith(".zip") -> trimmed
                "github.com/" in trimmed -> "$trimmed/archive/refs/heads/$cleanBranch.zip"
                "gitlab.com/" in trimmed -> {
                    val repoName = trimmed.substringAfterLast("/")
                    "$trimmed/-/archive/$cleanBranch/$repoName-$cleanBranch.zip"
                }
                else -> throw IllegalArgumentException(
                    "Provide a direct HTTPS .zip archive URL or a GitHub/GitLab HTTPS repository URL."
                )
            }

            val projectId = UUID.randomUUID().toString()
            val repoDisplayName = trimmed.substringAfterLast("/").ifBlank { "GitProject" }
            val tempZip = File(context.cacheDir, "git_import_$projectId.zip")
            val stagingDir = File(context.cacheDir, "git_stage_$projectId")

            try {
                val request = Request.Builder().url(archiveUrl).get().build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("Repository archive download failed (HTTP ${response.code}). Verify URL and branch '$cleanBranch'.")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty HTTP response body.")
                    FileOutputStream(tempZip).use { out ->
                        body.byteStream().copyTo(out)
                    }
                }

                stagingDir.mkdirs()
                val extractResult = tempZip.inputStream().use { stream ->
                    ZipSecurity.safeExtract(stream, stagingDir, allowOverwrite = false)
                }

                val detectedRoot = detectWrappedProjectRoot(stagingDir)
                val destDir = File(repository.workspacesDir, sanitizeFolderName(repoDisplayName, projectId))
                if (destDir.exists()) destDir.deleteRecursively()
                detectedRoot.copyRecursively(destDir, overwrite = true)

                val now = System.currentTimeMillis()
                val entity = ProjectEntity(
                    projectId = projectId,
                    projectName = repoDisplayName,
                    projectRoot = destDir.absolutePath,
                    projectType = "PENDING_SCAN",
                    buildSystem = "PENDING_SCAN",
                    lastScannedAt = null,
                    lastBuiltAt = null,
                    createdAt = now,
                    updatedAt = now
                )
                repository.upsertProject(entity)
                ImportResult(entity, extractResult.extractedFilesCount, extractResult.totalBytesExtracted)
            } finally {
                tempZip.delete()
                stagingDir.deleteRecursively()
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
        ImportResult(entity, filesCount, bytesCount)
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
}
