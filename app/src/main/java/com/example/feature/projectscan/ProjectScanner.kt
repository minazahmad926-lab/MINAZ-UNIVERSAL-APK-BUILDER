package com.example.feature.projectscan

import com.example.core.domain.BuildSystem
import com.example.core.domain.ProjectIntelligenceSummary
import com.example.core.domain.ProjectScanReport
import com.example.core.domain.ProjectType
import com.example.core.domain.SbomDependencyEntry
import com.example.core.domain.ScannedModule
import com.example.core.security.BuildScriptRiskAnalyzer
import com.example.core.security.ZipSecurity
import com.example.engine.BuildAdapterRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Properties

/**
 * Pure read-only static analyzer for Android Gradle, Flutter, React Native, NDK/CMake, and Unity projects.
 * Extracts modules, version catalogs, convention plugins, flavors/variants, SBOM license hints,
 * duplicate resource files, and deterministic project SHA-256 hash. Never modifies project files.
 */
class ProjectScanner {

    suspend fun scanProject(projectId: String, projectName: String, rootDir: File): ProjectScanReport =
        withContext(Dispatchers.IO) {
            val warnings = mutableListOf<String>()
            val errors = mutableListOf<String>()

            if (!rootDir.exists() || !rootDir.isDirectory) {
                errors += "Project root directory does not exist: ${rootDir.absolutePath}"
                val emptyReport = ProjectScanReport(
                    projectId = projectId,
                    projectName = projectName,
                    projectRoot = rootDir.absolutePath,
                    detectedTypes = listOf(ProjectType.UNKNOWN),
                    primaryType = ProjectType.UNKNOWN,
                    confidencePercent = 0,
                    buildSystem = BuildSystem.UNKNOWN,
                    modules = emptyList(),
                    sourceLanguages = emptyList(),
                    fileCount = 0,
                    totalSizeBytes = 0L,
                    gradleVersion = null,
                    agpVersion = null,
                    kotlinVersion = null,
                    javaVersion = null,
                    compileSdk = null,
                    targetSdk = null,
                    minSdk = null,
                    buildToolsVersion = null,
                    ndkVersion = null,
                    cmakeVersion = null,
                    flutterSdkConstraint = null,
                    nodeVersionConstraint = null,
                    dependencies = emptyList(),
                    plugins = emptyList(),
                    signingConfigs = emptyList(),
                    supportedVariants = emptyList(),
                    warnings = warnings,
                    errors = errors,
                    securityReport = BuildScriptRiskAnalyzer.analyze(rootDir),
                    scannedAt = System.currentTimeMillis()
                )
                return@withContext emptyReport.copy(
                    capabilityAssessment = BuildAdapterRegistry.assessCapability(emptyReport)
                )
            }

            var fileCount = 0
            var totalBytes = 0L
            val languages = linkedSetOf<String>()
            var hasXmlLayouts = false
            val resNamePaths = mutableMapOf<String, MutableList<String>>()
            val scriptDigestBuilder = StringBuilder()

            rootDir.walkTopDown()
                .onEnter { dir -> dir.name !in setOf(".git", ".gradle", "build", "node_modules", ".dart_tool") }
                .filter { it.isFile }
                .sortedBy { it.relativeTo(rootDir).path }
                .forEach { file ->
                    fileCount++
                    totalBytes += file.length()
                    val relPath = file.relativeTo(rootDir).path
                    if (file.name.endsWith(".gradle") || file.name.endsWith(".gradle.kts") ||
                        file.name == "gradle-wrapper.properties" || file.name == "libs.versions.toml"
                    ) {
                        scriptDigestBuilder.append(relPath).append(':').append(ZipSecurity.sha256(file)).append('\n')
                    }
                    when (file.extension.lowercase()) {
                        "kt", "kts" -> languages += "Kotlin"
                        "java" -> languages += "Java"
                        "c", "cpp", "cc", "cxx", "h", "hpp" -> languages += "C/C++"
                        "dart" -> languages += "Dart"
                        "js", "jsx", "ts", "tsx" -> languages += "JavaScript/TypeScript"
                        "cs" -> languages += "C#"
                        "xml", "png", "jpg", "jpeg", "webp" -> {
                            val parentName = file.parentFile?.name.orEmpty()
                            if (file.extension.equals("xml", ignoreCase = true) && parentName.startsWith("layout")) {
                                hasXmlLayouts = true
                            }
                            if (relPath.contains("/res/") && !parentName.startsWith("values")) {
                                val resKey = "$parentName/${file.name}"
                                resNamePaths.getOrPut(resKey) { mutableListOf() }.add(relPath)
                            }
                        }
                    }
                }

            val duplicateResources = resNamePaths.filter { it.value.size > 1 }
                .map { (resKey, paths) -> "$resKey (${paths.size} copies: ${paths.take(2).joinToString()})" }

            val settingsFile = listOf("settings.gradle.kts", "settings.gradle")
                .map { File(rootDir, it) }.firstOrNull { it.isFile }
            val rootBuildFile = listOf("build.gradle.kts", "build.gradle")
                .map { File(rootDir, it) }.firstOrNull { it.isFile }
            val wrapperPropsFile = File(rootDir, "gradle/wrapper/gradle-wrapper.properties")
            val versionCatalogFile = File(rootDir, "gradle/libs.versions.toml")
            val pubspecFile = File(rootDir, "pubspec.yaml")
            val packageJsonFile = File(rootDir, "package.json")
            val unityVersionFile = File(rootDir, "ProjectSettings/ProjectVersion.txt")
            val rootCmakeFile = File(rootDir, "CMakeLists.txt")

            val catalog = parseVersionCatalogFull(versionCatalogFile)
            val catalogVersions = catalog.versions
            val gradleVersion = parseGradleWrapperVersion(wrapperPropsFile)
            if (wrapperPropsFile.isFile && gradleVersion == null) {
                warnings += "gradle-wrapper.properties found, but distributionUrl could not be parsed."
            }

            val conventionPlugins = detectConventionPlugins(rootDir)
            val modulePaths = parseIncludedModules(settingsFile, rootDir)
            val scannedModules = mutableListOf<ScannedModule>()

            val rootText = rootBuildFile?.let { safeRead(it) }.orEmpty()
            var agpVersion = extractAgpVersion(rootText, catalogVersions)
            var kotlinVersion = extractKotlinVersion(rootText, catalogVersions)
            var javaVersion = extractJavaVersion(rootText)
            var compileSdk: String? = null
            var minSdk: String? = null
            var targetSdk: String? = null
            var buildToolsVersion: String? = null
            var ndkVersion: String? = null
            var cmakeVersion: String? = null
            val allDependencies = linkedSetOf<String>()
            val allPlugins = linkedSetOf<String>()
            val signingConfigs = linkedSetOf<String>()

            allPlugins += extractPlugins(rootText)
            allPlugins += catalog.plugins

            val candidateModuleDirs = if (modulePaths.isNotEmpty()) {
                modulePaths
            } else if (File(rootDir, "app/build.gradle.kts").isFile || File(rootDir, "app/build.gradle").isFile) {
                listOf(":app" to File(rootDir, "app"))
            } else if (File(rootDir, "android/app/build.gradle.kts").isFile || File(rootDir, "android/app/build.gradle").isFile) {
                listOf(":app" to File(rootDir, "android/app"))
            } else {
                emptyList()
            }

            for ((gradlePath, modDir) in candidateModuleDirs) {
                if (!modDir.isDirectory) {
                    warnings += "Included module directory missing: $gradlePath"
                    continue
                }
                val modBuild = listOf("build.gradle.kts", "build.gradle")
                    .map { File(modDir, it) }.firstOrNull { it.isFile }
                val modText = modBuild?.let { safeRead(it) }.orEmpty()
                val modPlugins = extractPlugins(modText)
                allPlugins += modPlugins

                if (agpVersion == null) agpVersion = extractAgpVersion(modText, catalogVersions)
                if (kotlinVersion == null) kotlinVersion = extractKotlinVersion(modText, catalogVersions)
                if (javaVersion == null) javaVersion = extractJavaVersion(modText)

                val modCompileSdk = extractFirstIntOrStr(modText, listOf(
                    Regex("""compileSdk\s*(?:=|\s)\s*(?:version\s*=\s*release\s*\(\s*)?(\d+)"""),
                    Regex("""compileSdkVersion\s*(?:=|\s)\s*["']?(?:android-)?(\d+)["']?""")
                ))
                val modMinSdk = extractFirstIntOrStr(modText, listOf(
                    Regex("""minSdk\s*(?:=|\s)\s*(\d+)"""),
                    Regex("""minSdkVersion\s*(?:=|\s)\s*(\d+)""")
                ))
                val modTargetSdk = extractFirstIntOrStr(modText, listOf(
                    Regex("""targetSdk\s*(?:=|\s)\s*(\d+)"""),
                    Regex("""targetSdkVersion\s*(?:=|\s)\s*(\d+)""")
                ))

                compileSdk = compileSdk ?: modCompileSdk
                minSdk = minSdk ?: modMinSdk
                targetSdk = targetSdk ?: modTargetSdk
                buildToolsVersion = buildToolsVersion ?: extractQuotedValue(modText, "buildToolsVersion")
                ndkVersion = ndkVersion ?: extractQuotedValue(modText, "ndkVersion")
                cmakeVersion = cmakeVersion ?: Regex("""cmake\s*\{[^}]*version\s*=\s*["']([^"']+)["']""", RegexOption.DOT_MATCHES_ALL)
                    .find(modText)?.groupValues?.getOrNull(1)

                val appId = extractQuotedValue(modText, "applicationId")
                val namespace = extractQuotedValue(modText, "namespace")
                val isApp = modText.contains("com.android.application") || modPlugins.any { it.contains("com.android.application") }
                val usesCompose = modText.contains("compose = true") || modText.contains("compose.bom") || modText.contains("kotlin.plugin.compose")
                val hasNative = modText.contains("externalNativeBuild") || File(modDir, "CMakeLists.txt").isFile || File(modDir, "src/main/cpp").isDirectory

                val buildTypes = extractBlockNames(modText, "buildTypes").ifEmpty { listOf("debug", "release") }
                val flavors = extractBlockNames(modText, "productFlavors")
                signingConfigs += extractBlockNames(modText, "signingConfigs")
                allDependencies += extractDependencies(modText)

                scannedModules += ScannedModule(
                    gradlePath = gradlePath,
                    directoryPath = modDir.relativeTo(rootDir).path.ifBlank { "." },
                    isApplicationModule = isApp,
                    applicationId = appId,
                    namespace = namespace,
                    compileSdk = modCompileSdk,
                    minSdk = modMinSdk,
                    targetSdk = modTargetSdk,
                    buildTypes = buildTypes,
                    productFlavors = flavors,
                    usesCompose = usesCompose,
                    usesXmlLayouts = hasXmlLayouts,
                    hasNativeBuild = hasNative
                )
            }

            // Include TOML library coordinates in dependency inventory
            allDependencies += catalog.libraries

            // Flutter detection
            var flutterConstraint: String? = null
            if (pubspecFile.isFile) {
                val pubspec = safeRead(pubspecFile)
                flutterConstraint = Regex("""sdk:\s*["']?([^"'\n]+)["']?""").find(pubspec)?.groupValues?.getOrNull(1)
            }

            // React Native detection
            var nodeConstraint: String? = null
            var hasReactNativeDep = false
            if (packageJsonFile.isFile) {
                runCatching {
                    val json = JSONObject(safeRead(packageJsonFile))
                    val deps = json.optJSONObject("dependencies")
                    hasReactNativeDep = deps?.has("react-native") == true
                    nodeConstraint = json.optJSONObject("engines")?.optString("node")?.takeIf { it.isNotBlank() }
                }
            }

            // NDK / CMake detection
            val hasCmake = rootCmakeFile.isFile || scannedModules.any { it.hasNativeBuild }
            if (cmakeVersion == null && rootCmakeFile.isFile) {
                cmakeVersion = Regex("""cmake_minimum_required\s*\(\s*VERSION\s+([0-9.]+)""", RegexOption.IGNORE_CASE)
                    .find(safeRead(rootCmakeFile))?.groupValues?.getOrNull(1)
            }

            val detectedTypes = mutableListOf<ProjectType>()
            val hasAndroidDir = File(rootDir, "android").isDirectory
            val hasGradleRoot = settingsFile != null || rootBuildFile != null ||
                File(rootDir, "android/settings.gradle").isFile || File(rootDir, "android/settings.gradle.kts").isFile

            if (pubspecFile.isFile && hasAndroidDir) detectedTypes += ProjectType.FLUTTER
            if (hasReactNativeDep && hasAndroidDir) detectedTypes += ProjectType.REACT_NATIVE
            if (unityVersionFile.isFile) detectedTypes += ProjectType.UNITY_RAW
            if (hasGradleRoot && scannedModules.size > 1) detectedTypes += ProjectType.ANDROID_MULTI_MODULE
            else if (hasGradleRoot && (scannedModules.isNotEmpty() || agpVersion != null || allPlugins.any { it.contains("android") })) {
                detectedTypes += ProjectType.ANDROID_GRADLE
            }
            if (hasCmake) detectedTypes += ProjectType.NATIVE_NDK_CMAKE

            if (detectedTypes.isEmpty()) {
                detectedTypes += ProjectType.UNKNOWN
                warnings += "No recognized build configuration found (settings.gradle, pubspec.yaml, package.json, or CMakeLists.txt)."
            }

            val primaryType = detectedTypes.first()
            val buildSystem = when (primaryType) {
                ProjectType.FLUTTER -> BuildSystem.FLUTTER_GRADLE
                ProjectType.REACT_NATIVE -> BuildSystem.REACT_NATIVE_GRADLE
                ProjectType.UNITY_RAW -> BuildSystem.UNITY_EDITOR
                ProjectType.NATIVE_NDK_CMAKE -> if (hasGradleRoot) BuildSystem.GRADLE else BuildSystem.CMAKE_NDK
                ProjectType.ANDROID_GRADLE, ProjectType.ANDROID_MULTI_MODULE, ProjectType.UNITY_EXPORTED -> BuildSystem.GRADLE
                ProjectType.UNKNOWN -> BuildSystem.UNKNOWN
            }

            val confidence = when (primaryType) {
                ProjectType.UNKNOWN -> 10
                ProjectType.ANDROID_GRADLE, ProjectType.ANDROID_MULTI_MODULE -> {
                    var score = 50
                    if (settingsFile != null) score += 15
                    if (agpVersion != null || allPlugins.any { it.contains("com.android") }) score += 20
                    if (scannedModules.any { it.isApplicationModule }) score += 15
                    score.coerceAtMost(100)
                }
                else -> 85
            }

            val variants = buildVariantsList(scannedModules)
            val appMod = scannedModules.firstOrNull { it.isApplicationModule }?.gradlePath ?: ":app"
            val discoveredTasks = if (buildSystem == BuildSystem.GRADLE) {
                variants.flatMap { v ->
                    listOf("$appMod:assemble$v", "$appMod:lint$v", "$appMod:test${v}UnitTest")
                } + "$appMod:dependencies"
            } else {
                emptyList()
            }

            val sbom = allDependencies.map { coord ->
                SbomDependencyEntry(
                    coordinate = coord,
                    licenseHint = inferLicenseHint(coord)
                )
            }

            val securityReport = BuildScriptRiskAnalyzer.analyze(rootDir)
            val projectHash = ZipSecurity.sha256String(
                scriptDigestBuilder.toString().ifBlank { "$projectName|$fileCount|$totalBytes" }
            )

            val initialReport = ProjectScanReport(
                projectId = projectId,
                projectName = projectName,
                projectRoot = rootDir.absolutePath,
                detectedTypes = detectedTypes,
                primaryType = primaryType,
                confidencePercent = confidence,
                buildSystem = buildSystem,
                modules = scannedModules,
                sourceLanguages = languages.toList(),
                fileCount = fileCount,
                totalSizeBytes = totalBytes,
                gradleVersion = gradleVersion,
                agpVersion = agpVersion,
                kotlinVersion = kotlinVersion,
                javaVersion = javaVersion,
                compileSdk = compileSdk,
                targetSdk = targetSdk,
                minSdk = minSdk,
                buildToolsVersion = buildToolsVersion,
                ndkVersion = ndkVersion,
                cmakeVersion = cmakeVersion,
                flutterSdkConstraint = flutterConstraint,
                nodeVersionConstraint = nodeConstraint,
                dependencies = allDependencies.toList(),
                plugins = allPlugins.toList(),
                signingConfigs = signingConfigs.toList(),
                supportedVariants = variants,
                warnings = warnings,
                errors = errors,
                securityReport = securityReport,
                scannedAt = System.currentTimeMillis(),
                projectHash = projectHash,
                intelligence = ProjectIntelligenceSummary(
                    conventionPlugins = conventionPlugins,
                    versionCatalogLibraries = catalog.libraries,
                    sbomDependencies = sbom,
                    duplicateResources = duplicateResources,
                    availableGradleTasks = discoveredTasks
                )
            )
            initialReport.copy(capabilityAssessment = BuildAdapterRegistry.assessCapability(initialReport))
        }

