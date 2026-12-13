package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.agent.Meter

/** Where the thread was summarized: everything above it now reaches the model as a summary. */
@Composable
fun CompactionMarker() {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp).semantics(mergeDescendants = true) { contentDescription = "Earlier messages summarized" }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.weight(1f).height(1.dp).background(C.line))
        Text("Earlier messages summarized", style = T.small, color = C.text3)
        Box(Modifier.weight(1f).height(1.dp).background(C.line))
    }
}

/** Estimated prompt size against the working size. An estimate, so the label says so. */
@Composable
fun UsageMeter(m: Meter) {
    Text("Context ~${m.label}", style = T.small, color = if (m.over) C.accentText else C.text3,
        modifier = Modifier.padding(top = 6.dp).clearAndSetSemantics { contentDescription = m.spoken + ", estimated" })
}
