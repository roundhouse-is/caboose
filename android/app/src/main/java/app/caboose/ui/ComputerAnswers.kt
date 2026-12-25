package app.caboose.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.caboose.computer.ComputerWords
import app.caboose.computer.WhoAnswers

/**
 * Above the message field, while the first question waits for a service that the person has not seen: who answers, and where it stands. [enabled]
 * is false while the computer hears of the choice. The chat does not ask a computer yet, so nothing shows it there.
 */
@Composable
internal fun ComputerAnswers(by: WhoAnswers.NotSeen, computer: String?, enabled: Boolean = true, onNotThis: () -> Unit, onGoOn: () -> Unit) {
    val line = ComputerWords.answers(by.service, computer)
    Panel {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Told, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(line.title, style = T.bold, color = C.text)
                if (line.rest.isNotEmpty()) Text(line.rest, style = T.small, color = C.text)
            }
            if (by.mayRefuse) ButtonPair { OutlineButton(ComputerWords.NOT_THIS, Modifier.heightIn(min = 52.dp), enabled = enabled, onClick = onNotThis); PrimaryButton(ComputerWords.GO_ON, enabled = enabled, onClick = onGoOn) }
            else PrimaryButton(ComputerWords.GO_ON, Modifier.fillMaxWidth(), enabled, onClick = onGoOn)
        }
    }
}
