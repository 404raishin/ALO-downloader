package com.alo.downloader

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alo.downloader.di.AppEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Lists a public Threads profile and opens its newest posts, without a login. */
@RunWith(AndroidJUnit4::class)
class LiveThreadsProfileTest {
    @Test
    fun profileAndItsPosts() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveSites") == "true")
        val browser = EntryPointAccessors.fromApplication(Fixtures.context, AppEntryPoint::class.java).instagramBrowser()
        val feed = browser.feed("https://www.threads.com/@zuck")
        val start = System.currentTimeMillis()
        val end = feed.load(12) {}
        val posts = feed.profile.posts
        feed.close()
        Log.i(TAG, "##### Threads profile | ${posts.size} posts in ${System.currentTimeMillis() - start} ms, $end")
        assertTrue("$end", posts.isNotEmpty())
        for (post in posts.take(3)) {
            val from = System.currentTimeMillis()
            val result = browser.open("https://www.threads.com/@zuck/post/${post.code}")
            Log.i(TAG, "##### Threads post ${post.code} | ${System.currentTimeMillis() - from} ms: ${result.toString().take(160)}")
        }
    }

    private companion object {
        const val TAG = "ALO-LIVE"
    }
}
