package com.example.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.database.BuildEntity
import com.example.ui.components.KeyValueRow
import com.example.ui.components.MinazCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.viewmodel.DiskCleanupPreview
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsAndHistoryScreen(
    builds: List<BuildEntity>,
    themeMode: String,
    onSetThemeMode: (String) -> Unit,
    onBackupDatabase: () -> Unit,
    onClearDownloadCache: () -> Unit,
    onSelectBuild: (BuildEntity) -> Unit,
    diskCleanupPreview: DiskCleanupPreview? = null,
    optInTelemetry: Boolean = false,
    onSetOptInTelemetry: (Boolean) -> Unit = {},
    onExportDiagnostics: () -> Unit = {}
) {
    val dateFmt = SimpleDateFormat("MMM dd, HH:mm:ss", Locale.US)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Settings & Build History",
                subtitle = "Appearance, storage cleanup preview, opt-in diagnostics, and persistent build history"
            )
        }

        item {
            MinazCard {
                Text("Theme Preference", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("system" to "System", "dark" to "Dark", "light" to "Light").forEach { (key, label) ->
                        FilterChip(
                            selected = themeMode == key,
                            onClick = { onSetThemeMode(key) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("theme_chip_$key")
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Diagnostic Telemetry (Opt-In Only)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Include redacted build timings & device metadata in local diagnostic bundles.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = optInTelemetry,
                        onCheckedChange = onSetOptInTelemetry,
                        modifier = Modifier.testTag("telemetry_optin_switch")
                    )
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onBackupDatabase,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("backup_db_button")
                ) {
                    Text("Backup Room Database via SAF")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onExportDiagnostics,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("export_diagnostics_button")
                ) {
                    Text("Export Redacted Diagnostic Bundle")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onClearDownloadCache,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("clear_cache_button")
                ) {
                    Text("Clear Download & Import Cache")
                }
            }
        }

        if (diskCleanupPreview != null) {
            item {
                MinazCard {
                    Text("Disk Usage & Cleanup Preview (${diskCleanupPreview.totalMb} MB)", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    KeyValueRow("Workspaces", "${diskCleanupPreview.workspacesMb} MB")
                    KeyValueRow("Installed Toolchains", "${diskCleanupPreview.toolchainsMb} MB")
                    KeyValueRow("Saved APKs", "${diskCleanupPreview.apksMb} MB")
                    KeyValueRow("Download & Stage Cache", "${diskCleanupPreview.downloadCacheMb} MB")
                    KeyValueRow("Rollback Backups", "${diskCleanupPreview.backupsMb} MB")
                }
            }
        }

        item {
            MinazCard {
                Text("Runtime & Security Guarantees", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                KeyValueRow("Build Mode", "Serialized ProcessBuilder + Hard Timeout + Tree Kill")
                KeyValueRow("Archive Guard", "Zip Slip, Tar Symlink, & Compression Ratio Protection")
                KeyValueRow("Credential Encryption", "AndroidKeyStore AES-256-GCM + CharArray Zero-Wipe")
                KeyValueRow("AI Error Analysis", "Firebase AI Logic (Read-only Advisory w/ Line Citations)")
            }
        }

        item {
            SectionHeader(title = "Build History & Comparisons (${builds.size})")
        }

        if (builds.isEmpty()) {
            item {
                MinazCard {
                    Text(
                        "No builds recorded yet. Approve and execute a build from the Build Console to record history and logs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(builds, key = { it.buildId }) { build ->
                val durationSec = build.endTime?.let { ((it - build.startTime) / 1000L).coerceAtLeast(0L) }
                MinazCard(
                    modifier = Modifier
                        .clickable { onSelectBuild(build) }
                        .testTag("history_build_${build.buildId}")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${build.buildAdapter} (${build.buildVariant})", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${dateFmt.format(Date(build.startTime))} • Duration: ${durationSec?.let { "${it}s" } ?: "Running"} • Exit: ${build.exitCode ?: "N/A"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusBadge(
                            label = build.buildStatus,
                            containerColor = when (build.buildStatus) {
                                "SUCCEEDED" -> MaterialTheme.colorScheme.tertiaryContainer
                                "FAILED" -> MaterialTheme.colorScheme.errorContainer
                                else -> MaterialTheme.colorScheme.primaryContainer
                            },
                            contentColor = when (build.buildStatus) {
                                "SUCCEEDED" -> MaterialTheme.colorScheme.onTertiaryContainer
                                "FAILED" -> MaterialTheme.colorScheme.onErrorContainer
                                else -> MaterialTheme.colorScheme.onPrimaryContainer
                            }
                        )
                    }
                    if (!build.errorSummary.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            build.errorSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}
