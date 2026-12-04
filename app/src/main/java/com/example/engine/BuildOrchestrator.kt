package com.example.engine

import android.content.Context
import com.example.core.database.ArtifactEntity
import com.example.core.database.BuildEntity
import com.example.core.database.BuildLogEntity
import com.example.core.domain.BuildPlan
import com.example.core.domain.BuildState
import com.example.core.security.SecretRedactor
import com.example.data.repository.MinazRepository
import com.example.feature.apkdelivery.ApkValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class LiveBuildStatus(
    val buildId: String? = null,
    val projectId: String? = null,
    val state: BuildState = BuildState.CREATED,
    val progressMessage: String = "Idle",
    val exitCode: Int? = null
)

/**
 * Executes real build processes via ProcessBuilder, validates BuildState transitions,
 * streams redacted logs into Room, enforces timeouts and cancellation, and runs
 * ApkValidator before ever allowing SUCCEEDED.
 */
class BuildOrchestrator(
    private val context: Context,
    private val repository: MinazRepository
) {
    private val _liveStatus = MutableStateFlow(LiveBuildStatus())
    val liveStatus: StateFlow<LiveBuildStatus> = _liveStatus.asStateFlow()

    @Volatile
    private var activeProcess: Process? = null
    private val cancelRequested = AtomicBoolean(false)

    fun cancelActiveBuild() {
        cancelRequested.set(true)
        val current = _liveStatus.value
        if (current.state.canTransitionTo(BuildState.CANCELLING)) {
            _liveStatus.value = current.copy(
                state = BuildState.CANCELLING,
                progressMessage = "Terminating build process..."
            )
        }
        activeProcess?.destroyForcibly()
    }

    suspend fun executeBuild(
        plan: BuildPlan,
        projectRoot: File,
        timeoutMinutes: Long = 20L
    ): BuildEntity = withContext(Dispatchers.IO) {
        val buildId = UUID.randomUUID().toString()
        val startTime = System.currentTimeMillis()
        cancelRequested.set(false)

        var currentState = BuildState.CREATED
        fun transition(next: BuildState, message: String) {
            check(currentState.canTransitionTo(next)) {
                "Invalid build state transition: $currentState -> $next"
            }
            currentState = next
            _liveStatus.value = LiveBuildStatus(
                buildId = buildId,
                projectId = plan.projectId,
                state = next,
                progressMessage = message
            )
        }

        val initialEntity = BuildEntity(
            buildId = buildId,
            projectId = plan.projectId,
            buildAdapter = plan.buildAdapterName,
            buildVariant = plan.buildVariant,
            buildType = plan.buildType,
            buildStatus = currentState.name,
            buildPlan = plan.commandLine.joinToString(" "),
            startTime = startTime,
            endTime = null,
            exitCode = null,
            errorSummary = null
        )
        repository.upsertBuild(initialEntity)

        suspend fun logLine(level: String, msg: String) {
            repository.insertLog(
                BuildLogEntity(
                    buildId = buildId,
                    logLevel = level,
                    logMessage = SecretRedactor.redact(msg),
                    timestamp = System.currentTimeMillis()
                )
            )
        }

        try {
            transition(BuildState.VALIDATING, "Verifying pre-flight environment...")
            repository.upsertBuild(initialEntity.copy(buildStatus = currentState.name))
            logLine("INFO", "Build ID: $buildId")
            logLine("INFO", "Adapter: ${plan.buildAdapterName} | Variant: ${plan.buildVariant}")
            logLine("INFO", "Working directory: ${projectRoot.absolutePath}")
            logLine("INFO", "Command: ${plan.commandLine.joinToString(" ")}")

            if (!plan.canExecuteOnThisDevice || plan.commandLine.isEmpty()) {
                val reason = plan.blockingReason ?: "Environment validation failed."
                logLine("ERROR", "PRE-FLIGHT BLOCKED: $reason")
                transition(BuildState.FAILED, reason)
                val failed = initialEntity.copy(
                    buildStatus = BuildState.FAILED.name,
                    endTime = System.currentTimeMillis(),
                    exitCode = -1,
                    errorSummary = reason
                )
                repository.upsertBuild(failed)
                return@withContext failed
            }

            transition(BuildState.READY, "Environment verified. Launching compiler process...")
            transition(BuildState.BUILDING, "Compiling ${plan.projectName} (${plan.buildVariant})...")
            repository.upsertBuild(initialEntity.copy(buildStatus = BuildState.BUILDING.name))

            val pb = ProcessBuilder(plan.commandLine)
                .directory(projectRoot)
                .redirectErrorStream(true)
            pb.environment().putAll(plan.environmentVariables)

            val process = pb.start()
            activeProcess = process

            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                while (true) {
                    if (cancelRequested.get()) {
                        process.destroyForcibly()
                        break
                    }
                    val line = reader.readLine() ?: break
                    val level = when {
                        line.contains("error:", ignoreCase = true) || line.startsWith("e:") -> "ERROR"
                        line.contains("warning:", ignoreCase = true) || line.startsWith("w:") -> "WARN"
                        else -> "INFO"
                    }
                    logLine(level, line)
                }
            }

            val finishedInTime = process.waitFor(timeoutMinutes, TimeUnit.MINUTES)
            if (!finishedInTime) {
                process.destroyForcibly()
                val msg = "Build exceeded ${timeoutMinutes}-minute timeout and was terminated."
                logLine("ERROR", msg)
                transition(BuildState.FAILED, msg)
                val timedOut = initialEntity.copy(
                    buildStatus = BuildState.FAILED.name,
                    endTime = System.currentTimeMillis(),
                    exitCode = -2,
                    errorSummary = msg
                )
                repository.upsertBuild(timedOut)
                return@withContext timedOut
            }

            if (cancelRequested.get()) {
                logLine("WARN", "Build cancelled by user.")
                if (currentState != BuildState.CANCELLING) {
                    transition(BuildState.CANCELLING, "Cancelling...")
                }
                transition(BuildState.CANCELLED, "Build cancelled")
                val cancelled = initialEntity.copy(
                    buildStatus = BuildState.CANCELLED.name,
                    endTime = System.currentTimeMillis(),
                    exitCode = -3,
                    errorSummary = "Cancelled by user."
                )
                repository.upsertBuild(cancelled)
                return@withContext cancelled
            }

            val exitCode = process.exitValue()
            logLine("INFO", "Process exited with code $exitCode")

            if (exitCode != 0) {
                val err = "Build process exited with non-zero code $exitCode."
                transition(BuildState.FAILED, err)
                val failed = initialEntity.copy(
                    buildStatus = BuildState.FAILED.name,
                    endTime = System.currentTimeMillis(),
                    exitCode = exitCode,
                    errorSummary = err
                )
                repository.upsertBuild(failed)
                return@withContext failed
            }

            transition(BuildState.VALIDATING_ARTIFACT, "Validating generated APK...")
            val apks = GradleBuildAdapter().discoverApkArtifacts(projectRoot)
            val validApk = apks.firstOrNull { ApkValidator.validate(it).isValidForDelivery }
            if (validApk == null) {
                val err = "Build exited 0, but no valid APK artifact was produced or validated."
                logLine("ERROR", err)
                transition(BuildState.FAILED, err)
                val failed = initialEntity.copy(
                    buildStatus = BuildState.FAILED.name,
                    endTime = System.currentTimeMillis(),
                    exitCode = exitCode,
                    errorSummary = err
                )
                repository.upsertBuild(failed)
                return@withContext failed
            }

            val report = ApkValidator.validate(validApk)
            val deliveredFile = File(repository.apksDir, "${buildId}_${validApk.name}")
            validApk.copyTo(deliveredFile, overwrite = true)

            repository.upsertArtifact(
                ArtifactEntity(
                    artifactId = UUID.randomUUID().toString(),
                    buildId = buildId,
                    artifactName = validApk.name,
                    artifactPath = deliveredFile.absolutePath,
                    artifactType = "APK",
                    packageName = report.packageName,
                    versionName = report.versionName,
                    versionCode = report.versionCode,
                    artifactSize = report.fileSizeBytes,
                    sha256 = report.sha256,
                    signatureStatus = report.signatureStatus,
                    createdAt = System.currentTimeMillis()
                )
            )

            logLine("INFO", "APK validated and stored: ${deliveredFile.name} (${report.fileSizeBytes} bytes, SHA-256: ${report.sha256})")
            transition(BuildState.SUCCEEDED, "APK built and validated successfully.")
            val succeeded = initialEntity.copy(
                buildStatus = BuildState.SUCCEEDED.name,
                endTime = System.currentTimeMillis(),
                exitCode = exitCode,
                errorSummary = null
            )
            repository.upsertBuild(succeeded)
            repository.getProject(plan.projectId)?.let { proj ->
                repository.upsertProject(proj.copy(lastBuiltAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
            }
            succeeded
        } catch (e: Exception) {
            val errMsg = e.message ?: "Unexpected build execution failure"
            logLine("ERROR", errMsg)
            if (currentState.canTransitionTo(BuildState.FAILED)) {
                transition(BuildState.FAILED, errMsg)
            }
            val failed = initialEntity.copy(
                buildStatus = BuildState.FAILED.name,
                endTime = System.currentTimeMillis(),
                exitCode = -1,
                errorSummary = errMsg
            )
            repository.upsertBuild(failed)
            failed
        } finally {
            activeProcess = null
        }
    }
}
