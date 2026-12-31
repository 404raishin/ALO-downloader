package android.util

import com.alo.downloader.host.AppLog

/** Lets shared code log as on the phone; everything ends in [AppLog]. */
object Log {
    fun v(tag: String, message: String, error: Throwable? = null): Int = write('V', tag, message, error)
    fun d(tag: String, message: String, error: Throwable? = null): Int = write('D', tag, message, error)
    fun i(tag: String, message: String, error: Throwable? = null): Int = write('I', tag, message, error)
    fun w(tag: String, message: String, error: Throwable? = null): Int = write('W', tag, message, error)
    fun e(tag: String, message: String, error: Throwable? = null): Int = write('E', tag, message, error)

    fun getStackTraceString(error: Throwable): String = error.stackTraceToString()

    private fun write(level: Char, tag: String, message: String, error: Throwable?): Int {
        AppLog.write(level, tag, message, error)
        return 0
    }
}
