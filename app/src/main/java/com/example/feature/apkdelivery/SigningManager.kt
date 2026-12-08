package com.example.feature.apkdelivery

import android.content.Context
import android.net.Uri
import com.example.core.domain.KeystoreInfo
import com.example.core.security.CredentialStore
import com.example.core.security.SecureCredentialStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Manages PKCS12 / JKS / BKS keystores, generates real X.509 v3 self-signed signing certificates,
 * imports keystores via SAF, and secures passwords via AndroidKeyStore AES-256-GCM.
 * Never logs or persists plaintext passwords.
 */
class SigningManager(
    private val context: Context,
    private val credentialStore: CredentialStore = SecureCredentialStore(context)
) {
    private val keystoresDir: File
        get() = File(context.filesDir, "keystores").apply { mkdirs() }

    fun listSavedKeystoreFiles(): List<File> =
        keystoresDir.listFiles()?.filter {
            it.isFile && it.extension.lowercase() in setOf("p12", "pkcs12", "jks", "keystore", "bks")
        }?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun createPkcs12Keystore(
        fileName: String,
        alias: String,
        commonName: String,
        organization: String,
        storePassword: CharArray,
        validityYears: Int = 25
    ): KeystoreInfo {
        try {
            require(storePassword.size >= 6) { "Keystore password must be at least 6 characters." }
            val cleanFileName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                .let { if (it.endsWith(".p12")) it else "$it.p12" }
            val outFile = File(keystoresDir, cleanFileName)

            val keyPairGenerator = KeyPairGenerator.getInstance("RSA")
            keyPairGenerator.initialize(2048, SecureRandom())
            val keyPair = keyPairGenerator.generateKeyPair()

            val cert = generateSelfSignedX509Certificate(
                keyPair = keyPair,
                commonName = commonName.ifBlank { "MINAZ Release" },
                organization = organization.ifBlank { "MINAZ Builder" },
                validityDays = validityYears * 365L
            )

            val ks = KeyStore.getInstance("PKCS12")
            ks.load(null, null)
            ks.setKeyEntry(alias, keyPair.private, storePassword, arrayOf(cert))
            FileOutputStream(outFile).use { fos ->
                ks.store(fos, storePassword)
            }

            val credKey = credentialKeyFor(outFile, alias)
            credentialStore.storeSecret(credKey, storePassword)

            return buildKeystoreInfo(outFile, alias, "PKCS12", cert, hasCred = true)
        } finally {
            storePassword.fill('\u0000')
        }
    }

    fun importKeystoreFromUri(
        uri: Uri,
        displayFileName: String,
        storePassword: CharArray
    ): List<KeystoreInfo> {
        try {
            val cleanName = displayFileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val destFile = File(keystoresDir, cleanName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            } ?: throw IllegalStateException("Unable to read selected keystore URI.")

            val infos = inspectKeystoreInternal(destFile, storePassword)
            infos.forEach { info ->
                credentialStore.storeSecret(credentialKeyFor(destFile, info.alias), storePassword)
            }
            return infos
        } finally {
            storePassword.fill('\u0000')
        }
    }

    fun inspectKeystore(file: File, storePassword: CharArray): List<KeystoreInfo> {
        return try {
            inspectKeystoreInternal(file, storePassword)
        } finally {
            storePassword.fill('\u0000')
        }
    }

    private fun inspectKeystoreInternal(file: File, storePassword: CharArray): List<KeystoreInfo> {
        val typesToTry = when (file.extension.lowercase()) {
            "bks" -> listOf("BKS", "PKCS12", "JKS")
            "jks", "keystore" -> listOf("PKCS12", "JKS", "BKS")
            else -> listOf("PKCS12", "BKS", "JKS")
        }

        var lastError: Exception? = null
        for (type in typesToTry) {
            try {
                val ks = KeyStore.getInstance(type)
                file.inputStream().use { ks.load(it, storePassword) }
                val list = mutableListOf<KeystoreInfo>()
                val aliases = ks.aliases()
                while (aliases.hasMoreElements()) {
                    val alias = aliases.nextElement()
                    val cert = ks.getCertificate(alias) as? X509Certificate ?: continue
                    val hasCred = credentialStore.hasSecret(credentialKeyFor(file, alias))
                    list += buildKeystoreInfo(file, alias, type, cert, hasCred)
                }
                return list
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IllegalStateException("Unable to open keystore: ${lastError?.message ?: "Invalid password or format"}")
    }

    private fun buildKeystoreInfo(
        file: File,
        alias: String,
        type: String,
        cert: X509Certificate,
        hasCred: Boolean
    ): KeystoreInfo {
        val encoded = cert.encoded
        val sha1 = MessageDigest.getInstance("SHA-1").digest(encoded)
            .joinToString(":") { "%02X".format(it) }
        val sha256 = MessageDigest.getInstance("SHA-256").digest(encoded)
            .joinToString(":") { "%02X".format(it) }
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return KeystoreInfo(
            alias = alias,
            filePath = file.absolutePath,
            keystoreType = type,
            subjectDn = cert.subjectX500Principal.name,
            sha1Fingerprint = sha1,
            sha256Fingerprint = sha256,
            validUntil = sdf.format(cert.notAfter),
            hasStoredCredential = hasCred
        )
    }

    private fun credentialKeyFor(file: File, alias: String): String =
        "ks_${file.name}_$alias"

    /**
     * Pure ASN.1 DER encoder producing a valid RFC 5280 self-signed X.509 v3 certificate
     * signed with SHA256withRSA, requiring zero external crypto libraries.
     */
    private fun generateSelfSignedX509Certificate(
        keyPair: KeyPair,
        commonName: String,
        organization: String,
        validityDays: Long
    ): X509Certificate {
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 60_000L)
        val notAfter = Date(now + validityDays * 86_400_000L)
        val serial = BigInteger(63, SecureRandom()).abs().max(BigInteger.ONE)

        val sha256WithRsaAlgId = derSeq(
            derOid(intArrayOf(1, 2, 840, 113549, 1, 1, 11)), // sha256WithRSAEncryption
            derNull()
        )
        val subjectName = derSeq(
            derSet(derSeq(derOid(intArrayOf(2, 5, 4, 3)), derUtf8String(commonName))),
            derSet(derSeq(derOid(intArrayOf(2, 5, 4, 10)), derUtf8String(organization)))
        )
        val validity = derSeq(derUtcTime(notBefore), derUtcTime(notAfter))
        val versionExplicit = derTagged(0, derInteger(BigInteger.valueOf(2))) // v3 = 2

        val tbsCert = derSeq(
            versionExplicit,
            derInteger(serial),
            sha256WithRsaAlgId,
            subjectName,
            validity,
            subjectName,
            keyPair.public.encoded
        )

        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(keyPair.private)
        sig.update(tbsCert)
        val signatureBytes = sig.sign()

        val fullCertDer = derSeq(
            tbsCert,
            sha256WithRsaAlgId,
            derBitString(signatureBytes)
        )
        return CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(fullCertDer)) as X509Certificate
    }

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 128 -> out.write(len)
            len < 256 -> {
                out.write(0x81)
                out.write(len)
            }
            else -> {
                out.write(0x82)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun derSeq(vararg items: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        items.forEach { body.write(it) }
        return derTag(0x30, body.toByteArray())
    }

    private fun derSet(vararg items: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        items.forEach { body.write(it) }
        return derTag(0x31, body.toByteArray())
    }

    private fun derTagged(tagNum: Int, content: ByteArray): ByteArray =
        derTag(0xA0 or tagNum, content)

    private fun derInteger(value: BigInteger): ByteArray =
        derTag(0x02, value.toByteArray())

    private fun derBitString(bytes: ByteArray): ByteArray =
        derTag(0x03, byteArrayOf(0x00) + bytes)

    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)

    private fun derUtf8String(text: String): ByteArray =
        derTag(0x0C, text.toByteArray(Charsets.UTF_8))

    private fun derUtcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTag(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun derOid(arcs: IntArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        for (i in 2 until arcs.size) {
            var v = arcs[i]
            val stack = mutableListOf<Int>()
            stack.add(v and 0x7F)
            v = v ushr 7
            while (v > 0) {
                stack.add((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            for (j in stack.size - 1 downTo 0) {
                out.write(stack[j])
            }
        }
        return derTag(0x06, out.toByteArray())
    }
}
