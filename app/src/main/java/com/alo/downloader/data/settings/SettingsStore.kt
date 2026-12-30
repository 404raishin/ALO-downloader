package com.alo.downloader.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore

/** The one store of the settings file; a second one on the same file throws. */
val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")
