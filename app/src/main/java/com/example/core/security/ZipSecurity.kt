package com.example.core.security

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class SafeExtractResult(
    val extractedFilesCount: Int,
    val totalBytesExtracted: Long,
    val rootDirectory: File
)

class ZipSecurityException(message: String) : SecurityException(message)

object ZipSecurity {
    const val MAX_ENTRIES = 50_000
    const val MAX_TOTAL_BYTES = 2L * 1024L * 1024L * 1024L // 2 GB zip bomb guard
    const val MAX_COMPRESSION_RATIO = 100L

    /**
     * Safely extracts a ZIP stream into [destDir], preventing Zip Slip path traversal
     * and Zip Bomb resource exhaustion. Never overwrites existing files unless [allowOverwrite] is true.
     */
    fun safeExtract(
        inputStream: InputStream,
        destDir: File,
        allowOverwrite: Boolean = false,
        isCancelled: () -> Boolean = { false }
    ): SafeExtractResult {
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw IllegalStateException("Unable to create extraction directory: ${destDir.absolutePath}")
        }
        val canonicalDestPath = destDir.canonicalPath
        var entryCount = 0
        var totalBytes = 0L
        val buffer = ByteArray(16 * 1024)

        ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (isCancelled()) {
                    throw IllegalStateException("ZIP extraction cancelled.")
                }
                entryCount++
                if (entryCount > MAX_ENTRIES) {
                    throw ZipSecurityException("Archive exceeds maximum allowed entry count ($MAX_ENTRIES).")
                }

                val entryName = entry.name
                if (entryName.isBlank() ||
                    entryName.startsWith("/") ||
                    entryName.startsWith("\\") ||
                    entryName.contains("\u0000") ||
                    entryName.split('/', '\\').any { it == ".." }
                ) {
                    throw ZipSecurityException("Rejected suspicious ZIP entry path: $entryName")
                }

                val targetFile = File(destDir, entryName)
                val canonicalTargetPath = targetFile.canonicalPath
                if (canonicalTargetPath != canonicalDestPath &&
                    !canonicalTargetPath.startsWith(canonicalDestPath + File.separator)
                ) {
                    throw ZipSecurityException("Blocked ZIP path traversal attempt: $entryName")
                }

                if (entry.isDirectory) {
                    if (!targetFile.exists() && !targetFile.mkdirs()) {
                        throw IllegalStateException("Failed to create directory: ${targetFile.absolutePath}")
                    }
                } else {
                    val parent = targetFile.parentFile
                    if (parent != null && !parent.exists() && !parent.mkdirs()) {
                        throw IllegalStateException("Failed to create parent directory: ${parent.absolutePath}")
                    }
                    if (targetFile.exists() && !allowOverwrite) {
                        throw ZipSecurityException("Refused to overwrite existing file without explicit approval: $entryName")
                    }
                    var entryBytes = 0L
                    FileOutputStream(targetFile).use { fos ->
                        var read: Int
                        while (zis.read(buffer).also { read = it } != -1) {
                            if (isCancelled()) {
                                throw IllegalStateException("ZIP extraction cancelled.")
                            }
                            entryBytes += read
                            totalBytes += read
                            if (totalBytes > MAX_TOTAL_BYTES) {
                                throw ZipSecurityException("Archive exceeds maximum uncompressed size limit (2 GB).")
                            }
                            val compressed = entry.compressedSize
                            if (compressed > 0L && entryBytes > 1024L * 1024L &&
                                (entryBytes / compressed) > MAX_COMPRESSION_RATIO
                            ) {
                                throw ZipSecurityException("Blocked suspicious compression ratio (>${MAX_COMPRESSION_RATIO}x) in entry: $entryName")
                            }
                            fos.write(buffer, 0, read)
                        }
                    }
                    if (entryName.contains("/bin/") || entryName.endsWith("gradlew")) {
                        targetFile.setExecutable(true, false)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return SafeExtractResult(
            extractedFilesCount = entryCount,
            totalBytesExtracted = totalBytes,
            rootDirectory = destDir
        )
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(16 * 1024)
            var read: Int
            while (input.read(buf).also { read = it } != -1) {
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256String(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
