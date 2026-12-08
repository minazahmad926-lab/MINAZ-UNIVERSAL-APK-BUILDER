package com.example.ui.projects

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.database.ProjectEntity
import com.example.core.domain.ProjectScanReport
import com.example.ui.components.KeyValueRow
import com.example.ui.components.MinazCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectsScreen(
    projects: List<ProjectEntity>,
    selectedProjectId: String?,
    scanReport: ProjectScanReport?,
    projectFiles: List<String>,
    selectedFilePreview: Pair<String, String>?,
    missingToolsCount: Int = 0,
    missingDownloadMb: Int = 0,
    onSelectProject: (ProjectEntity) -> Unit,
    onRescanProject: (ProjectEntity) -> Unit,
    onDeleteProject: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onCloseFile: () -> Unit,
    onOpenRequirements: () -> Unit,
    onOpenBuildConsole: () -> Unit
) {
    var pendingDelete by remember { mutableStateOf<ProjectEntity?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("projects_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Projects & Scanner",
                subtitle = "Read-only static analysis of Gradle, Manifest, Version Catalogs, and Build Scripts"
            )
        }

        if (projects.isEmpty()) {
            item {
                MinazCard {
                    Text("No Projects Loaded", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Import a ZIP archive, SAF folder, Git repository, or create a starter project from the Dashboard.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(projects, key = { it.projectId }) { proj ->
                val isSelected = proj.projectId == selectedProjectId
                MinazCard(
                    borderColor = if (isSelected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                    modifier = Modifier
                        .clickable { onSelectProject(proj) }
                        .testTag("select_project_${proj.projectId}")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(proj.projectName, style = MaterialTheme.typography.titleLarge)
                            Text(
                                "${proj.projectType} • ${proj.buildSystem}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row {
                            IconButton(
                                onClick = { onRescanProject(proj) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "Rescan ${proj.projectName}")
                            }
                            IconButton(
                                onClick = { pendingDelete = proj },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Delete ${proj.projectName}",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }

        if (scanReport != null) {
            item {
                SectionHeader(
                    title = "Scan Report: ${scanReport.projectName}",
                    subtitle = "Read-only scan • ${scanReport.fileCount} files (${scanReport.totalSizeBytes / 1024} KB)"
                )
            }

            item {
                MinazCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusBadge(
                            label = "${scanReport.primaryType.displayName} (${scanReport.confidencePercent}%)",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            icon = Icons.Default.Verified
                        )
                        StatusBadge(
                            label = scanReport.buildSystem.displayName,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    KeyValueRow("Root Directory", scanReport.projectRoot)
                    KeyValueRow("Modules", "${scanReport.modules.size} (${scanReport.modules.joinToString { it.gradlePath }.ifBlank { "None" }})")
                    KeyValueRow("Languages", scanReport.sourceLanguages.joinToString().ifBlank { "Unknown" })
                    KeyValueRow("Gradle Wrapper", scanReport.gradleVersion ?: "Unknown")
                    KeyValueRow("Android Gradle Plugin", scanReport.agpVersion ?: "Unknown")
                    KeyValueRow("Kotlin Version", scanReport.kotlinVersion ?: "Unknown")
                    KeyValueRow("Java Target", scanReport.javaVersion ?: "Unknown")
                    KeyValueRow("Compile / Target / Min SDK", "${scanReport.compileSdk ?: "?"} / ${scanReport.targetSdk ?: "?"} / ${scanReport.minSdk ?: "?"}")
                    if (scanReport.ndkVersion != null || scanReport.cmakeVersion != null) {
                        KeyValueRow("NDK / CMake", "${scanReport.ndkVersion ?: "n/a"} / ${scanReport.cmakeVersion ?: "n/a"}")
                    }
                    if (scanReport.projectHash.isNotBlank()) {
                        KeyValueRow("Project Fingerprint", scanReport.projectHash.take(16) + "...")
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Detected Build Variants", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        scanReport.supportedVariants.forEach { variant ->
                            AssistChip(onClick = {}, label = { Text(variant) })
                        }
                    }
                    if (missingToolsCount > 0) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "$missingToolsCount missing tool(s) (~$missingDownloadMb MB) needed before building. Review and approve downloads in Tools.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenRequirements,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("open_requirements_button")
                        ) {
                            Text(if (missingToolsCount > 0) "Download Tools ($missingToolsCount)" else "Requirements")
                        }
                        Button(
                            onClick = onOpenBuildConsole,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("open_build_console_button")
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Build APK")
                        }
                    }
                }
            }

            scanReport.capabilityAssessment?.let { cap ->
                item {
                    MinazCard(
                        borderColor = if (cap.canBuildOnDevice) MaterialTheme.colorScheme.tertiary
                        else MaterialTheme.colorScheme.error
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Project Capability Matrix", style = MaterialTheme.typography.titleLarge)
                            StatusBadge(
                                label = cap.adapterStatus,
                                containerColor = if (cap.canBuildOnDevice) MaterialTheme.colorScheme.tertiaryContainer
                                else MaterialTheme.colorScheme.errorContainer,
                                contentColor = if (cap.canBuildOnDevice) MaterialTheme.colorScheme.onTertiaryContainer
                                else MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(cap.tier.label, style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(4.dp))
                        Text(cap.reason, style = MaterialTheme.typography.bodySmall)
                        if (cap.requiredExternalDesktopSteps.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text("Required Desktop / External Steps:", style = MaterialTheme.typography.labelLarge)
                            cap.requiredExternalDesktopSteps.forEach { step ->
                                Text("• $step", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                            }
                        }
                    }
                }
            }

            scanReport.intelligence?.let { intel ->
                item {
                    MinazCard {
                        Text("Project Intelligence & SBOM", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(6.dp))
                        KeyValueRow("Version Catalog Libs", "${intel.versionCatalogLibraries.size}")
                        KeyValueRow("Convention Plugins", intel.conventionPlugins.joinToString().ifBlank { "None" })
                        KeyValueRow("SBOM Dependencies", "${intel.sbomDependencies.size}")
                        KeyValueRow("Discovered Tasks", intel.availableGradleTasks.take(5).joinToString().ifBlank { "Standard" })
                        if (intel.duplicateResources.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Duplicate Resource Warning (${intel.duplicateResources.size}): ${intel.duplicateResources.take(4).joinToString()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        if (intel.sbomDependencies.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            intel.sbomDependencies.take(6).forEach { dep ->
                                Text(
                                    "• ${dep.coordinate} [${dep.licenseHint}]",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            item {
                val sec = scanReport.securityReport
                MinazCard(
                    borderColor = if (sec.requiresExplicitSecurityAck) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.tertiary
                    }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Security,
                            contentDescription = "Script security",
                            tint = if (sec.requiresExplicitSecurityAck) MaterialTheme.colorScheme.secondary
                            else MaterialTheme.colorScheme.tertiary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Build Script Security Audit", style = MaterialTheme.typography.titleLarge)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "External URLs: ${sec.externalRepositories.size} • Custom Plugins: ${sec.customPlugins.size} • Script Findings: ${sec.findings.size}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    sec.findings.take(5).forEach { f ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "[${f.severity}] ${f.filePath}:${f.lineNumber} — ${f.category}: ${f.description}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (scanReport.warnings.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        scanReport.warnings.forEach { w ->
                            Text(
                                text = "• $w",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            }

            if (projectFiles.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Project File Index (${projectFiles.size})",
                        subtitle = "Tap any file to inspect read-only"
                    )
                }
                items(projectFiles, key = { it }) { relPath ->
                    MinazCard(
                        modifier = Modifier
                            .clickable { onOpenFile(relPath) }
                            .testTag("project_file_$relPath")
                    ) {
                        Text(
                            text = relPath,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }

    selectedFilePreview?.let { (relPath, content) ->
        AlertDialog(
            onDismissRequest = onCloseFile,
            title = { Text(relPath, style = MaterialTheme.typography.titleMedium) },
            text = {
                LazyColumn(modifier = Modifier.height(340.dp)) {
                    item {
                        Text(
                            text = content,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = onCloseFile) { Text("Close") }
            }
        )
    }

    pendingDelete?.let { proj ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete Workspace Project?") },
            text = { Text("Remove ${proj.projectName} and its copied workspace directory from local storage?") },
            confirmButton = {
                Button(onClick = {
                    onDeleteProject(proj.projectId)
                    pendingDelete = null
                }) { Text("Delete") }
            },
            dismissButton = {
                OutlinedButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }
}
