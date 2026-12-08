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
import androidx.compose.material3.ButtonDefaults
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
    missingDownloadableTools: List<ToolchainManifestItem> = emptyList(),
    onApproveDownload: (ToolchainManifestItem) -> Unit,
    onApproveBatchDownload: (List<ToolchainManifestItem>) -> Unit = {},
    onCancelDownload: (String) -> Unit,
    onRemoveToolchain: (ToolchainEntity) -> Unit,
    onRemoveAllToolchains: () -> Unit = {},
    onRefreshProbe: () -> Unit,
    getToolchainDiskSizeBytes: (ToolchainEntity) -> Long = { 0L },
    onImportLocalJdk: () -> Unit = {},
    onVerifyIntegrity: () -> Unit = {}
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var pendingApprovalItem by remember { mutableStateOf<ToolchainManifestItem?>(null) }
    var showBatchApprovalDialog by remember { mutableStateOf(false) }
    var pendingDeleteToolchain by remember { mutableStateOf<ToolchainEntity?>(null) }
    var showDeleteAllDialog by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = {
                    Text(
                        if (missingDownloadableTools.isNotEmpty()) {
                            "Requirements (${missingDownloadableTools.size})"
                        } else {
                            "Requirements"
                        }
                    )
                },
                modifier = Modifier.testTag("tab_requirements")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Toolchains (${installedToolchains.size})") },
                modifier = Modifier.testTag("tab_toolchains")
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (activeProgress.isNotEmpty()) {
                item { SectionHeader(title = "Active Downloads") }
                items(activeProgress.values.toList(), key = { "progress_${it.downloadId}" }) { prog ->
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

                    if (missingDownloadableTools.isNotEmpty()) {
                        val batchDlMb = missingDownloadableTools.sumOf { (it.estimatedSizeBytes / (1024 * 1024)).toInt() }
                        val batchDiskMb = missingDownloadableTools.sumOf { it.requiredStorageMb }
                        item {
                            MinazCard(borderColor = MaterialTheme.colorScheme.primary) {
                                Text(
                                    "Missing Tools Ready to Download (${missingDownloadableTools.size})",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Review the scanned toolchains below (~$batchDlMb MB download, ~$batchDiskMb MB storage). Downloads start only after your explicit approval and can be deleted at any time.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(8.dp))
                                missingDownloadableTools.forEach { tool ->
                                    Text(
                                        "• ${tool.componentName} ${tool.version} (~${tool.estimatedSizeBytes / (1024 * 1024)} MB)",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                Button(
                                    onClick = { showBatchApprovalDialog = true },
                                    enabled = activeProgress.isEmpty(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("download_all_missing_button")
                                ) {
                                    Icon(Icons.Default.CloudDownload, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Approve & Download All Missing (${missingDownloadableTools.size})")
                                }
                            }
                        }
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
                        val matchingInstalled = findMatchingInstalledToolchain(item.componentName, installedToolchains)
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
                            if (matchingInstalled != null) {
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = { pendingDeleteToolchain = matchingInstalled },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("delete_req_tool_${matchingInstalled.toolchainId}")
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Delete Installed (${matchingInstalled.componentVersion})")
                                }
                            }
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
                            KeyValueRow("Thermal Status", capabilities.thermalStatus)
                            KeyValueRow("Executable Java", capabilities.executableJavaPath ?: "None detected")
                            if (capabilities.javaElfSummary != null) {
                                KeyValueRow("ELF Probe", capabilities.javaElfSummary)
                            }
                            KeyValueRow("Executable Gradle", capabilities.executableGradlePath ?: "None detected")
                            KeyValueRow("Proot Sysroot", capabilities.prootPath ?: "Not installed")
                            capabilities.notes.forEach { note ->
                                Spacer(Modifier.height(4.dp))
                                Text("• $note", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onImportLocalJdk,
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("import_local_jdk_button")
                                ) {
                                    Text("Import Local Bionic JDK")
                                }
                                OutlinedButton(
                                    onClick = onVerifyIntegrity,
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("verify_toolchain_integrity_button")
                                ) {
                                    Text("Verify Integrity")
                                }
                            }
                        }
                    }
                }

                item {
                    SectionHeader(
                        title = "Verified Toolchain Catalog",
                        subtitle = "HTTPS + fail-closed SHA-256 + manifest seal verified downloads"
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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    StatusBadge(
                                        label = "INSTALLED",
                                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                    IconButton(
                                        onClick = { pendingDeleteToolchain = installed },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("delete_catalog_${item.id}")
                                    ) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "Delete ${item.componentName}",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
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
                    item {
                        SectionHeader(
                            title = "Installed Inventory (${installedToolchains.size})",
                            subtitle = "Delete unused tools anytime to reclaim device storage",
                            trailing = {
                                OutlinedButton(
                                    onClick = { showDeleteAllDialog = true },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("delete_all_toolchains_button")
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Delete All")
                                }
                            }
                        )
                    }
                    items(installedToolchains, key = { it.toolchainId }) { tc ->
                        val sizeBytes = remember(tc.toolchainId, tc.installedAt) { getToolchainDiskSizeBytes(tc) }
                        val sizeLabel = if (sizeBytes >= 1024 * 1024) {
                            "${sizeBytes / (1024 * 1024)} MB on disk"
                        } else {
                            "${sizeBytes / 1024} KB on disk"
                        }
                        MinazCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${tc.componentName} ${tc.componentVersion}", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${tc.verificationStatus} • ${tc.installationStatus} • $sizeLabel",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        tc.installationPath,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                OutlinedButton(
                                    onClick = { pendingDeleteToolchain = tc },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("delete_inventory_${tc.toolchainId}")
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete ${tc.componentName}")
                                    Spacer(Modifier.width(4.dp))
                                    Text("Delete")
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

    if (showBatchApprovalDialog && missingDownloadableTools.isNotEmpty()) {
        val totalDlMb = missingDownloadableTools.sumOf { (it.estimatedSizeBytes / (1024 * 1024)).toInt() }
        val totalDiskMb = missingDownloadableTools.sumOf { it.requiredStorageMb }
        AlertDialog(
            onDismissRequest = { showBatchApprovalDialog = false },
            title = { Text("Approve All Missing Tools (${missingDownloadableTools.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    KeyValueRow("Total Est. Download", "$totalDlMb MB")
                    KeyValueRow("Total Est. Storage", "$totalDiskMb MB")
                    missingDownloadableTools.forEach { item ->
                        Text(
                            "• ${item.componentName} ${item.version} (${item.license})\n  ${item.downloadUrl}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onApproveBatchDownload(missingDownloadableTools)
                        showBatchApprovalDialog = false
                    },
                    modifier = Modifier.testTag("confirm_batch_download_button")
                ) {
                    Text("Approve & Download All")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showBatchApprovalDialog = false }) { Text("Cancel") }
            }
        )
    }

    pendingDeleteToolchain?.let { tc ->
        val sizeBytes = remember(tc.toolchainId) { getToolchainDiskSizeBytes(tc) }
        AlertDialog(
            onDismissRequest = { pendingDeleteToolchain = null },
            title = { Text("Delete Downloaded Toolchain?") },
            text = {
                Text(
                    "Remove ${tc.componentName} ${tc.componentVersion} from local storage (${sizeBytes / (1024 * 1024)} MB) and update project requirements? You can re-download it later if needed."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRemoveToolchain(tc)
                        pendingDeleteToolchain = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_delete_toolchain_button")
                ) {
                    Text("Delete Toolchain")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { pendingDeleteToolchain = null }) { Text("Cancel") }
            }
        )
    }

    if (showDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAllDialog = false },
            title = { Text("Delete All Downloaded Tools?") },
            text = {
                Text("Remove all ${installedToolchains.size} installed toolchain(s) and clear the download cache to free device storage?")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRemoveAllToolchains()
                        showDeleteAllDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_delete_all_toolchains_button")
                ) {
                    Text("Delete All")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showDeleteAllDialog = false }) { Text("Cancel") }
            }
        )
    }
}

private fun findMatchingInstalledToolchain(
    componentName: String,
    installedToolchains: List<ToolchainEntity>
): ToolchainEntity? {
    val lower = componentName.lowercase()
    val targetTypes = when {
        "jdk" in lower || "java development kit" in lower -> setOf("JDK")
        "gradle distribution" in lower -> setOf("GRADLE")
        "android sdk platform" in lower -> setOf("ANDROID_PLATFORM", "CMDLINE_TOOLS")
        "android sdk build-tools" in lower -> setOf("BUILD_TOOLS", "CMDLINE_TOOLS")
        "ndk" in lower -> setOf("NDK")
        "flutter" in lower -> setOf("FLUTTER")
        "node.js" in lower -> setOf("NODEJS")
        else -> emptySet()
    }
    return installedToolchains.firstOrNull {
        it.installationStatus == "INSTALLED" && it.componentType in targetTypes
    }
}
