package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The models behind each way, for the small print and screen readers only. Empty where it is not known. [from] says where a realtime voice came from, [gone] when the picked model disappeared. */
data class LiveWayNames(val anytime: String, val turns: String, val from: String = "", val gone: String = "") {
    fun of(w: LiveWay) = when (w) { LiveWay.Anytime -> anytime; LiveWay.Turns -> turns }
}

private fun LiveWayNames.told(w: LiveWay) = of(w).takeIf { it.isNotBlank() }?.let { if (it == LiveWays.CHOSEN) it else "Model: ${app.caboose.realtime.RtWire.shownName(it)}" }.orEmpty()

/** The way Live talks now. A tap opens the choice. On the dark of Live in every theme. */
@Composable
internal fun LiveWayChip(way: LiveWay, names: LiveWayNames, modifier: Modifier = Modifier, open: () -> Unit) {
    val model = names.of(way)
    Row(modifier.heightIn(min = 48.dp).clip(PillShape).border(2.dp, DarkC.edge, PillShape).focusRing(PillShape).clickable(onClick = open).padding(horizontal = 14.dp)
        .clearAndSetSemantics { role = Role.Button; contentDescription = "Voice: ${way.word}" + if (model.isBlank()) "" else ", model $model"; onClick("Choose how Live talks") { open(); true } },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(way.word, style = T.small, color = DarkC.text, maxLines = upTo(1), overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(DarkC.text2), modifier = Modifier.size(14.dp).rotate(90f))
    }
}

/** The two ways, each with one plain line, and the model in small print. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveWaySheet(way: LiveWay, names: LiveWayNames, dismiss: () -> Unit, onPickModel: (() -> Unit)? = null, pick: (LiveWay) -> Unit) =
    // Open in full, so the last line is never under the gesture bar; taller than the screen, it scrolls.
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Coal950, contentColor = DarkC.text) {
        CompositionLocalProvider(LocalC provides DarkC) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
                Display("How Live talks", 26, DarkC.text, Modifier.padding(bottom = 8.dp).semantics { heading() })
                Column(Modifier.selectableGroup()) {
                    LiveWay.entries.forEach { w ->
                        val modelLine = names.told(w)
                        val separateModel = w == LiveWay.Anytime && onPickModel != null && modelLine.isNotEmpty()
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).selectable(w == way, role = Role.RadioButton) { pick(w) }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.padding(top = 3.dp)) { RadioMark(w == way) }
                            Column(Modifier.weight(1f)) {
                                Text(w.word, style = T.bold, color = DarkC.text)
                                Text(w.line, style = T.small, color = DarkC.text2)
                                if (!separateModel) {
                                    modelLine.takeIf { it.isNotEmpty() }?.let { Text(it, style = T.small, color = DarkC.text3, modifier = Modifier.padding(top = 2.dp)) }
                                    if (w == LiveWay.Anytime && names.from.isNotEmpty()) Text(names.from, style = T.small, color = DarkC.text3)
                                    if (w == LiveWay.Anytime && names.gone.isNotEmpty()) Text(names.gone, style = T.small, color = DarkC.text2)
                                }
                            }
                        }
                        if (separateModel) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 30.dp, bottom = 6.dp).heightIn(min = 48.dp).focusRing(CardShape)
                                    .clickable(onClick = onPickModel).semantics(mergeDescendants = true) {
                                        role = Role.Button
                                        onClick("Choose live voice model") { onPickModel(); true }
                                    }.padding(vertical = 6.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(modelLine, style = T.small, color = DarkC.text2)
                                    if (names.from.isNotEmpty()) Text(names.from, style = T.small, color = DarkC.text3)
                                    if (names.gone.isNotEmpty()) Text(names.gone, style = T.small, color = DarkC.text2)
                                }
                                Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(DarkC.text2), modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
