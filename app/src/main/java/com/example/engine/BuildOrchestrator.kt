package com.example.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.Process as AndroidProcess
import com.example.core.database.ArtifactEntity
import com.example.core.database.BuildEntity
import com.example.core.database.BuildLogEntity
import com.example.core.domain.BuildPhase
import com.example.core.domain.BuildPlan
import com.example.core.domain.BuildState
import com.example.core.security.SecretRedactor
import com.example.data.repository.MinazRepository
import com.example.feature.apkdelivery.ApkValidator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
    val phase: BuildPhase = BuildPhase.VALIDATING,
    val progressMessage: String = "Idle",
    val exitCode: Int? = null,
    val startedAtMs: Long? = null,
    val elapsedSeconds: Long = 0L,
    val groundedEtaSeconds: Long? = null,
    val memoryWarning: String? = null,
    val thermalWarning: String? = null
)

/**
 * Serialized, deadlock-free process build orchestrator:
 * - Serializes concurrent build triggers with a Mutex (F-12)
 * - Drains merged process output in a dedicated non-blocking reader while a separate watchdog
 *   enforces hard timeout & immediate cancellation (F-02)
 * - Terminates the entire descendant process tree on timeout/cancellation (F-02 / F-12)
 * - Batches redacted logs into Room, tracks real Gradle phases & grounded ETA only from prior succeeded builds
 * - Validates APK cryptographically via ApkValidator before ever allowing SUCCEEDED.
 */
