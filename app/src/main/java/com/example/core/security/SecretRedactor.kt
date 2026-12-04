package com.example.core.security

/**
 * Redacts signing credentials, API keys, and tokens before storing logs or sending diagnostics.
 */
object SecretRedactor {
    private val patterns = listOf(
        Regex("(?i)(storePassword|keyPassword|storepass|keypass|password|api_key|apikey|token|secret)\\s*[:=]\\s*['\"]?[^\\s'\"]+['\"]?"),
        Regex("(?i)-P(?:android\\.injected\\.signing\\.(?:store|key)\\.password)=[^\\s]+"),
        Regex("AIza[0-9A-Za-z\\-_]{35}"),
        Regex("ghp_[0-9A-Za-z]{36}"),
        Regex("Bearer\\s+[A-Za-z0-9\\-._~+/]+=*")
    )

    fun redact(input: String): String {
        var result = input
        patterns.forEach { regex ->
            result = regex.replace(result) { match ->
                val raw = match.value
                val eqIndex = raw.indexOfAny(charArrayOf('=', ':'))
                if (eqIndex > 0) {
                    raw.substring(0, eqIndex + 1) + "[REDACTED]"
                } else {
                    "[REDACTED]"
                }
            }
        }
        return result
    }
}
