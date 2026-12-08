package com.example.toolchain

import com.example.core.database.ToolchainEntity
import com.example.core.domain.ToolchainManifestItem
import com.example.core.security.ZipSecurity
import java.io.File

data class AgpCompatibilityConstraint(
    val minGradle: String,
    val recommendedGradle: String,
    val minJdkMajor: Int,
    val maxJdkMajor: Int
)

/**
 * Exact compatibility matrix and catalog resolver for AGP <-> Gradle <-> JDK (F-03)
 * plus fail-closed manifest integrity verification.
 */
object ToolchainCompatibilityResolver {

    fun resolveForAgp(agpVersion: String?): AgpCompatibilityConstraint? {
        if (agpVersion.isNullOrBlank()) return null
        val parts = agpVersion.trim().split(".")
        val major = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return when {
            major >= 9 && minor >= 1 -> AgpCompatibilityConstraint("9.3.1", "9.3.1", 17, 25)
            major >= 9 -> AgpCompatibilityConstraint("9.0.0", "9.3.1", 17, 25)
            major == 8 && minor >= 10 -> AgpCompatibilityConstraint("8.13", "8.13", 17, 21)
            major == 8 && minor >= 9 -> AgpCompatibilityConstraint("8.11.1", "8.13", 17, 21)
            major == 8 && minor >= 7 -> AgpCompatibilityConstraint("8.9", "8.11.1", 17, 21)
            major == 8 && minor >= 5 -> AgpCompatibilityConstraint("8.7", "8.9", 17, 21)
            major == 8 && minor >= 2 -> AgpCompatibilityConstraint("8.2", "8.7", 17, 21)
            major == 8 -> AgpCompatibilityConstraint("8.0", "8.7", 17, 17)
            major == 7 && minor >= 4 -> AgpCompatibilityConstraint("7.5", "7.6.4", 11, 17)
            major == 7 -> AgpCompatibilityConstraint("7.0", "7.6.4", 11, 17)
            else -> AgpCompatibilityConstraint("6.7", "7.0", 8, 11)
        }
    }

    fun compareSemVer(a: String, b: String): Int {
        val ap = a.substringBefore("-").substringBefore("+").split(".").mapNotNull { it.toIntOrNull() }
        val bp = b.substringBefore("-").substringBefore("+").split(".").mapNotNull { it.toIntOrNull() }
        val len = maxOf(ap.size, bp.size)
        for (i in 0 until len) {
            val av = ap.getOrElse(i) { 0 }
            val bv = bp.getOrElse(i) { 0 }
            if (av != bv) return av.compareTo(bv)
        }
        return 0
    }

    fun findExactOrCompatibleGradle(
        installed: List<ToolchainEntity>,
        requiredVersion: String?
    ): ToolchainEntity? {
        val activeGradles = installed.filter {
            it.componentType == "GRADLE" &&
                it.installationStatus == "INSTALLED" &&
                File(it.installationPath).exists()
        }
        if (requiredVersion.isNullOrBlank() || requiredVersion == "Unknown") {
            return activeGradles.maxWithOrNull { a, b -> compareSemVer(a.componentVersion, b.componentVersion) }
        }
        // 1. Exact version match
        activeGradles.firstOrNull { it.componentVersion == requiredVersion }?.let { return it }
        // 2. Same major.minor with equal or higher patch
        val reqParts = requiredVersion.split(".")
        val reqMajor = reqParts.getOrNull(0)?.toIntOrNull()
        val reqMinor = reqParts.getOrNull(1)?.toIntOrNull()
        return activeGradles.filter { tc ->
            val p = tc.componentVersion.split(".")
            val maj = p.getOrNull(0)?.toIntOrNull()
            val min = p.getOrNull(1)?.toIntOrNull()
            maj == reqMajor && (min == reqMinor || (maj != null && maj >= 8 && min != null && reqMinor != null && min >= reqMinor)) &&
                compareSemVer(tc.componentVersion, requiredVersion) >= 0
        }.minWithOrNull { a, b -> compareSemVer(a.componentVersion, b.componentVersion) }
    }

