package com.example.core.domain

import com.example.core.security.ScriptSecurityReport

enum class ProjectType(val displayName: String) {
    ANDROID_GRADLE("Android Gradle Project"),
    ANDROID_MULTI_MODULE("Android Multi-Module Gradle"),
    FLUTTER("Flutter Android Project"),
    REACT_NATIVE("React Native Android Project"),
    NATIVE_NDK_CMAKE("Native C/C++ NDK/CMake Project"),
    UNITY_EXPORTED("Unity Exported Android Gradle"),
    UNITY_RAW("Unity Project (Needs Editor Export)"),
    UNKNOWN("Unknown / Unrecognized Project")
}

enum class BuildSystem(val displayName: String) {
    GRADLE("Gradle"),
    FLUTTER_GRADLE("Flutter + Gradle"),
    REACT_NATIVE_GRADLE("Metro + Gradle"),
    CMAKE_NDK("CMake / NDK"),
    UNITY_EDITOR("Unity Editor (External)"),
    UNKNOWN("Unknown")
}

enum class RequirementStatus(val label: String) {
    REQUIRED("Required"),
    OPTIONAL("Optional"),
    ALREADY_INSTALLED("Already Installed"),
    MISSING("Missing"),
    INCOMPATIBLE("Incompatible"),
    UNKNOWN("Unknown"),
    UNSUPPORTED("Unsupported")
}

enum class BuildState {
    CREATED,
    ANALYZING,
    WAITING_FOR_APPROVAL,
    PREPARING,
    VALIDATING,
    READY,
    BUILDING,
    CANCELLING,
    FAILED,
    SUCCEEDED,
    VALIDATING_ARTIFACT,
    DELIVERING,
    CANCELLED;

    fun canTransitionTo(next: BuildState): Boolean = when (this) {
        CREATED -> next == ANALYZING || next == VALIDATING || next == CANCELLED
        ANALYZING -> next == VALIDATING || next == WAITING_FOR_APPROVAL || next == FAILED
        WAITING_FOR_APPROVAL -> next == PREPARING || next == VALIDATING || next == CANCELLED || next == FAILED
        PREPARING -> next == VALIDATING || next == READY || next == FAILED || next == CANCELLED
        VALIDATING -> next == READY || next == WAITING_FOR_APPROVAL || next == FAILED
        READY -> next == BUILDING || next == WAITING_FOR_APPROVAL || next == CANCELLED
        BUILDING -> next == VALIDATING_ARTIFACT || next == SUCCEEDED || next == FAILED || next == CANCELLING
        CANCELLING -> next == CANCELLED || next == FAILED
        VALIDATING_ARTIFACT -> next == SUCCEEDED || next == FAILED
        SUCCEEDED -> next == DELIVERING || next == CREATED
        DELIVERING -> next == SUCCEEDED
        FAILED -> next == CREATED || next == ANALYZING || next == VALIDATING
        CANCELLED -> next == CREATED || next == ANALYZING
    }
}

enum class ProjectCapabilityTier(val label: String) {
    ON_DEVICE_BUILDABLE("On-Device Buildable"),
    ADAPTER_BLOCKED_HOST_SDK("Adapter Registered — Host SDK Blocked"),
    SCAN_ONLY_EXTERNAL_EXPORT("Scan Only — External Desktop Export Required"),
    UNSUPPORTED_UNKNOWN("Unsupported / Unknown Build System")
}

data class ProjectCapabilityAssessment(
    val tier: ProjectCapabilityTier,
    val canBuildOnDevice: Boolean,
    val adapterStatus: String,
    val reason: String,
    val requiredExternalDesktopSteps: List<String> = emptyList()
)

data class SbomDependencyEntry(
    val coordinate: String,
    val licenseHint: String,
    val scope: String = "implementation"
)

data class ProjectIntelligenceSummary(
    val conventionPlugins: List<String> = emptyList(),
    val versionCatalogLibraries: List<String> = emptyList(),
    val sbomDependencies: List<SbomDependencyEntry> = emptyList(),
    val duplicateResources: List<String> = emptyList(),
    val availableGradleTasks: List<String> = emptyList()
)

