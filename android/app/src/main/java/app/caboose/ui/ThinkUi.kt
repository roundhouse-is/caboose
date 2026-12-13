package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.caboose.agent.Ladder
import app.caboose.agent.SendQueue

/** Opens the confirm sheet. Offline it stays in place and says what it needs. */
@Composable
fun ThinkButton(offline: Boolean, needs: String, onBlocked: () -> Unit, onClick: () -> Unit) =
    Box(if (offline) Modifier.alpha(0.5f).semantics { stateDescription = needs } else Modifier) {
        TextAction("Think harder", if (offline) C.text3 else C.accentText) { if (offline) onBlocked() else onClick() }
    }

/** The cost and wait, before anything is spent. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ThinkSheet(o: Ladder.Offer, tokens: Int, onClose: () -> Unit, onGo: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Display("Think harder", 28)
            Text("Answer again with ${o.to}. Your first answer stays, and your next message goes to your usual model.", style = T.body, color = C.text)
            Text(Ladder.hint(o.from, o.to, tokens), style = T.small, color = C.text2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Think harder") { onClose(); onGo() }
                OutlineButton("Cancel", onClick = onClose)
            }
        }
    }
}
