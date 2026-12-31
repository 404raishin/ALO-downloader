package com.alo.downloader.di

import com.alo.downloader.platform.AppDirs
import com.alo.downloader.update.AppPackages
import com.alo.downloader.update.WindowsPackages
import dagger.Module
import dagger.Provides
import java.io.File
import javax.inject.Singleton

@Module
object UpdateModule {
    @Provides
    @Singleton
    fun packages(dirs: AppDirs) = WindowsPackages(File(dirs.data, "updates"))

    @Provides fun appPackages(packages: WindowsPackages): AppPackages = packages
}