    private data class ParsedCatalog(
        val versions: Map<String, String>,
        val libraries: List<String>,
        val plugins: List<String>
    )

    private fun parseVersionCatalogFull(file: File): ParsedCatalog {
        if (!file.isFile) return ParsedCatalog(emptyMap(), emptyList(), emptyList())
        val versions = mutableMapOf<String, String>()
        val libraries = mutableListOf<String>()
        val plugins = mutableListOf<String>()
        var section = ""
        safeRead(file).lines().forEach { raw ->
            val line = raw.trim()
            if (line.startsWith("[")) {
                section = line
                return@forEach
            }
            if (line.isBlank() || line.startsWith("#") || "=" !in line) return@forEach
            val key = line.substringBefore("=").trim()
            val value = line.substringAfter("=").trim()
            when (section) {
                "[versions]" -> {
                    val clean = value.removeSurrounding("\"").removeSurrounding("'")
                    if (key.isNotBlank() && clean.isNotBlank()) versions[key] = clean
                }
                "[libraries]" -> {
                    val moduleAttr = Regex("""module\s*=\s*["']([^"']+)["']""").find(value)?.groupValues?.getOrNull(1)
                    val groupAttr = Regex("""group\s*=\s*["']([^"']+)["']""").find(value)?.groupValues?.getOrNull(1)
                    val nameAttr = Regex("""name\s*=\s*["']([^"']+)["']""").find(value)?.groupValues?.getOrNull(1)
                    val coordBase = moduleAttr ?: if (groupAttr != null && nameAttr != null) "$groupAttr:$nameAttr" else groupAttr
                    val verRef = Regex("""version\.ref\s*=\s*["']([^"']+)["']""").find(value)?.groupValues?.getOrNull(1)
                    val directVer = Regex("""version\s*=\s*["']([^"']+)["']""").find(value)?.groupValues?.getOrNull(1)
                    val resolvedVer = verRef?.let { versions[it] } ?: directVer
                    val label = when {
                        coordBase != null && resolvedVer != null -> "$coordBase:$resolvedVer"
                        coordBase != null -> coordBase
                        else -> key
                    }
                    libraries += label
                }
                "[plugins]" -> {
                    val id = Regex("""id\s*=\s*["']([^"']+)["']""").find(value)?.groupValues?.getOrNull(1)
                    if (id != null) plugins += id else plugins += key
                }
            }
        }
        return ParsedCatalog(versions, libraries, plugins)
    }

