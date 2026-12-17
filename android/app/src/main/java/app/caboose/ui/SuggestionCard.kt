package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** One quiet suggestion under an answer: No thanks first, then the one action that sets it up. */
@Composable
fun SuggestionCard(line: String, button: String, onAccept: () -> Unit, onDecline: () -> Unit, declineButton: String = "No thanks") {
    Column(
        Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(14.dp)
            .semantics { contentDescription = "Suggestion. $line Actions: $declineButton, $button." },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(line, style = T.small, color = C.text2)
        ButtonPair(even = false) {
            OutlineButton(declineButton, Modifier.heightIn(min = 52.dp), onClick = onDecline)
            PrimaryButton(button, onClick = onAccept)
        }
    }
}
