package com.example.domain.validator

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import com.example.core.database.ToolchainEntity
import com.example.core.domain.BuildPlan
import com.example.core.domain.BuildRequirementsReport
import com.example.core.domain.DeviceRuntimeCapabilities
import com.example.core.domain.ProjectScanReport
import com.example.core.domain.RequirementStatus
import com.example.core.domain.ValidationCheckResult
import com.example.core.security.ElfInspector
import com.example.core.security.ElfLibcType
import com.example.engine.BuildAdapterRegistry
import com.example.toolchain.ToolchainCompatibilityResolver
import java.io.File
import java.util.UUID

/**
 * Probes real Android runtime execution constraints (RAM, storage, ABI, ELF libc Bionic vs glibc,
 * proot availability, thermal status, SELinux W^X, exact toolchain binary probes)
 * and creates an explicit BuildPlan before Build Approval.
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
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val selinuxBlocksDataExec = apiLevel >= Build.VERSION_CODES.Q
        val dalvikAvailable = File("/system/bin/dalvikvm").exists() || File("/system/bin/dalvikvm64").exists()

        val executableJava = findExecutableInToolchains(installedToolchains, "JDK", "bin/java")
            ?: findInPath("java")
        val executableGradle = findExecutableInToolchains(installedToolchains, "GRADLE", "bin/gradle")
            ?: findInPath("gradle")
        val prootPath = findExecutableInToolchains(installedToolchains, "PROOT", "bin/proot")
            ?: findInPath("proot")

        val javaElf = executableJava?.let { ElfInspector.inspectBinary(File(it), primaryAbi) }

        val thermalLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            when (pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) {
                PowerManager.THERMAL_STATUS_NONE, PowerManager.THERMAL_STATUS_LIGHT -> "Nominal"
                PowerManager.THERMAL_STATUS_MODERATE -> "Warm (Moderate)"
                PowerManager.THERMAL_STATUS_SEVERE -> "Hot (Severe Throttling)"
                else -> "Critical Thermal Limit"
            }
        } else {
            "Nominal"
        }

        val notes = mutableListOf<String>()
        if (selinuxBlocksDataExec) {
            notes += "Android API $apiLevel enforces SELinux W^X on app data dirs; native binaries in filesDir require Bionic compatibility or proot/Termux."
        }
        if (javaElf != null) {
            notes += javaElf.summary
            if (javaElf.libcType == ElfLibcType.GLIBC && prootPath == null) {
                notes += "Detected glibc Java binary without proot sysroot — cannot execute directly under Android Bionic."
            }
        }
        if (totalRamMb < 3072 || memInfo.lowMemory) {
            notes += "Device memory constrained ($availRamMb MB free / $totalRamMb MB total); D8/Kotlin workers may trigger LMKD kills."
        }
        if (executableJava == null) {
            notes += "No ARM64 Bionic Java runtime detected in installed toolchains or PATH."
        }

        return DeviceRuntimeCapabilities(
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidApiLevel = apiLevel,
            androidRelease = Build.VERSION.RELEASE ?: "Unknown",
            primaryAbi = primaryAbi,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            freeStorageMb = freeStorageMb,
            selinuxBlocksDataDirExec = selinuxBlocksDataExec,
            dalvikVmAvailable = dalvikAvailable,
            executableJavaPath = executableJava,
            executableGradlePath = executableGradle,
            notes = notes,
            prootPath = prootPath,
            javaElfSummary = javaElf?.summary,
            thermalStatus = thermalLabel,
            isLowMemory = memInfo.lowMemory || availRamMb < 500L
        )
    }

    fun validateAndCreateBuildPlan(
        scan: ProjectScanReport,
        requirements: BuildRequirementsReport,
        selectedVariant: String,
        installedToolchains: List<ToolchainEntity>,
        capabilities: DeviceRuntimeCapabilities,
        includeLintTask: Boolean = false
    ): BuildPlan {
        val assessment = scan.capabilityAssessment ?: BuildAdapterRegistry.assessCapability(scan)
        val adapter = BuildAdapterRegistry.selectAdapter(scan)
        val checks = mutableListOf<ValidationCheckResult>()
        val risks = mutableListOf<String>()

        // 1. Honest Project Capability Matrix check (F-08)
        checks += ValidationCheckResult(
            name = "Project & Ecosystem Capability",
            passed = assessment.canBuildOnDevice,
            blocking = true,
            detail = "${assessment.adapterStatus}: ${assessment.reason}"
        )

        // 2. Variant & task derivation
        val tasks = adapter.deriveTasks(scan, selectedVariant, includeLintTask)
        checks += ValidationCheckResult(
            name = "Build Task Derivation",
            passed = tasks.isNotEmpty(),
            blocking = true,
            detail = if (tasks.isNotEmpty()) "Tasks: ${tasks.joinToString(" ")}" else "No executable task derived for ${scan.primaryType.displayName}."
        )

        // 3. Storage check
        val minRequiredStorageMb = requirements.totalEstimatedStorageMb.coerceAtLeast(350)
        val storageOk = capabilities.freeStorageMb >= minRequiredStorageMb
        checks += ValidationCheckResult(
            name = "Internal Storage Check",
            passed = storageOk,
            blocking = true,
            detail = "${capabilities.freeStorageMb} MB free (estimated $minRequiredStorageMb MB needed)."
        )

        // 4. Memory & thermal telemetry check
        val ramOk = capabilities.availableRamMb >= 600L && !capabilities.isLowMemory
        checks += ValidationCheckResult(
            name = "Device Memory & Thermal Check",
            passed = ramOk,
            blocking = false,
            detail = "${capabilities.availableRamMb} MB free RAM • Thermal: ${capabilities.thermalStatus}."
        )
        if (!ramOk) {
            risks += "Low free RAM (${capabilities.availableRamMb} MB) increases OOM risk during Kotlin/D8 compilation."
        }

        // 5. Toolchain version & exact Gradle wrapper compatibility check (F-03)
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
                else -> "AGP/Gradle/JDK constraints aligned."
            }
        )

        checks += ValidationCheckResult(
            name = "Required Toolchains Installed",
            passed = missingMandatory.isEmpty(),
            blocking = true,
            detail = if (missingMandatory.isEmpty()) {
                "All mandatory toolchains present."
            } else {
                "Missing: ${missingMandatory.joinToString { "${it.componentName} (${it.requiredVersion})" }}"
            }
        )

        // 6. Real Executable Runtime & ELF Compatibility Probe (F-01)
        val reqJdkMajor = requirements.items.firstOrNull { "JDK" in it.componentName }?.requiredVersion?.toIntOrNull()
        val exactJdkEntity = if (reqJdkMajor != null) {
            ToolchainCompatibilityResolver.findCompatibleJdk(installedToolchains, reqJdkMajor)
        } else null
        val resolvedJavaPath = exactJdkEntity?.let { findExecutableInToolchains(listOf(it), "JDK", "bin/java") }
            ?: capabilities.executableJavaPath

        val javaElf = resolvedJavaPath?.let { ElfInspector.inspectBinary(File(it), capabilities.primaryAbi) }
        val canExecBinary = resolvedJavaPath != null &&
            (javaElf == null || javaElf.canRunNativelyOnAndroid || capabilities.prootPath != null) &&
            isBinaryActuallyExecutable(resolvedJavaPath)

        checks += ValidationCheckResult(
            name = "On-Device JVM / ELF Execution Probe",
            passed = canExecBinary,
            blocking = true,
            detail = when {
                resolvedJavaPath == null -> "No ARM64 Bionic Java runtime installed on device."
                javaElf != null && javaElf.libcType == ElfLibcType.GLIBC && capabilities.prootPath == null ->
                    "JDK at $resolvedJavaPath links glibc (${javaElf.interpreter}); blocked on Android Bionic without proot backend."
                !canExecBinary && capabilities.selinuxBlocksDataDirExec ->
                    "Java at $resolvedJavaPath blocked by Android API ${capabilities.androidApiLevel} SELinux W^X execve() restriction."
                !canExecBinary -> "Java binary at $resolvedJavaPath failed live '-version' execution probe."
                else -> "Verified live Java execution at $resolvedJavaPath."
            }
        )

        // 7. Build Script Security Check
        val sec = scan.securityReport
        if (sec.requiresExplicitSecurityAck) {
            risks += "Untrusted script audit: ${sec.findings.size} finding(s), ${sec.externalRepositories.size} external repo(s), ${sec.customPlugins.size} custom plugin(s)."
        }
        checks += ValidationCheckResult(
            name = "Build Script Security Audit",
            passed = true,
            blocking = false,
            detail = if (sec.requiresExplicitSecurityAck) {
                "Requires per-project-hash approval (${sec.findings.size} script risk findings)."
            } else {
                "No high-risk script constructs detected."
            }
        )

        val exactGradleEntity = ToolchainCompatibilityResolver.findExactOrCompatibleGradle(installedToolchains, scan.gradleVersion)
        val exactGradlePath = exactGradleEntity?.let { findExecutableInToolchains(listOf(it), "GRADLE", "bin/gradle") }
            ?: capabilities.executableGradlePath
        val effectiveCaps = capabilities.copy(
            executableJavaPath = resolvedJavaPath,
            executableGradlePath = exactGradlePath
        )

        val blockingFailure = checks.firstOrNull { it.blocking && !it.passed }
        val commandLine = if (assessment.canBuildOnDevice) {
            adapter.buildCommandLine(scan, tasks, effectiveCaps)
        } else {
            emptyList()
        }
        val envVars = buildMap {
            resolvedJavaPath?.let { javaPath ->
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
            expectedOutputGlob = "app/build/outputs/apk/$buildType/*.apk",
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

    private fun findInPath(binaryName: String): String? = BuildAdapterRegistry.findBinaryInPath(binaryName)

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
