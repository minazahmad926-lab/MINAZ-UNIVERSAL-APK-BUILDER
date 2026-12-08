package com.example.ui.dashboard

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.database.BuildEntity
import com.example.core.database.ProjectEntity
import com.example.core.domain.DeviceRuntimeCapabilities
import com.example.feature.projectimport.ActiveImportProgress
import com.example.feature.projectimport.GitRefType
import com.example.ui.components.MinazCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge

@Composable
fun DashboardScreen(
    projects: List<ProjectEntity>,
    builds: List<BuildEntity>,
    capabilities: DeviceRuntimeCapabilities?,
    onImportZip: () -> Unit,
    onImportFolder: () -> Unit,
    onImportGit: (String, String) -> Unit,
    onImportGitWithRef: (String, String, GitRefType) -> Unit = { u, r, _ -> onImportGit(u, r) },
    activeImportProgress: ActiveImportProgress? = null,
    onCancelImport: () -> Unit = {},
    onCreateProject: (String, String, Boolean, Int) -> Unit,
    onOpenProject: (ProjectEntity) -> Unit,
    onNavigateToolchains: () -> Unit,
    onNavigateApks: () -> Unit,
    onNavigateHistory: () -> Unit,
    onNavigateSettings: () -> Unit
) {
    var showNewProjectDialog by remember { mutableStateOf(false) }
    var showGitDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (activeImportProgress != null) {
            item {
                MinazCard(borderColor = MaterialTheme.colorScheme.primary) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(activeImportProgress.operation, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${activeImportProgress.processedFiles} file(s) • ${activeImportProgress.processedBytes / 1024} KB",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onCancelImport,
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("cancel_import_button")
                        ) {
                            Icon(Icons.Default.Cancel, contentDescription = "Cancel import")
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(188.dp)
                    .clip(MaterialTheme.shapes.large)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_hero_workbench),
                    contentDescription = "MINAZ APK Builder workbench banner",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.25f),
                                    Color(0xFF060B14).copy(alpha = 0.90f)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusBadge(
                            label = capabilities?.primaryAbi?.uppercase() ?: "ARM64",
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                            contentColor = MaterialTheme.colorScheme.primary,
                            icon = Icons.Default.Memory
                        )
                        StatusBadge(
                            label = if (capabilities?.executableJavaPath != null) "JDK READY" else "PROBE ACTIVE",
                            containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.22f),
                            contentColor = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Column {
                        Text(
                            text = "MINAZ Universal APK Builder",
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (capabilities != null) {
                                "${capabilities.deviceModel} • API ${capabilities.androidApiLevel} • " +
                                    "${capabilities.availableRamMb} MB free RAM • ${capabilities.freeStorageMb} MB free"
                            } else {
                                "On-device project scanner, compatibility resolver, build engine, and APK validator"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFCBD5E1),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = "Project Intake",
                subtitle = "Import via Storage Access Framework, Git HTTPS, or create a new Gradle project"
            )
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ActionTile(
                        title = "New Project",
                        subtitle = "Kotlin / Compose",
                        icon = Icons.Default.AddCircle,
                        accent = MaterialTheme.colorScheme.primary,
                        tag = "new_project_button",
                        modifier = Modifier.weight(1f),
                        onClick = { showNewProjectDialog = true }
                    )
                    ActionTile(
                        title = "Import ZIP",
                        subtitle = "Zip Slip guarded",
                        icon = Icons.Default.FolderZip,
                        accent = MaterialTheme.colorScheme.secondary,
                        tag = "import_zip_button",
                        modifier = Modifier.weight(1f),
                        onClick = onImportZip
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ActionTile(
                        title = "Open Folder",
                        subtitle = "SAF directory tree",
                        icon = Icons.Default.CreateNewFolder,
                        accent = MaterialTheme.colorScheme.tertiary,
                        tag = "open_folder_button",
                        modifier = Modifier.weight(1f),
                        onClick = onImportFolder
                    )
                    ActionTile(
                        title = "Git HTTPS",
                        subtitle = "Clone archive",
                        icon = Icons.Default.Code,
                        accent = MaterialTheme.colorScheme.primary,
                        tag = "git_import_button",
                        modifier = Modifier.weight(1f),
                        onClick = { showGitDialog = true }
                    )
                }
            }
        }

        item {
            SectionHeader(title = "Workbench Modules")
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickUtilityChip(
                    label = "Toolchains",
                    icon = Icons.Default.CloudDownload,
                    tag = "quick_toolchains_button",
                    modifier = Modifier.weight(1f),
                    onClick = onNavigateToolchains
                )
                QuickUtilityChip(
                    label = "APK Library",
                    icon = Icons.Default.VerifiedUser,
                    tag = "quick_apks_button",
                    modifier = Modifier.weight(1f),
                    onClick = onNavigateApks
                )
                QuickUtilityChip(
                    label = "History",
                    icon = Icons.Default.History,
                    tag = "quick_history_button",
                    modifier = Modifier.weight(1f),
                    onClick = onNavigateHistory
                )
                QuickUtilityChip(
                    label = "Settings",
                    icon = Icons.Default.Settings,
                    tag = "quick_settings_button",
                    modifier = Modifier.weight(1f),
                    onClick = onNavigateSettings
                )
            }
        }

        item {
            SectionHeader(
                title = "Recent Projects",
                subtitle = "${projects.size} workspace(s) stored locally"
            )
        }

        if (projects.isEmpty()) {
            item {
                MinazCard {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_empty_workspace),
                            contentDescription = "Empty workspace illustration",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clip(MaterialTheme.shapes.medium)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "No Projects in Workspace",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Import an Android ZIP/Folder via SAF, clone a Git HTTPS repository, or generate a new Gradle project to begin scanning.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { showNewProjectDialog = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("empty_create_project_button")
                        ) {
                            Text("Create Starter Android Project")
                        }
                    }
                }
            }
        } else {
            items(projects, key = { it.projectId }) { proj ->
                MinazCard(
                    modifier = Modifier
                        .clickable { onOpenProject(proj) }
                        .testTag("project_card_${proj.projectId}")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = proj.projectName,
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${proj.projectType} • ${proj.buildSystem}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Open ${proj.projectName}",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        if (builds.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Latest Build",
                    trailing = {
                        TextButton(onClick = onNavigateHistory) {
                            Text("View All (${builds.size})")
                        }
                    }
                )
                val latest = builds.first()
                MinazCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${latest.buildAdapter} (${latest.buildVariant})",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = latest.errorSummary ?: "Exit code: ${latest.exitCode ?: "Running"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        StatusBadge(
                            label = latest.buildStatus,
                            containerColor = when (latest.buildStatus) {
                                "SUCCEEDED" -> MaterialTheme.colorScheme.tertiaryContainer
                                "FAILED" -> MaterialTheme.colorScheme.errorContainer
                                else -> MaterialTheme.colorScheme.primaryContainer
                            },
                            contentColor = when (latest.buildStatus) {
                                "SUCCEEDED" -> MaterialTheme.colorScheme.onTertiaryContainer
                                "FAILED" -> MaterialTheme.colorScheme.onErrorContainer
                                else -> MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            icon = Icons.Default.Build
                        )
                    }
                }
            }
        }
    }

    if (showNewProjectDialog) {
        NewProjectDialog(
            onDismiss = { showNewProjectDialog = false },
            onCreate = { name, pkg, compose, minSdk ->
                showNewProjectDialog = false
                onCreateProject(name, pkg, compose, minSdk)
            }
        )
    }

    if (showGitDialog) {
        GitImportDialog(
            onDismiss = { showGitDialog = false },
            onConfirm = { url, ref, refType ->
                showGitDialog = false
                onImportGitWithRef(url, ref, refType)
            }
        )
    }
}

