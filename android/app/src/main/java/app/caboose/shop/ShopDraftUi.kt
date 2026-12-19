package app.caboose.shop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun ShopDraftCardRow(m: Message, temporary: Boolean) {
    val note = remember(m.content) { ShopDraftNote.of(m.content) } ?: return
    if (note.kind != "watch") return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ticked by remember(note.picks) { mutableStateOf(note.picks.filter { it.ticked && !it.doubt }.map { it.url }.toSet()) }
    fun save(next: ShopDraftNote) {
        scope.launch(Dispatchers.IO) { AppDb.get(ctx).dao().update(m.copy(content = next.encode())) }
    }
    val watching = note.state == "watching"
    val cancelled = note.state == "cancelled"
    val multi = note.picks.size > 1
    val visible = note.picks.filter { !it.doubt }
    Column(Modifier.fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Stencil(if (watching) "Watching" else "A watch", C.text2)
            if (!watching && !cancelled) Text("Draft", style = T.bold.copy(fontWeight = FontWeight.ExtraBold), color = C.accentText)
        }
        if (watching) {
            Text(note.title.ifBlank { note.product }, style = T.bold, color = C.text)
            Text("Watching its price. Find it in Your shopping.", style = T.body, color = C.text2)
            return@Column
        }
        if (cancelled) {
            Text("Not watching ${note.title.ifBlank { note.product }}.", style = T.body, color = C.text2)
            return@Column
        }
        Text(if (multi) note.product else note.title.ifBlank { note.product }, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text)
        if (multi) {
            Text("Caboose found ${visible.size} shops with a price for ${note.product}. Untick any that is not the same product.", style = T.small, color = C.text2)
            Column {
                visible.forEach { p ->
                    val on = p.url in ticked
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Checkbox) { ticked = if (on) ticked - p.url else ticked + p.url }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(on, null, colors = CheckboxDefaults.colors(checkedColor = C.text, checkmarkColor = C.bg, uncheckedColor = C.edge))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            val price = ShopText.money(p.cents, p.currency)
                            Text("$price at ${p.host}" + if (p.deliveryCents < 0) ", delivery not stated" else "", style = T.bold, color = C.text)
                            if (p.deliveryCents == 0L) Text("Free delivery", style = T.small, color = C.text2)
                            else if (p.deliveryCents > 0L) Text("Delivery: ${ShopText.money(p.deliveryCents, p.currency)}", style = T.small, color = C.text2)
                        }
                    }
                }
            }
            val doubts = note.picks.filter { it.doubt }
            if (doubts.isNotEmpty()) {
                Section("Not sure about")
                doubts.forEach { p ->
                    val price = ShopText.money(p.cents, p.currency)
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(false, null, enabled = false, colors = CheckboxDefaults.colors(uncheckedColor = C.edge))
                        Column(Modifier.weight(1f)) {
                            Text("$price at ${p.host}" + if (p.deliveryCents < 0) ", delivery not stated" else "", style = T.bold, color = C.text2)
                        }
                    }
                }
            }
        } else {
            val p = note.picks.firstOrNull()
            if (p != null) {
                Text("Today: ${ShopText.money(p.cents, p.currency)} at ${p.host}", style = T.body, color = C.text)
                Text(if (p.deliveryCents >= 0) "Delivery: ${ShopText.money(p.deliveryCents, p.currency)}" else "Delivery not stated on the page", style = T.body, color = C.text)
            }
        }
        Text(if (note.markCents >= 0) "Tell me when: it costs ${ShopText.money(note.markCents)} or less with delivery" else "Tell me when: it is the lowest Caboose has seen", style = T.body, color = C.text)
        if (note.piecesKnown || note.pieces > 1) Text("Pieces in one pack: ${note.pieces}${if (note.unit.isNotBlank()) " (${note.unit})" else ""}", style = T.body, color = C.text)
        Text("Where Caboose looks: ${if (multi) "these pages" else "this page"}, once a day", style = T.small, color = C.text2)
        Text("Until: you stop it", style = T.small, color = C.text2)
        val act: () -> Unit = {
            scope.launch(Dispatchers.IO) {
                val folder = ShopOrders.ensureShopping(ctx)
                val chosen = if (multi) note.copy(picks = note.picks.map { if (it.doubt) it.copy(ticked = false) else it.copy(ticked = it.url in ticked) }) else note
                ShopWatchDraft.create(ctx, folder, chosen.draft())
                AppDb.get(ctx).dao().update(m.copy(content = note.copy(state = "watching").encode()))
            }
            Unit
        }
        if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Watch it", Modifier.fillMaxWidth(), onClick = act)
            OutlineButton("Cancel", Modifier.fillMaxWidth()) { save(note.copy(state = "cancelled")) }
        } else ButtonPair {
            OutlineButton("Cancel") { save(note.copy(state = "cancelled")) }
            PrimaryButton("Watch it", onClick = act)
        }
    }
}

@Composable
fun SharedShopRow(link: String, canCheck: Boolean, onWatch: () -> Unit, onCheck: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Stencil("Shared", C.text2)
        Text("A link from ${ShopText.shopName(Closed.hostOf(link))}", style = T.small, color = C.text2)
        if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Watch its price", Modifier.fillMaxWidth(), onClick = onWatch)
            if (canCheck) OutlineButton("Check this listing", Modifier.fillMaxWidth(), onClick = onCheck)
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Watch its price", onClick = onWatch)
            if (canCheck) OutlineButton("Check this listing", onClick = onCheck)
        }
    }
}

@Composable
fun ShopListingCardRow(m: Message) {
    val note = remember(m.content) { ShopListingNote.of(m.content) } ?: return
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Stencil("Listing", C.text2)
            Text(ShopText.shopName(note.host), style = T.small, color = C.text2)
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Stencil("Listing", C.text2)
            Spacer(Modifier.weight(1f))
            Text(ShopText.shopName(note.host), style = T.small, color = C.text2)
        }
        val heading = listOf(note.title, note.price, note.place).filter { it.isNotBlank() }.joinToString(", ")
        if (heading.isNotBlank()) Text(heading, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            note.lines.forEach { line ->
                val ink = when (line.level) { "Stop" -> C.accentText; "Ask" -> C.amberText; else -> C.text2 }
                Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                    Text(line.level, style = T.small.copy(fontWeight = FontWeight.ExtraBold), color = ink, modifier = Modifier.widthIn(min = 52.dp))
                    Text(line.text, style = T.body, color = C.text, modifier = Modifier.weight(1f))
                }
            }
        }
        Column(Modifier.fillMaxWidth().clip(CardShape).background(C.surface2).border(2.dp, C.line, CardShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Safe ways", style = T.bold, color = C.text)
            Text(ListingCheck.SAFE, style = T.body, color = C.text)
        }
        if (note.url.isNotBlank()) PrimaryButton("Open the listing", Modifier.fillMaxWidth()) {
            val opened = runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(note.url))) }.isSuccess
            if (!opened) android.widget.Toast.makeText(ctx, "Could not open the listing.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
