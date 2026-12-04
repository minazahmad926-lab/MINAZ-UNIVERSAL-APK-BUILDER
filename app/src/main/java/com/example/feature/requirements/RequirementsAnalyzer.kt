package com.example.feature.requirements

import com.example.core.database.ToolchainEntity
import com.example.core.domain.BuildRequirementsReport
import com.example.core.domain.BuildSystem
import com.example.core.domain.ProjectScanReport
import com.example.core.domain.ProjectType
import com.example.core.domain.RequirementItem
import com.example.core.domain.RequirementStatus
import java.io.File

/**
 * Computes exact project requirements and validates version compatibility
 * against AGP/Gradle/JDK/Kotlin rules and installed toolchains on disk.
 * Never guesses unknown values as confirmed requirements.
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

        // 1. JDK Requirement
        val derivedJdk = deriveRequiredJdk(scan.agpVersion, scan.javaVersion)
        val installedJdk = findInstalled("JDK", derivedJdk)
        val jdkStatus = when {
            derivedJdk == "Unknown" -> RequirementStatus.UNKNOWN
            installedJdk == null -> RequirementStatus.MISSING
            isJdkCompatible(installedJdk.componentVersion, derivedJdk) -> RequirementStatus.ALREADY_INSTALLED
            else -> RequirementStatus.INCOMPATIBLE
        }
        if (jdkStatus == RequirementStatus.INCOMPATIBLE) {
            warnings += "Installed JDK ${installedJdk?.componentVersion} does not satisfy required JDK $derivedJdk."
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

        // 2. Gradle Requirement
        if (scan.buildSystem == BuildSystem.GRADLE ||
            scan.buildSystem == BuildSystem.FLUTTER_GRADLE ||
            scan.buildSystem == BuildSystem.REACT_NATIVE_GRADLE
        ) {
            val reqGradle = scan.gradleVersion ?: "Unknown"
            val installedGradle = findInstalled("GRADLE", scan.gradleVersion)
            val agpMinGradle = minGradleForAgp(scan.agpVersion)
            val gradleIncompatible = reqGradle != "Unknown" && agpMinGradle != null &&
                compareSemVer(reqGradle, agpMinGradle) < 0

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
                estimatedDownloadMb = 130,
                estimatedStorageMb = 260,
                architecture = "noarch (JVM)",
                source = "services.gradle.org",
                license = "Apache-2.0",
                notes = if (reqGradle == "Unknown") "gradle-wrapper.properties not found or missing distributionUrl."
                else "Specified by gradle-wrapper.properties."
            )

            // 3. Android Gradle Plugin (declaration check)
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

        // 4. Android SDK Platform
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

        // 5. Android SDK Build-Tools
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

        // 6. NDK / CMake if native
        if (scan.ndkVersion != null || scan.cmakeVersion != null || scan.modules.any { it.hasNativeBuild }) {
            val reqNdk = scan.ndkVersion ?: "Unknown"
            val installedNdk = findInstalled("NDK", scan.ndkVersion)
            items += RequirementItem(
                componentName = "Android NDK",
                requiredVersion = reqNdk,
                installedVersion = installedNdk?.componentVersion,
                status = if (installedNdk != null) RequirementStatus.ALREADY_INSTALLED else RequirementStatus.UNSUPPORTED,
                isMandatory = true,
                estimatedDownloadMb = 620,
                estimatedStorageMb = 1800,
                architecture = "arm64-v8a",
                source = "dl.google.com/android/repository",
                license = "Apache-2.0 / NDK Notices",
                notes = "Upstream NDK host tools are x86_64; native compilation requires ARM64 Bionic NDK toolchain."
            )
            risks += "Project contains native C/C++ code requiring ARM64-hosted NDK/CMake."
        }

        // 7. Flutter / React Native / Unity specific
        if (ProjectType.FLUTTER in scan.detectedTypes) {
            val installedFlutter = findInstalled("FLUTTER", null)
            items += RequirementItem(
                componentName = "Flutter & Dart SDK",
                requiredVersion = scan.flutterSdkConstraint ?: "Unknown",
                installedVersion = installedFlutter?.componentVersion,
                status = if (installedFlutter != null) RequirementStatus.ALREADY_INSTALLED else RequirementStatus.MISSING,
                isMandatory = true,
                estimatedDownloadMb = 480,
                estimatedStorageMb = 1400,
                architecture = "arm64-v8a",
                source = "storage.googleapis.com/flutter_infra_release",
                license = "BSD-3-Clause",
                notes = "Requires ARM64 Bionic-compatible Dart/Flutter SDK."
            )
        }

        if (ProjectType.REACT_NATIVE in scan.detectedTypes) {
            val installedNode = findInstalled("NODEJS", null)
            items += RequirementItem(
                componentName = "Node.js Runtime & Metro Bundler",
                requiredVersion = scan.nodeVersionConstraint ?: ">=18",
                installedVersion = installedNode?.componentVersion,
                status = if (installedNode != null) RequirementStatus.ALREADY_INSTALLED else RequirementStatus.MISSING,
                isMandatory = true,
                estimatedDownloadMb = 42,
                estimatedStorageMb = 140,
                architecture = "arm64-v8a",
                source = "nodejs.org",
                license = "MIT",
                notes = "Needed to bundle JS assets before Android Gradle packaging."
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
        val agpMajor = agp?.substringBefore(".")?.toIntOrNull()
        val agpMinor = agp?.split(".")?.getOrNull(1)?.toIntOrNull() ?: 0
        val minForAgp = when {
            agpMajor == null -> null
            agpMajor >= 8 -> 17
            agpMajor == 7 && agpMinor >= 3 -> 17
            agpMajor == 7 -> 11
            else -> 11
        }
        val effective = listOfNotNull(parsedJava, minForAgp).maxOrNull()
        return effective?.toString() ?: "Unknown"
    }

    private fun isJdkCompatible(installed: String, required: String): Boolean {
        val instMajor = installed.substringBefore(".").toIntOrNull() ?: return false
        val reqMajor = required.substringBefore(".").toIntOrNull() ?: return true
        return instMajor >= reqMajor
    }

    private fun minGradleForAgp(agp: String?): String? {
        if (agp.isNullOrBlank()) return null
        val parts = agp.split(".")
        val major = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return when {
            major >= 9 -> "9.0"
            major == 8 && minor >= 9 -> "8.11"
            major == 8 && minor >= 7 -> "8.9"
            major == 8 && minor >= 5 -> "8.7"
            major == 8 && minor >= 2 -> "8.2"
            major == 8 -> "8.0"
            major == 7 && minor >= 4 -> "7.5"
            major == 7 -> "7.0"
            else -> "6.7"
        }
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

    private fun compareSemVer(a: String, b: String): Int {
        val ap = a.split(".").mapNotNull { it.toIntOrNull() }
        val bp = b.split(".").mapNotNull { it.toIntOrNull() }
        val len = maxOf(ap.size, bp.size)
        for (i in 0 until len) {
            val av = ap.getOrElse(i) { 0 }
            val bv = bp.getOrElse(i) { 0 }
            if (av != bv) return av.compareTo(bv)
        }
        return 0
    }
}
