package app.caboose.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.caboose.cards.FactCard
import app.caboose.cards.FactValue
import app.caboose.share.ShareFiles

/** One person with what can be done, or several to pick from. A picked one opens in its place. */
@Composable
internal fun ContactRows(c: FactCard) {
    if (c.rows.size == 1) { c.rows[0].values.forEach { Value(c.rows[0].text, it) }; Spacer(Modifier.height(4.dp)); return }
    var open by rememberSaveable(c.at) { mutableIntStateOf(-1) }
    Few(c, c.rows) { i, r ->
        Rule()
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(CardShape).clickable(role = Role.Button) { open = if (open == i) -1 else i }.semantics(mergeDescendants = true) { stateDescription = if (open == i) "Expanded" else "Collapsed" }
            .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(r.text, style = T.bold, color = C.text)
                Text(r.values.map { it.label.ifBlank { KINDS[it.kind].orEmpty() } }.filter { it.isNotBlank() }.distinct().joinToString(", ").replaceFirstChar(Char::uppercase), style = T.small, color = C.text2)
            }
            Icon(if (open == i) Ic.Down else Ic.Chevron, null, Modifier.size(18.dp), tint = C.text2)
        }
        if (open == i) r.values.forEach { Value(r.text, it) }
    }
}
private val KINDS = mapOf("phone" to "Number", "mail" to "Mail", "address" to "Address")

/** A number, a mail address or an address with its one button. The dialler and the mail app open, and the person calls or sends there. */
@Composable
private fun Value(who: String, v: FactValue) {
    val ctx = LocalContext.current
    val (word, said) = when (v.kind) { "phone" -> "Call" to "Call $who, ${v.text}"; "mail" -> "Write" to "Write to $who, ${v.text}"; else -> "Directions" to "Directions to $who, ${v.text}" }
    val go = { when (v.kind) { "phone" -> dial(ctx, v.text); "mail" -> writeTo(ctx, v.text); else -> directions(ctx, v.text) } }
    Rule()
    val words = @Composable { m: Modifier -> Column(m.semantics(mergeDescendants = true) {}) { Text(v.text, style = T.body, color = C.text); if (v.label.isNotBlank()) Text(v.label.replaceFirstChar(Char::uppercase), style = T.small, color = C.text2) } }
    if (bigText()) Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { words(Modifier); OutlineButton(word, Modifier.fillMaxWidth(), spoken = said, onClick = go) }
    else Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { words(Modifier.weight(1f)); OutlineButton(word, spoken = said, onClick = go) }
}

private fun writeTo(ctx: Context, address: String) { if (!ShareFiles.start(ctx, Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", address, null)), false)) copyText(ctx, address) }

@Composable
internal fun PlaceRows(c: FactCard) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (c.sub.isNotBlank()) Text(c.sub, style = T.body, color = C.text)
        PrimaryButton("Directions", Modifier.fillMaxWidth(), spoken = "Directions to ${c.title}") { directions(ctx, listOf(c.title, c.sub).filter { it.isNotBlank() }.joinToString(", ")) }
    }
}
