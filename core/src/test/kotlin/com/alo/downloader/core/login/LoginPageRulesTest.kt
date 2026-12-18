package com.alo.downloader.core.login

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LoginPageRulesTest {
    @Test
    fun statusCodes() {
        assertEquals(LoginProblem.RATE_LIMITED, LoginPageRules.problemForStatus(429))
        assertEquals(LoginProblem.BLOCKED, LoginPageRules.problemForStatus(403))
        assertEquals(LoginProblem.SERVER_ERROR, LoginPageRules.problemForStatus(502))
        assertEquals(LoginProblem.HTTP_ERROR, LoginPageRules.problemForStatus(404))
        assertNull(LoginPageRules.problemForStatus(200))
        assertNull(LoginPageRules.problemForStatus(302))
    }

    @Test
    fun blankPages() {
        assertTrue(LoginPageRules.looksBlank(0, 0))
        assertFalse(LoginPageRules.looksBlank(0, 2))
        assertFalse(LoginPageRules.looksBlank(140, 0))
    }

    @Test
    fun intentFallback() {
        val uri = "intent://www.instagram.com/accounts/login/#Intent;package=com.instagram.android;scheme=https;" +
            "S.browser_fallback_url=https%3A%2F%2Fwww.instagram.com%2Faccounts%2Flogin%2F%3Fsource%3Dapp;end"
        assertEquals("https://www.instagram.com/accounts/login/?source=app", LoginPageRules.intentFallbackUrl(uri))
        assertNull(LoginPageRules.intentFallbackUrl("intent://x#Intent;package=a.b;end"))
        assertNull(LoginPageRules.intentFallbackUrl("intent://x#Intent;S.browser_fallback_url=javascript%3Aalert(1);end"))
        assertNull(LoginPageRules.intentFallbackUrl("https://example.com"))
    }

    @Test
    fun googleSignInFromOtherSites() {
        val x = listOf("x.com", "twitter.com")
        assertTrue(LoginPageRules.isGoogleSignInFromOtherSite("https://accounts.google.com/o/oauth2/v2/auth?client_id=1", x))
        assertTrue(LoginPageRules.isGoogleSignInFromOtherSite("https://accounts.google.com/gsi/select?client_id=1", x))
        assertFalse(LoginPageRules.isGoogleSignInFromOtherSite("https://x.com/i/flow/login", x))
        assertFalse(LoginPageRules.isGoogleSignInFromOtherSite("https://accounts.google.com.evil.example/", x))
        // YouTube logs in through Google's own page.
        assertFalse(LoginPageRules.isGoogleSignInFromOtherSite("https://accounts.google.com/ServiceLogin", listOf("youtube.com", "youtu.be")))
    }
}
