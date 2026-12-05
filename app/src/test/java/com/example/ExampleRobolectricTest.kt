package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.database.MinazDatabase
import com.example.core.database.ProjectEntity
import com.example.core.database.ToolchainEntity
import com.example.core.domain.ProjectType
import com.example.core.domain.RepairProposal
import com.example.core.domain.RepairRisk
import com.example.core.security.CredentialStore
import com.example.data.repository.MinazRepository
import com.example.feature.apkdelivery.SigningManager
import com.example.feature.erroranalysis.SafePatchManager
import com.example.feature.projectimport.ProjectImporter
import com.example.feature.projectscan.ProjectScanner
import com.example.feature.requirements.RequirementsAnalyzer
import com.example.toolchain.ToolchainManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `signing manager creates valid pkcs12 keystore and inspects certificate`() {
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
        assertEquals("release", info.alias)
        assertEquals("PKCS12", info.keystoreType)
        assertTrue(info.sha256Fingerprint.isNotBlank())

        val reloaded = mgr.inspectKeystore(File(info.filePath), pass)
        assertEquals(1, reloaded.size)
        assertEquals(info.sha256Fingerprint, reloaded.first().sha256Fingerprint)
    }

    @Test
    fun `project importer creates real android gradle project and scanner detects it`() = runTest {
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
}
