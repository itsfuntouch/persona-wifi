package com.example.service

import java.net.URI

object UrlExtractor {

    private val INTERNAL_SCHEMES = listOf(
        "chrome://",
        "about:",
        "content://",
        "file://",
        "view-source:",
        "edge://"
    )

    /**
     * Extracts base domain from a raw URL or address bar string.
     * Examples:
     * - "https://www.youtube.com/watch?v=123" -> "youtube.com"
     * - "m.facebook.com" -> "facebook.com"
     * - "github.com/trending" -> "github.com"
     * - "news.bbc.co.uk/sport" -> "bbc.co.uk"
     */
    fun extractBaseDomain(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""

        for (scheme in INTERNAL_SCHEMES) {
            if (trimmed.startsWith(scheme, ignoreCase = true)) {
                return scheme.removeSuffix("//").removeSuffix(":")
            }
        }

        val urlWithScheme = if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            "https://$trimmed"
        } else {
            trimmed
        }

        return try {
            val uri = URI(urlWithScheme)
            val host = uri.host ?: return cleanHostFallback(trimmed)
            cleanHost(host)
        } catch (_: Exception) {
            cleanHostFallback(trimmed)
        }
    }

    private fun cleanHost(host: String): String {
        var clean = host.lowercase().trim()
        if (clean.startsWith("www.")) {
            clean = clean.substring(4)
        }
        // Remove port if present in host
        val colonIndex = clean.indexOf(':')
        if (colonIndex != -1) {
            clean = clean.substring(0, colonIndex)
        }
        return clean
    }

    private fun cleanHostFallback(raw: String): String {
        val withoutScheme = raw
            .removePrefix("https://")
            .removePrefix("http://")
        val slashIndex = withoutScheme.indexOf('/')
        val hostPart = if (slashIndex != -1) withoutScheme.substring(0, slashIndex) else withoutScheme
        val colonIndex = hostPart.indexOf(':')
        val hostWithoutPort = if (colonIndex != -1) hostPart.substring(0, colonIndex) else hostPart
        return cleanHost(hostWithoutPort)
    }

    fun isValidWebUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length < 3) return false
        if (trimmed.startsWith("chrome://") || trimmed.startsWith("about:") || trimmed.startsWith("edge://")) {
            return false
        }
        // Exclude common search queries that do not look like domains or web addresses
        if (trimmed.contains(" ") && !trimmed.startsWith("http")) {
            return false
        }
        return trimmed.contains(".") || trimmed.startsWith("http://") || trimmed.startsWith("https://")
    }

    /**
     * Normalizes a web URL to compare whether two URLs represent the same webpage.
     * Strips trailing slashes, fragments/anchors (#...), and lowercases the domain.
     * Prevents re-recording the same page while the user is scrolling or reading.
     */
    fun normalizeUrl(rawUrl: String?): String {
        if (rawUrl == null) return ""
        var cleaned = rawUrl.trim()
        if (cleaned.isEmpty()) return ""

        // Remove anchor/fragment (#...) which frequently changes during scroll
        val hashIndex = cleaned.indexOf('#')
        if (hashIndex != -1) {
            cleaned = cleaned.substring(0, hashIndex)
        }

        // Remove trailing slashes
        while (cleaned.endsWith("/") && cleaned.length > 1) {
            cleaned = cleaned.dropLast(1)
        }

        return cleaned.lowercase()
    }
}