    private fun detectConventionPlugins(rootDir: File): List<String> {
        val found = mutableListOf<String>()
        listOf("build-logic", "buildSrc").forEach { dirName ->
            val dir = File(rootDir, dirName)
            if (dir.isDirectory) {
                dir.walkTopDown()
                    .maxDepth(4)
                    .filter { it.isFile && (it.name.endsWith(".convention.gradle.kts") || it.name.endsWith("Plugin.kt")) }
                    .forEach { found += it.relativeTo(rootDir).path }
                if (found.isEmpty()) found += "$dirName/"
            }
        }
        return found
    }

    private fun inferLicenseHint(coord: String): String {
        val l = coord.lowercase()
        return when {
            "androidx." in l || "com.google." in l || "org.jetbrains.kotlin" in l ||
                "com.squareup." in l || "io.ktor" in l || "com.android." in l -> "Apache-2.0"
            "org.junit" in l || "junit:" in l -> "EPL-2.0 / EPL-1.0"
            "org.robolectric" in l || "com.facebook." in l -> "MIT"
            else -> "Verify Upstream POM"
        }
    }

    private fun parseGradleWrapperVersion(file: File): String? {
        if (!file.isFile) return null
        val props = Properties()
        runCatching { file.inputStream().use { props.load(it) } }.getOrElse { return null }
        val distUrl = props.getProperty("distributionUrl") ?: return null
        return Regex("""gradle-([0-9]+(?:\.[0-9]+)+)""").find(distUrl)?.groupValues?.getOrNull(1)
    }

