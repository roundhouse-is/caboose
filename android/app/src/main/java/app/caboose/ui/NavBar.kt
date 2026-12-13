package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class Dest(val route: String, val label: String, val icon: ImageVector) {
    Chat("chat", "Chat", Ic.Chat), Library("library", "Library", Ic.Library), Live("live", "Live", Ic.Mic),
    Timetable("timetable", "Timetable", Ic.Clock), Tools("tools", "Tools", Ic.Tool),
}

@Composable
fun NavBar(current: String, live: Boolean = true, onGo: (Dest) -> Unit) = CappedFont {
    Column(Modifier.fillMaxWidth().background(C.bg)) {
        Rule(thick = true)
        Row(Modifier.fillMaxWidth().navigationBarsPadding().heightIn(min = 72.dp).height(IntrinsicSize.Min)) {
            Dest.entries.filter { live || it != Dest.Live }.forEach { d ->
                val on = d.route == current
                if (d == Dest.Live) {
                    Column(Modifier.weight(1f).fillMaxHeight().semantics { role = Role.Tab; selected = on }.clickable { onGo(d) }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Arch(Modifier.offset(y = (-18).dp).size(48.dp, 54.dp).border(4.dp, C.bg, ArchShape), color = C.accent) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Image(rememberVectorPainter(d.icon), null, colorFilter = ColorFilter.tint(C.onAccent), modifier = Modifier.size(24.dp))
                            }
                        }
                        Text("LIVE", style = T.label.copy(letterSpacing = 1.sp), color = C.accentText, maxLines = 1, softWrap = false, modifier = Modifier.offset(y = (-16).dp))
                    }
                } else {
                    Column(Modifier.weight(1f).fillMaxHeight().semantics { role = Role.Tab; selected = on }.clickable { onGo(d) },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Box(Modifier.width(36.dp).height(4.dp).offset(y = (-14).dp).background(if (on) C.accent else androidx.compose.ui.graphics.Color.Transparent))
                        Image(rememberVectorPainter(d.icon), null, colorFilter = ColorFilter.tint(if (on) C.text else C.text3), modifier = Modifier.size(24.dp).offset(y = (-6).dp))
                        Text(d.label.uppercase(), style = T.label.copy(letterSpacing = 1.sp), color = if (on) C.text else C.text3, maxLines = 1, softWrap = false, modifier = Modifier.offset(y = (-4).dp))
                    }
                }
            }
        }
    }
}