enum class BuildPhase(val label: String, val fraction: Float) {
    VALIDATING("Pre-flight Validation", 0.10f),
    CONFIGURE("Gradle Configure", 0.25f),
    COMPILING("Compiling Sources & Resources", 0.55f),
    PACKAGING("DEX & APK Packaging", 0.80f),
    SIGNING("Signing APK", 0.90f),
    VALIDATING_APK("Verifying APK Output", 0.96f),
    COMPLETE("Completed", 1.0f),
    FAILED("Failed", 1.0f),
    CANCELLED("Cancelled", 1.0f)
}

data class ScannedModule(
    val gradlePath: String,
    val directoryPath: String,
    val isApplicationModule: Boolean,
    val applicationId: String?,
    val namespace: String?,
    val compileSdk: String?,
    val minSdk: String?,
    val targetSdk: String?,
    val buildTypes: List<String>,
    val productFlavors: List<String>,
    val usesCompose: Boolean,
    val usesXmlLayouts: Boolean,
    val hasNativeBuild: Boolean
)

data class ProjectScanReport(
    val projectId: String,
    val projectName: String,
    val projectRoot: String,
    val detectedTypes: List<ProjectType>,
    val primaryType: ProjectType,
    val confidencePercent: Int,
    val buildSystem: BuildSystem,
    val modules: List<ScannedModule>,
    val sourceLanguages: List<String>,
    val fileCount: Int,
    val totalSizeBytes: Long,
    val gradleVersion: String?,
    val agpVersion: String?,
    val kotlinVersion: String?,
    val javaVersion: String?,
    val compileSdk: String?,
    val targetSdk: String?,
    val minSdk: String?,
    val buildToolsVersion: String?,
    val ndkVersion: String?,
    val cmakeVersion: String?,
    val flutterSdkConstraint: String?,
    val nodeVersionConstraint: String?,
    val dependencies: List<String>,
    val plugins: List<String>,
    val signingConfigs: List<String>,
    val supportedVariants: List<String>,
    val warnings: List<String>,
    val errors: List<String>,
    val securityReport: ScriptSecurityReport,
    val scannedAt: Long,
    val projectHash: String = "",
    val capabilityAssessment: ProjectCapabilityAssessment? = null,
    val intelligence: ProjectIntelligenceSummary? = null
)

data class RequirementItem(
    val componentName: String,
    val requiredVersion: String,
    val installedVersion: String?,
    val status: RequirementStatus,
    val isMandatory: Boolean,
    val estimatedDownloadMb: Int,
    val estimatedStorageMb: Int,
    val architecture: String,
    val source: String,
    val license: String,
    val notes: String
)

data class BuildRequirementsReport(
    val projectId: String,
    val projectName: String,
    val projectType: ProjectType,
    val projectRoot: String,
    val buildSystem: BuildSystem,
    val items: List<RequirementItem>,
    val totalEstimatedDownloadMb: Int,
    val totalEstimatedStorageMb: Int,
    val compatibilityWarnings: List<String>,
    val buildRisks: List<String>,
    val signingRequirements: String,
    val supportedVariants: List<String>
)

data class DeviceRuntimeCapabilities(
    val deviceModel: String,
    val androidApiLevel: Int,
    val androidRelease: String,
    val primaryAbi: String,
    val supportedAbis: List<String>,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val freeStorageMb: Long,
    val selinuxBlocksDataDirExec: Boolean,
    val dalvikVmAvailable: Boolean,
    val executableJavaPath: String?,
    val executableGradlePath: String?,
    val notes: List<String>,
    val prootPath: String? = null,
    val javaElfSummary: String? = null,
    val thermalStatus: String = "Nominal",
    val isLowMemory: Boolean = false
)

data class ValidationCheckResult(
    val name: String,
    val passed: Boolean,
    val blocking: Boolean,
    val detail: String
)

