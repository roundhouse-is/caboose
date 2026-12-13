package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.caboose.place.LocationAccess
import app.caboose.place.Need

/** The row under Android access: what Android allows, and the one thing that would give more. Looked up again each time the screen comes back. */
@Composable
fun LocationAccessRow() {
    val ctx = LocalContext.current
    fun missing() = listOf(Need.Position, Need.Switch, Need.Precise).firstOrNull { !it.met(ctx) }
    var gap by remember { mutableStateOf(missing()) }
    LifecycleResumeEffect(Unit) { gap = missing(); onPauseOrDispose { } }
    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Lamp(when (gap) { null, Need.Precise -> C.green; Need.Switch -> C.amber; else -> C.text3 }, 10.dp)
        Column(Modifier.weight(1f)) {
            Text("Location", style = T.bold, color = C.text)
            Text(when (gap) {
                null -> "Allowed, to see where you are"
                Need.Precise -> "Allowed, approximate only"
                Need.Switch -> "Allowed, but Location is off in Android"
                else -> "Not allowed, so Caboose cannot see where you are"
            }, style = T.small, color = C.text3)
        }
        gap?.let { g -> TextAction(when (g) { Need.Precise -> "Use exact"; Need.Switch -> "Turn on"; else -> "Allow" }) { LocationAccess.show(ctx, g) } }
    }
}
