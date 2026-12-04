# Security Requirements & Threat Model — MINAZ Universal APK Builder

## 1. Archive & Workspace Isolation
- **Zip Slip Prevention**: Every `ZipEntry` extracted from imported `.zip` archives or downloaded toolchain archives must resolve `File(destDir, entry.name).canonicalPath` and verify it begins with `destDir.canonicalPath + File.separator`. Any traversal (`../`, absolute path, or symlink escape) immediately aborts extraction.
- **Overwrite Protection**: Importing into an existing project directory requires explicit user confirmation; user source files are never silently overwritten.
- **Read-Only Scanning**: `ProjectScanner` opens files read-only and never modifies project files during analysis.

## 2. Toolchain Download Integrity & Repository Trust
- **HTTPS Only**: Toolchain downloads and Git fetches require `https://` URLs. Plaintext `http://` URLs are rejected or flagged with critical security warnings.
- **Cryptographic Checksums**: Every downloaded toolchain archive is verified against its expected SHA-256 digest before extraction or registration in Room. Failed checksums delete the staged file and never overwrite existing installed toolchains.
- **Explicit User Approval**: No toolchain download or installation starts without explicit user confirmation in the Download Approval UI showing source URL, license, checksum, size, and destination path.

## 3. Untrusted Build Script Risk Analysis
- Gradle, CMake, and custom scripts can execute arbitrary code at configuration/build time.
- Before requesting Build Approval, `BuildScriptRiskAnalyzer` scans build scripts for:
  - Plaintext `http://` Maven/plugin repositories
  - Unverified third-party/custom Maven repositories
  - Dynamic remote script application (`apply from: "http..."`)
  - Shell/process invocations (`exec {`, `ProcessBuilder`, `Runtime.getRuntime().exec`)
  - Hardcoded credentials or keystore passwords in build scripts
- Any findings are surfaced in a mandatory **Build Approval & Security Gate** dialog. Executing a Gradle project on Android is NOT claimed to be sandboxed.

## 4. Keystore & Signing Credential Protection
- Keystore passwords and key alias passwords are NEVER stored in plaintext in Room, SharedPreferences, logs, or UI state dumps.
- Passwords are encrypted at rest using **AndroidKeyStore** (`AES/GCM/NoPadding`) via `SecureCredentialStore`.
- Release APKs are NEVER silently signed with an auto-generated debug key without explicit user selection and consent.

## 5. AI Safety & Untrusted Output Policy
- Firebase AI Logic (`gemini-4-hydrogen` + `gemini-3.5-flash-lite` fallback) is strictly read-only advisory for error log analysis and patch suggestions.
- AI output is treated as **untrusted**.
- AI cannot execute commands, download tools, or modify project files directly.
- Every AI-suggested patch must pass through: Diff Preview → Risk Assessment → Explicit User Approval → Pre-Patch File Backup → Atomic Write → Revalidation.

## 6. Log & Telemetry Privacy
- Secret redaction filters strip bearer tokens, keystore passwords, API keys, and signing storePass/keyPass arguments from `BuildLogEntity` and exported diagnostics.
