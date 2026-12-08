package com.example.feature.apkdelivery

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.example.core.domain.ApkValidationReport
import com.example.core.security.ZipSecurity
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.zip.ZipFile

/**
 * Real APK inspector and validator:
 * - Verifies existence, nonzero size, ZIP container integrity
 * - Confirms AndroidManifest.xml and classes.dex presence
 * - Parses binary AndroidManifest.xml (AXML) and/or PackageManager archive metadata
 * - Inspects JAR v1 signatures (META-INF RSA/DSA/EC) and APK Signature Scheme v2/v3 block
 * - Computes SHA-256 digest
 */
object ApkValidator {

    private val APK_SIG_BLOCK_MAGIC = "APK Sig Block 42".toByteArray(Charsets.US_ASCII)

    fun validate(apkFile: File, context: Context? = null): ApkValidationReport {
        val errors = mutableListOf<String>()
        if (!apkFile.exists() || !apkFile.isFile) {
            return ApkValidationReport(
                filePath = apkFile.absolutePath,
                fileName = apkFile.name,
                exists = false,
                fileSizeBytes = 0L,
                isValidZipArchive = false,
                hasAndroidManifest = false,
                hasClassesDex = false,
                packageName = "unknown",
                versionName = "unknown",
                versionCode = 0L,
                minSdk = null,
                targetSdk = null,
                hasJarSignature = false,
                hasApkSigBlockV2OrV3 = false,
                signatureStatus = "INVALID_MISSING",
                signerSummary = "File missing",
                sha256 = "",
                isValidForDelivery = false,
                validationErrors = listOf("APK file does not exist.")
            )
        }

        val size = apkFile.length()
        if (size <= 0L) {
            errors += "APK file size is 0 bytes."
        }

        var isValidZip = false
        var hasManifest = false
        var hasDex = false
        var hasJarSig = false
        var signerSummary = "Unsigned"
        var manifestBytes: ByteArray? = null

        runCatching {
            ZipFile(apkFile).use { zip ->
                isValidZip = true
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    when {
                        entry.name == "AndroidManifest.xml" -> {
                            hasManifest = true
                            manifestBytes = zip.getInputStream(entry).readBytes()
                        }
                        entry.name == "classes.dex" -> hasDex = true
                        entry.name.startsWith("META-INF/") &&
                            (entry.name.endsWith(".RSA") || entry.name.endsWith(".DSA") || entry.name.endsWith(".EC")) -> {
                            hasJarSig = true
                            val sigBytes = zip.getInputStream(entry).readBytes()
                            signerSummary = parseSignerFromCertBytes(sigBytes) ?: "Signed (v1 JAR: ${entry.name})"
                        }
                    }
                }
            }
        }.onFailure {
            errors += "Invalid ZIP/APK structure: ${it.message}"
        }

        if (isValidZip && !hasManifest) errors += "Missing AndroidManifest.xml inside APK."
        if (isValidZip && !hasDex) errors += "Missing classes.dex inside APK."

        val hasV2OrV3 = if (isValidZip) detectApkSigningBlockV2OrV3(apkFile) else false
        if (hasV2OrV3 && signerSummary == "Unsigned") {
            signerSummary = "Signed (APK Signature Scheme v2/v3)"
        }

        val parsedManifest = manifestBytes?.let { parseBinaryManifestAxml(it) }
        var pkgName = parsedManifest?.packageName
        var verName = parsedManifest?.versionName
        var verCode = parsedManifest?.versionCode
        var minSdk = parsedManifest?.minSdk
        var targetSdk = parsedManifest?.targetSdk

        // Enrich with Android OS PackageManager archive info when Context is available
        if (context != null && isValidZip) {
            runCatching {
                val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_META_DATA
                val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getPackageArchiveInfo(
                        apkFile.absolutePath,
                        PackageManager.PackageInfoFlags.of(flags.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
                }
                if (info != null) {
                    pkgName = info.packageName.ifBlank { pkgName }
                    verName = info.versionName ?: verName
                    verCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else {
                        @Suppress("DEPRECATION")
                        info.versionCode.toLong()
                    }
                    info.applicationInfo?.let { ai ->
                        minSdk = ai.minSdkVersion
                        targetSdk = ai.targetSdkVersion
                    }
                    val signers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        info.signingInfo?.apkContentsSigners
                    } else null
                    if (!signers.isNullOrEmpty()) {
                        val cert = CertificateFactory.getInstance("X.509")
                            .generateCertificate(ByteArrayInputStream(signers.first().toByteArray())) as? X509Certificate
                        if (cert != null) {
                            signerSummary = cert.subjectX500Principal.name
                        }
                    }
                }
            }
        }