    fun findCompatibleJdk(
        installed: List<ToolchainEntity>,
        requiredMajor: Int,
        maxMajor: Int = 25
    ): ToolchainEntity? {
        val activeJdks = installed.filter {
            it.componentType == "JDK" &&
                it.installationStatus == "INSTALLED" &&
                File(it.installationPath).exists()
        }
        val candidates = activeJdks.filter { tc ->
            val major = tc.componentVersion.substringBefore(".").substringBefore("+").toIntOrNull() ?: return@filter false
            major in requiredMajor..maxMajor
        }
        return candidates.minByOrNull { tc ->
            val major = tc.componentVersion.substringBefore(".").substringBefore("+").toIntOrNull() ?: 99
            if (major == requiredMajor) 0 else major
        }
    }

    fun resolveGradleManifestEntry(
        requestedVersion: String?,
        agpVersion: String?,
        catalog: List<ToolchainManifestItem>
    ): ToolchainManifestItem? {
        val gradleItems = catalog.filter { it.componentType == "GRADLE" }
        val agpMin = resolveForAgp(agpVersion)?.minGradle
        val effectiveMin = listOfNotNull(requestedVersion?.takeIf { it != "Unknown" }, agpMin)
            .maxWithOrNull { a, b -> compareSemVer(a, b) }

        if (effectiveMin == null) {
            return gradleItems.firstOrNull { it.version == "8.11.1" } ?: gradleItems.firstOrNull()
        }
        // Exact match first if compatible with AGP
        gradleItems.firstOrNull {
            it.version == effectiveMin && (agpMin == null || compareSemVer(it.version, agpMin) >= 0)
        }?.let { return it }

        // Next smallest Gradle in catalog >= effectiveMin
        gradleItems.filter { compareSemVer(it.version, effectiveMin) >= 0 }
            .minWithOrNull { a, b -> compareSemVer(a.version, b.version) }
            ?.let { return it }

        // Dynamic verified Gradle distribution entry for an exact wrapper version (uses official .sha256 endpoint)
        val cleanVer = effectiveMin.trim()
        if (Regex("""^\d+\.\d+(?:\.\d+)?$""").matches(cleanVer)) {
            return createVerifiedGradleItem(cleanVer)
        }
        return gradleItems.maxWithOrNull { a, b -> compareSemVer(a.version, b.version) }
    }

    fun createVerifiedGradleItem(version: String): ToolchainManifestItem {
        val url = "https://services.gradle.org/distributions/gradle-$version-bin.zip"
        val shaUrl = "$url.sha256"
        return sealManifestItem(
            ToolchainManifestItem(
                id = "gradle-$version",
                componentName = "Gradle Distribution",
                version = version,
                componentType = "GRADLE",
                architecture = "noarch (JVM)",
                downloadUrl = url,
                expectedSha256 = shaUrl,
                estimatedSizeBytes = 138_000_000L,
                requiredStorageMb = 290,
                license = "Apache-2.0",
                compatibilityNotes = "Exact wrapper distribution Gradle $version (SHA-256 verified from services.gradle.org).",
                isBionicCompatibleOnStockAndroid = true
            )
        )
    }

    fun sealManifestItem(item: ToolchainManifestItem): ToolchainManifestItem {
        val seal = computeCanonicalSeal(item)
        return item.copy(manifestSealSha256 = seal)
    }

    fun verifyManifestSeal(item: ToolchainManifestItem): Boolean {
        if (!item.downloadUrl.startsWith("https://")) return false
        if (item.manifestSealSha256.isBlank()) return false
        return item.manifestSealSha256 == computeCanonicalSeal(item)
    }

    private fun computeCanonicalSeal(item: ToolchainManifestItem): String {
        val canonical = "${item.id}|${item.componentType}|${item.version}|${item.downloadUrl}|${item.expectedSha256}"
        return ZipSecurity.sha256String(canonical)
    }
}
