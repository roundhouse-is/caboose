package app.caboose.ui

import android.graphics.Color as AndroidColor
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/**
 * A dialog that covers the whole screen, the status and navigation bars included. [ground] is the colour it paints, which says
 * whether the icons in the bars are dark or light. The content keeps itself out of the bars, with `safeDrawingPadding`.
 */
@Composable
fun FullScreenDialog(ground: Color, onDismiss: () -> Unit, content: @Composable () -> Unit) =
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val lightBars = ground.luminance() > 0.5f
        SideEffect {
            window ?: return@SideEffect
            // Android fits a dialog between the system bars, but its content is measured for the whole screen: the last row fell off the bottom.
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window.setDimAmount(0f)
            // A window that fills the screen gets black bars unless it says that it draws behind them.
            window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            @Suppress("DEPRECATION") run { window.statusBarColor = AndroidColor.TRANSPARENT; window.navigationBarColor = AndroidColor.TRANSPARENT }
            if (Build.VERSION.SDK_INT >= 30) window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            }
            WindowCompat.getInsetsController(window, window.decorView).apply { isAppearanceLightStatusBars = lightBars; isAppearanceLightNavigationBars = lightBars }
        }
        content()
    }
