package app.caboose.shop

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.actions.ActionGroup
import app.caboose.actions.ActionInput
import app.caboose.actions.ActionKind
import app.caboose.actions.ActionRow
import app.caboose.actions.ActionTarget
import app.caboose.actions.ActionsStore
import app.caboose.actions.LaterStore
import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderEntry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Food and rides in the store, and what clearing a parcel row in Your turn does to an order. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ShopSpendStoreTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db get() = AppDb.get(app)

    @Before fun clean() = runBlocking {
        TestKeyStore.install()
        db.shop().clearPages()
        LaterStore.clear(app)
    }
    @After fun tidy() = runBlocking { db.folders().clear(); db.shop().clearPages(); LaterStore.clear(app) }

    private suspend fun order(name: String, sender: String = "", kind: String = ShopPage.ORDER, by: String = "", at: Long = 0): Long {
        val id = db.folders().insert(Folder(name = name, state = Folder.KEPT, createdAt = 1L, checkedAt = 1L))
        db.shop().putPage(ShopPage(folderId = id, role = ShopPage.ORDER, parentId = 0, number = "VW-418833", sender = sender, kind = kind, kindBy = by, kindAt = at))
        return id
    }

    @Test fun clearingParcelRowIsNotReceived() = runBlocking {
        val id = order("Voltwerk: Nimbus mini PC N5")
        val today = LocalDate.now()
        db.folders().insertEntries(listOf(FolderEntry(folderId = id, kind = "expect", value = today.toString(), due = today.plusDays(2).toString(), quote = "Expected delivery")))
        val input = ActionInput(id = "shop:parcel:$id", kind = ActionKind.PARCEL_TODAY, title = "Parcel from Voltwerk today", fromKind = "Order", fromName = "Nimbus mini PC N5", at = 1L, dueDay = today, target = ActionTarget.ParcelToday(id))
        val row = ActionRow(input.id, input.kind, ActionGroup.TODAY, input.title, "", "", overdue = false, button = "I have it", menu = emptyList(), input = input)
        val undo = ActionsStore.done(app, row)
        assertNotNull(undo)
        assertEquals("no received from clearing a row", 0L, db.shop().page(id)?.receivedAt)
        assertEquals("the row ends after the last expected day", today.plusDays(3), LaterStore.get(app, "shop:parcel:$id", today))
        undo!!.invoke()
        assertNull(LaterStore.get(app, "shop:parcel:$id", today))
    }

    @Test fun personsWordFollowsSender() = runBlocking {
        order("Dashly: Pad Thai Box", sender = "dashly.example", kind = ShopPage.ORDER, by = ShopPage.BY_PERSON, at = 1000)
        assertEquals(ShopPage.ORDER, ShopSpend.word(app, "dashly.example"))
        assertEquals("", ShopSpend.word(app, "kwikride.example"))
        val later = order("Dashly: Green curry", sender = "dashly.example")
        db.folders().insertEntries(listOf(FolderEntry(folderId = later, kind = Spend.KIND, value = ShopPage.FOOD, quote = ShopPage.FOOD)))
        ShopSpend.settle(app, later)
        assertEquals("the sender follows the person's word", ShopPage.ORDER, db.shop().page(later)?.kind)
    }

    @Test fun parcelNumberMakesItAnOrder() = runBlocking {
        val id = order("Lotus Kitchen: Meal kit", sender = "lotus.example")
        db.folders().insertEntries(listOf(FolderEntry(folderId = id, kind = Spend.KIND, value = ShopPage.FOOD, quote = ShopPage.FOOD)))
        ShopSpend.settle(app, id)
        assertEquals(ShopPage.FOOD, db.shop().page(id)?.kind)
        db.folders().insertEntries(listOf(FolderEntry(folderId = id, kind = Spend.KIND, value = Spend.PARCEL, quote = Spend.PARCEL)))
        ShopSpend.settle(app, id)
        val p = db.shop().page(id)
        assertEquals(ShopPage.ORDER, p?.kind)
        assertEquals("the page says a carrier's mail moved it", ShopPage.BY_PARCEL, p?.kindBy)
    }
}
