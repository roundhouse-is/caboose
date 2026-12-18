package app.caboose.shop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.ui.*

@Composable
internal fun ShopOfferLine(chat: String, line: ShopOffer.Line) {
    val ctx = LocalContext.current
    val shopping by remember { ShopDesk.dao(ctx).shoppingFlow() }.collectAsStateWithLifecycle(null)
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
