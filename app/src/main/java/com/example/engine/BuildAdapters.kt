package com.example.engine

import com.example.core.domain.BuildSystem
import com.example.core.domain.DeviceRuntimeCapabilities
import com.example.core.domain.ProjectCapabilityAssessment
import com.example.core.domain.ProjectCapabilityTier
import com.example.core.domain.ProjectScanReport
import com.example.core.domain.ProjectType
import java.io.File

interface BuildAdapter {
    val adapterName: String
    val supportedProjectTypes: Set<ProjectType>
    fun supports(scan: ProjectScanReport): Boolean = scan.primaryType in supportedProjectTypes
    fun deriveTasks(scan: ProjectScanReport, variant: String, includeLint: Boolean = false): List<String>
    fun buildCommandLine(
        scan: ProjectScanReport,
        tasks: List<String>,
        capabilities: DeviceRuntimeCapabilities,
        extraGradleArgs: List<String> = emptyList()
    ): List<String>

    fun discoverApkArtifacts(projectRoot: File): List<File> {
        if (!projectRoot.isDirectory) return emptyList()
        return projectRoot.walkTopDown()
            .filter { file ->
                file.isFile &&
                    file.extension.equals("apk", ignoreCase = true) &&
                    file.absolutePath.contains("outputs${File.separator}apk")
            }
            .sortedByDescending { it.lastModified() }
            .toList()
    }
}

class GradleBuildAdapter : BuildAdapter {
    override val adapterName = "Gradle Android Adapter"
    override val supportedProjectTypes = setOf(
        ProjectType.ANDROID_GRADLE,
        ProjectType.ANDROID_MULTI_MODULE,
        ProjectType.UNITY_EXPORTED
    )

    override fun deriveTasks(scan: ProjectScanReport, variant: String, includeLint: Boolean): List<String> {
        val cleanVariant = variant.ifBlank { "Debug" }.replaceFirstChar(Char::uppercase)
        val appMod = scan.modules.firstOrNull { it.isApplicationModule }?.gradlePath ?: ":app"
        return buildList {
            if (includeLint) add("$appMod:lint$cleanVariant")
            add("$appMod:assemble$cleanVariant")
        }
    }

    override fun buildCommandLine(
        scan: ProjectScanReport,
        tasks: List<String>,
        capabilities: DeviceRuntimeCapabilities,
        extraGradleArgs: List<String>
    ): List<String> {
        val gradleBin = capabilities.executableGradlePath
        val baseCmd = when {
            !gradleBin.isNullOrBlank() -> listOf(gradleBin)
            File(scan.projectRoot, "gradlew").isFile -> listOf("/system/bin/sh", "gradlew")
            else -> return emptyList()
        }
        val javaHome = capabilities.executableJavaPath?.let { File(it).parentFile?.parentFile?.absolutePath }
        return buildList {
            addAll(baseCmd)
            addAll(tasks)
            add("--no-daemon")
            add("--max-workers=2")
            add("--stacktrace")
            if (javaHome != null) {
                add("-Dorg.gradle.java.home=$javaHome")
            }
            addAll(extraGradleArgs)
        }
    }
}

class FlutterBuildAdapter : BuildAdapter {
    override val adapterName = "Flutter Android Adapter"
    override val supportedProjectTypes = setOf(ProjectType.FLUTTER)

    override fun deriveTasks(scan: ProjectScanReport, variant: String, includeLint: Boolean): List<String> {
        val mode = if (variant.contains("Release", ignoreCase = true)) "--release" else "--debug"
        return listOf("build", "apk", mode)
    }

    override fun buildCommandLine(
        scan: ProjectScanReport,
        tasks: List<String>,
        capabilities: DeviceRuntimeCapabilities,
        extraGradleArgs: List<String>
    ): List<String> {
        val flutterBin = BuildAdapterRegistry.findBinaryInPath("flutter") ?: return emptyList()
        return listOf(flutterBin) + tasks
    }
}

class ReactNativeBuildAdapter : BuildAdapter {
    override val adapterName = "React Native Android Adapter"
    override val supportedProjectTypes = setOf(ProjectType.REACT_NATIVE)

    override fun deriveTasks(scan: ProjectScanReport, variant: String, includeLint: Boolean): List<String> {
        val cleanVariant = variant.ifBlank { "Debug" }.replaceFirstChar(Char::uppercase)
        return listOf(":app:assemble$cleanVariant")
    }

    override fun buildCommandLine(
        scan: ProjectScanReport,
        tasks: List<String>,
        capabilities: DeviceRuntimeCapabilities,
        extraGradleArgs: List<String>
    ): List<String> {
        val hasPrebundledJs = File(scan.projectRoot, "android/app/src/main/assets/index.android.bundle").isFile
        val hasNode = BuildAdapterRegistry.findBinaryInPath("node") != null
        if (!hasPrebundledJs && !hasNode) return emptyList()
        val gradlew = File(scan.projectRoot, "android/gradlew")
        if (!gradlew.isFile && capabilities.executableGradlePath == null) return emptyList()
        return listOf("/system/bin/sh", "android/gradlew") + tasks + listOf("--no-daemon", "--max-workers=2") + extraGradleArgs
    }
}

