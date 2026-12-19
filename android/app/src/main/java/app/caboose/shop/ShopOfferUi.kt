package app.caboose.shop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.ui.*

@Composable
internal fun ShopOfferLine(chat: String, line: ShopOffer.Line) {
    val ctx = LocalContext.current
    val shopping by remember { ShopDesk.dao(ctx).shoppingFlow() }.collectAsStateWithLifecycle(null)
    val hasCard = line.stepLabel.isNotBlank() || line.item.isNotBlank() || line.parcel.isNotBlank()
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (hasCard) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    Text(line.item.ifBlank { "Order" }, style = T.bold, color = C.text)
                    if (line.shop.isNotBlank()) Text(line.shop, style = T.small, color = C.text2)
                    if (line.stepLabel.isNotBlank()) Text(line.stepLabel, style = T.bold, color = C.text)
                    if (line.stepWords.isNotBlank()) Text("\"${line.stepWords}\"", style = T.small, color = C.text2)
                    if (line.parcel.isNotBlank()) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Copy parcel number") { copyText(ctx, line.parcel) }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("Parcel number", style = T.small, color = C.text2)
                                Text(listOf(line.carrier, line.parcel).filter { it.isNotBlank() }.joinToString(", "), style = T.bold, color = C.text)
                            }
                            Text("Copy", style = T.small, color = C.text2)
                        }
                    }
                }
                val stack = bigText()
                val cardButtons = buildList {
                    if (line.trackUrl.isNotBlank() && OrderTrack.offered(line.step, false)) add("Track the parcel" to {
                        val opened = runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(line.trackUrl))) }.isSuccess
                        if (!opened) Unit
                    })
                    if (line.state == ShopOffer.State.KEPT && line.orderId > 0L) add("Open the order" to { Links.wanted.value = Place.Folder(line.orderId) })
                }
                if (cardButtons.isNotEmpty()) {
                    if (stack) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        cardButtons.forEach { (label, act) -> OutlineButton(label, Modifier.fillMaxWidth(), onClick = act) }
                    } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        cardButtons.forEach { (label, act) -> OutlineButton(label, onClick = act) }
                    }
                }
                Rule()
            }
            when (line.state) {
                ShopOffer.State.OFFER -> {
                    Text("Keep this order in Your shopping?", style = T.bold, color = C.text)
                    if (shopping == null) Text(SHOP_MAIL_LINE, style = T.small, color = C.text2)
                    if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineButton("No", Modifier.fillMaxWidth()) { ShopOffer.no(ctx, chat) }
                        PrimaryButton("Keep it", Modifier.fillMaxWidth()) { ShopOffer.keep(ctx, chat, line) }
                    } else ButtonPair {
                        OutlineButton("No") { ShopOffer.no(ctx, chat) }
                        PrimaryButton("Keep it") { ShopOffer.keep(ctx, chat, line) }
                    }
                }
                ShopOffer.State.KEPT -> {
                    Text(if (line.fresh) "Kept in Your shopping" else "In Your shopping", style = T.bold, color = C.text)
                    if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (line.fresh) OutlineButton("Undo", Modifier.fillMaxWidth()) { ShopOffer.undo(ctx, chat, line) }
                        PrimaryButton("Open the order", Modifier.fillMaxWidth()) { Links.wanted.value = Place.Folder(line.orderId) }
                    } else ButtonPair {
                        if (line.fresh) OutlineButton("Undo") { ShopOffer.undo(ctx, chat, line) }
                        PrimaryButton("Open the order") { Links.wanted.value = Place.Folder(line.orderId) }
                    }
                }
            }
        }
    }
}
