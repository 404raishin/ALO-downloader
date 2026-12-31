package com.alo.downloader.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

/**
 * Segoe UI's letters with simplified Chinese characters, in every Windows 10 and 11. With Segoe UI
 * alone an English Windows takes each character it can from a Japanese font and the rest from here.
 */
@OptIn(ExperimentalTextApi::class)
private val YAHEI = FontFamily("Microsoft YaHei UI")

@Composable
fun WindowsFont(content: @Composable () -> Unit) {
    val phone = MaterialTheme.typography
    MaterialTheme(typography = remember(phone) { phone.inFont(YAHEI) }, content = content)
}

private fun Typography.inFont(font: FontFamily): Typography {
    fun TextStyle.inFont() = copy(fontFamily = font)
    return Typography(
        displayLarge.inFont(), displayMedium.inFont(), displaySmall.inFont(), headlineLarge.inFont(), headlineMedium.inFont(),
        headlineSmall.inFont(), titleLarge.inFont(), titleMedium.inFont(), titleSmall.inFont(), bodyLarge.inFont(), bodyMedium.inFont(),
        bodySmall.inFont(), labelLarge.inFont(), labelMedium.inFont(), labelSmall.inFont(),
    )
}
