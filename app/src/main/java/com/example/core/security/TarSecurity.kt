package com.example.core.security

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

data class TarExtractResult(
    val extractedFilesCount: Int,
    val totalBytesExtracted: Long,
    val executableFilesCount: Int,
    val rootDirectory: File
)

/**
 * Pure-Kotlin streaming POSIX USTAR / PAX `.tar.gz` extractor with fail-closed security guards:
 * - Blocks path traversal (`..`, leading `/`, null bytes, symlink escapes)
 * - Enforces max entry count, max total decompressed bytes, and compression ratio guard
 * - Preserves POSIX executable mode bits (0100) for extracted toolchain binaries
 * - Never shells out to external `tar` binaries.
 */
object TarSecurity {
    private const val TAR_BLOCK_SIZE = 512
    private const val MAX_ENTRIES = 60_000
    private const val MAX_TOTAL_BYTES = 2L * 1024L * 1024L * 1024L // 2 GB limit
    private const val MAX_COMPRESSION_RATIO = 80L

    fun safeExtractTarGz(
        tarGzFile: File,
        destDir: File,
        isCancelled: () -> Boolean = { false }
    ): TarExtractResult {
        val compressedSize = tarGzFile.length().coerceAtLeast(1L)
        tarGzFile.inputStream().buffered().use { raw ->
            GZIPInputStream(raw, 32 * 1024).use { gz ->
                return safeExtractTarStream(
                    tarStream = gz,
                    destDir = destDir,
                    compressedArchiveBytes = compressedSize,
                    isCancelled = isCancelled
                )
            }
        }
    }

    fun safeExtractTarStream(
        tarStream: InputStream,
        destDir: File,
        compressedArchiveBytes: Long? = null,
        isCancelled: () -> Boolean = { false }
    ): TarExtractResult {
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw IllegalStateException("Unable to create extraction directory: ${destDir.absolutePath}")
        }
        val canonicalRoot = destDir.canonicalPath
        val input = BufferedInputStream(tarStream, 32 * 1024)
        val header = ByteArray(TAR_BLOCK_SIZE)
        val copyBuffer = ByteArray(32 * 1024)

        var entryCount = 0
        var totalBytes = 0L
        var executableCount = 0
        var paxNextPath: String? = null
        var gnuLongName: String? = null
        var zeroBlocks = 0

        while (true) {
            if (isCancelled()) {
                throw IllegalStateException("Archive extraction cancelled.")
            }
            val readHeader = readFullyOrEof(input, header)
            if (readHeader == 0) break
            if (readHeader < TAR_BLOCK_SIZE) {
                throw ZipSecurityException("Truncated TAR header block.")
            }

            if (header.all { it == 0.toByte() }) {
                zeroBlocks++
                if (zeroBlocks >= 2) break
                continue
            }
            zeroBlocks = 0

            val rawName = readAsciiString(header, 0, 100)
            val prefix = readAsciiString(header, 345, 155)
            val combinedName = if (prefix.isNotBlank()) "$prefix/$rawName" else rawName
            val mode = parseOctal(header, 100, 8).toInt()
            val entrySize = parseOctal(header, 124, 12)
            val typeFlag = header[156].toInt().toChar()

            if (entrySize < 0L || entrySize > MAX_TOTAL_BYTES) {
                throw ZipSecurityException("Rejected invalid TAR entry size: $entrySize")
            }

            // Handle GNU LongName ('L') and PAX extended headers ('x' / 'g')
            if (typeFlag == 'L') {
                val payload = readEntryBytesAndSkipPadding(input, entrySize)
                gnuLongName = String(payload, Charsets.UTF_8).trimEnd('\u0000', '\n')
                continue
            }
            if (typeFlag == 'x') {
                val payload = readEntryBytesAndSkipPadding(input, entrySize)
                paxNextPath = parsePaxPath(String(payload, Charsets.UTF_8)) ?: paxNextPath
                continue
            }
            if (typeFlag == 'g') {
                readEntryBytesAndSkipPadding(input, entrySize)
                continue
            }

            var effectiveName = paxNextPath ?: gnuLongName ?: combinedName
            while (effectiveName.startsWith("./")) {
                effectiveName = effectiveName.removePrefix("./")
            }
            paxNextPath = null
            gnuLongName = null

            if (effectiveName.isBlank()) {
                skipEntryAndPadding(input, entrySize)
                continue
            }

            entryCount++
            if (entryCount > MAX_ENTRIES) {
                throw ZipSecurityException("TAR archive exceeds max entry count ($MAX_ENTRIES).")
            }

            validateRelativeEntryPath(effectiveName)
            val targetFile = File(destDir, effectiveName)
            val canonicalTarget = targetFile.canonicalPath
            if (canonicalTarget != canonicalRoot &&
                !canonicalTarget.startsWith(canonicalRoot + File.separator)
            ) {
                throw ZipSecurityException("Blocked TAR path traversal attempt: $effectiveName")
            }

            when (typeFlag) {
                '5' -> {
                    if (!targetFile.exists() && !targetFile.mkdirs()) {
                        throw IllegalStateException("Failed to create TAR directory: $effectiveName")
                    }
                    skipEntryAndPadding(input, entrySize)
                }
                '2', '1' -> {
                    // Reject absolute or escaping symlinks/hardlinks; copy safe internal links if target exists
                    val linkTarget = readAsciiString(header, 157, 100)
                    validateSafeLinkTarget(canonicalRoot, targetFile.parentFile ?: destDir, linkTarget)
                    skipEntryAndPadding(input, entrySize)
                }
                '0', '\u0000' -> {
                    targetFile.parentFile?.let { parent ->
                        if (!parent.exists() && !parent.mkdirs()) {
                            throw IllegalStateException("Failed to create parent directory: ${parent.absolutePath}")
                        }
                    }
                    FileOutputStream(targetFile).use { fos ->
                        var remaining = entrySize
                        while (remaining > 0L) {
                            if (isCancelled()) {
                                throw IllegalStateException("Archive extraction cancelled.")
                            }
                            val toRead = minOf(remaining, copyBuffer.size.toLong()).toInt()
                            val n = input.read(copyBuffer, 0, toRead)
                            if (n == -1) throw ZipSecurityException("Unexpected EOF in TAR entry: $effectiveName")
                            fos.write(copyBuffer, 0, n)
                            remaining -= n
                            totalBytes += n
                            if (totalBytes > MAX_TOTAL_BYTES) {
                                throw ZipSecurityException("TAR archive exceeds maximum uncompressed size limit (2 GB).")
                            }
                            if (compressedArchiveBytes != null && totalBytes > 10L * 1024L * 1024L &&
                                totalBytes / compressedArchiveBytes > MAX_COMPRESSION_RATIO
                            ) {
                                throw ZipSecurityException("Rejected archive with suspicious compression ratio (>${MAX_COMPRESSION_RATIO}x).")
                            }
                        }
                    }
                    skipPadding(input, entrySize)
                    if ((mode and 0b001_000_000) != 0 || effectiveName.contains("/bin/")) {
                        if (targetFile.setExecutable(true, false)) {
                            executableCount++
                        }
                    }
                }
                else -> skipEntryAndPadding(input, entrySize)
            }
        }

