package com.alo.downloader.di

import androidx.lifecycle.ViewModel
import com.alo.downloader.data.cookie.CookieRepository
import com.alo.downloader.data.cookie.DesktopLoginBrowser
import com.alo.downloader.data.cookie.LoginBrowser
import com.alo.downloader.data.db.FileDao
import com.alo.downloader.data.db.TaskDao
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.engine.browser.BackgroundBrowser
import com.alo.downloader.engine.page.PageMediaScannerModule
import com.alo.downloader.engine.ytdlp.YtDlpRuntime
import com.alo.downloader.picker.MediaPickerViewModel
import com.alo.downloader.platform.AppDirs
import com.alo.downloader.platform.AppStrings
import com.alo.downloader.platform.DesktopStrings
import com.alo.downloader.platform.DesktopUiPlatform
import com.alo.downloader.telegram.TelegramRepository
import com.alo.downloader.ui.accounts.AccountsViewModel
import com.alo.downloader.ui.accounts.LoginWindowViewModel
import com.alo.downloader.ui.common.AppUpdateViewModel
import com.alo.downloader.ui.common.Pictures
import com.alo.downloader.ui.configure.ConfigureViewModel
import com.alo.downloader.ui.home.HomeViewModel
import com.alo.downloader.ui.library.LibraryViewModel
import com.alo.downloader.ui.settings.DiagnosticsViewModel
import com.alo.downloader.ui.settings.EnginesViewModel
import com.alo.downloader.ui.settings.SettingsViewModel
import com.alo.downloader.ui.telegram.TelegramViewModel
import com.alo.downloader.ui.templates.TemplatesViewModel
import com.alo.downloader.ui.viewer.ViewerViewModel
import com.alo.downloader.update.UpdateWork
import dagger.Binds
import dagger.BindsInstance
import dagger.Component
import dagger.Module
import dagger.multibindings.ClassKey
import dagger.multibindings.IntoMap
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.reflect.KClass

/** What Hilt puts together on the phone. */
@Singleton
@Component(modules = [DataModule::class, UpdateModule::class, PageMediaScannerModule::class, PlatformModule::class, ViewModelModule::class])
interface DesktopComponent {
    fun dirs(): AppDirs
    fun ui(): DesktopUiPlatform
    fun settings(): SettingsRepository
    fun taskDao(): TaskDao
    fun fileDao(): FileDao
    fun downloadManager(): DownloadManager
    fun cookies(): CookieRepository
    fun telegram(): TelegramRepository
    fun ytDlp(): YtDlpRuntime
    fun updates(): UpdateWork
    fun hiddenBrowser(): BackgroundBrowser
    fun loginWindow(): DesktopLoginBrowser
    fun pictures(): Pictures
    fun viewModels(): Map<Class<*>, @JvmSuppressWildcards Provider<ViewModel>>

    @Component.Factory
    interface Factory {
        fun create(@BindsInstance dirs: AppDirs): DesktopComponent
    }
}

/** The form `hiltViewModel()` looks them up in. */
fun DesktopComponent.viewModelMakers(): Map<KClass<out ViewModel>, () -> ViewModel> = viewModels().entries.associate { (type, maker) ->
    @Suppress("UNCHECKED_CAST")
    (type.kotlin as KClass<out ViewModel>) to { maker.get() }
}

@Module
interface PlatformModule {
    @Binds fun strings(strings: DesktopStrings): AppStrings
    @Binds fun loginBrowser(browser: DesktopLoginBrowser): LoginBrowser
}

/** Every class marked @HiltViewModel; a missing one fails `ViewModelsTest`. */
@Module
interface ViewModelModule {
    @Binds @IntoMap @ClassKey(HomeViewModel::class) fun home(it: HomeViewModel): ViewModel
    @Binds @IntoMap @ClassKey(LibraryViewModel::class) fun library(it: LibraryViewModel): ViewModel
    @Binds @IntoMap @ClassKey(ViewerViewModel::class) fun viewer(it: ViewerViewModel): ViewModel
    @Binds @IntoMap @ClassKey(ConfigureViewModel::class) fun configure(it: ConfigureViewModel): ViewModel
    @Binds @IntoMap @ClassKey(MediaPickerViewModel::class) fun picker(it: MediaPickerViewModel): ViewModel
    @Binds @IntoMap @ClassKey(SettingsViewModel::class) fun settings(it: SettingsViewModel): ViewModel
    @Binds @IntoMap @ClassKey(EnginesViewModel::class) fun engines(it: EnginesViewModel): ViewModel
    @Binds @IntoMap @ClassKey(DiagnosticsViewModel::class) fun diagnostics(it: DiagnosticsViewModel): ViewModel
    @Binds @IntoMap @ClassKey(AccountsViewModel::class) fun accounts(it: AccountsViewModel): ViewModel
    @Binds @IntoMap @ClassKey(LoginWindowViewModel::class) fun login(it: LoginWindowViewModel): ViewModel
    @Binds @IntoMap @ClassKey(TelegramViewModel::class) fun telegram(it: TelegramViewModel): ViewModel
    @Binds @IntoMap @ClassKey(TemplatesViewModel::class) fun templates(it: TemplatesViewModel): ViewModel
    @Binds @IntoMap @ClassKey(AppUpdateViewModel::class) fun appUpdate(it: AppUpdateViewModel): ViewModel
}
