package com.example.feature.erroranalysis

import com.example.core.domain.BuildErrorReport
import com.example.core.domain.ErrorCategory
import com.example.core.domain.RepairProposal
import com.example.core.domain.RepairRisk
import java.io.File
import java.util.UUID

/**
 * Evidence-based classifier for Gradle, Kotlin, Java, AAPT2, D8, NDK, and runtime OS errors.
 */
object BuildErrorClassifier {

    private val fileLineRegex = Regex("""([^\s:]+\.(?:kt|java|xml|gradle|kts|cpp|c|h)):(\d+)""")

    fun classify(logs: List<String>, errorSummary: String? = null): List<BuildErrorReport> {
        val fullText = (logs + listOfNotNull(errorSummary)).joinToString("\n")
        if (fullText.isBlank()) return emptyList()

        val reports = mutableListOf<BuildErrorReport>()
        val locMatch = fileLineRegex.find(fullText)
        val matchedFile = locMatch?.groupValues?.getOrNull(1)
        val matchedLine = locMatch?.groupValues?.getOrNull(2)?.toIntOrNull()

        fun addReport(
            cat: ErrorCategory,
            matchedLines: List<String>,
            explanation: String,
            confidence: Int,
            action: String,
            permission: String = "Read Logs",
            risk: RepairRisk = RepairRisk.LOW
        ) {
            reports += BuildErrorReport(
                category = cat,
                originalLogExcerpt = matchedLines.joinToString("\n").take(400),
                relevantFile = matchedFile,
                lineNumber = matchedLine,
                explanation = explanation,
                confidencePercent = confidence,
                recommendedAction = action,
                requiredPermission = permission,
                repairRisk = risk,
                citedLogLines = matchedLines
            )
        }

        val lower = fullText.lowercase()

        if ("selinux" in lower || "no executable 'java'" in lower || "permission denied" in lower && "exec" in lower || "ld-linux" in lower) {
            addReport(
                cat = ErrorCategory.RUNTIME_EXECUTION_RESTRICTION,
                matchedLines = findCitedLines(logs, listOf("selinux", "java", "exec", "permission denied", "ld-linux")),
                explanation = "Android OS runtime restrictions (SELinux W^X or Bionic libc mismatch) prevented executing a compiler binary directly in app storage.",
                confidence = 95,
                action = "Inspect Device Diagnostics in Toolchain Manager or run with a Bionic-compatible toolchain.",
                permission = "Diagnostics Only",
                risk = RepairRisk.LOW
            )
        }

        if ("sdk location not found" in lower || "android_home" in lower || "failed to find target with hash string" in lower || "failed to find build tools" in lower) {
            addReport(
                cat = ErrorCategory.MISSING_SDK,
                matchedLines = findCitedLines(logs, listOf("sdk", "android_home", "target with hash", "build tools")),
                explanation = "Required Android SDK Platform or Build-Tools could not be located by Gradle.",
                confidence = 94,
                action = "Install the required Android SDK Platform / Build-Tools in Toolchain Manager or verify compileSdk alignment.",
                permission = "Download & Install SDK",
                risk = RepairRisk.LOW
            )
        }

        if ("unsupported class file major version" in lower || "java_home" in lower || "jvm toolchain" in lower || "requires java" in lower) {
            addReport(
                cat = ErrorCategory.MISSING_JDK,
                matchedLines = findCitedLines(logs, listOf("major version", "java_home", "jvm", "java")),
                explanation = "The configured JDK version does not match the version required by Gradle/AGP or project sourceCompatibility.",
                confidence = 92,
                action = "Align JDK version (17 or 21) in Toolchain Manager or project jvmTarget.",
                permission = "Toolchain Selection",
                risk = RepairRisk.LOW
            )
        }

        if ("minimum supported gradle version" in lower || "deprecated gradle features" in lower && "error" in lower) {
            addReport(
                cat = ErrorCategory.GRADLE_COMPATIBILITY,
                matchedLines = findCitedLines(logs, listOf("minimum supported gradle", "gradle version")),
                explanation = "The Android Gradle Plugin requires a newer Gradle distribution in gradle-wrapper.properties.",
                confidence = 96,
                action = "Update distributionUrl in gradle/wrapper/gradle-wrapper.properties to a compatible Gradle version.",
                permission = "Modify gradle-wrapper.properties (Approval Required)",
                risk = RepairRisk.MEDIUM
            )
        }

        if ("could not resolve all files" in lower || "could not find " in lower || "failed to resolve:" in lower) {
            addReport(
                cat = ErrorCategory.DEPENDENCY_RESOLUTION,
                matchedLines = findCitedLines(logs, listOf("could not resolve", "could not find", "failed to resolve")),
                explanation = "Gradle failed to resolve one or more Maven dependencies or plugin artifacts.",
                confidence = 90,
                action = "Verify repository declarations (google(), mavenCentral()) and dependency coordinates.",
                permission = "Network / Build Script Review",
                risk = RepairRisk.MEDIUM
            )
        }

        if ("unknownhostexception" in lower || "timed out" in lower || "connection refused" in lower || "sslhandshakeexception" in lower) {
            addReport(
                cat = ErrorCategory.NETWORK,
                matchedLines = findCitedLines(logs, listOf("unknownhost", "timed out", "connection", "ssl")),
                explanation = "Network failure prevented downloading Gradle distributions or Maven dependencies.",
                confidence = 91,
                action = "Check network connectivity or retry with offline cache if dependencies were previously downloaded.",
                permission = "Network Access",
                risk = RepairRisk.LOW
            )
        }

        if ("e: " in lower || "unresolved reference" in lower || "type mismatch" in lower) {
            addReport(
                cat = ErrorCategory.KOTLIN_COMPILATION,
                matchedLines = findCitedLines(logs, listOf("e: ", "unresolved reference", "type mismatch")),
                explanation = "Kotlin compiler reported syntax or type errors in project source files.",
                confidence = 93,
                action = "Review the reported Kotlin file and line number, or run AI Error Analysis for a patch suggestion.",
                permission = "Source Edit (Approval Required)",
                risk = RepairRisk.MEDIUM
            )
        }

        if ("aapt" in lower || "resource linking failed" in lower || "error: resource" in lower) {
            addReport(
                cat = ErrorCategory.RESOURCE,
                matchedLines = findCitedLines(logs, listOf("aapt", "resource linking", "error: resource")),
                explanation = "Android resource compiler (AAPT2) failed while linking XML resources or drawables.",
                confidence = 90,
                action = "Check XML attribute names, missing drawable/string references, and namespace declarations.",
                permission = "Resource Edit (Approval Required)",
                risk = RepairRisk.LOW
            )
        }

        if ("outofmemoryerror" in lower || "exit code 137" in lower || "gc overhead limit" in lower) {
            addReport(
                cat = ErrorCategory.MEMORY,
                matchedLines = findCitedLines(logs, listOf("outofmemory", "137", "gc overhead", "heap space")),
                explanation = "JVM or native compiler exceeded available device memory (or Android LMKD terminated the build process).",
                confidence = 94,
                action = "Lower org.gradle.jvmargs heap size (e.g., -Xmx768m) and limit --max-workers=1 in gradle.properties.",
                permission = "Modify gradle.properties (Approval Required)",
                risk = RepairRisk.LOW
            )
        }

        if ("no space left on device" in lower || "insufficient storage" in lower) {
            addReport(
                cat = ErrorCategory.STORAGE,
                matchedLines = findCitedLines(logs, listOf("no space", "storage")),
                explanation = "Device internal storage filled up during dependency extraction or build output generation.",
                confidence = 96,
                action = "Clear unused workspaces or cached downloads in Settings / Toolchain Manager.",
                permission = "Storage Cleanup",
                risk = RepairRisk.LOW
            )
        }

        if ("keystore" in lower || "signingconfig" in lower || "apksigner" in lower) {
            addReport(
                cat = ErrorCategory.SIGNING,
                matchedLines = findCitedLines(logs, listOf("keystore", "signing", "apksigner")),
                explanation = "APK signing failed due to missing keystore, invalid alias, or incorrect credentials.",
                confidence = 88,
                action = "Select or import a valid keystore in Signing Manager and verify credentials.",
                permission = "Signing Configuration",
                risk = RepairRisk.MEDIUM
            )
        }

        if (reports.isEmpty()) {
            val tailCited = if (logs.isEmpty()) {
                listOfNotNull(errorSummary?.let { "Summary: $it" })
            } else {
                val startIdx = (logs.size - 8).coerceAtLeast(0)
                logs.subList(startIdx, logs.size).mapIndexed { offset, line ->
                    "Line ${startIdx + offset + 1}: $line"
                }
            }
            addReport(
                cat = ErrorCategory.UNKNOWN,
                matchedLines = tailCited,
                explanation = "Build failed with an unrecognized diagnostic pattern.",
                confidence = 40,
                action = "Inspect the full build log or run Gemini AI Error Analysis to diagnose the root cause.",
                permission = "Read Logs",
                risk = RepairRisk.HIGH
            )
        }

        return reports
    }

