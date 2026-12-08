package com.example.domain.validator

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import com.example.core.database.ToolchainEntity
import com.example.core.domain.BuildPlan
import com.example.core.domain.BuildRequirementsReport
import com.example.core.domain.BuildSystem
import com.example.core.domain.DeviceRuntimeCapabilities
import com.example.core.domain.ProjectScanReport
import com.example.core.domain.ProjectType
import com.example.core.domain.RequirementStatus
import com.example.core.domain.ValidationCheckResult
import com.example.engine.BuildAdapterRegistry
import java.io.File
import java.util.UUID

/**
 * Probes real Android runtime execution constraints (RAM, storage, ABI, SELinux W^X, installed binaries)
 * and builds an explicit, pre-validated BuildPlan before Build Approval.
 */
class EnvironmentValidator(private val context: Context) {

    fun probeDeviceCapabilities(installedToolchains: List<ToolchainEntity>): DeviceRuntimeCapabilities {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val stat = StatFs(context.filesDir.absolutePath)
        val freeStorageMb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024L * 1024L)
        val totalRamMb = memInfo.totalMem / (1024L * 1024L)
        val availRamMb = memInfo.availMem / (1024L * 1024L)

        val apiLevel = Build.VERSION.SDK_INT
        val selinuxBlocksDataExec = apiLevel >= Build.VERSION_CODES.Q
        val dalvikAvailable = File("/system/bin/dalvikvm").exists() || File("/system/bin/dalvikvm64").exists()

        val executableJava = findExecutableInToolchains(installedToolchains, "JDK", "bin/java")
            ?: findInPath("java")
        val executableGradle = findExecutableInToolchains(installedToolchains, "GRADLE", "bin/gradle")
            ?: findInPath("gradle")

        val notes = mutableListOf<String>()
        if (selinuxBlocksDataExec) {
            notes += "Android API $apiLevel enforces SELinux W^X on app data dirs; downloaded ELF binaries in filesDir cannot execve() directly."
        }
        if (totalRamMb < 3072) {
            notes += "Device total RAM (${totalRamMb} MB) is below 3 GB; Gradle/D8 builds may trigger LMKD kills."
        }
        if (executableJava == null) {
            notes += "No executable ARM64 Bionic Java runtime detected in app toolchains or PATH."
        }

