package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.caboose.folders.MissingTime
import java.time.LocalTime

/** The boxes and the dial of the clock have a fixed size, and larger numbers would be cut. */
private const val CLOCK_SCALE = 1.2f

/** The clock for the missing time of a booking: which booking, on which day and by the clocks of which town. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeSheet(ask: MissingTime.Ask, onClose: () -> Unit, onSave: (LocalTime) -> Unit) {
    val time = rememberTimePickerState(12, 0, is24Hour = true); val d = LocalDensity.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Display(ask.question, 28)
                Text(ask.about, style = T.bold, color = C.text)
                Text(ask.whose, style = T.body, color = C.text)
                CompositionLocalProvider(LocalDensity provides Density(d.density, minOf(d.fontScale, CLOCK_SCALE))) {
                    TimePicker(time, Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp), layoutType = TimePickerLayoutType.Vertical, colors = TimePickerDefaults.colors(
                        clockDialColor = C.surface, clockDialSelectedContentColor = C.onAccent, clockDialContentColor = C.text, selectorColor = C.accentFill, containerColor = C.bg,
                        timeSelectorSelectedContainerColor = C.accentFill, timeSelectorContainerColor = C.surface2, timeSelectorSelectedContentColor = C.onAccent, timeSelectorContentColor = C.text))
                }
            }
            Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { ButtonPair { OutlineButton("Cancel", onClick = onClose); PrimaryButton("Save") { onSave(LocalTime.of(time.hour, time.minute)) } } }
        }
    }
}