    /**
     * Generates deterministic safe repair proposals (e.g. gradle.properties memory tuning)
     * that still require explicit user approval before modifying files.
     */
    fun generateDeterministicProposals(
        projectRoot: File,
        reports: List<BuildErrorReport>,
        installedAndroidHome: File? = null
    ): List<RepairProposal> {
        val proposals = mutableListOf<RepairProposal>()
        if (reports.any { it.category == ErrorCategory.MEMORY }) {
            val propsFile = File(projectRoot, "gradle.properties")
            val original = if (propsFile.isFile) propsFile.readText() else ""
            val updated = if (original.contains("org.gradle.jvmargs")) {
                original.replace(Regex("""org\.gradle\.jvmargs=.*"""), "org.gradle.jvmargs=-Xmx768m -XX:MaxMetaspaceSize=256m -Dfile.encoding=UTF-8")
            } else {
                (original.trimEnd() + "\norg.gradle.jvmargs=-Xmx768m -XX:MaxMetaspaceSize=256m -Dfile.encoding=UTF-8\n").trimStart()
            }
            if (updated != original) {
                proposals += RepairProposal(
                    proposalId = UUID.randomUUID().toString(),
                    title = "Optimize Gradle JVM Memory for Mobile",
                    targetRelativePath = "gradle.properties",
                    originalContent = original,
                    proposedContent = updated,
                    unifiedDiff = SafePatchManager.buildSimpleDiff("gradle.properties", original, updated),
                    risk = RepairRisk.LOW,
                    rationale = "Caps Gradle heap at 768 MB to reduce LMKD out-of-memory kills on mobile devices.",
                    isAiGenerated = false
                )
            }
        }
        if (reports.any { it.category == ErrorCategory.GRADLE_COMPATIBILITY }) {
            val wrapperFile = File(projectRoot, "gradle/wrapper/gradle-wrapper.properties")
            if (wrapperFile.isFile) {
                val original = wrapperFile.readText()
                val updated = original.replace(
                    Regex("""distributionUrl=.*"""),
                    """distributionUrl=https\://services.gradle.org/distributions/gradle-8.11.1-bin.zip"""
                )
                if (updated != original) {
                    proposals += RepairProposal(
                        proposalId = UUID.randomUUID().toString(),
                        title = "Upgrade Gradle Wrapper to 8.11.1",
                        targetRelativePath = "gradle/wrapper/gradle-wrapper.properties",
                        originalContent = original,
                        proposedContent = updated,
                        unifiedDiff = SafePatchManager.buildSimpleDiff(
                            "gradle/wrapper/gradle-wrapper.properties",
                            original,
                            updated
                        ),
                        risk = RepairRisk.MEDIUM,
                        rationale = "Aligns Gradle wrapper distributionUrl with modern AGP 8.x requirements.",
                        isAiGenerated = false
                    )
                }
            }
        }
        if (reports.any { it.category == ErrorCategory.MISSING_SDK } &&
            installedAndroidHome != null &&
            installedAndroidHome.isDirectory
        ) {
            val localProps = File(projectRoot, "local.properties")
            val original = if (localProps.isFile) localProps.readText() else ""
            val escapedPath = installedAndroidHome.absolutePath.replace("\\", "\\\\")
            val updated = if (original.contains(Regex("""^sdk\.dir=.*""", RegexOption.MULTILINE))) {
                original.replace(Regex("""^sdk\.dir=.*""", RegexOption.MULTILINE), "sdk.dir=$escapedPath")
            } else {
                (original.trimEnd() + "\nsdk.dir=$escapedPath\n").trimStart()
            }
            if (updated != original) {
                proposals += RepairProposal(
                    proposalId = UUID.randomUUID().toString(),
                    title = "Point local.properties sdk.dir to Installed Android SDK",
                    targetRelativePath = "local.properties",
                    originalContent = original,
                    proposedContent = updated,
                    unifiedDiff = SafePatchManager.buildSimpleDiff("local.properties", original, updated),
                    risk = RepairRisk.LOW,
                    rationale = "Configures Gradle to locate the verified Android SDK directory installed in app toolchains.",
                    isAiGenerated = false
                )
            }
        }
        return proposals
    }

    private fun findCitedLines(logs: List<String>, keywords: List<String>): List<String> {
        val matched = logs.mapIndexedNotNull { idx, line ->
            val l = line.lowercase()
            if (keywords.any { it in l }) "Line ${idx + 1}: $line" else null
        }
        if (matched.isNotEmpty()) return matched.take(5)
        val startIdx = (logs.size - 5).coerceAtLeast(0)
        return logs.subList(startIdx, logs.size).mapIndexed { offset, line ->
            "Line ${startIdx + offset + 1}: $line"
        }
    }
}
