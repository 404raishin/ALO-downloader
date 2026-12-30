package androidx.compose.ui.res

import androidx.annotation.DrawableRes
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import com.alo.downloader.RNames
import com.alo.downloader.platform.LocalUiPlatform
import org.jetbrains.skia.Image
import androidx.compose.ui.graphics.toComposeImageBitmap

// Compose has these on Android only; the shared screens call them by these names.

@Composable
fun stringResource(@StringRes id: Int, vararg args: Any): String = LocalUiPlatform.current.get(id, *args)

@Composable
fun pluralStringResource(@PluralsRes id: Int, count: Int, vararg args: Any): String =
    LocalUiPlatform.current.plural(id, count, *args)

@Composable
fun painterResource(@DrawableRes id: Int): Painter = remember(id) {
    val path = "/alo/drawable/${RNames.drawables.getValue(id)}.png"
    val bytes = checkNotNull(RNames::class.java.getResourceAsStream(path)) { "no $path" }.use { it.readBytes() }
    BitmapPainter(Image.makeFromEncoded(bytes).toComposeImageBitmap())
}
