package app.caboose.ui

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.folders.*
import app.caboose.mail.MailHub
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopPage
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Your shopping starts by a tap, and an order page keeps its two actions at the largest text. */
class ShopUiTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)
    private val shop = ShopDesk.dao(ctx)

    @Before fun clean() = runBlocking {
        shop.allPages().forEach { folders.drop(it.folderId) }
        folders.clear(); FolderDesk.start.value = null; Links.wanted.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
    }
    @After fun tidy() = runBlocking {
        shop.allPages().forEach { folders.drop(it.folderId) }
        folders.clear(); FolderDesk.start.value = null; Links.wanted.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
    }

    @Test fun tappingYourShoppingOnStepOneOpensItsPage() {
        runBlocking { FolderDesk.start.value = FolderStart(step = 1) }
        rule.setContent {
            var id by remember { mutableStateOf(0L) }
            LaunchedEffect(Unit) {
                Links.wanted.collect { p -> if (p is Place.Folder) id = p.id }
            }
            CabooseTheme("light") {
                if (id == 0L) NewFolderHost() else FolderPage(id) {}
            }
        }
        rule.onNodeWithText("Your shopping").assertExists()
        rule.onNodeWithText("Your shopping").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Add a watch to hear when a price drops.").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Your shopping").assertExists()
    }

    @Test fun theSeededOrderPageHasTrackAndIHaveItAtTheLargestFontScale() {
        var orderId = 0L
        runBlocking {
            val now = System.currentTimeMillis()
            val shoppingId = ShopDesk.start(ctx)
            val d = LocalDate.now()
            val at = d.minusDays(1).atTime(14, 2).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            orderId = folders.insert(Folder(name = "Voltwerk: Halden Arc 7700 16 GB", state = Folder.KEPT, createdAt = now, checkedAt = now, said = Folder.NONE))
            shop.putPage(ShopPage(folderId = orderId, role = ShopPage.ORDER, parentId = shoppingId, number = "VW-418833", shop = "voltwerk.example"))
            val m = folders.insertMail(FolderMail(folderId = orderId, account = "1", box = "all", uid = 1, sender = "orders@voltwerk.example", senderName = "Voltwerk", subject = "Your order is packed", at = at,
                text = "Order number: VW-418833\nStatus: Packed and ready for dispatch\n", hosts = "voltwerk.example", place = FolderMail.IN, readAt = at))
            val carrier = folders.insertMail(FolderMail(folderId = orderId, account = "1", box = "all", uid = 2, sender = "news@parcelway.example", senderName = "Parcelway", subject = "Parcel PW 0148 2271 9935", at = at + 1000,
                text = "Parcel number: PW 0148 2271 9935\nTrack: https://parcelway.example/track?parcel=PW014822719935\n", hosts = "parcelway.example", place = FolderMail.IN, readAt = at + 1000))
            folders.insertEntries(listOf(
                FolderEntry(folderId = orderId, kind = "number", label = "order", value = "VW-418833", quote = "Order number: VW-418833", sourceId = m, at = at),
                FolderEntry(folderId = orderId, kind = "stage", value = "packed", words = "Packed and ready for dispatch", quote = "Packed and ready for dispatch", sourceId = m, at = at),
                FolderEntry(folderId = orderId, kind = "number", label = "tracking", value = "PW 0148 2271 9935", who = "Parcelway", quote = "Parcel number: PW 0148 2271 9935", sourceId = carrier, at = at + 1000),
            ))
        }
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, 2f)) { CabooseTheme("light") { FolderPage(orderId) {} } }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Track the parcel").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Track the parcel").assertExists()
        rule.onNodeWithText("I have it").assertExists()
        rule.onNodeWithContentDescription("Step 3 of 6, Packed", substring = true).assertExists()
    }
}
