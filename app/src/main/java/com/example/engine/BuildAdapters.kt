package com.example.engine

import com.example.core.domain.BuildPlan
import com.example.core.domain.BuildSystem
import com.example.core.domain.DeviceRuntimeCapabilities
import com.example.core.domain.ProjectScanReport
import com.example.core.domain.ProjectType
import java.io.File

interface BuildAdapter {
    val adapterName: String
    val supportedProjectTypes: Set<ProjectType>
    fun supports(scan: ProjectScanReport): Boolean = scan.primaryType in supportedProjectTypes
    fun deriveTasks(scan: ProjectScanReport, variant: String): List<String>
    fun buildCommandLine(
        scan: ProjectScanReport,
        tasks: List<String>,
        capabilities: DeviceRuntimeCapabilities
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

    override fun deriveTasks(scan: ProjectScanReport, variant: String): List<String> {
        val cleanVariant = variant.ifBlank { "Debug" }.replaceFirstChar(Char::uppercase)
        val appMod = scan.modules.firstOrNull { it.isApplicationModule }?.gradlePath ?: ":app"
        return listOf("$appMod:assemble$cleanVariant")
    }

    override fun buildCommandLine(
        scan: ProjectScanReport,
        tasks: List<String>,
        capabilities: DeviceRuntimeCapabilities
    ): List<String> {
        val gradleBin = capabilities.executableGradlePath ?: "./gradlew"
        return buildList {
            if (gradleBin == "./gradlew") {
                add("/system/bin/sh")
                add("gradlew")
            } else {
                add(gradleBin)
            }
            addAll(tasks)
            add("--no-daemon")
            add("--max-workers=2")
            add("--stacktrace")
        }
    }
}

class FlutterBuildAdapter : BuildAdapter {
    override val adapterName = "Flutter Android Adapter"
    override val supportedProjectTypes = setOf(ProjectType.FLUTTER)

    override fun deriveTasks(scan: ProjectScanReport, variant: String): List<String> {
        val mode = if (variant.contains("Release", ignoreCase = true)) "--release" else "--debug"
        return listOf("build", "apk", mode)
    }

    override fun buildCommandLine(
        scan: ProjectScanReport,
        tasks: List<String>,
        capabilities: DeviceRuntimeCapabilities
    ): List<String> = listOf("flutter") + tasks
}

class ReactNativeBuildAdapter : BuildAdapter {
    override val adapterName = "React Native Android Adapter"
    override val supportedProjectTypes = setOf(ProjectType.REACT_NATIVE)

    override fun deriveTasks(scan: ProjectScanReport, variant: String): List<String> {
        val cleanVariant = variant.ifBlank { "Debug" }.replaceFirstChar(Char::uppercase)
        return listOf(":app:assemble$cleanVariant")
    }

    override fun buildCommandLine(
        scan: ProjectScanReport,
        tasks: List<String>,
        capabilities: DeviceRuntimeCapabilities
    ): List<String> = listOf("/system/bin/sh", "android/gradlew") + tasks + listOf("--no-daemon", "--max-workers=2")
}

class NdkCmakeBuildAdapter : BuildAdapter {
    override val adapterName = "NDK / CMake Native Adapter"
    override val supportedProjectTypes = setOf(ProjectType.NATIVE_NDK_CMAKE)

    override fun deriveTasks(scan: ProjectScanReport, variant: String): List<String> {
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
        capabilities: DeviceRuntimeCapabilities
    ): List<String> = if (scan.buildSystem == BuildSystem.GRADLE) {
        GradleBuildAdapter().buildCommandLine(scan, tasks, capabilities)
    } else {
        listOf("cmake") + tasks
    }
}

class UnityBuildAdapter : BuildAdapter {
    override val adapterName = "Unity Android Adapter"
    override val supportedProjectTypes = setOf(ProjectType.UNITY_RAW, ProjectType.UNITY_EXPORTED)

    override fun deriveTasks(scan: ProjectScanReport, variant: String): List<String> {
        return if (scan.primaryType == ProjectType.UNITY_EXPORTED) {
            GradleBuildAdapter().deriveTasks(scan, variant)
        } else {
            emptyList()
        }
    }

    override fun buildCommandLine(
        scan: ProjectScanReport,
        tasks: List<String>,
        capabilities: DeviceRuntimeCapabilities
    ): List<String> = if (scan.primaryType == ProjectType.UNITY_EXPORTED) {
        GradleBuildAdapter().buildCommandLine(scan, tasks, capabilities)
    } else {
        emptyList()
    }
}

data class CustomAdapterDescriptor(
    val id: String,
    val name: String,
    val license: String,
    val requiredPermissions: List<String>,
    val tasks: List<String>,
    val outputGlob: String
)

object BuildAdapterRegistry {
    private val adapters: List<BuildAdapter> = listOf(
        FlutterBuildAdapter(),
        ReactNativeBuildAdapter(),
        UnityBuildAdapter(),
        NdkCmakeBuildAdapter(),
        GradleBuildAdapter()
    )

    fun selectAdapter(scan: ProjectScanReport): BuildAdapter {
        return adapters.firstOrNull { it.supports(scan) } ?: GradleBuildAdapter()
    }
}
