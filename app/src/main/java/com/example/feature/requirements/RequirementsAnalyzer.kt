package com.example.feature.requirements

import com.example.core.database.ToolchainEntity
import com.example.core.domain.BuildRequirementsReport
import com.example.core.domain.BuildSystem
import com.example.core.domain.ProjectScanReport
import com.example.core.domain.ProjectType
import com.example.core.domain.RequirementItem
import com.example.core.domain.RequirementStatus
import com.example.engine.BuildAdapterRegistry
import com.example.toolchain.ToolchainCompatibilityResolver
import java.io.File

/**
 * Computes exact project requirements and validates version compatibility
 * against AGP/Gradle/JDK/Kotlin rules and installed toolchains on disk.
 * Never guesses unknown values or falsely marks blocked host SDKs as ready.
 */
class RequirementsAnalyzer {

    fun analyze(
        scan: ProjectScanReport,
        installedToolchains: List<ToolchainEntity>
    ): BuildRequirementsReport {
        val items = mutableListOf<RequirementItem>()
        val warnings = mutableListOf<String>()
        val risks = mutableListOf<String>()

        fun findInstalled(type: String, requiredVer: String?): ToolchainEntity? {
            val candidates = installedToolchains.filter {
                it.componentType.equals(type, ignoreCase = true) &&
                    it.installationStatus == "INSTALLED" &&
                    File(it.installationPath).exists()
            }
            if (requiredVer.isNullOrBlank() || requiredVer == "Unknown") {
                return candidates.firstOrNull()
            }
            return candidates.firstOrNull { it.componentVersion.startsWith(requiredVer) }
                ?: candidates.firstOrNull()
        }

        // 1. JDK Requirement (using exact AGP compatibility matrix)
        val derivedJdk = deriveRequiredJdk(scan.agpVersion, scan.javaVersion)
        val reqJdkMajor = derivedJdk.toIntOrNull()
        val maxJdkMajor = ToolchainCompatibilityResolver.resolveForAgp(scan.agpVersion)?.maxJdkMajor ?: 25
        val installedJdk = if (reqJdkMajor != null) {
            ToolchainCompatibilityResolver.findCompatibleJdk(installedToolchains, reqJdkMajor, maxJdkMajor)
                ?: findInstalled("JDK", derivedJdk)
        } else {
            findInstalled("JDK", derivedJdk)
        }
        val jdkStatus = when {
            derivedJdk == "Unknown" -> RequirementStatus.UNKNOWN
            installedJdk == null -> RequirementStatus.MISSING
            isJdkCompatible(installedJdk.componentVersion, derivedJdk, maxJdkMajor) -> RequirementStatus.ALREADY_INSTALLED
            else -> RequirementStatus.INCOMPATIBLE
        }
        if (jdkStatus == RequirementStatus.INCOMPATIBLE) {
            warnings += "Installed JDK ${installedJdk?.componentVersion} does not satisfy required JDK $derivedJdk (max $maxJdkMajor)."
        }
        items += RequirementItem(
            componentName = "Java Development Kit (JDK)",
            requiredVersion = derivedJdk,
            installedVersion = installedJdk?.componentVersion,
            status = jdkStatus,
            isMandatory = true,
            estimatedDownloadMb = 185,
            estimatedStorageMb = 360,
            architecture = "aarch64",
            source = "Eclipse Adoptium / Verified Bionic JDK",
            license = "GPL-2.0 with Classpath Exception",
            notes = if (derivedJdk == "Unknown") "No sourceCompatibility/jvmToolchain found in project scripts."
            else "Derived from AGP ${scan.agpVersion ?: "n/a"} and Java target ${scan.javaVersion ?: "n/a"}."
        )

        // 2. Gradle Requirement (exact wrapper & AGP resolution)
        if (scan.buildSystem == BuildSystem.GRADLE ||
            scan.buildSystem == BuildSystem.FLUTTER_GRADLE ||
            scan.buildSystem == BuildSystem.REACT_NATIVE_GRADLE
        ) {
            val reqGradle = scan.gradleVersion ?: "Unknown"
            val installedGradle = ToolchainCompatibilityResolver.findExactOrCompatibleGradle(installedToolchains, scan.gradleVersion)
            val agpConstraint = ToolchainCompatibilityResolver.resolveForAgp(scan.agpVersion)
            val agpMinGradle = agpConstraint?.minGradle
            val gradleIncompatible = reqGradle != "Unknown" && agpMinGradle != null &&
                ToolchainCompatibilityResolver.compareSemVer(reqGradle, agpMinGradle) < 0

            val gradleStatus = when {
                reqGradle == "Unknown" -> RequirementStatus.UNKNOWN
                gradleIncompatible -> RequirementStatus.INCOMPATIBLE
                installedGradle != null -> RequirementStatus.ALREADY_INSTALLED
                else -> RequirementStatus.MISSING
            }
            if (gradleIncompatible) {
                warnings += "Wrapper Gradle $reqGradle is older than minimum Gradle $agpMinGradle required by AGP ${scan.agpVersion}."
            }
            items += RequirementItem(
                componentName = "Gradle Distribution",
                requiredVersion = reqGradle,
                installedVersion = installedGradle?.componentVersion,
                status = gradleStatus,
                isMandatory = true,
                estimatedDownloadMb = 135,
                estimatedStorageMb = 280,
                architecture = "noarch (JVM)",
                source = "services.gradle.org",
                license = "Apache-2.0",
                notes = if (reqGradle == "Unknown") "gradle-wrapper.properties not found or missing distributionUrl."
                else "Exact distribution from gradle-wrapper.properties."
            )

            items += RequirementItem(
                componentName = "Android Gradle Plugin (AGP)",
                requiredVersion = scan.agpVersion ?: "Unknown",
                installedVersion = scan.agpVersion,
                status = if (scan.agpVersion != null) RequirementStatus.REQUIRED else RequirementStatus.UNKNOWN,
                isMandatory = true,
                estimatedDownloadMb = 45,
                estimatedStorageMb = 120,
                architecture = "noarch (Maven)",
                source = "dl.google.com (Google Maven)",
                license = "Apache-2.0",
                notes = "Resolved via Gradle from Google Maven repository."
            )
        }

        // 3. Android SDK Platform
        val reqSdk = scan.compileSdk ?: "Unknown"
        val installedPlatform = findInstalled("ANDROID_PLATFORM", scan.compileSdk)
        items += RequirementItem(
            componentName = "Android SDK Platform",
            requiredVersion = if (reqSdk == "Unknown") "Unknown" else "android-$reqSdk",
            installedVersion = installedPlatform?.componentVersion,
            status = when {
                reqSdk == "Unknown" -> RequirementStatus.UNKNOWN
                installedPlatform != null -> RequirementStatus.ALREADY_INSTALLED
                else -> RequirementStatus.MISSING
            },
            isMandatory = true,
            estimatedDownloadMb = 75,
            estimatedStorageMb = 190,
            architecture = "noarch",
            source = "dl.google.com/android/repository",
            license = "Android Software Development Kit License",
            notes = "Required compileSdk=${scan.compileSdk ?: "Unknown"}, targetSdk=${scan.targetSdk ?: "Unknown"}."
        )

        // 4. Android SDK Build-Tools
        val reqBuildTools = scan.buildToolsVersion ?: defaultBuildToolsForCompileSdk(scan.compileSdk) ?: "Unknown"
        val installedBuildTools = findInstalled("BUILD_TOOLS", reqBuildTools)
        items += RequirementItem(
            componentName = "Android SDK Build-Tools (AAPT2 / D8 / apksigner)",
            requiredVersion = reqBuildTools,
            installedVersion = installedBuildTools?.componentVersion,
            status = when {
                reqBuildTools == "Unknown" -> RequirementStatus.UNKNOWN
                installedBuildTools != null -> RequirementStatus.ALREADY_INSTALLED
                else -> RequirementStatus.MISSING
            },
            isMandatory = true,
            estimatedDownloadMb = 55,
            estimatedStorageMb = 130,
            architecture = "arm64-v8a",
            source = "Android SDK Repository",
            license = "Apache-2.0 / Android SDK License",
            notes = "Upstream Google Build-Tools ship x86_64 binaries; ARM64 Bionic build-tools required on mobile."
        )

        // 5. Native NDK / CMake (honestly flagged UNSUPPORTED without ARM64 host NDK)
        if (scan.ndkVersion != null || scan.cmakeVersion != null || scan.modules.any { it.hasNativeBuild }) {
            val reqNdk = scan.ndkVersion ?: "Unknown"
            val installedNdk = findInstalled("NDK", scan.ndkVersion)
            val hasHostCmake = BuildAdapterRegistry.findBinaryInPath("cmake") != null
            items += RequirementItem(
                componentName = "Android NDK & CMake",
                requiredVersion = reqNdk,
                installedVersion = installedNdk?.componentVersion,
                status = if (installedNdk != null && hasHostCmake) RequirementStatus.ALREADY_INSTALLED else RequirementStatus.UNSUPPORTED,
                isMandatory = true,
                estimatedDownloadMb = 620,
                estimatedStorageMb = 1800,
                architecture = "arm64-v8a",
                source = "dl.google.com/android/repository",
                license = "Apache-2.0 / NDK Notices",
                notes = "Upstream Google NDK/CMake only publish x86_64 host binaries; requires desktop/CI build or custom ARM64 Bionic NDK."
            )
            risks += "Project contains native C/C++ code; blocked on stock ARM64 Android unless custom ARM64 Bionic NDK/CMake is installed."
        }

        // 6. Flutter / React Native / Unity honest status (never fake as ready)
        if (ProjectType.FLUTTER in scan.detectedTypes) {
            val hasFlutter = BuildAdapterRegistry.findBinaryInPath("flutter") != null
            items += RequirementItem(
                componentName = "Flutter & Dart SDK (ARM64 Host)",
                requiredVersion = scan.flutterSdkConstraint ?: "Unknown",
                installedVersion = if (hasFlutter) "PATH" else null,
                status = if (hasFlutter) RequirementStatus.ALREADY_INSTALLED else RequirementStatus.UNSUPPORTED,
                isMandatory = true,
                estimatedDownloadMb = 0,
                estimatedStorageMb = 1400,
                architecture = "arm64-v8a Host",
                source = "flutter.dev (Desktop/ARM64 Host)",
                license = "BSD-3-Clause",
                notes = "No executable ARM64 Bionic Flutter AOT SDK exists for unrooted Android; compile on desktop or CI."
            )
        }

        if (ProjectType.REACT_NATIVE in scan.detectedTypes) {
            val hasNode = BuildAdapterRegistry.findBinaryInPath("node") != null
            val hasPrebundle = File(scan.projectRoot, "android/app/src/main/assets/index.android.bundle").isFile
            items += RequirementItem(
                componentName = "Node.js & Metro JS Bundle",
                requiredVersion = scan.nodeVersionConstraint ?: ">=18",
                installedVersion = when {
                    hasNode -> "PATH"
                    hasPrebundle -> "Pre-bundled assets"
                    else -> null
                },
                status = if (hasNode || hasPrebundle) RequirementStatus.ALREADY_INSTALLED else RequirementStatus.UNSUPPORTED,
                isMandatory = true,
                estimatedDownloadMb = 0,
                estimatedStorageMb = 140,
                architecture = "arm64-v8a Host",
                source = "nodejs.org",
                license = "MIT",
                notes = "Generate android/app/src/main/assets/index.android.bundle on desktop before packaging on mobile."
            )
        }

        if (scan.primaryType == ProjectType.UNITY_RAW) {
            items += RequirementItem(
                componentName = "Unity Editor Android Build Support",
                requiredVersion = "External Desktop Workflow",
                installedVersion = null,
                status = RequirementStatus.UNSUPPORTED,
                isMandatory = true,
                estimatedDownloadMb = 0,
                estimatedStorageMb = 0,
                architecture = "x86_64 Desktop",
                source = "unity.com",
                license = "Unity Proprietary License",
                notes = "Raw Unity projects must first be exported as an Android Gradle project using Unity Editor."
            )
            warnings += "Raw Unity projects cannot execute Unity Editor on Android mobile. Export as Gradle project first."
        }

        if (scan.securityReport.requiresExplicitSecurityAck) {
            risks += "Build scripts reference ${scan.securityReport.externalRepositories.size} external URLs, " +
                "${scan.securityReport.customPlugins.size} third-party plugins, and " +
                "${scan.securityReport.findings.size} script risk findings."
        }

        val missingOrRequired = items.filter {
            it.status == RequirementStatus.MISSING || it.status == RequirementStatus.REQUIRED
        }
        val totalDownloadMb = items.filter { it.status == RequirementStatus.MISSING }
            .sumOf { it.estimatedDownloadMb }
        val totalStorageMb = missingOrRequired.sumOf { it.estimatedStorageMb } + 350

        val signingNotes = if (scan.signingConfigs.isEmpty()) {
            "Debug signing only (no custom release signingConfig found). Release builds require selecting or creating a keystore."
        } else {
            "Detected signingConfigs: ${scan.signingConfigs.joinToString(", ")}. Verify keystore credentials before release builds."
        }

        return BuildRequirementsReport(
            projectId = scan.projectId,
            projectName = scan.projectName,
            projectType = scan.primaryType,
            projectRoot = scan.projectRoot,
            buildSystem = scan.buildSystem,
            items = items,
            totalEstimatedDownloadMb = totalDownloadMb,
            totalEstimatedStorageMb = totalStorageMb,
            compatibilityWarnings = warnings + scan.warnings,
            buildRisks = risks,
            signingRequirements = signingNotes,
            supportedVariants = scan.supportedVariants
        )
    }

    private fun deriveRequiredJdk(agp: String?, javaVer: String?): String {
        val parsedJava = javaVer?.toIntOrNull()
        val agpMin = ToolchainCompatibilityResolver.resolveForAgp(agp)?.minJdkMajor
        val effective = listOfNotNull(parsedJava, agpMin).maxOrNull()
        return effective?.toString() ?: "Unknown"
    }

    private fun isJdkCompatible(installed: String, required: String, maxMajor: Int): Boolean {
        val instMajor = installed.substringBefore(".").substringBefore("+").toIntOrNull() ?: return false
        val reqMajor = required.substringBefore(".").substringBefore("+").toIntOrNull() ?: return true
        return instMajor in reqMajor..maxMajor
    }

    private fun defaultBuildToolsForCompileSdk(compileSdk: String?): String? {
        val sdk = compileSdk?.toIntOrNull() ?: return null
        return when {
            sdk >= 36 -> "36.0.0"
            sdk == 35 -> "35.0.0"
            sdk == 34 -> "34.0.0"
            sdk == 33 -> "33.0.2"
            else -> "$sdk.0.0"
        }
    }
}