@Composable
private fun ActionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
            .testTag(tag),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = accent.copy(alpha = 0.16f),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun QuickUtilityChip(
    label: String,
    icon: ImageVector,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
            .testTag(tag),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun NewProjectDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, Boolean, Int) -> Unit
) {
    var name by remember { mutableStateOf("SampleMobileApp") }
    var pkg by remember { mutableStateOf("com.minaz.sampleapp") }
    var minSdkText by remember { mutableStateOf("26") }
    var useCompose by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Android Gradle Project") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("App Name") },
                    singleLine = true,
                    modifier = Modifier.testTag("new_project_name_input")
                )
                OutlinedTextField(
                    value = pkg,
                    onValueChange = { pkg = it },
                    label = { Text("Package Name") },
                    singleLine = true,
                    modifier = Modifier.testTag("new_project_pkg_input")
                )
                OutlinedTextField(
                    value = minSdkText,
                    onValueChange = { minSdkText = it.filter(Char::isDigit) },
                    label = { Text("Minimum SDK") },
                    singleLine = true
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = useCompose, onCheckedChange = { useCompose = it })
                    Text("Enable Jetpack Compose feature flag", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name, pkg, useCompose, minSdkText.toIntOrNull()?.coerceIn(21, 36) ?: 26) },
                modifier = Modifier.testTag("confirm_create_project_button")
            ) {
                Text("Create & Scan")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun GitImportDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String, GitRefType) -> Unit
) {
    var url by remember { mutableStateOf("https://github.com/") }
    var ref by remember { mutableStateOf("main") }
    var refType by remember { mutableStateOf(GitRefType.BRANCH) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clone HTTPS Git Repository") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Only verified HTTPS GitHub/GitLab repository URLs or direct HTTPS ZIP archives are permitted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("HTTPS Repository URL") },
                    singleLine = true,
                    modifier = Modifier.testTag("git_url_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GitRefType.entries.forEach { type ->
                        FilterChip(
                            selected = refType == type,
                            onClick = {
                                refType = type
                                if (type == GitRefType.TAG && ref == "main") ref = "v1.0.0"
                                if (type == GitRefType.COMMIT && ref == "main") ref = ""
                                if (type == GitRefType.BRANCH && ref.isBlank()) ref = "main"
                            },
                            label = { Text(type.label) },
                            modifier = Modifier.testTag("git_ref_${type.name.lowercase()}")
                        )
                    }
                }
                OutlinedTextField(
                    value = ref,
                    onValueChange = { ref = it },
                    label = {
                        Text(
                            when (refType) {
                                GitRefType.BRANCH -> "Branch Name"
                                GitRefType.TAG -> "Tag Name"
                                GitRefType.COMMIT -> "Commit SHA"
                            }
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.testTag("git_branch_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(url, ref, refType) },
                enabled = url.startsWith("https://") && url.length > 10 && ref.isNotBlank(),
                modifier = Modifier.testTag("confirm_git_import_button")
            ) {
                Text("Fetch & Scan")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
