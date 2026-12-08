package com.example.core.security

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class ElfLibcType(val label: String) {
    BIONIC("Android Bionic"),
    GLIBC("GNU glibc (Desktop Linux)"),
    MUSL("musl libc"),
    STATIC_OR_UNKNOWN("Static / Unknown"),
    NOT_ELF("Script or Non-ELF File")
}

data class ElfInspectionResult(
    val isElf: Boolean,
    val architecture: String,
    val bitness: Int,
    val interpreter: String?,
    val libcType: ElfLibcType,
    val canRunNativelyOnAndroid: Boolean,
    val summary: String
)

/**
 * Parses ELF64/ELF32 headers and PT_INTERP program headers directly on-device
 * to distinguish Android Bionic binaries (`/system/bin/linker64`) from glibc binaries
 * (`/lib/ld-linux-aarch64.so.1`) and x86_64 binaries before execution.
 */
object ElfInspector {
    private const val PT_INTERP = 3
    private const val EM_AARCH64 = 183
    private const val EM_ARM = 40
    private const val EM_X86_64 = 62
    private const val EM_386 = 3

    fun inspectBinary(file: File, devicePrimaryAbi: String = "arm64-v8a"): ElfInspectionResult {
        if (!file.exists() || !file.isFile || file.length() < 64L) {
            return ElfInspectionResult(
                isElf = false,
                architecture = "unknown",
                bitness = 0,
                interpreter = null,
                libcType = ElfLibcType.NOT_ELF,
                canRunNativelyOnAndroid = false,
                summary = "File missing or smaller than ELF header (${file.name})."
            )
        }

        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val ehdr = ByteArray(64)
                raf.readFully(ehdr)
                if (ehdr[0] != 0x7F.toByte() || ehdr[1] != 'E'.code.toByte() ||
                    ehdr[2] != 'L'.code.toByte() || ehdr[3] != 'F'.code.toByte()
                ) {
                    return ElfInspectionResult(
                        isElf = false,
                        architecture = "script",
                        bitness = 0,
                        interpreter = null,
                        libcType = ElfLibcType.NOT_ELF,
                        canRunNativelyOnAndroid = false,
                        summary = "${file.name} is not an ELF executable binary."
                    )
                }

                val eiClass = ehdr[4].toInt() and 0xFF
                val eiData = ehdr[5].toInt() and 0xFF
                val byteOrder = if (eiData == 2) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
                val buf = ByteBuffer.wrap(ehdr).order(byteOrder)

                val eMachine = buf.getShort(18).toInt() and 0xFFFF
                val arch = when (eMachine) {
                    EM_AARCH64 -> "aarch64"
                    EM_ARM -> "armeabi-v7a"
                    EM_X86_64 -> "x86_64"
                    EM_386 -> "x86"
                    else -> "machine($eMachine)"
                }

                var interpreter: String? = null
                if (eiClass == 2) { // ELF64
                    val ePhoff = buf.getLong(32)
                    val ePhentsize = buf.getShort(54).toInt() and 0xFFFF
                    val ePhnum = (buf.getShort(56).toInt() and 0xFFFF).coerceAtMost(64)
                    if (ePhoff > 0 && ePhentsize >= 56 && ePhoff + ePhentsize * ePhnum <= raf.length()) {
                        val phBuf = ByteArray(ePhentsize)
                        for (i in 0 until ePhnum) {
                            raf.seek(ePhoff + i.toLong() * ePhentsize)
                            raf.readFully(phBuf)
                            val pWrap = ByteBuffer.wrap(phBuf).order(byteOrder)
                            val pType = pWrap.getInt(0)
                            if (pType == PT_INTERP) {
                                val pOffset = pWrap.getLong(8)
                                val pFilesz = pWrap.getLong(32).coerceIn(1L, 256L).toInt()
                                val interpBytes = ByteArray(pFilesz)
                                raf.seek(pOffset)
                                raf.readFully(interpBytes)
                                interpreter = String(interpBytes, Charsets.UTF_8).trimEnd('\u0000', '\n')
                                break
                            }
                        }
                    }
                } else if (eiClass == 1) { // ELF32
                    val ePhoff = buf.getInt(28).toLong() and 0xFFFFFFFFL
                    val ePhentsize = buf.getShort(42).toInt() and 0xFFFF
                    val ePhnum = (buf.getShort(44).toInt() and 0xFFFF).coerceAtMost(64)
                    if (ePhoff > 0 && ePhentsize >= 32 && ePhoff + ePhentsize * ePhnum <= raf.length()) {
                        val phBuf = ByteArray(ePhentsize)
                        for (i in 0 until ePhnum) {
                            raf.seek(ePhoff + i.toLong() * ePhentsize)
                            raf.readFully(phBuf)
                            val pWrap = ByteBuffer.wrap(phBuf).order(byteOrder)
                            val pType = pWrap.getInt(0)
                            if (pType == PT_INTERP) {
                                val pOffset = pWrap.getInt(4).toLong() and 0xFFFFFFFFL
                                val pFilesz = (pWrap.getInt(16).toLong() and 0xFFFFFFFFL).coerceIn(1L, 256L).toInt()
                                val interpBytes = ByteArray(pFilesz)
                                raf.seek(pOffset)
                                raf.readFully(interpBytes)
                                interpreter = String(interpBytes, Charsets.UTF_8).trimEnd('\u0000', '\n')
                                break
                            }
                        }
                    }
                }

                val libc = when {
                    interpreter == null -> ElfLibcType.STATIC_OR_UNKNOWN
                    interpreter.contains("/system/bin/linker") -> ElfLibcType.BIONIC
                    interpreter.contains("ld-linux") -> ElfLibcType.GLIBC
                    interpreter.contains("ld-musl") -> ElfLibcType.MUSL
                    else -> ElfLibcType.STATIC_OR_UNKNOWN
                }

                val abiMatches = when (devicePrimaryAbi) {
                    "arm64-v8a" -> arch == "aarch64" || arch == "armeabi-v7a"
                    "armeabi-v7a" -> arch == "armeabi-v7a"
                    "x86_64" -> arch == "x86_64" || arch == "x86"
                    else -> true
                }
                val nativeRunnable = abiMatches && (libc == ElfLibcType.BIONIC || libc == ElfLibcType.STATIC_OR_UNKNOWN)
                val summary = when {
                    !abiMatches -> "ABI mismatch: binary is $arch on $devicePrimaryAbi device."
                    libc == ElfLibcType.GLIBC ->
                        "Binary links GNU glibc ($interpreter); cannot run directly on stock Android Bionic without proot sysroot."
                    libc == ElfLibcType.MUSL ->
                        "Binary links musl ($interpreter); requires proot or static linking on stock Android."
                    libc == ElfLibcType.BIONIC ->
                        "Verified Android Bionic $arch executable ($interpreter)."
                    else -> "Static/unknown ELF ($arch, interp=${interpreter ?: "none"})."
                }

                ElfInspectionResult(
                    isElf = true,
                    architecture = arch,
                    bitness = if (eiClass == 2) 64 else 32,
                    interpreter = interpreter,
                    libcType = libc,
                    canRunNativelyOnAndroid = nativeRunnable,
                    summary = summary
                )
            }
        }.getOrElse { err ->
            ElfInspectionResult(
                isElf = false,
                architecture = "unknown",
                bitness = 0,
                interpreter = null,
                libcType = ElfLibcType.NOT_ELF,
                canRunNativelyOnAndroid = false,
                summary = "Failed to inspect ELF header: ${err.message}"
            )
        }
    }
}
