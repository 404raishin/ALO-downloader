package com.alo.downloader.di

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import com.alo.downloader.BuildConfig
import com.alo.downloader.data.cookie.LoginBrowser
import com.alo.downloader.data.cookie.WebViewLoginBrowser
import com.alo.downloader.data.db.AloDatabase
import com.alo.downloader.data.db.FileDao
import com.alo.downloader.data.db.TaskDao
import com.alo.downloader.data.db.TemplateDao
import com.alo.downloader.data.settings.settingsStore
import com.alo.downloader.platform.AndroidAppStrings
import com.alo.downloader.platform.AppDirs
import com.alo.downloader.platform.AppStrings
import com.alo.downloader.update.ApkPackages
import com.alo.downloader.update.AppPackages
import com.alo.downloader.update.AppUpdateConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): AloDatabase =
        Room.databaseBuilder(context, AloDatabase::class.java, "alo.db")
            .addMigrations(AloDatabase.MIGRATION_1_2)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()

    @Provides fun taskDao(db: AloDatabase): TaskDao = db.taskDao()

    @Provides fun fileDao(db: AloDatabase): FileDao = db.fileDao()

    @Provides fun templateDao(db: AloDatabase): TemplateDao = db.templateDao()

    @Provides
    @Singleton
    fun settings(@ApplicationContext context: Context): DataStore<Preferences> = context.settingsStore

    @Provides
    @Singleton
    fun dirs(@ApplicationContext context: Context) = AppDirs(data = context.filesDir, cache = context.cacheDir)

    @Provides fun strings(@ApplicationContext context: Context): AppStrings = AndroidAppStrings(context)

    @Provides fun loginBrowser(browser: WebViewLoginBrowser): LoginBrowser = browser

    @Provides
    @Singleton
    fun okHttp(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Provides fun appPackages(packages: ApkPackages): AppPackages = packages

    @Provides
    fun appUpdateConfig() = AppUpdateConfig(
        feedUrl = BuildConfig.UPDATE_FEED,
        installed = BuildConfig.VERSION_NAME,
        abi = Build.SUPPORTED_64_BIT_ABIS.firstOrNull() ?: Build.SUPPORTED_ABIS.first(),
    )
}
