package app.caboose.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.bills.BillTyped

// What the cards of bills and letters are made of.

@Composable fun PaperHead(text: String) = Text(text, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text, modifier = Modifier.semantics { heading() })

@Composable fun PaperLine(text: String, lamp: Color) = Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Box(Modifier.padding(top = 6.dp)) { Lamp(lamp) }; Text(text, style = T.small, color = C.text) }

@Composable fun PaperChoice(title: String, detail: String, onClick: () -> Unit) =
    Column(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(CardShape).border(2.dp, C.edge, CardShape).focusRing(CardShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.Center) {
        Text(title, style = T.bold, color = C.text); if (detail.isNotEmpty()) Text(detail, style = T.small, color = C.text2)
    }

/** Says what is wrong with what was typed, and never puts it right by itself. [field] is one of [BillTyped]. */
@Composable
fun PaperTyped(field: String, title: String, start: String, onClose: () -> Unit, onSave: (String) -> Unit) {
    var t by rememberSaveable { mutableStateOf(start) }; var wrong by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = onClose, containerColor = C.surface, title = { Text(title, style = T.bold, color = C.text) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(t, when (field) { "amount" -> "84.30"; "due" -> "28.12.2026"; else -> title }, singleLine = field == "amount" || field == "due", mono = field == "account", label = title) { t = it; wrong = "" }
            if (wrong.isNotEmpty()) Text(wrong, style = T.small, color = C.accentText, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
        } },
        confirmButton = { TextAction("Save") { when (val r = BillTyped.check(field, t)) { is BillTyped.Ok -> onSave(r.value); is BillTyped.No -> wrong = r.why } } },
        dismissButton = { TextAction("Cancel", C.text2, onClose) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaperSheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}
