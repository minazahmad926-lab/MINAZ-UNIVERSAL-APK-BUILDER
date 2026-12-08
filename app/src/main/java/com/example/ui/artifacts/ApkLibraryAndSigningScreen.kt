package com.example.ui.artifacts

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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.database.ArtifactEntity
import com.example.core.domain.ApkValidationReport
import com.example.core.domain.KeystoreInfo
import com.example.ui.components.KeyValueRow
import com.example.ui.components.MinazCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import java.io.File

@Composable
fun ApkLibraryAndSigningScreen(
    artifacts: List<ArtifactEntity>,
    inspectedApk: ApkValidationReport?,
    keystoreFiles: List<File>,
    unlockedKeystores: List<KeystoreInfo>,
    onPickApkToInspect: () -> Unit,
    onInspectArtifact: (ArtifactEntity) -> Unit,
    onShareApk: (File) -> Unit,
    onExportApk: (File) -> Unit,
    onInstallApk: (File) -> Unit,
    onCopySha256: (String) -> Unit,
    onCreateKeystore: (String, String, String, String, String) -> Unit,
    onPickKeystoreToImport: (String) -> Unit,
    onUnlockKeystore: (File, String) -> Unit,
    onBuildAgain: () -> Unit,
    onDeleteArtifact: (ArtifactEntity) -> Unit = {}
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showCreateKeystore by remember { mutableStateOf(false) }
    var showImportKeystorePassword by remember { mutableStateOf(false) }
    var unlockTarget by remember { mutableStateOf<File?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("APK Library & Validator") },
                modifier = Modifier.testTag("tab_apk_library")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Signing Manager") },
                modifier = Modifier.testTag("tab_signing_manager")
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (selectedTab == 0) {
                item {
                    SectionHeader(
                        title = "APK Validator & Delivery",
                        subtitle = "Verifies ZIP structure, binary AndroidManifest.xml, DEX, v1/v2/v3 signatures, and SHA-256",
                        trailing = {
                            OutlinedButton(
                                onClick = onPickApkToInspect,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("inspect_external_apk_button")
                            ) {
                                Icon(Icons.Default.FileOpen, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Inspect APK")
                            }
                        }
                    )
                }

                if (inspectedApk != null) {
                    item {
                        val file = File(inspectedApk.filePath)
                        MinazCard(
                            borderColor = if (inspectedApk.isValidForDelivery) MaterialTheme.colorScheme.tertiary
                            else MaterialTheme.colorScheme.error
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(inspectedApk.fileName, style = MaterialTheme.typography.titleLarge)
                                StatusBadge(
                                    label = inspectedApk.signatureStatus,
                                    containerColor = if (inspectedApk.isValidForDelivery) MaterialTheme.colorScheme.tertiaryContainer
                                    else MaterialTheme.colorScheme.errorContainer,
                                    contentColor = if (inspectedApk.isValidForDelivery) MaterialTheme.colorScheme.onTertiaryContainer
                                    else MaterialTheme.colorScheme.onErrorContainer,
                                    icon = Icons.Default.VerifiedUser
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            KeyValueRow("Package Name", inspectedApk.packageName)
                            KeyValueRow("Version", "${inspectedApk.versionName} (${inspectedApk.versionCode})")
                            KeyValueRow("Min / Target SDK", "${inspectedApk.minSdk ?: "?"} / ${inspectedApk.targetSdk ?: "?"}")
                            KeyValueRow("ABIs", inspectedApk.supportedAbis.joinToString().ifBlank { "Universal (DEX/noarch)" })
                            KeyValueRow("File Size", "${inspectedApk.fileSizeBytes / 1024} KB")
                            KeyValueRow("Crypto Verify", if (inspectedApk.cryptographicSignatureVerified) "Cryptographically Verified" else "Unverified / Unsigned")
                            KeyValueRow("Signer", inspectedApk.signerSummary)
                            inspectedApk.certSha256Fingerprint?.let { certFp ->
                                KeyValueRow("Cert SHA-256", certFp.take(29) + "...")
                            }
                            if (inspectedApk.installCompatibilityNote.isNotBlank()) {
                                KeyValueRow("Install Compat", inspectedApk.installCompatibilityNote)
                            }
                            if (!inspectedApk.packageCollisionWarning.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Collision Check: ${inspectedApk.packageCollisionWarning}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            if (inspectedApk.apkSizeBreakdown.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text("APK Size Breakdown", style = MaterialTheme.typography.labelLarge)
                                inspectedApk.apkSizeBreakdown.forEach { (bucket, bytes) ->
                                    KeyValueRow(bucket, "${bytes / 1024} KB")
                                }
                            }
                            if (inspectedApk.duplicateResourceEntries.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Duplicate ZIP res entries (${inspectedApk.duplicateResourceEntries.size}): ${inspectedApk.duplicateResourceEntries.take(3).joinToString()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "SHA-256: ${inspectedApk.sha256.take(24)}...",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { onCopySha256(inspectedApk.sha256) }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy SHA-256")
                                }
                            }
                            if (inspectedApk.validationErrors.isNotEmpty()) {
                                inspectedApk.validationErrors.forEach { err ->
                                    Text("• $err", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                }
                            }
                            if (file.exists()) {
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { onExportApk(file) },
                                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Default.SaveAlt, contentDescription = null)
                                        Spacer(Modifier.width(4.dp))
                                        Text("Save")
                                    }
                                    OutlinedButton(
                                        onClick = { onShareApk(file) },
                                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Default.Share, contentDescription = null)
                                        Spacer(Modifier.width(4.dp))
                                        Text("Share")
                                    }
                                    Button(
                                        onClick = { onInstallApk(file) },
                                        enabled = inspectedApk.isValidForDelivery,
                                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Default.InstallMobile, contentDescription = null)
                                        Spacer(Modifier.width(4.dp))
                                        Text("Install")
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    SectionHeader(
                        title = "Validated APK Library (${artifacts.size})",
                        trailing = {
                            OutlinedButton(
                                onClick = onBuildAgain,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("build_again_button")
                            ) {
                                Icon(Icons.Default.Build, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Build Again")
                            }
                        }
                    )
                }
                if (artifacts.isEmpty()) {
                    item {
                        MinazCard {
                            Text("No Built APKs Yet", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Only builds that produce a real, validated APK appear here. You can also tap 'Inspect APK' above to validate any existing APK on your device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    items(artifacts, key = { it.artifactId }) { art ->
                        MinazCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(art.artifactName, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${art.packageName} v${art.versionName} (${art.versionCode}) • ${art.artifactSize / 1024} KB • ${art.signatureStatus}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = { onInspectArtifact(art) }) {
                                        Text("Details")
                                    }
                                    OutlinedButton(
                                        onClick = { onDeleteArtifact(art) },
                                        modifier = Modifier.testTag("delete_apk_${art.artifactId}")
                                    ) {
                                        Text("Delete")
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Signing Manager
                item {
                    SectionHeader(
                        title = "Keystore & Signing Manager",
                        subtitle = "Passwords encrypted with AndroidKeyStore AES-256-GCM; never stored in plaintext"
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { showCreateKeystore = true },
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("create_keystore_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Create Keystore")
                        }
                        OutlinedButton(
                            onClick = { showImportKeystorePassword = true },
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("import_keystore_button")
                        ) {
                            Icon(Icons.Default.Key, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Import .jks/.p12")
                        }
                    }
                }

                items(keystoreFiles, key = { it.absolutePath }) { ksFile ->
                    MinazCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ksFile.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${ksFile.length()} bytes",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(onClick = { unlockTarget = ksFile }) {
                                Text("Inspect")
                            }
                        }
                    }
                }

                if (unlockedKeystores.isNotEmpty()) {
                    item { SectionHeader(title = "Verified Keystore Aliases") }
                    items(unlockedKeystores) { info ->
                        MinazCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Alias: ${info.alias}", style = MaterialTheme.typography.titleMedium)
                                StatusBadge(
                                    label = info.keystoreType,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            KeyValueRow("Subject DN", info.subjectDn)
                            KeyValueRow("Valid Until", info.validUntil)
                            KeyValueRow("SHA-1", info.sha1Fingerprint)
                            KeyValueRow("SHA-256", info.sha256Fingerprint)
                            KeyValueRow("Encrypted Cred", if (info.hasStoredCredential) "AndroidKeyStore Protected" else "Not cached")
                        }
                    }
                }
            }
        }
    }

    if (showCreateKeystore) {
        var fileName by remember { mutableStateOf("release_key.p12") }
        var alias by remember { mutableStateOf("release") }
        var cn by remember { mutableStateOf("MINAZ Developer") }
        var org by remember { mutableStateOf("MINAZ") }
        var pass by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showCreateKeystore = false },
            title = { Text("Create PKCS12 Signing Keystore") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = fileName, onValueChange = { fileName = it }, label = { Text("File Name") }, singleLine = true)
                    OutlinedTextField(value = alias, onValueChange = { alias = it }, label = { Text("Key Alias") }, singleLine = true)
                    OutlinedTextField(value = cn, onValueChange = { cn = it }, label = { Text("Common Name (CN)") }, singleLine = true)
                    OutlinedTextField(value = org, onValueChange = { org = it }, label = { Text("Organization (O)") }, singleLine = true)
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("Password (min 6 chars)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateKeystore(fileName, alias, cn, org, pass)
                        showCreateKeystore = false
                    },
                    enabled = pass.length >= 6 && alias.isNotBlank()
                ) { Text("Generate") }
            },
            dismissButton = {
                OutlinedButton(onClick = { showCreateKeystore = false }) { Text("Cancel") }
            }
        )
    }

    if (showImportKeystorePassword) {
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showImportKeystorePassword = false },
            title = { Text("Enter Keystore Password") },
            text = {
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Store Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    showImportKeystorePassword = false
                    onPickKeystoreToImport(pass)
                }) { Text("Select File") }
            },
            dismissButton = {
                OutlinedButton(onClick = { showImportKeystorePassword = false }) { Text("Cancel") }
            }
        )
    }

    unlockTarget?.let { file ->
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { unlockTarget = null },
            title = { Text("Inspect ${file.name}") },
            text = {
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Keystore Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    onUnlockKeystore(file, pass)
                    unlockTarget = null
                }) { Text("Unlock") }
            },
            dismissButton = {
                OutlinedButton(onClick = { unlockTarget = null }) { Text("Cancel") }
            }
        )
    }
}