    private fun parseIncludedModules(settingsFile: File?, rootDir: File): List<Pair<String, File>> {
        if (settingsFile == null || !settingsFile.isFile) return emptyList()
        val content = safeRead(settingsFile)
        val regex = Regex("""include\s*\(?\s*([^)\n]+)\)?""")
        val modules = linkedSetOf<String>()
        regex.findAll(content).forEach { match ->
            Regex("""["'](:[^"']+)["']""").findAll(match.groupValues[1]).forEach { mod ->
                modules += mod.groupValues[1]
            }
        }
        return modules.map { gradlePath ->
            val rel = gradlePath.removePrefix(":").replace(":", "/")
            gradlePath to File(rootDir, rel)
        }
    }

    private fun extractAgpVersion(text: String, catalog: Map<String, String>): String? {
        catalog["agp"]?.let { return it }
        catalog["androidGradlePlugin"]?.let { return it }
        Regex("""com\.android\.(?:application|library)["']?\s*\)?\s*version\s*["']([^"']+)["']""")
            .find(text)?.groupValues?.getOrNull(1)?.let { return it }
        Regex("""com\.android\.tools\.build:gradle:([^"'\s)]+)""")
            .find(text)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    private fun extractKotlinVersion(text: String, catalog: Map<String, String>): String? {
        catalog["kotlin"]?.let { return it }
        Regex("""org\.jetbrains\.kotlin\.[a-z.]+["']?\s*\)?\s*version\s*["']([^"']+)["']""")
            .find(text)?.groupValues?.getOrNull(1)?.let { return it }
        Regex("""org\.jetbrains\.kotlin:kotlin-gradle-plugin:([^"'\s)]+)""")
            .find(text)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    private fun extractJavaVersion(text: String): String? {
        Regex("""VERSION_(\d+)""").find(text)?.groupValues?.getOrNull(1)?.let { return it }
        Regex("""jvmTarget\s*=\s*["'](?:1\.)?(\d+)["']""").find(text)?.groupValues?.getOrNull(1)?.let { return it }
        Regex("""JavaLanguageVersion\.of\(\s*(\d+)\s*\)""").find(text)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    private fun extractFirstIntOrStr(text: String, patterns: List<Regex>): String? {
        for (regex in patterns) {
            regex.find(text)?.groupValues?.getOrNull(1)?.let { return it }
        }
        return null
    }

    private fun extractQuotedValue(text: String, key: String): String? {
        val regex = Regex("""$key\s*(?:=|\s)\s*["']([^"']+)["']""")
        return regex.find(text)?.groupValues?.getOrNull(1)
    }

    private fun extractPlugins(text: String): List<String> {
        val list = mutableListOf<String>()
        Regex("""id\s*\(?\s*["']([^"']+)["']\s*\)?""").findAll(text).forEach {
            list += it.groupValues[1]
        }
        Regex("""alias\s*\(\s*libs\.plugins\.([A-Za-z0-9_.]+)\s*\)""").findAll(text).forEach {
            list += it.groupValues[1]
        }
        return list.distinct()
    }

    private fun extractDependencies(text: String): List<String> {
        val deps = mutableListOf<String>()
        Regex("""(?:implementation|api|ksp|kapt|testImplementation|androidTestImplementation)\s*\(\s*["']([^"']+)["']\s*\)""")
            .findAll(text).forEach { deps += it.groupValues[1] }
        Regex("""(?:implementation|api|ksp|kapt)\s*\(\s*(libs\.[A-Za-z0-9_.]+)\s*\)""")
            .findAll(text).forEach { deps += it.groupValues[1] }
        return deps.distinct()
    }

    private fun extractBlockNames(text: String, blockName: String): List<String> {
        val blockStart = Regex("""$blockName\s*\{""").find(text)?.range?.last ?: return emptyList()
        var depth = 1
        var i = blockStart + 1
        val sb = StringBuilder()
        while (i < text.length && depth > 0) {
            val ch = text[i]
            if (ch == '{') depth++
            else if (ch == '}') depth--
            if (depth > 0) sb.append(ch)
            i++
        }
        val inner = sb.toString()
        val names = linkedSetOf<String>()
        Regex("""(?:create|getByName|register)\s*\(\s*["']([^"']+)["']\s*\)""").findAll(inner).forEach {
            names += it.groupValues[1]
        }
        Regex("""(?m)^\s*([a-zA-Z][a-zA-Z0-9_]*)\s*\{""").findAll(inner).forEach {
            val candidate = it.groupValues[1]
            if (candidate !in setOf("create", "getByName", "register", "all", "configureEach")) {
                names += candidate
            }
        }
        return names.toList()
    }

    private fun buildVariantsList(modules: List<ScannedModule>): List<String> {
        val appMod = modules.firstOrNull { it.isApplicationModule } ?: modules.firstOrNull()
        val types = appMod?.buildTypes?.ifEmpty { listOf("debug", "release") } ?: listOf("debug", "release")
        val flavors = appMod?.productFlavors.orEmpty()
        if (flavors.isEmpty()) return types.map { it.replaceFirstChar(Char::uppercase) }
        return flavors.flatMap { flavor ->
            types.map { bt -> flavor + bt.replaceFirstChar(Char::uppercase) }
        }
    }

    private fun safeRead(file: File): String =
        runCatching { file.readText() }.getOrElse { "" }
}