class NdkCmakeBuildAdapter : BuildAdapter {
    override val adapterName = "NDK / CMake Native Adapter"
    override val supportedProjectTypes = setOf(ProjectType.NATIVE_NDK_CMAKE)

    override fun deriveTasks(scan: ProjectScanReport, variant: String, includeLint: Boolean): List<String> {
        val cleanVariant = variant.ifBlank { "Debug" }.replaceFirstChar(Char::uppercase)
        return if (scan.buildSystem == BuildSystem.GRADLE) {
            listOf(":app:assemble$cleanVariant")
        } else {
            listOf("--build", "build/$cleanVariant")
        }
    }

    override fun buildCommandLine(
        scan: ProjectScanReport,
        tasks: List<String>,
        capabilities: DeviceRuntimeCapabilities,
        extraGradleArgs: List<String>
    ): List<String> {
        val hasCmake = BuildAdapterRegistry.findBinaryInPath("cmake") != null
        if (!hasCmake) return emptyList()
        return if (scan.buildSystem == BuildSystem.GRADLE) {
            GradleBuildAdapter().buildCommandLine(scan, tasks, capabilities, extraGradleArgs)
        } else {
            listOf("cmake") + tasks
        }
    }
}

class UnityBuildAdapter : BuildAdapter {
    override val adapterName = "Unity Android Adapter"
    override val supportedProjectTypes = setOf(ProjectType.UNITY_RAW, ProjectType.UNITY_EXPORTED)

    override fun deriveTasks(scan: ProjectScanReport, variant: String, includeLint: Boolean): List<String> {
        return if (scan.primaryType == ProjectType.UNITY_EXPORTED) {
            GradleBuildAdapter().deriveTasks(scan, variant, includeLint)
        } else {
            emptyList()
        }
    }

    override fun buildCommandLine(
        scan: ProjectScanReport,
        tasks: List<String>,
        capabilities: DeviceRuntimeCapabilities,
        extraGradleArgs: List<String>
    ): List<String> = if (scan.primaryType == ProjectType.UNITY_EXPORTED) {
        GradleBuildAdapter().buildCommandLine(scan, tasks, capabilities, extraGradleArgs)
    } else {
        emptyList()
    }
}

/**
 * Hard-blocking fallback adapter for unrecognized projects.
 * Never falls back unknown projects to GradleBuildAdapter (F-08).
 */
class UnsupportedProjectAdapter : BuildAdapter {
    override val adapterName = "Unsupported / Blocked Project Adapter"
    override val supportedProjectTypes = setOf(ProjectType.UNKNOWN)
    override fun deriveTasks(scan: ProjectScanReport, variant: String, includeLint: Boolean): List<String> = emptyList()
    override fun buildCommandLine(
        scan: ProjectScanReport,
        tasks: List<String>,
        capabilities: DeviceRuntimeCapabilities,
        extraGradleArgs: List<String>
    ): List<String> = emptyList()
}

object BuildAdapterRegistry {
    private val adapters: List<BuildAdapter> = listOf(
        FlutterBuildAdapter(),
        ReactNativeBuildAdapter(),
        UnityBuildAdapter(),
        NdkCmakeBuildAdapter(),
        GradleBuildAdapter(),
        UnsupportedProjectAdapter()
    )

    fun selectAdapter(scan: ProjectScanReport): BuildAdapter {
        return adapters.firstOrNull { it.supports(scan) } ?: UnsupportedProjectAdapter()
    }

    fun findBinaryInPath(binaryName: String): String? {
        val path = System.getenv("PATH") ?: return null
        return path.split(File.pathSeparator)
            .map { File(it, binaryName) }
            .firstOrNull { it.isFile && it.canExecute() }
            ?.absolutePath
    }