class BuildOrchestrator(
    private val context: Context,
    private val repository: MinazRepository
) {
    private val _liveStatus = MutableStateFlow(LiveBuildStatus())
    val liveStatus: StateFlow<LiveBuildStatus> = _liveStatus.asStateFlow()

    private val buildMutex = Mutex()

    @Volatile
    private var activeProcess: Process? = null
    private val cancelRequested = AtomicBoolean(false)

    fun isBuildRunning(): Boolean = buildMutex.isLocked

    fun cancelActiveBuild() {
        cancelRequested.set(true)
        val current = _liveStatus.value
        if (current.state.canTransitionTo(BuildState.CANCELLING)) {
            _liveStatus.value = current.copy(
                state = BuildState.CANCELLING,
                phase = BuildPhase.CANCELLED,
                progressMessage = "Terminating active build process tree..."
            )
        }
        activeProcess?.let { killProcessTree(it) }
    }

    suspend fun executeBuild(
        plan: BuildPlan,
        projectRoot: File,
        timeoutMinutes: Long = 20L
    ): BuildEntity = withContext(Dispatchers.IO) {
        val buildId = UUID.randomUUID().toString()
        val startTime = System.currentTimeMillis()

        if (!buildMutex.tryLock()) {
            val busyMsg = "Another build is already in progress. Wait for it to finish or cancel it first."
            val rejected = BuildEntity(
                buildId = buildId,
                projectId = plan.projectId,
                buildAdapter = plan.buildAdapterName,
                buildVariant = plan.buildVariant,
                buildType = plan.buildType,
                buildStatus = BuildState.FAILED.name,
                buildPlan = plan.commandLine.joinToString(" "),
                startTime = startTime,
                endTime = System.currentTimeMillis(),
                exitCode = -4,
                errorSummary = busyMsg
            )
            repository.upsertBuild(rejected)
            return@withContext rejected
        }

        try {
            executeBuildSerialized(
                buildId = buildId,
                startTime = startTime,
                plan = plan,
                projectRoot = projectRoot,
                timeoutMillis = timeoutMinutes.coerceAtLeast(1L) * 60_000L
            )
        } finally {
            activeProcess = null
            if (buildMutex.isLocked) {
                buildMutex.unlock()
            }
        }
    }

    private suspend fun executeBuildSerialized(
        buildId: String,
        startTime: Long,
        plan: BuildPlan,
        projectRoot: File,
        timeoutMillis: Long
    ): BuildEntity {
        cancelRequested.set(false)

        val priorSucceeded = runCatching {
            repository.getLatestSucceededBuild(plan.projectId, plan.buildVariant)
        }.getOrNull()
        val baselineDurationMs = priorSucceeded?.let { b ->
            val end = b.endTime
            if (end != null && end > b.startTime) end - b.startTime else null
        }

        var currentState = BuildState.CREATED
        var currentPhase = BuildPhase.VALIDATING

        fun refreshTelemetryAndPublish(nextState: BuildState, phase: BuildPhase, message: String) {
            val now = System.currentTimeMillis()
            val elapsedMs = (now - startTime).coerceAtLeast(0L)
            val etaSec = baselineDurationMs?.let { base ->
                ((base - elapsedMs) / 1000L).coerceAtLeast(0L)
            }
            val (memWarn, thermWarn) = probeMemoryAndThermal()
            _liveStatus.value = LiveBuildStatus(
                buildId = buildId,
                projectId = plan.projectId,
                state = nextState,
                phase = phase,
                progressMessage = message,
                startedAtMs = startTime,
                elapsedSeconds = elapsedMs / 1000L,
                groundedEtaSeconds = etaSec,
                memoryWarning = memWarn,
                thermalWarning = thermWarn
            )
        }

        fun transition(next: BuildState, phase: BuildPhase, message: String) {
            check(currentState.canTransitionTo(next)) {
                "Invalid build state transition: $currentState -> $next"
            }
            currentState = next
            currentPhase = phase
            refreshTelemetryAndPublish(next, phase, message)
        }

        val initialEntity = BuildEntity(
            buildId = buildId,
            projectId = plan.projectId,
            buildAdapter = plan.buildAdapterName,
            buildVariant = plan.buildVariant,
            buildType = plan.buildType,
            buildStatus = currentState.name,
            buildPlan = SecretRedactor.redact(plan.commandLine.joinToString(" ")),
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
            transition(BuildState.VALIDATING, BuildPhase.VALIDATING, "Verifying pre-flight environment...")
            repository.upsertBuild(initialEntity.copy(buildStatus = currentState.name))
            logLine("INFO", "Build ID: $buildId")
            logLine("INFO", "Adapter: ${plan.buildAdapterName} | Variant: ${plan.buildVariant}")
            logLine("INFO", "Working directory: ${projectRoot.absolutePath}")
            logLine("INFO", "Command: ${plan.commandLine.joinToString(" ")}")

            if (!plan.canExecuteOnThisDevice || plan.commandLine.isEmpty()) {
                val reason = plan.blockingReason ?: "Environment validation failed."
                logLine("ERROR", "PRE-FLIGHT BLOCKED: $reason")
                transition(BuildState.FAILED, BuildPhase.FAILED, reason)
                val failed = initialEntity.copy(
                    buildStatus = BuildState.FAILED.name,
                    endTime = System.currentTimeMillis(),
                    exitCode = -1,
                    errorSummary = reason
                )
                repository.upsertBuild(failed)
                return failed
            }

            transition(BuildState.READY, BuildPhase.VALIDATING, "Environment verified. Launching compiler process...")
            transition(BuildState.BUILDING, BuildPhase.CONFIGURE, "Configuring ${plan.projectName} (${plan.buildVariant})...")
            repository.upsertBuild(initialEntity.copy(buildStatus = BuildState.BUILDING.name))

            val pb = ProcessBuilder(plan.commandLine)
                .directory(projectRoot)
                .redirectErrorStream(true)
            pb.environment().putAll(plan.environmentVariables)

            val process = pb.start()
            activeProcess = process
            runCatching { process.outputStream.close() }

            val lineChannel = Channel<BuildLogEntity>(capacity = 2048)
            val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

            val readerJob = ioScope.async {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    while (true) {
                        val line = runCatching { reader.readLine() }.getOrNull() ?: break
                        val redacted = SecretRedactor.redact(line)
                        val detectedPhase = detectPhaseFromLine(redacted)
                        if (detectedPhase != null && detectedPhase != currentPhase && currentState == BuildState.BUILDING) {
                            currentPhase = detectedPhase
                        }
                        val level = when {
                            redacted.contains("error:", ignoreCase = true) ||
                                redacted.startsWith("e:") ||
                                redacted.contains("FAILURE:", ignoreCase = true) -> "ERROR"
                            redacted.contains("warning:", ignoreCase = true) ||
                                redacted.startsWith("w:") -> "WARN"
                            else -> "INFO"
                        }
                        lineChannel.trySend(
                            BuildLogEntity(
                                buildId = buildId,
                                logLevel = level,
                                logMessage = redacted,
                                timestamp = System.currentTimeMillis()
                            )
                        )
                    }
                }
            }

            val flusherJob = ioScope.launch {
                val batch = ArrayList<BuildLogEntity>(32)
                for (entry in lineChannel) {
                    batch.add(entry)
                    if (batch.size >= 25) {
                        repository.insertLogs(batch.toList())
                        batch.clear()
                    } else {
                        // Drain queued items immediately without stalling
                        while (batch.size < 25) {
                            val next = lineChannel.tryReceive().getOrNull() ?: break
                            batch.add(next)
                        }
                        repository.insertLogs(batch.toList())
                        batch.clear()
                    }
                }
                if (batch.isNotEmpty()) {
                    repository.insertLogs(batch.toList())
                }
            }

            // Non-blocking watchdog enforcing hard timeout & immediate cancellation
            var timedOut = false
            val deadline = System.currentTimeMillis() + timeoutMillis
            while (process.isAlive) {
                if (cancelRequested.get()) {
                    killProcessTree(process)
                    break
                }
                if (System.currentTimeMillis() >= deadline) {
                    timedOut = true
                    killProcessTree(process)
                    break
                }
                refreshTelemetryAndPublish(
                    BuildState.BUILDING,
                    currentPhase,
                    "${currentPhase.label} (${(System.currentTimeMillis() - startTime) / 1000L}s)"
                )
                delay(250L)
            }

            // Wait briefly for reader & flusher to finish after process exits/streams close
            withTimeoutOrNull(2500L) { readerJob.await() }
            lineChannel.close()
            withTimeoutOrNull(2500L) { flusherJob.join() }

            if (timedOut) {
                val mins = TimeUnit.MILLISECONDS.toMinutes(timeoutMillis)
                val msg = "Build exceeded ${mins}-minute hard timeout; process tree terminated cleanly."
                logLine("ERROR", msg)
                transition(BuildState.FAILED, BuildPhase.FAILED, msg)
                val failed = initialEntity.copy(
                    buildStatus = BuildState.FAILED.name,
                    endTime = System.currentTimeMillis(),
                    exitCode = -2,
                    errorSummary = msg
                )
                repository.upsertBuild(failed)
                return failed
            }

            if (cancelRequested.get()) {
                logLine("WARN", "Build cancelled by user; process tree terminated.")
                if (currentState != BuildState.CANCELLING) {
                    transition(BuildState.CANCELLING, BuildPhase.CANCELLED, "Cancelling build...")
                }
                transition(BuildState.CANCELLED, BuildPhase.CANCELLED, "Build cancelled cleanly.")
                val cancelled = initialEntity.copy(
                    buildStatus = BuildState.CANCELLED.name,
                    endTime = System.currentTimeMillis(),
                    exitCode = -3,
                    errorSummary = "Cancelled by user."
                )
                repository.upsertBuild(cancelled)
                return cancelled
            }

            val exitCode = runCatching { process.exitValue() }.getOrDefault(-1)
            logLine("INFO", "Process exited with code $exitCode")

            if (exitCode != 0) {
                val err = "Build process exited with non-zero code $exitCode."
                transition(BuildState.FAILED, BuildPhase.FAILED, err)
                val failed = initialEntity.copy(
                    buildStatus = BuildState.FAILED.name,
                    endTime = System.currentTimeMillis(),
                    exitCode = exitCode,
                    errorSummary = err
                )
                repository.upsertBuild(failed)
                return failed
            }

            transition(BuildState.VALIDATING_ARTIFACT, BuildPhase.VALIDATING_APK, "Validating APK signature & manifest...")
            val apks = GradleBuildAdapter().discoverApkArtifacts(projectRoot)
            val reports = apks.map { it to ApkValidator.validate(it, context) }
            val validPair = reports.firstOrNull { it.second.isValidForDelivery }
            if (validPair == null) {
                val detail = reports.firstOrNull()?.second?.validationErrors?.joinToString("; ")
                    ?: "No APK artifact found under outputs/apk."
                val err = "Build exited 0, but APK validation failed: $detail"
                logLine("ERROR", err)
                transition(BuildState.FAILED, BuildPhase.FAILED, err)
                val failed = initialEntity.copy(
                    buildStatus = BuildState.FAILED.name,
                    endTime = System.currentTimeMillis(),
                    exitCode = exitCode,
                    errorSummary = err
                )
                repository.upsertBuild(failed)
                return failed
            }

            val (validApk, report) = validPair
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

            logLine("INFO", "APK cryptographically validated: ${deliveredFile.name} (${report.fileSizeBytes} bytes, SHA-256: ${report.sha256})")
            transition(BuildState.SUCCEEDED, BuildPhase.COMPLETE, "APK built and validated successfully.")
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
            return succeeded
        } catch (e: Exception) {
            val errMsg = e.message ?: "Unexpected build execution failure"
            logLine("ERROR", errMsg)
            if (currentState.canTransitionTo(BuildState.FAILED)) {
                transition(BuildState.FAILED, BuildPhase.FAILED, errMsg)
            }
            val failed = initialEntity.copy(
                buildStatus = BuildState.FAILED.name,
                endTime = System.currentTimeMillis(),
                exitCode = -1,
                errorSummary = errMsg
            )
            repository.upsertBuild(failed)
            return failed
        }
    }

    private fun detectPhaseFromLine(line: String): BuildPhase? {
        val l = line.lowercase()
        return when {
            "> configure project" in l || "configuring" in l -> BuildPhase.CONFIGURE
            ":compile" in l || ":ksp" in l || ":kapt" in l || ":mergeresources" in l || ":process" in l -> BuildPhase.COMPILING
            ":dexbuilder" in l || ":mergeprojectdex" in l || ":package" in l -> BuildPhase.PACKAGING
            "signing" in l || "apksigner" in l -> BuildPhase.SIGNING
            else -> null
        }
    }

    private fun probeMemoryAndThermal(): Pair<String?, String?> {
        var memWarn: String? = null
        var thermWarn: String? = null
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val info = ActivityManager.MemoryInfo()
                am.getMemoryInfo(info)
                val availMb = info.availMem / (1024L * 1024L)
                if (info.lowMemory || availMb < 450L) {
                    memWarn = "Low free RAM ($availMb MB) — LMKD kill risk"
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                val status = pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
                if (status >= PowerManager.THERMAL_STATUS_MODERATE) {
                    thermWarn = when (status) {
                        PowerManager.THERMAL_STATUS_MODERATE -> "Device warm (Moderate thermal throttling)"
                        PowerManager.THERMAL_STATUS_SEVERE -> "High temperature (Severe throttling)"
                        else -> "Critical thermal warning"
                    }
                }
            }
        }
        return memWarn to thermWarn
    }

    companion object {
        /**
         * Kills the target process AND any descendant child processes via `/proc` PPID lookup,
         * and forcibly closes standard streams so blocked readers wake up immediately (F-02 / F-12).
         */
        fun killProcessTree(process: Process) {
            val rootPid = extractPid(process)
            if (rootPid != null && rootPid > 0) {
                val descendants = findDescendantPids(rootPid)
                for (pid in descendants.reversed()) {
                    runCatching { AndroidProcess.sendSignal(pid, 9) }
                    runCatching { AndroidProcess.killProcess(pid) }
                }
            }
            runCatching { process.destroyForcibly() }
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
            runCatching { process.outputStream.close() }
        }

        private fun extractPid(process: Process): Int? {
            return runCatching {
                val cls = process.javaClass
                val pidMethod = runCatching { cls.getMethod("pid") }.getOrNull()
                if (pidMethod != null) {
                    (pidMethod.invoke(process) as? Number)?.toInt()
                } else {
                    val field = cls.getDeclaredField("pid").apply { isAccessible = true }
                    (field.get(process) as? Number)?.toInt()
                }
            }.getOrNull()
        }

        private fun findDescendantPids(rootPid: Int): List<Int> {
            val procDir = File("/proc")
            if (!procDir.isDirectory) return emptyList()
            val parentToChildren = HashMap<Int, MutableList<Int>>()
            procDir.listFiles()?.forEach { entry ->
                val pid = entry.name.toIntOrNull() ?: return@forEach
                val statFile = File(entry, "stat")
                if (!statFile.isFile) return@forEach
                val statText = runCatching { statFile.readText() }.getOrNull() ?: return@forEach
                val rparen = statText.lastIndexOf(')')
                if (rparen <= 0) return@forEach
                val after = statText.substring(rparen + 1).trim().split(Regex("\\s+"))
                val ppid = after.getOrNull(1)?.toIntOrNull() ?: return@forEach
                parentToChildren.getOrPut(ppid) { mutableListOf() }.add(pid)
            }
            val result = mutableListOf<Int>()
            val queue = ArrayDeque<Int>()
            queue.add(rootPid)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                val kids = parentToChildren[cur].orEmpty()
                for (k in kids) {
                    if (k != cur && k !in result) {
                        result += k
                        queue.addLast(k)
                    }
                }
            }
            return result
        }
    }
}
