package com.alo.downloader.engine.python

import android.content.Context
import android.system.Os
import android.util.Log
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform

/**
 * The app's one embedded Python interpreter (Chaquopy), shared by yt-dlp and gallery-dl.
 * Starting it twice throws, so every engine goes through [module].
 */
object EmbeddedPython {
    private const val TAG = "EmbeddedPython"

    @Synchronized
    fun start(context: Context): Python {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context.applicationContext))
            isolateEnvironment()
        }
        return Python.getInstance()
    }

    /** Imports one of the bridge modules in app/src/main/python. */
    fun module(context: Context, name: String): PyObject = start(context).getModule(name)

    /**
     * Chaquopy exports PYTHONPATH & co. into the process environment. The programs the
     * engines start (ffmpeg, aria2c, QuickJS) do not need them, and a Python started as a
     * child process would load Chaquopy's bytecode ("bad magic number in 'encodings'").
     * The embedded interpreter has already read them at start-up, so they can be removed.
     */
    private fun isolateEnvironment() {
        System.getenv().keys.filter { it.startsWith("PYTHON") }.forEach { key ->
            runCatching { Os.unsetenv(key) }.onFailure { Log.w(TAG, "unsetenv $key failed", it) }
        }
    }
}
