package com.example.ui.console

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ai.AiAnalysisUiState
import com.example.core.database.BuildLogEntity
import com.example.core.domain.BuildErrorReport
import com.example.core.domain.BuildPlan
import com.example.core.domain.BuildState
import com.example.core.domain.ProjectScanReport
import com.example.core.domain.RepairProposal
import com.example.engine.LiveBuildStatus
import com.example.feature.erroranalysis.AppliedPatchRecord
import com.example.ui.components.KeyValueRow
import com.example.ui.components.MinazCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BuildConsoleScreen(
    scanReport: ProjectScanReport?,
    buildPlan: BuildPlan?,
    liveStatus: LiveBuildStatus,
    logs: List<BuildLogEntity>,
    errorReports: List<BuildErrorReport>,
    proposals: List<RepairProposal>,
    lastAppliedPatch: AppliedPatchRecord?,
    aiState: AiAnalysisUiState,
    onSelectVariant: (String) -> Unit,
    onStartApprovedBuild: (BuildPlan) -> Unit,
    onCancelBuild: () -> Unit,
    onRunAiAnalysis: () -> Unit,
    onApplyPatch: (RepairProposal) -> Unit,
    onRollbackPatch: () -> Unit,
    onExportLogs: () -> Unit,
    includeLintTask: Boolean = false,
    onToggleIncludeLint: (Boolean) -> Unit = {},
    isScriptHashApproved: Boolean = true
) {
    var showBuildApprovalDialog by remember { mutableStateOf(false) }
    var pendingPatchApproval by remember { mutableStateOf<RepairProposal?>(null) }
    var logSearchQuery by remember { mutableStateOf("") }
    var logLevelFilter by remember { mutableStateOf("ALL") }

    val isBuilding = liveStatus.state in setOf(
        BuildState.VALIDATING,
        BuildState.READY,
        BuildState.BUILDING,
        BuildState.VALIDATING_ARTIFACT,
        BuildState.CANCELLING
    )

    val filteredLogs = remember(logs, logSearchQuery, logLevelFilter) {
        logs.filter { entry ->
            val levelOk = logLevelFilter == "ALL" || entry.logLevel.equals(logLevelFilter, ignoreCase = true)
            val queryOk = logSearchQuery.isBlank() || entry.logMessage.contains(logSearchQuery, ignoreCase = true)
            levelOk && queryOk
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Build Console & Engine",
                subtitle = scanReport?.let { "${it.projectName} • ${it.buildSystem.displayName}" } ?: "Select a project to build"
            )
        }

        if (scanReport == null || buildPlan == null) {
            item {
                MinazCard {
                    Text("No Active Build Plan", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Open and scan a project from Projects or Dashboard to generate a validated Build Plan.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            item {
                MinazCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Build Plan & Pre-Flight", style = MaterialTheme.typography.titleLarge)
                        StatusBadge(
                            label = liveStatus.state.name,
                            containerColor = when (liveStatus.state) {
                                BuildState.SUCCEEDED -> MaterialTheme.colorScheme.tertiaryContainer
                                BuildState.FAILED -> MaterialTheme.colorScheme.errorContainer
                                else -> MaterialTheme.colorScheme.primaryContainer
                            },
                            contentColor = when (liveStatus.state) {
                                BuildState.SUCCEEDED -> MaterialTheme.colorScheme.onTertiaryContainer
                                BuildState.FAILED -> MaterialTheme.colorScheme.onErrorContainer
                                else -> MaterialTheme.colorScheme.onPrimaryContainer
                            }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Build Variant", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        scanReport.supportedVariants.forEach { variant ->
                            FilterChip(
                                selected = buildPlan.buildVariant == variant,
                                onClick = { onSelectVariant(variant) },
                                label = { Text(variant) }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = includeLintTask,
                            onCheckedChange = onToggleIncludeLint,
                            modifier = Modifier.testTag("include_lint_checkbox")
                        )
                        Text("Run Android Lint task before assembly", style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(4.dp))
                    KeyValueRow("Adapter", buildPlan.buildAdapterName)
                    KeyValueRow("Tasks", buildPlan.gradleTasks.joinToString(" ").ifBlank { "None" })
                    KeyValueRow("Command", buildPlan.commandLine.joinToString(" ").ifBlank { "Blocked" })
                    KeyValueRow("Expected Output", buildPlan.expectedOutputGlob)

                    Spacer(Modifier.height(10.dp))
                    Text("Pre-Flight Checks", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    buildPlan.checks.forEach { chk ->
                        Row(
                            modifier = Modifier.padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (chk.passed) Icons.Default.CheckCircle else Icons.Default.Error,
                                contentDescription = null,
                                tint = if (chk.passed) MaterialTheme.colorScheme.tertiary
                                else if (chk.blocking) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.secondary
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(chk.name, style = MaterialTheme.typography.labelLarge)
                                Text(
                                    chk.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (!buildPlan.canExecuteOnThisDevice && buildPlan.blockingReason != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Execution Blocked: ${buildPlan.blockingReason}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { showBuildApprovalDialog = true },
                            enabled = !isBuilding,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("request_build_approval_button")
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (buildPlan.canExecuteOnThisDevice) "Approve & Build" else "Review & Attempt")
                        }
                        if (isBuilding) {
                            OutlinedButton(
                                onClick = onCancelBuild,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cancel_build_button")
                            ) {
                                Icon(Icons.Default.Cancel, contentDescription = "Cancel build")
                                Spacer(Modifier.width(4.dp))
                                Text("Cancel")
                            }
                        }
                    }
                    if (isBuilding) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { liveStatus.phase.fraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(4.dp))
                        val etaNote = liveStatus.groundedEtaSeconds?.let { " • ETA ~${it}s (from prior build)" } ?: ""
                        Text(
                            "${liveStatus.phase.label}: ${liveStatus.progressMessage} • Elapsed ${liveStatus.elapsedSeconds}s$etaNote",
                            style = MaterialTheme.typography.labelMedium
                        )
                        if (liveStatus.memoryWarning != null || liveStatus.thermalWarning != null) {
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    listOfNotNull(liveStatus.memoryWarning, liveStatus.thermalWarning).joinToString(" • "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }
                }
            }
        }

        // Live Build Console Logs with search & level filter
        item {
            SectionHeader(
                title = "Live Build Console",
                subtitle = "${filteredLogs.size}/${logs.size} redacted log line(s)",
                trailing = {
                    OutlinedButton(
                        onClick = onExportLogs,
                        enabled = logs.isNotEmpty(),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("export_logs_button")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Export Logs")
                    }
                }
            )
            if (logs.isNotEmpty()) {
                OutlinedTextField(
                    value = logSearchQuery,
                    onValueChange = { logSearchQuery = it },
                    label = { Text("Search logs") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("log_search_input")
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ALL", "ERROR", "WARN", "INFO").forEach { lvl ->
                        FilterChip(
                            selected = logLevelFilter == lvl,
                            onClick = { logLevelFilter = lvl },
                            label = { Text(lvl) },
                            modifier = Modifier.testTag("log_filter_${lvl.lowercase()}")
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(Color(0xFF060B14))
                    .padding(12.dp)
            ) {
                if (filteredLogs.isEmpty()) {
                    Text(
                        text = if (logs.isEmpty()) "$ waiting for approved build execution..." else "$ no log lines match filter.",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF64748B)
                    )
                } else {
                    filteredLogs.takeLast(140).forEach { entry ->
                        val color = when (entry.logLevel) {
                            "ERROR" -> Color(0xFFFB7185)
                            "WARN" -> Color(0xFFFBBF24)
                            else -> Color(0xFF94A3B8)
                        }
                        Text(
                            text = "[${entry.logLevel}] ${entry.logMessage}",
                            style = MaterialTheme.typography.labelSmall,
                            color = color,
                            modifier = Modifier.padding(vertical = 1.dp)
                        )
                    }
                }
            }
        }

        // Error Classification & AI Analysis
        if (errorReports.isNotEmpty() || logs.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Build Error Analyzer",
                    subtitle = "Deterministic classifier first + optional Gemini citations"
                )
            }
            items(errorReports) { report ->
                MinazCard(borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.6f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(report.category.title, style = MaterialTheme.typography.titleMedium)
                        StatusBadge(
                            label = "${report.confidencePercent}% conf",
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(report.explanation, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Recommended Action: ${report.recommendedAction}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (report.relevantFile != null) {
                        Text(
                            "Location: ${report.relevantFile}:${report.lineNumber ?: "?"}",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    if (report.citedLogLines.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        report.citedLogLines.take(3).forEach { citation ->
                            Text(
                                citation,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                MinazCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("AI Error Analysis (Untrusted Advisory)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Uses Firebase AI Logic (gemini-4-hydrogen). AI cannot execute commands or edit files automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = onRunAiAnalysis,
                            enabled = logs.isNotEmpty() && aiState !is AiAnalysisUiState.Loading,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("run_ai_analysis_button")
                        ) {
                            Icon(Icons.Default.AutoFixHigh, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Analyze")
                        }
                    }

                    when (aiState) {
                        is AiAnalysisUiState.Idle -> Unit
                        is AiAnalysisUiState.Loading -> {
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text("Streaming Gemini analysis...", style = MaterialTheme.typography.labelMedium)
                        }
                        is AiAnalysisUiState.Streaming -> {
                            Spacer(Modifier.height(10.dp))
                            Text(aiState.partialText, style = MaterialTheme.typography.labelSmall)
                        }
                        is AiAnalysisUiState.Error -> {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "AI Error: ${aiState.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        is AiAnalysisUiState.Success -> {
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StatusBadge(
                                    label = "Model: ${aiState.analysis.modelUsed}",
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                StatusBadge(
                                    label = "${aiState.analysis.confidencePercent}% conf",
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text("Root Cause: ${aiState.analysis.rootCause}", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(aiState.analysis.explanation, style = MaterialTheme.typography.bodySmall)
                            if (aiState.analysis.citedLines.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text("Log Citations:", style = MaterialTheme.typography.labelMedium)
                                aiState.analysis.citedLines.forEach { cite ->
                                    Text("• $cite", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Retry Advice: ${aiState.analysis.retryRecommendation}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        if (proposals.isNotEmpty() || lastAppliedPatch != null) {
            item {
                SectionHeader(title = "Safe Repair Proposals & Rollback")
            }
            items(proposals, key = { it.proposalId }) { prop ->
                MinazCard {
                    Text(prop.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${prop.risk.label} • Target: ${prop.targetRelativePath} • ${if (prop.isAiGenerated) "AI Untrusted Draft" else "Deterministic"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(prop.rationale, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { pendingPatchApproval = prop },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text("Review Diff & Approve Patch")
                    }
                }
            }
            if (lastAppliedPatch != null) {
                item {
                    OutlinedButton(
                        onClick = onRollbackPatch,
                        modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Rollback Last Patch (${lastAppliedPatch.targetFilePath.substringAfterLast('/')})")
                    }
                }
            }
        }
    }

    if (showBuildApprovalDialog && buildPlan != null && scanReport != null) {
        AlertDialog(
            onDismissRequest = { showBuildApprovalDialog = false },
            title = { Text("Build Approval & Security Gate") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Gradle & build scripts execute code on your device and are NOT sandboxed.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    KeyValueRow("Variant", buildPlan.buildVariant)
                    KeyValueRow("Command", buildPlan.commandLine.joinToString(" "))
                    KeyValueRow("Project Script Hash", scanReport.projectHash.take(16).ifBlank { "unknown" })
                    KeyValueRow(
                        "Script Approval",
                        if (isScriptHashApproved) "Approved for this hash" else "New / modified scripts — approval will bind this hash"
                    )
                    KeyValueRow("External Repos", "${scanReport.securityReport.externalRepositories.size}")
                    KeyValueRow("Script Risk Findings", "${scanReport.securityReport.findings.size}")
                    if (!buildPlan.canExecuteOnThisDevice) {
                        Text(
                            "Pre-flight Warning: ${buildPlan.blockingReason}. Running will record the exact real failure diagnostic.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBuildApprovalDialog = false
                        onStartApprovedBuild(buildPlan)
                    },
                    modifier = Modifier.testTag("confirm_build_approval_button")
                ) {
                    Text("Approve Hash & Execute")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showBuildApprovalDialog = false }) { Text("Cancel") }
            }
        )
    }

    pendingPatchApproval?.let { prop ->
        AlertDialog(
            onDismissRequest = { pendingPatchApproval = null },
            title = { Text("Approve File Patch: ${prop.targetRelativePath}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Risk: ${prop.risk.label}", style = MaterialTheme.typography.labelLarge)
                    Text(prop.rationale, style = MaterialTheme.typography.bodySmall)
                    Text(
                        prop.unifiedDiff.take(700),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF060B14))
                            .padding(8.dp),
                        color = Color(0xFF22D3EE)
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onApplyPatch(prop)
                    pendingPatchApproval = null
                }) { Text("Backup & Apply") }
            },
            dismissButton = {
                OutlinedButton(onClick = { pendingPatchApproval = null }) { Text("Reject") }
            }
        )
    }
}