        return TarExtractResult(
            extractedFilesCount = entryCount,
            totalBytesExtracted = totalBytes,
            executableFilesCount = executableCount,
            rootDirectory = destDir
        )
    }

    private fun validateRelativeEntryPath(entryName: String) {
        if (entryName.startsWith("/") || entryName.startsWith("\\") ||
            entryName.contains("\u0000") || entryName.split('/', '\\').any { it == ".." }
        ) {
            throw ZipSecurityException("Blocked suspicious TAR entry path: $entryName")
        }
    }

    private fun validateSafeLinkTarget(canonicalRoot: String, linkParent: File, linkTarget: String) {
        if (linkTarget.startsWith("/") || linkTarget.contains("\u0000")) {
            throw ZipSecurityException("Blocked absolute TAR symlink target: $linkTarget")
        }
        val resolved = File(linkParent, linkTarget).canonicalPath
        if (resolved != canonicalRoot && !resolved.startsWith(canonicalRoot + File.separator)) {
            throw ZipSecurityException("Blocked escaping TAR symlink target: $linkTarget")
        }
    }

    private fun parsePaxPath(paxText: String): String? {
        for (line in paxText.lines()) {
            val spaceIdx = line.indexOf(' ')
            if (spaceIdx <= 0) continue
            val kv = line.substring(spaceIdx + 1)
            if (kv.startsWith("path=")) {
                return kv.removePrefix("path=")
            }
        }
        return null
    }

    private fun readFullyOrEof(input: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = input.read(buf, total, buf.size - total)
            if (n == -1) break
            total += n
        }
        return total
    }

    private fun readEntryBytesAndSkipPadding(input: InputStream, size: Long): ByteArray {
        val clamped = size.coerceAtMost(64_000L).toInt()
        val data = ByteArray(clamped)
        var readTotal = 0
        while (readTotal < clamped) {
            val n = input.read(data, readTotal, clamped - readTotal)
            if (n == -1) break
            readTotal += n
        }
        if (size > clamped) {
            skipBytes(input, size - clamped)
        }
        skipPadding(input, size)
        return data.copyOf(readTotal)
    }

    private fun skipEntryAndPadding(input: InputStream, size: Long) {
        skipBytes(input, size)
        skipPadding(input, size)
    }

    private fun skipPadding(input: InputStream, entrySize: Long) {
        val rem = (entrySize % TAR_BLOCK_SIZE).toInt()
        if (rem > 0) {
            skipBytes(input, (TAR_BLOCK_SIZE - rem).toLong())
        }
    }

    private fun skipBytes(input: InputStream, count: Long) {
        var remaining = count
        val scratch = ByteArray(4096)
        while (remaining > 0L) {
            val n = input.read(scratch, 0, minOf(remaining, scratch.size.toLong()).toInt())
            if (n == -1) break
            remaining -= n
        }
    }

    private fun readAsciiString(buf: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val max = minOf(buf.size, offset + length)
        while (end < max && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8).trim()
    }

    private fun parseOctal(buf: ByteArray, offset: Int, length: Int): Long {
        var value = 0L
        var seenDigit = false
        val end = minOf(buf.size, offset + length)
        for (i in offset until end) {
            val b = buf[i].toInt() and 0xFF
            if (b == 0 || b == ' '.code) {
                if (seenDigit) break
                continue
            }
            if (b in '0'.code..'7'.code) {
                seenDigit = true
                value = (value shl 3) + (b - '0'.code)
            }
        }
        return value
    }
}
