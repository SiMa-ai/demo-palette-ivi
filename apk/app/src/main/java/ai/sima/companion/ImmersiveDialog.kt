package ai.sima.companion

import android.view.ViewTreeObserver
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.*

/** Dialogs have their own Window, so the activity's immersive flags do not cover them. */
@Composable
internal fun ImmersiveDialogChrome() {
    val view = LocalView.current
    DisposableEffect(view) {
        fun window(): android.view.Window? {
            var parent = view.parent
            while (parent != null) {
                if (parent is DialogWindowProvider) return parent.window
                parent = parent.parent
            }
            return null
        }
        fun hide() {
            window()?.let { w ->
                WindowCompat.setDecorFitsSystemWindows(w, false)
                WindowCompat.getInsetsController(w, w.decorView).apply {
                    systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
        val initial = Runnable { hide() }
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { focused -> if (focused) hide() }
        view.viewTreeObserver.addOnWindowFocusChangeListener(focus)
        view.post(initial)
        onDispose {
            view.removeCallbacks(initial)
            if (view.viewTreeObserver.isAlive)
                view.viewTreeObserver.removeOnWindowFocusChangeListener(focus)
        }
    }
}
