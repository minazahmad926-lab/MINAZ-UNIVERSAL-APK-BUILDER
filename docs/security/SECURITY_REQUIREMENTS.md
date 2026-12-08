# Security Requirements & Threat Model — MINAZ Universal APK Builder

## 1. Archive & Workspace Isolation
- **Zip Slip & Tar Traversal/Symlink Prevention**: `ZipSecurity.safeExtract` and `TarSecurity.safeExtractTarGz` enforce strict relative path checking (`..`, leading `/`, null bytes, escaping symlinks/hardlinks), canonical path containment (`canonicalRoot + File.separator`), entry-count caps, total uncompressed byte limits, and compression-ratio Zip Bomb limits.
- **Duplicate Overwrite Protection**: `ProjectImporter` computes directory SHA-256 fingerprints, detects duplicate project names or identical fingerprints, requires explicit user confirmation before overwriting, and creates a backup copy in `backups/` before replacement.
- **Read-Only Scanning**: `ProjectScanner` opens project files read-only and computes a deterministic `projectHash` across build scripts and wrapper configuration.

## 2. Toolchain Download Integrity, Manifest Seals & ELF Validation
- **HTTPS Only & Canonical Seals**: `ToolchainCompatibilityResolver` enforces `https://` endpoints and computes canonical SHA-256 seals (`verifyManifestSeal`) over ID, type, version, URL, and checksum reference.
- **Fail-Closed Verification**: `ToolchainManager` rejects entries without verifiable SHA-256 digests (direct 64-hex, official `.sha256` sidecars, Adoptium v3 JSON metadata, or Google `repository2-3.xml`), verifies downloaded/imported archives before extraction, checks `PT_INTERP` via `ElfInspector` (flagging `glibc` vs. Android `Bionic`), and uses `installWithRollback` so failed swaps restore the prior working toolchain.
- **Explicit User Approval**: Single and batch toolchain downloads require explicit user confirmation in the Download Approval UI.

## 3. Untrusted Build Script Risk Analysis & Script Hash Approval
- Before execution, `BuildScriptRiskAnalyzer` flags insecure `http://` repositories, third-party custom repositories, remote script inclusions (`apply from: "http..."`), shell/process execution, and hardcoded signing credentials.
- Script approvals are bound to the scanned `projectHash` in persistent settings so modified scripts prompt re-approval.

## 4. Keystore & Signing Credential Protection
- `SigningManager` accepts `CharArray` passwords and zeroes sensitive arrays in-place (`fill('\u0000')`) inside `finally` blocks after PKCS12 creation, loading, or inspection.
- Stored passwords are encrypted at rest via `SecureCredentialStore` backed by **AndroidKeyStore** (`AES/GCM/NoPadding`), and `backup_rules.xml` / `data_extraction_rules.xml` exclude `keystores/`, `workspaces/`, Room DB, and encrypted preference files from cloud backups.

## 5. AI Safety & Untrusted Output Policy
- Firebase AI Logic (`gemini-4-hydrogen` + `gemini-3.5-flash-lite` fallback) runs read-only advisory analysis after deterministic `BuildErrorClassifier` passes, returning `citedLines` and `confidencePercent` alongside patch diffs.
- AI output is treated as untrusted: it cannot run commands, download tools, or modify files automatically; every patch requires diff review, approval, `.bak` backup, and supports rollback via `SafePatchManager`.

## 6. Log & Telemetry Privacy
- `SecretRedactor` strips bearer tokens, keystore/key passwords, API keys, and sensitive CLI flags from `BuildLogEntity`, UI logs, and diagnostic exports. Telemetry is strictly opt-in and local-bundle exportable.
