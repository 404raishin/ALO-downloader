package com.alo.downloader.platform

import com.alo.downloader.RNames
import com.alo.downloader.host.windows.displayLanguage
import com.alo.downloader.ui.settings.AppLanguage
import java.util.Locale
import java.util.Properties
import javax.inject.Inject
import javax.inject.Singleton

/** The phone's strings.xml texts. Reading [AppLanguage] makes screens redraw when it changes. */
@Singleton
class DesktopStrings @Inject constructor() : AppStrings {
    private val english = load("en")
    private val chinese = load("zh")

    val locale: Locale get() = AppLanguage.tag.takeIf { it.isNotEmpty() }?.let(Locale::forLanguageTag) ?: displayLanguage()

    private val isChinese get() = locale.language == "zh"

    override fun get(id: Int, vararg args: Any): String = text("string.${RNames.strings.getValue(id)}", args)

    override fun plural(id: Int, count: Int, vararg args: Any): String {
        val name = "plurals.${RNames.plurals.getValue(id)}"
        return text(if (count == 1 && !isChinese) "$name.one" else "$name.other", args)
    }

    private fun text(key: String, args: Array<out Any>): String {
        val text = (if (isChinese) chinese.getProperty(key) else null) ?: english.getProperty(key) ?: error("no text $key")
        return if (args.isEmpty()) text else String.format(locale, text, *args)
    }

    private fun load(language: String) = Properties().apply {
        checkNotNull(DesktopStrings::class.java.getResourceAsStream("/alo/strings/$language.properties")) { "no texts for $language" }
            .reader().use(::load)
    }
}