        return DeviceRuntimeCapabilities(
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidApiLevel = apiLevel,
            androidRelease = Build.VERSION.RELEASE ?: "Unknown",
            primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            freeStorageMb = freeStorageMb,
            selinuxBlocksDataDirExec = selinuxBlocksDataExec,
            dalvikVmAvailable = dalvikAvailable,
            executableJavaPath = executableJava,
            executableGradlePath = executableGradle,
            notes = notes
        )
    }

    fun validateAndCreateBuildPlan(
        scan: ProjectScanReport,
        requirements: BuildRequirementsReport,
        selectedVariant: String,
        installedToolchains: List<ToolchainEntity>,
        capabilities: DeviceRuntimeCapabilities
    ): BuildPlan {
        val adapter = BuildAdapterRegistry.selectAdapter(scan)
        val checks = mutableListOf<ValidationCheckResult>()
        val risks = mutableListOf<String>()

        // 1. Project type & adapter check
        val supportedType = scan.primaryType != ProjectType.UNKNOWN && scan.primaryType != ProjectType.UNITY_RAW
        checks += ValidationCheckResult(
            name = "Project & Adapter Compatibility",
            passed = supportedType,
            blocking = true,
            detail = when (scan.primaryType) {
                ProjectType.UNITY_RAW -> "Raw Unity projects require external Unity Editor export to an Android Gradle project."
                ProjectType.UNKNOWN -> "No recognized Android/Gradle/Flutter/RN/CMake build files found."
                else -> "Selected adapter: ${adapter.adapterName} for ${scan.primaryType.displayName}."
            }
        )

        // 2. Variant & task derivation
        val tasks = adapter.deriveTasks(scan, selectedVariant)
        checks += ValidationCheckResult(
            name = "Build Task Derivation",
            passed = tasks.isNotEmpty(),
            blocking = true,
            detail = if (tasks.isNotEmpty()) "Tasks: ${tasks.joinToString(" ")}" else "No assemble task could be derived."
        )

        // 3. Storage check
        val minRequiredStorageMb = requirements.totalEstimatedStorageMb.coerceAtLeast(350)
        val storageOk = capabilities.freeStorageMb >= minRequiredStorageMb
        checks += ValidationCheckResult(
            name = "Internal Storage Check",
            passed = storageOk,
            blocking = true,
            detail = "${capabilities.freeStorageMb} MB free (estimated ${minRequiredStorageMb} MB needed)."
        )

        // 4. Memory check
        val ramOk = capabilities.availableRamMb >= 600L
        checks += ValidationCheckResult(
            name = "Device Memory Check",
            passed = ramOk,
            blocking = false,
            detail = "${capabilities.availableRamMb} MB available of ${capabilities.totalRamMb} MB total RAM."
        )
        if (!ramOk) {
            risks += "Low free RAM (${capabilities.availableRamMb} MB) increases OOM risk during Kotlin/D8 compilation."
        }

        // 5. Toolchain presence & compatibility check
        val incompatibleItems = requirements.items.filter { it.status == RequirementStatus.INCOMPATIBLE }
        val missingMandatory = requirements.items.filter { it.isMandatory && it.status == RequirementStatus.MISSING }
        val unsupportedMandatory = requirements.items.filter { it.isMandatory && it.status == RequirementStatus.UNSUPPORTED }

        checks += ValidationCheckResult(
            name = "Version Compatibility Matrix",
            passed = incompatibleItems.isEmpty() && unsupportedMandatory.isEmpty(),
            blocking = true,
            detail = when {
                incompatibleItems.isNotEmpty() -> "Incompatible: ${incompatibleItems.joinToString { it.componentName }}"
                unsupportedMandatory.isNotEmpty() -> "Unsupported on mobile host: ${unsupportedMandatory.joinToString { it.componentName }}"
                else -> "All detected AGP/Gradle/JDK constraints are mutually compatible."
            }
        )

        checks += ValidationCheckResult(
            name = "Required Toolchains Installed",
            passed = missingMandatory.isEmpty(),
            blocking = true,
            detail = if (missingMandatory.isEmpty()) {
                "All mandatory toolchains are present."
            } else {
                "Missing: ${missingMandatory.joinToString { "${it.componentName} (${it.requiredVersion})" }}"
            }
        )

        // 6. Real Executable Runtime Probe (JDK + Gradle + SELinux W^X)
        val execJava = capabilities.executableJavaPath
        val hasExecJava = execJava != null
        val canExecBinary = execJava != null && isBinaryActuallyExecutable(execJava)
        checks += ValidationCheckResult(
            name = "On-Device JVM / Process Execution Probe",
            passed = canExecBinary,
            blocking = true,
            detail = when {
                !hasExecJava -> "No executable 'java' runtime installed on device."
                !canExecBinary && capabilities.selinuxBlocksDataDirExec ->
                    "Installed Java at ${capabilities.executableJavaPath} cannot be executed due to Android API ${capabilities.androidApiLevel} SELinux W^X policy or missing glibc."
                !canExecBinary -> "Java binary at ${capabilities.executableJavaPath} failed live -version execution probe."
                else -> "Verified live Java execution at ${capabilities.executableJavaPath}."
            }
        )

        // 7. Build Script Security Check
        val sec = scan.securityReport
        if (sec.requiresExplicitSecurityAck) {
            risks += "Untrusted script audit: ${sec.findings.size} finding(s), ${sec.externalRepositories.size} external repository URL(s), ${sec.customPlugins.size} custom plugin(s)."
        }
        checks += ValidationCheckResult(
            name = "Build Script Security Audit",
            passed = true,
            blocking = false,
            detail = if (sec.requiresExplicitSecurityAck) {
                "Requires explicit user approval (${sec.findings.size} script risk findings)."
            } else {
                "No high-risk script constructs detected."
            }
        )

        val blockingFailure = checks.firstOrNull { it.blocking && !it.passed }
        val commandLine = adapter.buildCommandLine(scan, tasks, capabilities)
        val envVars = buildMap {
            capabilities.executableJavaPath?.let { javaPath ->
                File(javaPath).parentFile?.parentFile?.absolutePath?.let { put("JAVA_HOME", it) }
            }
            installedToolchains.firstOrNull { it.componentType == "ANDROID_PLATFORM" }?.let {
                put("ANDROID_HOME", File(it.installationPath).parentFile?.absolutePath ?: it.installationPath)
            }
            put("GRADLE_USER_HOME", File(context.filesDir, "gradle_home").absolutePath)
        }

        val buildType = if (selectedVariant.endsWith("Release", ignoreCase = true)) "release" else "debug"
        return BuildPlan(
            planId = UUID.randomUUID().toString(),
            projectId = scan.projectId,
            projectName = scan.projectName,
            buildAdapterName = adapter.adapterName,
            buildVariant = selectedVariant,
            buildType = buildType,
            gradleTasks = tasks,
            commandLine = commandLine,
            environmentVariables = envVars,
            expectedOutputGlob = "app/build/outputs/apk/${buildType}/*.apk",
            estimatedStorageMb = minRequiredStorageMb,
            checks = checks,
            risks = risks + requirements.buildRisks,
            canExecuteOnThisDevice = blockingFailure == null,
            blockingReason = blockingFailure?.detail
        )
    }

    private fun findExecutableInToolchains(
        toolchains: List<ToolchainEntity>,
        type: String,
        relBinary: String
    ): String? {
        return toolchains.filter { it.componentType == type && it.installationStatus == "INSTALLED" }
            .firstNotNullOfOrNull { tc ->
                val base = File(tc.installationPath)
                val direct = File(base, relBinary)
                if (direct.isFile) return@firstNotNullOfOrNull direct.absolutePath
                base.listFiles()?.firstOrNull { it.isDirectory }?.let { sub ->
                    val nested = File(sub, relBinary)
                    if (nested.isFile) nested.absolutePath else null
                }
            }
    }

    private fun findInPath(binaryName: String): String? {
        val path = System.getenv("PATH") ?: return null
        return path.split(File.pathSeparator)
            .map { File(it, binaryName) }
            .firstOrNull { it.isFile && it.canExecute() }
            ?.absolutePath
    }

    private fun isBinaryActuallyExecutable(binaryPath: String): Boolean {
        return runCatching {
            val proc = ProcessBuilder(binaryPath, "-version")
                .redirectErrorStream(true)
                .start()
            val exited = proc.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)
            if (!exited) {
                proc.destroyForcibly()
                false
            } else {
                proc.exitValue() == 0
            }
        }.getOrDefault(false)
    }
}
