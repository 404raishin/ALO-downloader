package com.alo.downloader.di

import android.content.Context
import com.alo.downloader.platform.AndroidStrings
import com.alo.downloader.platform.AppDirs
import com.alo.downloader.platform.AppStrings
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object PlatformModule {
    @Provides
    @Singleton
    fun appStrings(@ApplicationContext context: Context): AppStrings = AndroidStrings(context)

    @Provides
    @Singleton
    fun appDirs(@ApplicationContext context: Context) = AppDirs(context.filesDir, context.cacheDir)
}
