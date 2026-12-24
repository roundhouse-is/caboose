package app.caboose.shop

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderModel
import app.caboose.folders.FolderWork
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Orders that an earlier version kept under the payment service that sent the mail are read once more, by themselves. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ShopSellersTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db get() = AppDb.get(app)
    private var asked = 0
    /** What the model reads in a mail with this subject. Null when the server is away. */
    private var answers = mapOf<String, String>()

    @Before fun clean() = runBlocking {
        TestKeyStore.install(); db.folders().clear(); db.shop().clearPages()
        FolderDesk.workFor = { ctx -> FolderWork(FolderDesk.dao(ctx), { emptyList() }, { FolderModel(8_000) { _, user -> asked++; answers.entries.first { it.key in user }.value.ifEmpty { throw java.io.IOException("away") } } }) }
    }
    @After fun tidy() = runBlocking { FolderDesk.workFor = null; db.folders().clear(); db.shop().clearPages() }

    private suspend fun shopping(): Long { val id = db.folders().insert(Folder(name = "Your shopping", state = Folder.KEPT, createdAt = 1)); db.shop().putPage(ShopPage(folderId = id, role = ShopPage.SHOPPING)); return id }
    private suspend fun order(shopping: Long, name: String, text: String, sender: String = "service@pay.example", senderName: String = "Payfold", shop: String = "pay.example", given: String = ""): Long {
        val id = db.folders().insert(Folder(name = name, state = Folder.KEPT, createdAt = 2, given = given))
        db.shop().putPage(ShopPage(folderId = id, role = ShopPage.ORDER, parentId = shopping, number = "N-1", shop = shop))
        db.folders().insertMails(listOf(FolderMail(folderId = id, account = "1", box = "all", uid = id, messageId = "<$id@x.example>", sender = sender, senderName = senderName, subject = "Receipt", at = 5, text = text, place = FolderMail.IN, readAt = 5)))
        return id
    }
    private fun read(shop: String, paid: String) = """{"kind":"payment","booking":"none","order":"","shop":"$shop","paid_with":"$paid"}"""
    private suspend fun shown(id: Long) = db.folders().one(id)!!.name to db.shop().page(id)!!.shop

    @Test fun aPaymentServiceIsNoLongerTheShop() = runBlocking {
        val s = shopping()
        val named = order(s, "Payfold: Kettle", "You paid Kornhaus for a Kettle"); val nameless = order(s, "service@pay.example: Lamp", "You paid 20.00 EUR for a Lamp")
        val mine = order(s, "Payfold: Rug", "You paid Webhof for a Rug", given = "Rug for the hall")
        val real = order(s, "Kornhaus: Beans", "Kornhaus: thank you for your order of Beans", "orders@kornhaus.example", "Kornhaus", "kornhaus.example")
        val other = order(s, "Tuchmacher: Scarf", "You paid Tuchmacher for a Scarf")
        answers = mapOf("a Kettle" to read("Kornhaus", "Payfold"), "a Lamp" to read("", "Payfold"), "a Rug" to read("Webhof", "Payfold"), "of Beans" to read("", ""))
        ShopSellers.again(app, s)
        assertEquals("Kornhaus: Kettle" to "", shown(named)); assertEquals("Order: Lamp" to "", shown(nameless))
        assertEquals("the name that the person gave stays", "Rug for the hall", db.folders().one(mine)!!.shown)
        assertEquals("a shop that sent its own mail stays", "Kornhaus: Beans" to "kornhaus.example", shown(real))
        assertEquals("a shop that is not the sender is not read again", "Tuchmacher: Scarf", shown(other).first); assertEquals(4, asked)
        ShopSellers.again(app, s); assertEquals("once", 4, asked)
    }

    /** An order the person renamed still joins its other mails: they are matched by the app's own name. */
    @Test fun aRenamedOrderIsStillMatchedByItsShop() = runBlocking {
        val s = shopping(); val id = order(s, "Kornhaus: Kettle", "Kornhaus: your order of a Kettle", given = "Rug: for the hall")
        val kept = ShopOrders.piece(app, db.shop().page(id)!!)
        assertEquals("Kornhaus" to "Kettle", kept.shop to kept.item)
        assertEquals(id, ShopOrders.match(app, s, OrderGroup.Piece("", "Kornhaus", "", "Kettle", kept.day))?.folderId)
    }

    /** A card that the order was paid with did not send the mail. */
    @Test fun aShopStaysWhenTheMailNamesOnlyACard() = runBlocking {
        val id = order(shopping(), "Kornhaus: Tea", "Kornhaus: your order of Tea", "orders@kornhaus.example", "Kornhaus", "kornhaus.example").also { answers = mapOf("of Tea" to read("", "Silverline card")) }
        ShopSellers.again(app, db.shop().page(id)!!.parentId)
        assertEquals("Kornhaus: Tea" to "kornhaus.example", shown(id)); assertEquals(1, asked)
    }

    @Test fun anOrderThatCannotBeReadHoldsUpNoOtherAndIsLeftAfterThreeTries() = runBlocking {
        val s = shopping(); val bad = order(s, "Payfold: Kettle", "You paid Kornhaus for a Kettle"); val good = order(s, "Payfold: Lamp", "You paid Webhof for a Lamp")
        answers = mapOf("a Kettle" to "no answer", "a Lamp" to read("Webhof", "Payfold"))
        ShopSellers.again(app, s)
        assertEquals("Webhof: Lamp", shown(good).first); assertEquals("Payfold: Kettle", shown(bad).first); assertEquals(2, asked)
        repeat(4) { ShopSellers.again(app, s) }
        assertEquals("three tries, then it is left", 4, asked)
    }

    /** Many bad moments of a server drop no order, and a mail at which it always fails holds up no other. */
    @Test fun aServerThatFailsIsNoTryOfTheOrder() = runBlocking {
        val s = shopping(); val all = listOf("Kettle", "Lamp", "Rug").associateWith { order(s, "Payfold: $it", "You paid Kornhaus for a $it") }
        answers = all.keys.associate { "a $it" to "" }
        repeat(5) { ShopSellers.again(app, s) }; assertEquals("after two in a row the rest waits", 10, asked)
        val first = db.shop().ordersOnce(s).first().folderId; val bad = all.entries.first { it.value == first }.key
        answers = all.keys.associate { "a $it" to if (it == bad) "" else read("Kornhaus", "Payfold") }
        ShopSellers.again(app, s)
        for ((what, id) in all) assertEquals(if (what == bad) "Payfold: $what" else "Kornhaus: $what", shown(id).first)
        answers = mapOf("a $bad" to read("Kornhaus", "Payfold")); ShopSellers.again(app, s)
        assertEquals("it is read when the server is well", "Kornhaus: $bad", shown(first).first)
    }

    /** The two at the head go behind the third the next time, and are still read when the server can. */
    @Test fun twoOrdersAtWhichTheServerAlwaysFailsHoldUpNoThird() = runBlocking {
        val s = shopping(); val all = listOf("Kettle", "Lamp", "Rug").associateWith { order(s, "Payfold: $it", "You paid Kornhaus for a $it") }
        val bad = db.shop().ordersOnce(s).take(2).map { p -> all.entries.first { it.value == p.folderId }.key }; val good = all.keys.single { it !in bad }
        answers = all.keys.associate { "a $it" to if (it in bad) "" else read("Kornhaus", "Payfold") }
        ShopSellers.again(app, s); assertEquals("after two in a row the rest waits", "Payfold: $good", shown(all.getValue(good)).first); assertEquals(2, asked)
        ShopSellers.again(app, s); assertEquals("Kornhaus: $good", shown(all.getValue(good)).first)
        repeat(4) { ShopSellers.again(app, s) }
        answers = all.keys.associate { "a $it" to read("Kornhaus", "Payfold") }; ShopSellers.again(app, s)
        for ((what, id) in all) assertEquals("no failure was a try", "Kornhaus: $what", shown(id).first)
    }

    @Test fun withoutAServerItWaitsAndGoesOnWhereItStopped() = runBlocking {
        val s = shopping(); val a = order(s, "Payfold: Kettle", "You paid Kornhaus for a Kettle"); val b = order(s, "Payfold: Lamp", "You paid Webhof for a Lamp")
        val first = db.shop().ordersOnce(s).first().folderId
        answers = mapOf("a Kettle" to (if (first == a) read("Kornhaus", "Payfold") else ""), "a Lamp" to (if (first == b) read("Webhof", "Payfold") else ""))
        ShopSellers.again(app, s); assertEquals(2, asked)
        answers = mapOf("a Kettle" to read("Kornhaus", "Payfold"), "a Lamp" to read("Webhof", "Payfold"))
        ShopSellers.again(app, s); assertEquals("only the one that is left", 3, asked)
        assertEquals("Kornhaus: Kettle", shown(a).first); assertEquals("Webhof: Lamp", shown(b).first)
    }
}