    /**
     * Evaluates an honest, capability-based support matrix for each scanned project type (P0/P2/F-08).
     */
    fun assessCapability(scan: ProjectScanReport): ProjectCapabilityAssessment {
        val root = File(scan.projectRoot)
        return when (scan.primaryType) {
            ProjectType.ANDROID_GRADLE,
            ProjectType.ANDROID_MULTI_MODULE,
            ProjectType.UNITY_EXPORTED -> ProjectCapabilityAssessment(
                tier = ProjectCapabilityTier.ON_DEVICE_BUILDABLE,
                canBuildOnDevice = true,
                adapterStatus = "Gradle Android Adapter ready (subject to Bionic JDK & SDK check)",
                reason = "Standard Android Gradle structure verified (${scan.modules.size} module(s)).",
                requiredExternalDesktopSteps = emptyList()
            )
            ProjectType.FLUTTER -> {
                val hasFlutter = findBinaryInPath("flutter") != null
                ProjectCapabilityAssessment(
                    tier = if (hasFlutter) ProjectCapabilityTier.ON_DEVICE_BUILDABLE else ProjectCapabilityTier.ADAPTER_BLOCKED_HOST_SDK,
                    canBuildOnDevice = hasFlutter,
                    adapterStatus = if (hasFlutter) "ARM64 Flutter host binary found" else "Blocked: No executable ARM64 Flutter/Dart SDK",
                    reason = if (hasFlutter) {
                        "Flutter host SDK verified in PATH."
                    } else {
                        "Flutter builds require an executable ARM64 Dart/Flutter SDK and AOT gen_snapshot binaries not available on stock Android."
                    },
                    requiredExternalDesktopSteps = if (hasFlutter) emptyList() else listOf(
                        "Run 'flutter pub get' on Linux/macOS/Windows workstation",
                        "Run 'flutter build apk --debug' (or use GitHub/GitLab CI)",
                        "Or compile libflutter + kernel/AOT assets on desktop before importing android/ Gradle tree"
                    )
                )
            }
            ProjectType.REACT_NATIVE -> {
                val hasNode = findBinaryInPath("node") != null
                val hasBundle = File(root, "android/app/src/main/assets/index.android.bundle").isFile
                val buildable = hasNode || hasBundle
                ProjectCapabilityAssessment(
                    tier = if (buildable) ProjectCapabilityTier.ON_DEVICE_BUILDABLE else ProjectCapabilityTier.ADAPTER_BLOCKED_HOST_SDK,
                    canBuildOnDevice = buildable,
                    adapterStatus = when {
                        hasNode -> "Node.js + Android Gradle ready"
                        hasBundle -> "Pre-bundled index.android.bundle detected"
                        else -> "Blocked: Node.js / Metro JS bundle missing"
                    },
                    reason = if (buildable) {
                        "React Native JS bundle prerequisites satisfied."
                    } else {
                        "React Native requires Node.js/Metro to bundle JavaScript assets unless android/app/src/main/assets/index.android.bundle is pre-generated."
                    },
                    requiredExternalDesktopSteps = if (buildable) emptyList() else listOf(
                        "Run 'npm install' on workstation",
                        "Run 'npx react-native bundle --platform android --dev false --entry-file index.js --bundle-output android/app/src/main/assets/index.android.bundle --assets-dest android/app/src/main/res'",
                        "Re-import the project including the generated android/app/src/main/assets bundle"
                    )
                )
            }
            ProjectType.NATIVE_NDK_CMAKE -> {
                val hasCmake = findBinaryInPath("cmake") != null
                ProjectCapabilityAssessment(
                    tier = if (hasCmake) ProjectCapabilityTier.ON_DEVICE_BUILDABLE else ProjectCapabilityTier.ADAPTER_BLOCKED_HOST_SDK,
                    canBuildOnDevice = hasCmake,
                    adapterStatus = if (hasCmake) "ARM64 CMake toolchain found" else "Blocked: ARM64 Bionic NDK/CMake absent",
                    reason = if (hasCmake) {
                        "Native CMake binary detected."
                    } else {
                        "Official Google Android NDK and CMake ship x86_64 host binaries; native C/C++ compilation requires desktop host or custom ARM64 Bionic NDK."
                    },
                    requiredExternalDesktopSteps = if (hasCmake) emptyList() else listOf(
                        "Install Android NDK (${scan.ndkVersion ?: "r26d"}) and CMake (${scan.cmakeVersion ?: "3.22.1"}) via Android Studio SDK Manager",
                        "Build native .so libraries on desktop/CI or export an APK via GitHub Actions / GitLab CI"
                    )
                )
            }
            ProjectType.UNITY_RAW -> ProjectCapabilityAssessment(
                tier = ProjectCapabilityTier.SCAN_ONLY_EXTERNAL_EXPORT,
                canBuildOnDevice = false,
                adapterStatus = "Scan-Only: Requires Unity Editor Export",
                reason = "Raw Unity projects depend on proprietary Unity Editor IL2CPP/Mono pipelines that do not exist on Android devices.",
                requiredExternalDesktopSteps = listOf(
                    "Open this project in Unity Editor (Desktop)",
                    "Select File -> Build Settings -> Android",
                    "Check 'Export Project' and export the Android Gradle project",
                    "Import the exported Gradle folder/ZIP into MINAZ Builder"
                )
            )
            ProjectType.UNKNOWN -> ProjectCapabilityAssessment(
                tier = ProjectCapabilityTier.UNSUPPORTED_UNKNOWN,
                canBuildOnDevice = false,
                adapterStatus = "Hard Blocked: Unrecognized Build System",
                reason = "No supported settings.gradle(.kts), build.gradle(.kts), pubspec.yaml, package.json, or CMakeLists.txt found. MINAZ never guesses or runs Gradle on unknown files.",
                requiredExternalDesktopSteps = listOf(
                    "Ensure you selected the project root containing settings.gradle or settings.gradle.kts"
                )
            )
        }
    }
}
