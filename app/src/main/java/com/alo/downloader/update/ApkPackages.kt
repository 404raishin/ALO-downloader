package com.alo.downloader.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.alo.downloader.core.update.AppRelease
import com.alo.downloader.core.update.AppReleases
import com.alo.downloader.core.update.Versions
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject

/** Where updates come from and what runs now; the tests use their own. */
data class AppUpdateConfig(val feedUrl: String, val installed: String, val abi: String)

class ApkPackages @Inject constructor(
    @ApplicationContext private val context: Context,
    private val config: AppUpdateConfig,
) : AppPackages {
    override val feedUrl: String get() = config.feedUrl
    override val folder: File = File(context.filesDir, "updates")

    override fun newest(releases: String): AppRelease? = AppReleases.newest(releases, config.installed, config.abi)

    override fun release(file: File): AppRelease? =
        Regex("ALO-v(.+)-${Regex.escape(config.abi)}-release\\.apk").matchEntire(file.name)?.groupValues?.get(1)
            ?.takeIf { Versions.isNewer(it, config.installed) }
            ?.let { AppRelease(it, file.name, "", "", file.length()) }

    /**
     * Android refuses a wrong APK too, but only after its install dialog and without a reason.
     * A signature that cannot be read is left for Android to judge.
     */
    override fun refusal(file: File): AppUpdateProblem? {
        val packages = context.packageManager
        @Suppress("DEPRECATION")
        val flags = PackageManager.GET_SIGNATURES or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0)
        val found = packages.getPackageArchiveInfo(file.path, flags) ?: return AppUpdateProblem.DAMAGED
        val own = packages.getPackageInfo(context.packageName, flags)
        if (found.packageName != own.packageName) return AppUpdateProblem.DAMAGED
        val theirs = signers(found)
        if (theirs.isNotEmpty() && theirs != signers(own)) return AppUpdateProblem.OTHER_KEY
        if (PackageInfoCompat.getLongVersionCode(found) <= PackageInfoCompat.getLongVersionCode(own)) return AppUpdateProblem.DAMAGED
        return null
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<Signature> {
        val current = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.apkContentsSigners else null
        return (current ?: info.signatures).orEmpty().filterNotNull().toSet()
    }

    /** Opens Android's installer, which asks for the "install unknown apps" permission itself. */
    fun installIntent(file: File): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(FileProvider.getUriForFile(context, context.packageName + ".files", file), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
}