        val signatureStatus = when {
            hasV2OrV3 && hasJarSig -> "SIGNED_V1_V2_V3"
            hasV2OrV3 -> "SIGNED_V2_V3"
            hasJarSig -> "SIGNED_V1_JAR"
            else -> {
                errors += "APK is unsigned (no v1 JAR or v2/v3 APK Signature Block)."
                "UNSIGNED"
            }
        }

        val sha256 = if (size > 0L) ZipSecurity.sha256(apkFile) else ""
        val isValid = size > 0L && isValidZip && hasManifest && hasDex && (hasJarSig || hasV2OrV3) && errors.isEmpty()

        return ApkValidationReport(
            filePath = apkFile.absolutePath,
            fileName = apkFile.name,
            exists = true,
            fileSizeBytes = size,
            isValidZipArchive = isValidZip,
            hasAndroidManifest = hasManifest,
            hasClassesDex = hasDex,
            packageName = pkgName ?: "unknown",
            versionName = verName ?: "unknown",
            versionCode = verCode ?: 0L,
            minSdk = minSdk,
            targetSdk = targetSdk,
            hasJarSignature = hasJarSig,
            hasApkSigBlockV2OrV3 = hasV2OrV3,
            signatureStatus = signatureStatus,
            signerSummary = signerSummary,
            sha256 = sha256,
            isValidForDelivery = isValid,
            validationErrors = errors
        )
    }

    /**
     * Locates ZIP End of Central Directory (EOCD), finds Central Directory offset,
     * and checks the 16-byte magic "APK Sig Block 42" immediately preceding Central Directory.
     */
    private fun detectApkSigningBlockV2OrV3(apkFile: File): Boolean {
        return runCatching {
            RandomAccessFile(apkFile, "r").use { raf ->
                val len = raf.length()
                if (len < 64L) return false
                val tailSize = minOf(len, 65_557L).toInt()
                val tailOffset = len - tailSize
                raf.seek(tailOffset)
                val tail = ByteArray(tailSize)
                raf.readFully(tail)

                var eocdOffsetInTail = -1
                for (i in tailSize - 22 downTo 0) {
                    if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4B.toByte() &&
                        tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
                    ) {
                        val commentLen = ((tail[i + 20].toInt() and 0xFF) or ((tail[i + 21].toInt() and 0xFF) shl 8))
                        if (i + 22 + commentLen == tailSize) {
                            eocdOffsetInTail = i
                            break
                        }
                    }
                }
                if (eocdOffsetInTail == -1) return false
                val cdOffset = ByteBuffer.wrap(tail, eocdOffsetInTail + 16, 4)
                    .order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                if (cdOffset < 32L || cdOffset > len) return false

                raf.seek(cdOffset - 16L)
                val magic = ByteArray(16)
                raf.readFully(magic)
                magic.contentEquals(APK_SIG_BLOCK_MAGIC)
            }
        }.getOrDefault(false)
    }

    private fun parseSignerFromCertBytes(bytes: ByteArray): String? {
        return runCatching {
            val cf = CertificateFactory.getInstance("X.509")
            val certs = cf.generateCertificates(ByteArrayInputStream(bytes))
            val first = certs.firstOrNull() as? X509Certificate
            first?.subjectX500Principal?.name
        }.getOrNull()
    }

    private data class ParsedManifest(
        val packageName: String?,
        val versionName: String?,
        val versionCode: Long?,
        val minSdk: Int?,
        val targetSdk: Int?
    )

    /**
     * Minimal binary AndroidManifest.xml (AXML) parser for JVM & Android validation.
     */
    private fun parseBinaryManifestAxml(bytes: ByteArray): ParsedManifest? {
        if (bytes.size < 16) return null
        return runCatching {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val fileType = buf.short.toInt() and 0xFFFF
            if (fileType != 0x0003) return null
            buf.short // headerSize
            val fileSize = buf.int

            var strings: List<String> = emptyList()
            var pkg: String? = null
            var verName: String? = null
            var verCode: Long? = null
            var minSdk: Int? = null
            var targetSdk: Int? = null

            while (buf.position() + 8 <= bytes.size && buf.position() < fileSize) {
                val chunkStart = buf.position()
                val chunkType = buf.short.toInt() and 0xFFFF
                val headerSize = buf.short.toInt() and 0xFFFF
                val chunkSize = buf.int
                if (chunkSize < 8 || chunkStart + chunkSize > bytes.size) break

                when (chunkType) {
                    0x0001 -> { // RES_STRING_POOL_TYPE
                        val stringCount = buf.int
                        buf.int // styleCount
                        val flags = buf.int
                        val stringsStart = buf.int
                        buf.int // stylesStart
                        val isUtf8 = (flags and (1 shl 8)) != 0
                        val offsets = IntArray(stringCount) { buf.int }
                        val poolBase = chunkStart + stringsStart
                        strings = offsets.map { off ->
                            readStringPoolEntry(bytes, poolBase + off, isUtf8)
                        }
                    }
                    0x0102 -> { // RES_XML_START_ELEMENT_TYPE
                        buf.int // lineNumber
                        buf.int // comment
                        buf.int // ns
                        val nameIdx = buf.int
                        buf.short // attrStart
                        val attrSize = buf.short.toInt() and 0xFFFF
                        val attrCount = buf.short.toInt() and 0xFFFF
                        buf.short // idIndex
                        buf.short // classIndex
                        buf.short // styleIndex

                        val elemName = strings.getOrNull(nameIdx).orEmpty()
                        for (a in 0 until attrCount) {
                            val aPos = chunkStart + headerSize + a * attrSize
                            if (aPos + 20 > bytes.size) break
                            buf.position(aPos)
                            buf.int // attrNs
                            val attrNameIdx = buf.int
                            val rawValIdx = buf.int
                            buf.short // res0 / size
                            buf.get() // res0
                            val dataType = buf.get().toInt() and 0xFF
                            val data = buf.int
                            val attrName = strings.getOrNull(attrNameIdx).orEmpty()

                            if (elemName == "manifest") {
                                when (attrName) {
                                    "package" -> pkg = if (rawValIdx >= 0) strings.getOrNull(rawValIdx) else null
                                    "versionName" -> verName = if (rawValIdx >= 0) strings.getOrNull(rawValIdx) else null
                                    "versionCode" -> if (dataType == 0x10 || dataType == 0x11) verCode = data.toLong()
                                }
                            } else if (elemName == "uses-sdk") {
                                when (attrName) {
                                    "minSdkVersion" -> if (dataType == 0x10 || dataType == 0x11) minSdk = data
                                    "targetSdkVersion" -> if (dataType == 0x10 || dataType == 0x11) targetSdk = data
                                }
                            }
                        }
                    }
                }
                buf.position(chunkStart + chunkSize)
            }
            ParsedManifest(pkg, verName, verCode, minSdk, targetSdk)
        }.getOrNull()
    }

    private fun readStringPoolEntry(bytes: ByteArray, pos: Int, isUtf8: Boolean): String {
        if (pos < 0 || pos >= bytes.size) return ""
        return if (isUtf8) {
            var p = pos
            val charLen = bytes[p++].toInt() and 0xFF
            if ((charLen and 0x80) != 0) p++
            var byteLen = bytes[p++].toInt() and 0xFF
            if ((byteLen and 0x80) != 0) {
                byteLen = ((byteLen and 0x7F) shl 8) or (bytes[p++].toInt() and 0xFF)
            }
            if (p + byteLen > bytes.size) return ""
            String(bytes, p, byteLen, Charsets.UTF_8)
        } else {
            if (pos + 2 > bytes.size) return ""
            val len = ((bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8))
            val byteLen = len * 2
            val start = pos + 2
            if (start + byteLen > bytes.size) return ""
            String(bytes, start, byteLen, Charsets.UTF_16LE)
        }
    }
}