data class BuildPlan(
    val planId: String,
    val projectId: String,
    val projectName: String,
    val buildAdapterName: String,
    val buildVariant: String,
    val buildType: String,
    val gradleTasks: List<String>,
    val commandLine: List<String>,
    val environmentVariables: Map<String, String>,
    val expectedOutputGlob: String,
    val estimatedStorageMb: Int,
    val checks: List<ValidationCheckResult>,
    val risks: List<String>,
    val canExecuteOnThisDevice: Boolean,
    val blockingReason: String?
)

enum class ErrorCategory(val title: String) {
    MISSING_SDK("Missing Android SDK"),
    MISSING_JDK("Missing or Incompatible JDK"),
    RUNTIME_EXECUTION_RESTRICTION("Android OS Execution / ABI Restriction"),
    GRADLE_COMPATIBILITY("Gradle Compatibility Error"),
    AGP_COMPATIBILITY("AGP Compatibility Error"),
    DEPENDENCY_RESOLUTION("Dependency Resolution Error"),
    NETWORK("Network Error"),
    REPOSITORY("Repository Error"),
    KOTLIN_COMPILATION("Kotlin Compilation Error"),
    JAVA_COMPILATION("Java Compilation Error"),
    MANIFEST("AndroidManifest Error"),
    RESOURCE("Android Resource / AAPT2 Error"),
    DEX("DEX / R8 Error"),
    SIGNING("APK Signing Error"),
    STORAGE("Insufficient Storage"),
    MEMORY("Out of Memory / LMKD Kill"),
    NATIVE_COMPILATION("NDK / CMake Native Compilation Error"),
    UNKNOWN("Unknown Build Error")
}

enum class RepairRisk(val label: String) {
    LOW("Low Risk"),
    MEDIUM("Medium Risk"),
    HIGH("High Risk")
}

data class BuildErrorReport(
    val category: ErrorCategory,
    val originalLogExcerpt: String,
    val relevantFile: String?,
    val lineNumber: Int?,
    val explanation: String,
    val confidencePercent: Int,
    val recommendedAction: String,
    val requiredPermission: String,
    val repairRisk: RepairRisk,
    val citedLogLines: List<String> = emptyList()
)

data class RepairProposal(
    val proposalId: String,
    val title: String,
    val targetRelativePath: String,
    val originalContent: String,
    val proposedContent: String,
    val unifiedDiff: String,
    val risk: RepairRisk,
    val rationale: String,
    val isAiGenerated: Boolean
)

data class ApkValidationReport(
    val filePath: String,
    val fileName: String,
    val exists: Boolean,
    val fileSizeBytes: Long,
    val isValidZipArchive: Boolean,
    val hasAndroidManifest: Boolean,
    val hasClassesDex: Boolean,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int?,
    val targetSdk: Int?,
    val hasJarSignature: Boolean,
    val hasApkSigBlockV2OrV3: Boolean,
    val signatureStatus: String,
    val signerSummary: String,
    val sha256: String,
    val isValidForDelivery: Boolean,
    val validationErrors: List<String>,
    val supportedAbis: List<String> = emptyList(),
    val cryptographicSignatureVerified: Boolean = false,
    val certSha256Fingerprint: String? = null,
    val apkSizeBreakdown: Map<String, Long> = emptyMap(),
    val duplicateResourceEntries: List<String> = emptyList(),
    val installCompatibilityNote: String = "",
    val packageCollisionWarning: String? = null
)

data class KeystoreInfo(
    val alias: String,
    val filePath: String,
    val keystoreType: String,
    val subjectDn: String,
    val sha1Fingerprint: String,
    val sha256Fingerprint: String,
    val validUntil: String,
    val hasStoredCredential: Boolean
)

data class ToolchainManifestItem(
    val id: String,
    val componentName: String,
    val version: String,
    val componentType: String,
    val architecture: String,
    val downloadUrl: String,
    val expectedSha256: String,
    val estimatedSizeBytes: Long,
    val requiredStorageMb: Int,
    val license: String,
    val compatibilityNotes: String,
    val isBionicCompatibleOnStockAndroid: Boolean,
    val manifestSealSha256: String = ""
)
