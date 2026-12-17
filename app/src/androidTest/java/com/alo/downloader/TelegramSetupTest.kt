package com.alo.downloader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alo.downloader.di.AppEntryPoint
import com.alo.downloader.telegram.TelegramAuth
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Saving Telegram API keys starts TDLib. The keys here are made up: TDLib accepts any
 * well-formed id/hash locally and only checks them with Telegram when a phone number is
 * sent, which this test never does. No account is touched.
 */
@RunWith(AndroidJUnit4::class)
class TelegramSetupTest {
    private val repository = EntryPointAccessors.fromApplication(Fixtures.context, AppEntryPoint::class.java).telegramRepository()

    private suspend fun awaitSettled(): TelegramAuth = withTimeout(60_000) {
        repository.auth.first { it !is TelegramAuth.Starting && it !is TelegramAuth.NotConfigured }
    }

    @Test
    fun savingApiKeysReachesPhoneStepWithoutCrashing() = runBlocking {
        try {
            repository.configure("12345", "0123456789abcdef0123456789abcdef")
            assertEquals(TelegramAuth.WaitPhone, awaitSettled())
            // Saving keys again (the user corrects a typo) restarts TDLib.
            repository.configure("12346", "fedcba9876543210fedcba9876543210")
            assertEquals(TelegramAuth.WaitPhone, awaitSettled())
            // A crash on a background thread would end the test process here.
            delay(5_000)
            assertEquals(TelegramAuth.WaitPhone, repository.auth.value)
        } finally {
            repository.reset()
        }
    }
}
