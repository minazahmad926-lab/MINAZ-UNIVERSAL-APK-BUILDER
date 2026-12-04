package com.example.core.security

import java.io.File

enum class RiskSeverity { INFO, LOW, MEDIUM, HIGH, CRITICAL }

data class ScriptRiskFinding(
    val filePath: String,
    val lineNumber: Int,
    val severity: RiskSeverity,
    val category: String,
    val description: String,
    val snippet: String
)

data class ScriptSecurityReport(
    val findings: List<ScriptRiskFinding>,
    val externalRepositories: List<String>,
    val customPlugins: List<String>,
    val requiresExplicitSecurityAck: Boolean
)

/**
 * Inspects Gradle, CMake, and custom build scripts for arbitrary code execution,
 * insecure HTTP repositories, dynamic remote scripts, and embedded credentials.
 */
object BuildScriptRiskAnalyzer {

    private val trustedRepos = setOf(
        "dl.google.com",
        "repo.maven.apache.org",
        "repo1.maven.org",
        "plugins.gradle.org",
        "jitpack.io",
        "services.gradle.org"
    )

    private val urlRegex = Regex("""https?://[^\s"'`)]+""")
    private val pluginIdRegex = Regex("""id\s*\(?\s*["']([^"']+)["']\s*\)?""")

    fun analyze(projectRoot: File): ScriptSecurityReport {
        val findings = mutableListOf<ScriptRiskFinding>()
        val repos = linkedSetOf<String>()
        val plugins = linkedSetOf<String>()

        val scriptNames = setOf(
            "build.gradle",
            "build.gradle.kts",
            "settings.gradle",
            "settings.gradle.kts",
            "gradle.properties",
            "CMakeLists.txt"
        )

        projectRoot.walkTopDown()
            .maxDepth(5)
            .filter { file ->
                file.isFile && (file.name in scriptNames || file.extension == "gradle")
            }
            .forEach { file ->
                val relPath = file.relativeTo(projectRoot).path
                val lines = runCatching { file.readLines() }.getOrElse { emptyList() }
                lines.forEachIndexed { idx, rawLine ->
                    val lineNum = idx + 1
                    val line = rawLine.trim()
                    if (line.startsWith("//") || line.startsWith("#")) return@forEachIndexed

                    urlRegex.findAll(line).forEach { match ->
                        val url = match.value
                        if (url.startsWith("http://")) {
                            findings += ScriptRiskFinding(
                                filePath = relPath,
                                lineNumber = lineNum,
                                severity = RiskSeverity.HIGH,
                                category = "Insecure HTTP Endpoint",
                                description = "Plaintext HTTP URL allows MITM tampering during dependency or script resolution.",
                                snippet = line.take(120)
                            )
                        }
                        val host = url.substringAfter("://").substringBefore("/").substringBefore(":")
                        if (host.isNotBlank() && host !in trustedRepos) {
                            repos += url
                        }
                    }

                    if (line.contains("apply") && line.contains("from") && line.contains("http")) {
                        findings += ScriptRiskFinding(
                            filePath = relPath,
                            lineNumber = lineNum,
                            severity = RiskSeverity.CRITICAL,
                            category = "Remote Script Inclusion",
                            description = "Build script imports and executes remote Gradle script.",
                            snippet = line.take(120)
                        )
                    }

                    if (line.contains("exec {") ||
                        line.contains("exec(") ||
                        line.contains("ProcessBuilder") ||
                        line.contains("Runtime.getRuntime().exec") ||
                        line.contains("execute(")
                    ) {
                        findings += ScriptRiskFinding(
                            filePath = relPath,
                            lineNumber = lineNum,
                            severity = RiskSeverity.HIGH,
                            category = "Arbitrary Command Execution",
                            description = "Build script invokes external OS commands during build configuration/execution.",
                            snippet = line.take(120)
                        )
                    }

                    if ((line.contains("storePassword", ignoreCase = true) ||
                            line.contains("keyPassword", ignoreCase = true)) &&
                        !line.contains("System.getenv") &&
                        !line.contains("findProperty") &&
                        line.contains("=")
                    ) {
                        findings += ScriptRiskFinding(
                            filePath = relPath,
                            lineNumber = lineNum,
                            severity = RiskSeverity.MEDIUM,
                            category = "Hardcoded Signing Credential",
                            description = "Potential plaintext signing password detected in build script.",
                            snippet = SecretRedactor.redact(line.take(120))
                        )
                    }

                    pluginIdRegex.findAll(line).forEach { match ->
                        val pluginId = match.groupValues[1]
                        if (!pluginId.startsWith("com.android.") &&
                            !pluginId.startsWith("org.jetbrains.kotlin") &&
                            !pluginId.startsWith("com.google.")
                        ) {
                            plugins += pluginId
                        }
                    }
                }
            }

        val requiresAck = findings.any {
            it.severity == RiskSeverity.HIGH || it.severity == RiskSeverity.CRITICAL
        } || repos.isNotEmpty() || plugins.isNotEmpty()

        return ScriptSecurityReport(
            findings = findings,
            externalRepositories = repos.toList(),
            customPlugins = plugins.toList(),
            requiresExplicitSecurityAck = requiresAck
        )
    }
}
