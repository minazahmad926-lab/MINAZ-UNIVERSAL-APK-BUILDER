package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.database.BuildEntity
import com.example.core.database.DownloadEntity
import com.example.core.database.MinazDatabase
import com.example.core.database.ProjectEntity
import com.example.core.database.ToolchainEntity
import com.example.core.domain.BuildPlan
import com.example.core.domain.BuildState
import com.example.core.domain.ProjectType
import com.example.core.domain.RepairProposal
import com.example.core.domain.RepairRisk
import com.example.core.domain.ToolchainManifestItem
import com.example.core.security.CredentialStore
import com.example.data.repository.MinazRepository
import com.example.engine.BuildOrchestrator
import com.example.feature.apkdelivery.SigningManager
import com.example.feature.erroranalysis.SafePatchManager
import com.example.feature.projectimport.ProjectImportOutcome
import com.example.feature.projectimport.ProjectImporter
import com.example.feature.projectscan.ProjectScanner
import com.example.feature.requirements.RequirementsAnalyzer
import com.example.toolchain.ToolchainCompatibilityResolver
import com.example.toolchain.ToolchainManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

private class InMemoryTestCredentialStore : CredentialStore {
    private val map = mutableMapOf<String, CharArray>()
    override fun storeSecret(key: String, plaintext: CharArray) {
        map[key] = plaintext.copyOf()
    }
    override fun readSecret(key: String): CharArray? = map[key]?.copyOf()
    override fun deleteSecret(key: String) {
        map.remove(key)
    }
    override fun hasSecret(key: String): Boolean = map.containsKey(key)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Minaz Builder", appName)
    }

    @Test
    fun `room database persists and queries projects`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = MinazDatabase.getInstance(context)
        val project = ProjectEntity(
            projectId = "test-proj-1",
            projectName = "TestApp",
            projectRoot = File(context.filesDir, "workspaces/test").absolutePath,
            projectType = "Android Gradle Project",
            buildSystem = "Gradle",
            lastScannedAt = 1000L,
            lastBuiltAt = null,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        db.projectDao().upsertProject(project)
        val loaded = db.projectDao().observeAllProjects().first()
        assertTrue(loaded.any { it.projectId == "test-proj-1" && it.projectName == "TestApp" })
    }

    @Test
    fun `signing manager creates valid pkcs12 keystore inspects certificate and wipes char array`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mgr = SigningManager(context, InMemoryTestCredentialStore())
        val pass = "secret123".toCharArray()
        val info = mgr.createPkcs12Keystore(
            fileName = "unit_test_key.p12",
            alias = "release",
            commonName = "Unit Test",
            organization = "MINAZ",
            storePassword = pass
        )
        assertTrue("Expected CharArray password to be zero-wiped", pass.all { it == '\u0000' })
        assertEquals("release", info.alias)
        assertEquals("PKCS12", info.keystoreType)
        assertTrue(info.sha256Fingerprint.isNotBlank())

        val passReload = "secret123".toCharArray()
        val reloaded = mgr.inspectKeystore(File(info.filePath), passReload)
        assertTrue("Expected reload CharArray password to be zero-wiped", passReload.all { it == '\u0000' })
        assertEquals(1, reloaded.size)
        assertEquals(info.sha256Fingerprint, reloaded.first().sha256Fingerprint)
    }

    @Test
    fun `project importer detects duplicates backs up before overwrite and scanner analyzes it`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MinazRepository(context)
        val importer = ProjectImporter(context, repo)
        val imported = importer.createNewAndroidGradleProject(
            appName = "StarterForge",
            packageName = "com.minaz.starterforge",
            useCompose = true,
            minSdk = 26
        )
        assertTrue(imported.importedFileCount >= 7)

        val scan = ProjectScanner().scanProject(
            projectId = imported.project.projectId,
            projectName = imported.project.projectName,
            rootDir = File(imported.project.projectRoot)
        )
        assertEquals(ProjectType.ANDROID_GRADLE, scan.primaryType)
        assertEquals("8.11.1", scan.gradleVersion)
        assertEquals("8.7.3", scan.agpVersion)
        assertEquals("35", scan.compileSdk)

        val staging = Files.createTempDirectory("dup_stage").toFile()
        try {
            File(staging, "settings.gradle.kts").writeText("rootProject.name = \"StarterForge\"\n")
            val fp = importer.computeDirectoryFingerprint(staging)

            val conflict = importer.finalizeWorkspaceImport(
                candidateId = "new-id-1",
                displayName = "StarterForge",
                stagedRoot = staging,
                fileCount = 1,
                totalBytes = 32L,
                fingerprint = fp,
                overwriteProjectId = null
            )
            assertTrue(conflict is ProjectImportOutcome.DuplicateConflict)

            val overwritten = importer.finalizeWorkspaceImport(
                candidateId = "new-id-2",
                displayName = "StarterForge",
                stagedRoot = staging,
                fileCount = 1,
                totalBytes = 32L,
                fingerprint = fp,
                overwriteProjectId = imported.project.projectId
            )
            assertTrue(overwritten is ProjectImportOutcome.Imported)
            val result = (overwritten as ProjectImportOutcome.Imported).result
            assertNotNull(result.backedUpWorkspacePath)
            assertTrue(File(result.backedUpWorkspacePath!!, "build.gradle.kts").isFile)
        } finally {
            staging.deleteRecursively()
        }
    }

    @Test
    fun `safe patch manager applies patch creates backup rolls back and blocks traversal`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MinazRepository(context)
        val root = Files.createTempDirectory("patch_test").toFile()
        try {
            val props = File(root, "gradle.properties")
            props.writeText("org.gradle.jvmargs=-Xmx4096m\n")

            val safeProposal = RepairProposal(
                proposalId = "prop-1",
                title = "Tune Heap",
                targetRelativePath = "gradle.properties",
                originalContent = "org.gradle.jvmargs=-Xmx4096m\n",
                proposedContent = "org.gradle.jvmargs=-Xmx768m\n",
                unifiedDiff = "-Xmx4096m\n+Xmx768m",
                risk = RepairRisk.LOW,
                rationale = "Reduce heap size",
                isAiGenerated = false
            )
            val record = SafePatchManager.applyApprovedPatch(repo, "proj-patch", root, safeProposal)
            assertTrue(File(record.backupFilePath).isFile)
            assertEquals("org.gradle.jvmargs=-Xmx768m\n", props.readText())

            SafePatchManager.rollbackPatch(repo, record)
            assertEquals("org.gradle.jvmargs=-Xmx4096m\n", props.readText())

            val traversalProposal = safeProposal.copy(targetRelativePath = "../../outside.txt")
            var threw = false
            try {
                SafePatchManager.applyApprovedPatch(repo, "proj-patch", root, traversalProposal)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected SafePatchManager to block traversal outside project root", threw)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `toolchain manager enforces fail closed checksum and atomic rollback on swap failure`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MinazRepository(context)
        val manager = ToolchainManager(context, repo)

        // F-04 fail-closed: blank checksum rejected even when sealed
        val unverified = ToolchainCompatibilityResolver.sealManifestItem(
            ToolchainManifestItem(
                id = "bad-tool",
                componentName = "Unverified Tool",
                version = "1.0",
                componentType = "GRADLE",
                architecture = "noarch",
                downloadUrl = "https://example.com/tool.zip",
                expectedSha256 = "",
                estimatedSizeBytes = 100L,
                requiredStorageMb = 1,
                license = "Apache-2.0",
                compatibilityNotes = "None",
                isBionicCompatibleOnStockAndroid = true
            )
        )
        assertNull(manager.resolveVerifiedPackageSpec(unverified))
        assertTrue(manager.downloadAndInstall(unverified).isFailure)

        // F-05 atomic swap preserving existing toolchain on swap failure
        val targetDir = File(repo.toolchainsDir, "gradle/atomic-test").apply { mkdirs() }
        File(targetDir, "marker.txt").writeText("original_working_toolchain")
        val rollbackDir = File(repo.toolchainsDir, "gradle/atomic-test.rollback")
        val missingStaging = File(repo.toolchainsDir, "staging_nonexistent_dir")
        val validItem = ToolchainCompatibilityResolver.createVerifiedGradleItem("8.11.1")

        var swappedFailed = false
        try {
            // Attempting swap where staging does not exist -> copyRecursively/exists fails cleanly?
            // Force a DB/copy failure by passing a file instead of directory for installTargetDir parent conflict
            val fileBlockingCopy = File(missingStaging.absolutePath).apply { writeText("not_a_dir") }
            val destFileTarget = File(targetDir, "")
            // Actually stagingDir doesn't have bin/gradle; if we make installTargetDir unreadable or copy fails:
            fileBlockingCopy.delete()
            // Call installWithRollback with a staging dir containing a file whose copy to target fails or verify backup dir works
            // Simpler: point staging to a non-existent path -> copyRecursively throws NoSuchFileException!
            manager.installWithRollback(
                item = validItem,
                stagingDir = File(repo.toolchainsDir, "does_not_exist_12345"),
                installTargetDir = targetDir,
                rollbackDir = rollbackDir,
                sourceUrl = validItem.downloadUrl,
                sha256 = "0".repeat(64),
                verificationStatus = "VERIFIED_SHA256"
            )
        } catch (_: Exception) {
            swappedFailed = true
        }
        assertTrue("Expected installWithRollback to throw on invalid staging", swappedFailed)
        assertTrue("Expected original marker file restored by rollback", File(targetDir, "marker.txt").readText() == "original_working_toolchain")
        targetDir.deleteRecursively()
        rollbackDir.deleteRecursively()
    }

    @Test
    fun `toolchain manager resolves missing project tools and deletes installed toolchains cleanly`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MinazRepository(context)
        val importer = ProjectImporter(context, repo)
        val manager = ToolchainManager(context, repo)

        val imported = importer.createNewAndroidGradleProject(
            appName = "ToolTestApp",
            packageName = "com.minaz.tooltest",
            useCompose = true,
            minSdk = 26
        )
        val scan = ProjectScanner().scanProject(
            projectId = imported.project.projectId,
            projectName = imported.project.projectName,
            rootDir = File(imported.project.projectRoot)
        )
        val reqs = RequirementsAnalyzer().analyze(scan, emptyList())
        val missingAll = manager.resolveDownloadableToolsForRequirements(reqs, emptyList())
        val missingIds = missingAll.map { it.id }.toSet()
        assertTrue(missingIds.contains("gradle-8.11.1"))
        assertTrue(missingIds.contains("temurin-jdk-17-aarch64"))
        assertTrue(missingIds.contains("cmdline-tools-latest"))

        val fakeGradleDir = File(repo.toolchainsDir, "gradle/8.11.1").apply { mkdirs() }
        File(fakeGradleDir, "bin.txt").writeText("gradle")
        val partFile = File(File(context.filesDir, "download_cache").apply { mkdirs() }, "gradle-8.11.1.part")
        partFile.writeText("partial")

        val installedEntity = ToolchainEntity(
            toolchainId = "gradle-8.11.1",
            componentName = "Gradle Distribution",
            componentVersion = "8.11.1",
            componentType = "GRADLE",
            architecture = "noarch (JVM)",
            installationPath = fakeGradleDir.absolutePath,
            sourceUrl = "https://services.gradle.org/distributions/gradle-8.11.1-bin.zip",
            checksum = "abc",
            verificationStatus = "VERIFIED_SHA256",
            installationStatus = "INSTALLED",
            installedAt = 100L
        )
        repo.upsertToolchain(installedEntity)

        val missingAfterInstall = manager.resolveDownloadableToolsForRequirements(reqs, listOf(installedEntity))
        assertFalse(missingAfterInstall.any { it.id == "gradle-8.11.1" })
        assertTrue(manager.getToolchainDiskSizeBytes(installedEntity) > 0L)

        manager.removeInstalledToolchain(installedEntity)
        assertFalse(fakeGradleDir.exists())
        assertFalse(partFile.exists())
        assertFalse(repo.getAllToolchains().any { it.toolchainId == "gradle-8.11.1" })
    }

    @Test
    fun `build orchestrator serializes builds and cancels running process tree cleanly`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MinazRepository(context)
        val orchestrator = BuildOrchestrator(context, repo)

        val workDir = Files.createTempDirectory("orch_test").toFile()
        try {
            repo.upsertProject(
                ProjectEntity(
                    projectId = "proj-orch",
                    projectName = "OrchApp",
                    projectRoot = workDir.absolutePath,
                    projectType = "Android Gradle Project",
                    buildSystem = "Gradle",
                    lastScannedAt = 100L,
                    lastBuiltAt = null,
                    createdAt = 100L,
                    updatedAt = 100L
                )
            )
            val plan = BuildPlan(
                planId = "plan-orch",
                projectId = "proj-orch",
                projectName = "OrchApp",
                buildAdapterName = "Gradle Android Adapter",
                buildVariant = "Debug",
                buildType = "debug",
                gradleTasks = listOf(":app:assembleDebug"),
                commandLine = listOf("/bin/sh", "-c", "echo line_one && sleep 10"),
                environmentVariables = emptyMap(),
                expectedOutputGlob = "app/build/outputs/apk/debug/*.apk",
                estimatedStorageMb = 10,
                checks = emptyList(),
                risks = emptyList(),
                canExecuteOnThisDevice = true,
                blockingReason = null
            )

            val buildDeferred = async(Dispatchers.IO) { orchestrator.executeBuild(plan, workDir, timeoutMinutes = 1L) }
            val deadlineMs = System.currentTimeMillis() + 3_000L
            while (!orchestrator.isBuildRunning() && System.currentTimeMillis() < deadlineMs) {
                delay(25L)
            }
            assertTrue("Build mutex should be locked while running", orchestrator.isBuildRunning())

            // Concurrent build trigger must be rejected immediately without corrupting state
            val concurrent = orchestrator.executeBuild(plan, workDir)
            assertEquals("FAILED", concurrent.buildStatus)
            assertEquals(-4, concurrent.exitCode)

            orchestrator.cancelActiveBuild()
            val finished = buildDeferred.await()
            assertEquals(BuildState.CANCELLED.name, finished.buildStatus)
            assertFalse(orchestrator.isBuildRunning())
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun `repository reconciles stale interrupted builds and active downloads on relaunch`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = MinazRepository(context)

        repo.upsertProject(
            ProjectEntity("proj-rec", "RecApp", "/tmp/rec", "Android Gradle", "Gradle", 1L, null, 1L, 1L)
        )
        repo.upsertBuild(
            BuildEntity(
                buildId = "stale-build-1",
                projectId = "proj-rec",
                buildAdapter = "Gradle Android Adapter",
                buildVariant = "Debug",
                buildType = "debug",
                buildStatus = "BUILDING",
                buildPlan = "gradle :app:assembleDebug",
                startTime = 100L,
                endTime = null,
                exitCode = null,
                errorSummary = null
            )
        )
        repo.upsertDownload(
            DownloadEntity(
                downloadId = "stale-dl-1",
                componentId = "gradle-8.11.1",
                downloadUrl = "https://services.gradle.org/distributions/gradle-8.11.1-bin.zip",
                destinationPath = "/tmp/dl.part",
                totalBytes = 1000L,
                downloadedBytes = 200L,
                checksum = "abc",
                status = "DOWNLOADING",
                createdAt = 100L,
                updatedAt = 100L
            )
        )

        val (bCount, dCount) = repo.reconcileInterruptedOperations()
        assertTrue(bCount >= 1)
        assertTrue(dCount >= 1)

        val reconciledBuild = repo.getBuild("stale-build-1")
        assertEquals("FAILED", reconciledBuild?.buildStatus)
        assertEquals(-5, reconciledBuild?.exitCode)

        val reconciledDl = repo.getDownload("stale-dl-1")
        assertEquals("PAUSED_ON_RELAUNCH", reconciledDl?.status)
    }
}
