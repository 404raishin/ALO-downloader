package com.alo.downloader.update

import com.alo.downloader.core.update.AppRelease
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Placeholder: finds no new version yet. */
@Singleton
class AppUpdater @Inject constructor() {
    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    /** Version whose card on the home screen the user closed. */
    val dismissed = MutableStateFlow<String?>(null)

    suspend fun checkIfDue() = Unit

    suspend fun check(): AppUpdateState {
        _state.value = AppUpdateState.CheckFailed
        return _state.value
    }

    fun waiting(release: AppRelease) {
        _state.value = AppUpdateState.Downloading(release, null)
    }

    fun stopped(release: AppRelease, problem: AppUpdateProblem? = null) {
        _state.value = AppUpdateState.Available(release, problem)
    }
}
