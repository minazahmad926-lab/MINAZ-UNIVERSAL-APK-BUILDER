package com.example.ai

import android.util.Log
import com.example.core.domain.RepairProposal
import com.example.core.domain.RepairRisk
import com.example.core.security.SecretRedactor
import com.example.feature.erroranalysis.SafePatchManager
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class AiErrorAnalysisResult(
    val rootCause: String,
    val explanation: String,
    val retryRecommendation: String,
    val suggestedFileRelativePath: String?,
    val suggestedReplacementContent: String?,
    val riskLevel: RepairRisk,
    val modelUsed: String
)

sealed interface AiAnalysisUiState {
    data object Idle : AiAnalysisUiState
    data object Loading : AiAnalysisUiState
    data class Streaming(val partialText: String) : AiAnalysisUiState
    data class Success(
        val analysis: AiErrorAnalysisResult,
        val proposal: RepairProposal?
    ) : AiAnalysisUiState
    data class Error(val message: String) : AiAnalysisUiState
}

/**
 * Read-only advisory Gemini analyzer via Firebase AI Logic.
 * Uses gemini-4-hydrogen (ThinkingLevel.LOW) with automatic failover to
 * gemini-3.5-flash-lite (ThinkingLevel.MINIMAL) and split 25s/35s timeouts.
 * AI output is treated as untrusted and never auto-applied or executed.
 */
class AiErrorAnalyzer {

    private val analysisSchema = Schema.obj(
        properties = mapOf(
            "rootCause" to Schema.string(description = "Concise summary of the root cause"),
            "explanation" to Schema.string(description = "Detailed technical explanation based strictly on the provided build logs"),
            "retryRecommendation" to Schema.string(description = "Recommended next step before retrying the build"),
            "suggestedFileRelativePath" to Schema.string(
                description = "Relative path of a single config/build file to patch if safe, or empty string if no file patch applies",
                nullable = true
            ),
            "suggestedReplacementContent" to Schema.string(
                description = "Full replacement content for suggestedFileRelativePath if applicable, or empty string",
                nullable = true
            ),
            "riskLevel" to Schema.enumeration(
                values = listOf("LOW", "MEDIUM", "HIGH"),
                description = "Risk level of applying the suggested change"
            )
        ),
        optionalProperties = listOf("suggestedFileRelativePath", "suggestedReplacementContent")
    )

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = analysisSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val systemPrompt = content {
        text(
            "You are a senior Android build systems engineer analyzing redacted build logs. " +
                "Base every claim strictly on log evidence. Do not invent fake success. " +
                "Never suggest disabling security checks or bypassing signing verification."
        )
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    suspend fun analyzeBuildFailure(
        projectName: String,
        projectRoot: File,
        logs: List<String>,
        errorSummary: String?,
        onStreamProgress: (String) -> Unit
    ): Pair<AiErrorAnalysisResult, RepairProposal?> {
        val redactedLogs = logs.takeLast(80).joinToString("\n") { SecretRedactor.redact(it) }
        val redactedSummary = SecretRedactor.redact(errorSummary.orEmpty())

        val prompt = """
            Project: $projectName
            Error Summary: $redactedSummary
            Recent Build Logs:
            $redactedLogs

            Provide root cause analysis, explanation, retry recommendation, and optionally a safe config patch if clearly evidenced.
        """.trimIndent()

        var usedModel = "gemini-4-hydrogen"
        val jsonString = runWithFallback(
            onFallback = { usedModel = "gemini-3.5-flash-lite" }
        ) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onStreamProgress(buffer.toString())
                }
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("Gemini returned an empty analysis response.")
        }

        val json = JSONObject(jsonString)
        val rootCause = json.optString("rootCause", "Unable to determine root cause")
        val explanation = json.optString("explanation", "")
        val retry = json.optString("retryRecommendation", "")
        val relPath = json.optString("suggestedFileRelativePath", "").trim().takeIf { it.isNotBlank() }
        val replacement = json.optString("suggestedReplacementContent", "").takeIf { it.isNotBlank() }
        val risk = when (json.optString("riskLevel", "MEDIUM").uppercase()) {
            "LOW" -> RepairRisk.LOW
            "HIGH" -> RepairRisk.HIGH
            else -> RepairRisk.MEDIUM
        }

        val result = AiErrorAnalysisResult(
            rootCause = rootCause,
            explanation = explanation,
            retryRecommendation = retry,
            suggestedFileRelativePath = relPath,
            suggestedReplacementContent = replacement,
            riskLevel = risk,
            modelUsed = usedModel
        )

        val proposal = if (relPath != null && replacement != null && !relPath.contains("..")) {
            val existingFile = File(projectRoot, relPath)
            val canonicalRoot = projectRoot.canonicalPath
            if (existingFile.canonicalPath.startsWith(canonicalRoot + File.separator)) {
                val orig = if (existingFile.isFile) runCatching { existingFile.readText() }.getOrDefault("") else ""
                RepairProposal(
                    proposalId = UUID.randomUUID().toString(),
                    title = "AI-Suggested Patch: $relPath",
                    targetRelativePath = relPath,
                    originalContent = orig,
                    proposedContent = replacement,
                    unifiedDiff = SafePatchManager.buildSimpleDiff(relPath, orig, replacement),
                    risk = risk,
                    rationale = "$rootCause (AI-generated; review diff carefully before applying)",
                    isAiGenerated = true
                )
            } else {
                null
            }
        } else {
            null
        }

        return result to proposal
    }

    private suspend fun <T> runWithFallback(
        onFallback: () -> Unit,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out; falling back to gemini-3.5-flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model transient error; falling back", e)
        }
        onFallback()
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP.containsMatchIn(msg) ||
                TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    companion object {
        private const val TAG = "AiErrorAnalyzer"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L
        private val TRANSIENT_HTTP = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_PHRASES = listOf(
            "unavailable", "overloaded", "high demand", "resource exhausted",
            "resource_exhausted", "quota", "rate limit", "too many requests", "deadline exceeded"
        )
    }
}
