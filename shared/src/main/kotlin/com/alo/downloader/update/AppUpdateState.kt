package com.alo.downloader.update

import com.alo.downloader.core.update.AppRelease
import java.io.File

enum class AppUpdateProblem { NETWORK, DAMAGED, OTHER_KEY, STORAGE }

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data object UpToDate : AppUpdateState
    data object CheckFailed : AppUpdateState

    /** [problem]: why the last download of it failed. */
    data class Available(val release: AppRelease, val problem: AppUpdateProblem? = null) : AppUpdateState

    /** [percent] is null while it waits for the network or the server. */
    data class Downloading(val release: AppRelease, val percent: Int?) : AppUpdateState
    data class Ready(val release: AppRelease, val file: File) : AppUpdateState
}
