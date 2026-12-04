package com.example.ui.requirements

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.database.DownloadEntity
import com.example.core.database.ToolchainEntity
import com.example.core.domain.BuildRequirementsReport
import com.example.core.domain.DeviceRuntimeCapabilities
import com.example.core.domain.ToolchainManifestItem
import com.example.toolchain.ActiveDownloadProgress
import com.example.ui.components.KeyValueRow
import com.example.ui.components.MinazCard
import com.example.ui.components.RequirementStatusBadge
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge

@Composable
fun RequirementsAndDownloadsScreen(
    requirements: BuildRequirementsReport?,
    capabilities: DeviceRuntimeCapabilities?,
    manifestItems: List<ToolchainManifestItem>,
    installedToolchains: List<ToolchainEntity>,
    downloads: List<DownloadEntity>,
    activeProgress: Map<String, ActiveDownloadProgress>,
    onApproveDownload: (ToolchainManifestItem) -> Unit,
    onCancelDownload: (String) -> Unit,
    onRemoveToolchain: (ToolchainEntity) -> Unit,
    onRefreshProbe: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var pendingApprovalItem by remember { mutableStateOf<ToolchainManifestItem?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Requirements") },
                modifier = Modifier.testTag("tab_requirements")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Toolchains & Downloads") },
                modifier = Modifier.testTag("tab_toolchains")
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (selectedTab == 0) {
                if (requirements == null) {
                    item {
                        MinazCard {
                            Text("No Project Selected", style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Select and scan a project first to generate its Build Requirements Report.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    item {
                        SectionHeader(
                            title = "Requirements: ${requirements.projectName}",
                            subtitle = "${requirements.projectType.displayName} • Est. Download ${requirements.totalEstimatedDownloadMb} MB • Storage ${requirements.totalEstimatedStorageMb} MB"
                        )
                    }
                    item {
                        MinazCard {
                            KeyValueRow("Signing Requirements", requirements.signingRequirements)
                            KeyValueRow("Supported Variants", requirements.supportedVariants.joinToString())
                            if (requirements.compatibilityWarnings.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                requirements.compatibilityWarnings.forEach { warn ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Default.Warning,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(warn, style = MaterialTheme.typography.bodySmall)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                }
                            }
                        }
                    }
                    items(requirements.items) { item ->
                        MinazCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.componentName, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Required: ${item.requiredVersion} • Installed: ${item.installedVersion ?: "None"}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                RequirementStatusBadge(item.status)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "${item.architecture} • ~${item.estimatedDownloadMb} MB DL / ${item.estimatedStorageMb} MB Disk • ${item.license}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(item.notes, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            } else {
                // Toolchain Manager & Download Center
                item {
                    SectionHeader(
                        title = "Device Runtime Probe",
                        subtitle = "Verified hardware & OS execution constraints",
                        trailing = {
                            IconButton(
                                onClick = onRefreshProbe,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh device probe")
                            }
                        }
                    )
                    if (capabilities != null) {
                        MinazCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                StatusBadge(
                                    label = "ABI: ${capabilities.primaryAbi}",
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    icon = Icons.Default.Memory
                                )
                                StatusBadge(
                                    label = if (capabilities.selinuxBlocksDataDirExec) "API ${capabilities.androidApiLevel} W^X" else "Exec Permitted",
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            KeyValueRow("RAM (Avail / Total)", "${capabilities.availableRamMb} MB / ${capabilities.totalRamMb} MB")
                            KeyValueRow("Free Internal Storage", "${capabilities.freeStorageMb} MB")
                            KeyValueRow("Executable Java", capabilities.executableJavaPath ?: "None detected")
                            KeyValueRow("Executable Gradle", capabilities.executableGradlePath ?: "None detected")
                            capabilities.notes.forEach { note ->
                                Spacer(Modifier.height(4.dp))
                                Text("• $note", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                            }
                        }
                    }
                }

                if (activeProgress.isNotEmpty()) {
                    item { SectionHeader(title = "Active Downloads") }
                    items(activeProgress.values.toList(), key = { it.downloadId }) { prog ->
                        val frac = if (prog.totalBytes > 0) (prog.downloadedBytes.toFloat() / prog.totalBytes).coerceIn(0f, 1f) else 0f
                        MinazCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(prog.componentName, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${prog.status} • ${prog.downloadedBytes / (1024 * 1024)} / ${prog.totalBytes / (1024 * 1024)} MB • ${prog.speedBytesPerSec / 1024} KB/s",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                                IconButton(onClick = { onCancelDownload(prog.downloadId) }) {
                                    Icon(Icons.Default.Cancel, contentDescription = "Cancel download")
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }

                item {
                    SectionHeader(
                        title = "Verified Toolchain Catalog",
                        subtitle = "HTTPS + SHA-256 verified downloads require explicit approval"
                    )
                }
                items(manifestItems, key = { it.id }) { item ->
                    val installed = installedToolchains.firstOrNull {
                        it.toolchainId == item.id && it.installationStatus == "INSTALLED"
                    }
                    MinazCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${item.componentName} ${item.version}", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${item.architecture} • ~${item.estimatedSizeBytes / (1024 * 1024)} MB • ${item.license}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (installed != null) {
                                StatusBadge(
                                    label = "INSTALLED",
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            } else {
                                Button(
                                    onClick = { pendingApprovalItem = item },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("download_btn_${item.id}")
                                ) {
                                    Icon(Icons.Default.CloudDownload, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Install")
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(item.compatibilityNotes, style = MaterialTheme.typography.bodySmall)
                    }
                }

                if (installedToolchains.isNotEmpty()) {
                    item { SectionHeader(title = "Installed Inventory") }
                    items(installedToolchains, key = { it.toolchainId }) { tc ->
                        MinazCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${tc.componentName} ${tc.componentVersion}", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${tc.verificationStatus} • ${tc.installationStatus}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        tc.installationPath,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveToolchain(tc) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Remove ${tc.componentName}")
                                }
                            }
                        }
                    }
                }

                if (downloads.isNotEmpty()) {
                    item { SectionHeader(title = "Download Audit Log") }
                    items(downloads.take(5), key = { it.downloadId }) { dl ->
                        MinazCard {
                            Text(dl.componentId, style = MaterialTheme.typography.titleMedium)
                            Text("Status: ${dl.status}", style = MaterialTheme.typography.labelMedium)
                            Text("URL: ${dl.downloadUrl}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }

    pendingApprovalItem?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingApprovalItem = null },
            title = { Text("Approve Toolchain Download") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    KeyValueRow("Component", "${item.componentName} ${item.version}")
                    KeyValueRow("Architecture", item.architecture)
                    KeyValueRow("Est. Download / Disk", "${item.estimatedSizeBytes / (1024 * 1024)} MB / ${item.requiredStorageMb} MB")
                    KeyValueRow("Source", item.downloadUrl)
                    KeyValueRow("License", item.license)
                    KeyValueRow("Security", if (item.expectedSha256.isNotBlank()) "SHA-256 Verified HTTPS" else "HTTPS + Recorded SHA-256")
                    if (!item.isBionicCompatibleOnStockAndroid) {
                        Text(
                            "Compatibility Warning: ${item.compatibilityNotes}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onApproveDownload(item)
                        pendingApprovalItem = null
                    },
                    modifier = Modifier.testTag("confirm_download_approval_button")
                ) {
                    Text("Approve & Download")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { pendingApprovalItem = null }) { Text("Cancel") }
            }
        )
    }
}
