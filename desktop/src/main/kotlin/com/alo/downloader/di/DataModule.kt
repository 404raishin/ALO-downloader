package com.alo.downloader.di

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.alo.downloader.data.db.AloDatabase
import com.alo.downloader.data.db.FileDao
import com.alo.downloader.data.db.TaskDao
import com.alo.downloader.data.db.TemplateDao
import com.alo.downloader.host.windows.Folders
import com.alo.downloader.platform.AppDirs
import dagger.Module
import dagger.Provides
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

/** What the phone's AppModule gives the shared code; [AppDirs] comes from the component. */
@Module
object DataModule {
    @Provides
    @Singleton
    fun database(dirs: AppDirs): AloDatabase = AloDatabase.open(File(Folders.forNativeCode(dirs.data.apply { mkdirs() }), "alo.db"))

    @Provides fun taskDao(db: AloDatabase): TaskDao = db.taskDao()

    @Provides fun fileDao(db: AloDatabase): FileDao = db.fileDao()

    @Provides fun templateDao(db: AloDatabase): TemplateDao = db.templateDao()

    @Provides
    @Singleton
    fun settings(dirs: AppDirs): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { File(dirs.data, "settings.preferences_pb") }

    @Provides
    @Singleton
    fun okHttp(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
}
