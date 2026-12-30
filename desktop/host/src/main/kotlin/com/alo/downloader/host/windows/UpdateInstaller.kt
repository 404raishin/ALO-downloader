package com.alo.downloader.host.windows

import java.io.File

object UpdateInstaller {
    /**
     * Installs [msi] once this ALO has ended, then opens [app] again, also when the user stopped
     * the installer. The caller has to end ALO.
     */
    fun start(msi: File, app: File) {
        // cmd reads until ALO's end of the pipe is gone, so nothing it has open is replaced under it.
        val line = "set /p wait=& start \"\" /wait msiexec /i \"$msi\" /passive /norestart & start \"\" \"$app\""
        // From the environment, because Java would quote the quotes.
        ProcessBuilder("cmd.exe", "/d", "/c", "%ALO_INSTALL%")
            .apply { environment()["ALO_INSTALL"] = line }
            .directory(msi.parentFile)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    }
}
