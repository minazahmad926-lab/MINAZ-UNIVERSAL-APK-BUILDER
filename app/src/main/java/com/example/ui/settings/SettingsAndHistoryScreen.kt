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
    onSelectBuild: (BuildEntity) -> Unit
) {
    val dateFmt = SimpleDateFormat("MMM dd, HH:mm:ss", Locale.US)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Settings & Build History",
                subtitle = "Appearance, Room database backup, and persistent build audit logs"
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

        item {
            MinazCard {
                Text("Runtime & Security Guarantees", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                KeyValueRow("Build Mode", "Real ProcessBuilder + Pre-flight Validator")
                KeyValueRow("Archive Guard", "Zip Slip & Zip Bomb Protection Active")
                KeyValueRow("Credential Encryption", "AndroidKeyStore AES-256-GCM")
                KeyValueRow("AI Error Analysis", "Firebase AI Logic (Read-only Advisory)")
            }
        }

        item {
            SectionHeader(title = "Build History (${builds.size})")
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
                                "${dateFmt.format(Date(build.startTime))} • Exit: ${build.exitCode ?: "N/A"}",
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
