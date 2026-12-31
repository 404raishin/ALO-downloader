package androidx.hilt.navigation.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.reflect.KClass

/** Makes the view models of the shared screens; the app fills it from its Dagger component. */
val LocalViewModels = staticCompositionLocalOf<Map<KClass<out ViewModel>, () -> ViewModel>> { error("no view models") }

@Composable
inline fun <reified VM : ViewModel> hiltViewModel(): VM {
    val makers = LocalViewModels.current
    return viewModel { makers.getValue(VM::class)() as VM }
}
