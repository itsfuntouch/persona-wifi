package com.example

import com.example.service.UrlExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlExtractorTest {

    @Test
    fun extractBaseDomain_standardHttpsUrl() {
        val domain = UrlExtractor.extractBaseDomain("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertEquals("youtube.com", domain)
    }

    @Test
    fun extractBaseDomain_subdomainUrl() {
        val domain = UrlExtractor.extractBaseDomain("https://en.wikipedia.org/wiki/Android")
        assertEquals("en.wikipedia.org", domain)
    }

    @Test
    fun extractBaseDomain_noSchemeUrl() {
        val domain = UrlExtractor.extractBaseDomain("github.com/android/architecture-samples")
        assertEquals("github.com", domain)
    }

    @Test
    fun extractBaseDomain_withPort() {
        val domain = UrlExtractor.extractBaseDomain("http://example.com:8080/api/v1")
        assertEquals("example.com", domain)
    }

    @Test
    fun extractBaseDomain_internalSchemes() {
        val domain = UrlExtractor.extractBaseDomain("chrome://settings")
        assertEquals("chrome", domain)
    }

    @Test
    fun isValidWebUrl_validUrls() {
        assertTrue(UrlExtractor.isValidWebUrl("https://google.com"))
        assertTrue(UrlExtractor.isValidWebUrl("github.com"))
        assertTrue(UrlExtractor.isValidWebUrl("developer.android.com/reference"))
    }

    @Test
    fun isValidWebUrl_invalidUrls() {
        assertFalse(UrlExtractor.isValidWebUrl("chrome://newtab"))
        assertFalse(UrlExtractor.isValidWebUrl("hello world search"))
        assertFalse(UrlExtractor.isValidWebUrl(""))
    }

    @Test
    fun normalizeUrl_stripsFragmentAndTrailingSlash() {
        val base = UrlExtractor.normalizeUrl("https://en.wikipedia.org/wiki/Android")
        val withAnchor = UrlExtractor.normalizeUrl("https://en.wikipedia.org/wiki/Android#History")
        val withAnotherAnchor = UrlExtractor.normalizeUrl("https://en.wikipedia.org/wiki/Android#Features")
        val withTrailingSlash = UrlExtractor.normalizeUrl("https://en.wikipedia.org/wiki/Android/")

        assertEquals(base, withAnchor)
        assertEquals(base, withAnotherAnchor)
        assertEquals(base, withTrailingSlash)
    }

    @Test
    fun normalizeUrl_caseInsensitive() {
        val lower = UrlExtractor.normalizeUrl("https://github.com/kotlin")
        val upper = UrlExtractor.normalizeUrl("https://GitHub.com/Kotlin")
        assertEquals(lower, upper)
    }
}

