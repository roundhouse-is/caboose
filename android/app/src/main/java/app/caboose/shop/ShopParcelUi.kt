package app.caboose.shop

import app.caboose.folders.FolderPapers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.folders.FolderDesk
import app.caboose.mail.Tracking
import app.caboose.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** The Add tracking sheet of an order page: a parcel number by hand, with its carrier from the app's own list. */
object OrderParcelUi {
    /** The order whose sheet is open, or null. */
    val open = MutableStateFlow<Long?>(null)
}

@Composable
fun OrderParcelHost() {
    val id by OrderParcelUi.open.collectAsStateWithLifecycle()
    id?.let { AddTrackingSheet(it) { OrderParcelUi.open.value = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddTrackingSheet(orderId: Long, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val entries by remember(orderId) { FolderDesk.dao(ctx).entries(orderId) }.collectAsStateWithLifecycle(null)
    val mails by remember(orderId) { FolderDesk.dao(ctx).mails(orderId) }.collectAsStateWithLifecycle(null)
    val counted = entries?.let { e -> mails?.let { FolderPapers.counted(it, e) } }.orEmpty()
    val given = OrderParcel.given(counted)
    // A number of a mail can be changed too. The typed one stands in its place from then on.
    val now = OrderParcel.numbers(counted).lastOrNull()
    var number by rememberSaveable(orderId, now?.id) { mutableStateOf(now?.value.orEmpty()) }
    // Null until the person picks: the number's format then chooses, where only one carrier fits it.
    var picked by rememberSaveable(orderId, now?.id) { mutableStateOf(given?.who ?: Tracking.carriers.firstOrNull { it.name.equals(now?.who, true) }?.name) }
    val guess = Tracking.guess(number)
    val carrier = picked ?: guess
    val editing = now != null
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Display(if (editing) "Change tracking" else "Add tracking", 28, modifier = Modifier.weight(1f))
                    IconBtn(Ic.Close, "Close", C.text, onClose)
                }
                Text("Parcel number", style = T.small, color = C.text2)
                Field(number, "00340434161234567890", mono = true, label = "Parcel number") { number = it.replace("\n", "").uppercase() }
                Text("Carrier", style = T.small, color = C.text2)
                if (picked == null && guess.isNotEmpty()) Text("$guess, from the number's format", style = T.small, color = C.text2)
                val choices = Tracking.carriers.map { it.name } + ""
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(2.dp, C.edge, RoundedCornerShape(14.dp))) {
                    choices.forEach { name ->
                        val on = carrier == name
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(on, role = Role.RadioButton) { picked = name }.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (on) C.accent else C.text2, CircleShape).padding(5.dp)) {
                                if (on) Box(Modifier.fillMaxSize().clip(CircleShape).background(C.accent))
                            }
                            Text(name.ifEmpty { "Not sure" }, style = T.body, color = C.text, modifier = Modifier.weight(1f))
                        }
                    }
                }
                Text("Track the parcel opens the carrier's own tracking page.", style = T.small, color = C.text2)
                if (given != null) TextAction("Remove tracking", C.accentText) {
                    scope.launch { OrderParcel.remove(ctx, orderId); onClose() }
                }
                Spacer(Modifier.height(4.dp))
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                ButtonPair {
                    OutlineButton("Cancel", onClick = onClose)
                    PrimaryButton("Save", enabled = number.isNotBlank(), onClick = {
                        scope.launch { OrderParcel.set(ctx, orderId, number, carrier.ifBlank { now?.who?.takeIf { picked == null && number == now.value }.orEmpty() }, given?.words.orEmpty()); onClose() }
                    })
                }
            }
        }
    }
}
