package app.caboose.ui

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.actions.ActionsStore
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPapers
import app.caboose.folders.FolderTrip
import app.caboose.shop.OrderMailDraft
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopHome
import app.caboose.shop.ShopOrderActions
import app.caboose.shop.ShopOrderTop
import app.caboose.shop.ShopOrders
import app.caboose.shop.ShopPage
import app.caboose.shop.ShopSpend
import app.caboose.shop.ShopSpendTop
import app.caboose.shop.ShopText
import app.caboose.shop.TripFoodRides
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.widget.WidgetSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the person says about a purchase on its page: a parcel, food or a ride, or not theirs. Each says what it did, with Undo. */
internal class FolderShopActs(private val ctx: Context, private val id: Long, private val scope: CoroutineScope, private val snack: SnackbarHostState) {
    private val dao = FolderDesk.dao(ctx)

    fun parcel() { scope.launch { move(ShopPage.ORDER, "Moved to Orders") } }

    fun foodOrRide() { scope.launch { move(ShopSpend.guess(ctx, id), "Moved to Food and rides") } }

    private suspend fun move(kind: String, said: String) {
        val undo = ShopSpend.say(ctx, id, kind) ?: return
        if (snack.offerUndo(ctx, said)) undo()
    }

    fun say(line: String) { scope.launch { snack.showSnackbar(line) } }

    /** I have it, with the way back. */
    fun haveIt() { scope.launch { offer("Received") { ShopDesk.markReceived(ctx, id) } } }

    /** A received order is not here after all. */
    fun notHere() { scope.launch { offer("Back on its way") { ShopDesk.notHere(ctx, id) } } }

    private suspend fun offer(said: String, act: suspend () -> (suspend () -> Unit)?) {
        val undo = act() ?: return
        told()
        if (snack.offerUndo(ctx, said)) { undo(); told() }
    }
    /** Your turn and the widget follow at once. */
    private suspend fun told() { ActionsStore.bump(); runCatching { WidgetSync.render(ctx) } }

    fun notMine() {
        scope.launch {
            dao.setState(id, Folder.REMOVED)
            if (snack.offerUndo(ctx, "Not bought by you. Taken out of Your shopping.")) dao.setState(id, Folder.KEPT)
        }
    }

    fun takeOut() {
        scope.launch {
            val undo = app.caboose.shop.ShopReceipt.takeOut(ctx, id) ?: return@launch
            if (snack.offerUndo(ctx, "Receipt taken out")) undo()
        }
    }

    fun write(f: Folder, page: ShopPage) {
        scope.launch {
            val d = withContext(Dispatchers.IO) { val mails = dao.mailsOnce(id); ShopOrderActions.draft(f.name, page, f.createdAt, mails, FolderPapers.counted(mails, dao.entriesOnce(id)), OrderMailDraft.ABOUT) { ShopText.dateMs(it) } }
            if (!ShopOrderActions.openDraft(ctx, d)) { ShopOrderActions.copyDraft(ctx, d); snack.showSnackbar("No mail app here. The mail is copied.") }
        }
    }

    /** The rows an order page adds to its menu. */
    fun foodRow(role: String?) = if (role == ShopPage.ORDER) MsgAction("Food or a ride", note = "Not a parcel: it joins Food and rides") { foodOrRide() } else null
    fun notMineRow(role: String?) = if (role == ShopPage.ORDER) MsgAction("Not bought by me", note = "Takes it out of Your shopping") { notMine() } else null
}

/** The bar's title: a purchase by what was bought unless the person named it, any other folder by its name. */
@Composable
internal fun folderTitle(page: ShopPage?, f: Folder?, entries: List<FolderEntry>, mails: List<FolderMail>): String {
    if (f == null) return "Folder"
    if (page?.role != ShopPage.ORDER || f.given.isNotBlank()) return f.shown
    val ctx = LocalContext.current
    val waiting by remember(f.id) { ShopDesk.dao(ctx.applicationContext).waitingForFlow(f.id) }.collectAsStateWithLifecycle(emptyList())
    if (waiting.isNotEmpty()) return ShopOrders.receiptTitle(mails.filter { it.isPaper && it.added }.maxOfOrNull { it.at } ?: f.createdAt)
    return ShopSpend.title(page, f, entries, mails)
}

/** What stands on top of a shopping page: Your shopping itself, a food or ride, or an order. Nothing on any other folder. */
@Composable
internal fun FolderShopTop(page: ShopPage?, id: Long, f: Folder, mails: List<FolderMail>, entries: List<FolderEntry>, files: List<FolderFile>, closed: Boolean, acts: FolderShopActs, snack: SnackbarHostState, onOpenMail: (Long) -> Unit, onOpenFile: (FolderFile) -> Unit) {
    when {
        page?.role == ShopPage.SHOPPING -> ShopHome(id, f, closed, onOpenOrder = { Links.wanted.value = Place.Folder(it) }, onSnack = acts::say, snack = snack)
        page?.role != ShopPage.ORDER -> {}
        page.spend -> ShopSpendTop(id, f, mails, entries, files, onOpenMail = onOpenMail, onSnack = acts::say)
        else -> ShopOrderTop(id, f, mails, entries, files, closed, onOpenMail = onOpenMail, onOpenFile = onOpenFile, onSnack = acts::say, onNotOrder = acts::notMine, onTakeOut = acts::takeOut, onHaveIt = acts::haveIt, onNotHere = acts::notHere)
    }
}

/** The menu of a food or ride page. */
@Composable
internal fun SpendMenu(f: Folder, page: ShopPage, mails: List<FolderMail>, acts: FolderShopActs) {
    val first = mails.filter { !it.isPaper && !it.own && it.place == FolderMail.IN }.minByOrNull { it.at }
    val app = first?.let { ShopOrders.byName(it, f.name.substringBefore(":").trim()) }.orEmpty()
    SheetMoreMenu(listOfNotNull(
        MsgAction("This is a parcel", note = "Gets steps, tracking and a return day") { acts.parcel() },
        if (app.isNotBlank()) MsgAction("Write to $app about it", note = "A draft with the order number") { acts.write(f, page) } else null,
        MsgAction("Not bought by me", note = "Takes it out of Your shopping") { acts.notMine() },
    ), C.text, "More for this folder", "Folder options")
}

/** The link row to the food and rides bought on the trip's days. */
@Composable
internal fun TripSpend(trip: FolderTrip) {
    val days = remember(trip) { (trip.days.map { it.day } + trip.stops.flatMap { listOfNotNull(it.day, it.endDay) }).sorted() }
    if (days.isNotEmpty()) TripFoodRides(days.first().toString(), days.last().toString())
}
