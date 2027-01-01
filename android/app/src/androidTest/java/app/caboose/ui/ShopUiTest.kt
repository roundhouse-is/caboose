package app.caboose.ui

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.caboose.data.Prefs
import app.caboose.data.ModelJob
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import android.app.Application
import androidx.lifecycle.SavedStateHandle
import app.caboose.shop.ShopWatchHost
import app.caboose.shop.WatchRules
import app.caboose.shop.WatchPageHost
import app.caboose.shop.ShopWatch
import app.caboose.shop.ShopPrice
import app.caboose.shop.PriceWatch
import app.caboose.shop.GiftCalendarHost
import app.caboose.surfaces.Handoff
import app.caboose.data.AppDb
import app.caboose.folders.*
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopPage
import app.caboose.shop.ShopText
import app.caboose.shop.GiftOffers
import app.caboose.shop.GiftCalendarInfo
import app.caboose.shop.GiftDays
import app.caboose.shop.ShopBuild
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.watch.WatchDesk
import app.caboose.watch.WatchUiRules
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Assert.assertEquals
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
        WatchDesk.openHub.value = false
        WatchDesk.hubFilter.value = WatchUiRules.Filter.ALL
        WatchDesk.openWatch.value = null
        ShopDesk.watchOpen.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
        shop.clearGifts(); shop.clearRobots()
        GiftOffers.lines.value = emptyMap()
        Prefs.get(ctx).update { it.copy(shopGifts = false, giftCalendars = emptySet()) }
        ShopBuild.giftSeed(emptyList(), emptyList())
    }
    @After fun tidy() = runBlocking {
        shop.allPages().forEach { folders.drop(it.folderId) }
        folders.clear(); FolderDesk.start.value = null; Links.wanted.value = null
        WatchDesk.openHub.value = false
        WatchDesk.hubFilter.value = WatchUiRules.Filter.ALL
        WatchDesk.openWatch.value = null
        ShopDesk.watchOpen.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
        shop.clearGifts(); shop.clearRobots()
        GiftOffers.lines.value = emptyMap()
        Prefs.get(ctx).update { it.copy(shopGifts = false, giftCalendars = emptySet()) }
        ShopBuild.giftSeed(emptyList(), emptyList())
    }

    private fun withModel() {
        val prefs = app.caboose.data.Prefs.get(ctx)
        prefs.update { it.copy(servers = listOf(app.caboose.data.ModelServer(app.caboose.data.ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true) }
        app.caboose.agent.Catalog.put(app.caboose.data.ModelServer.FIRST, app.caboose.agent.SavedList(listOf(app.caboose.net.RhModel("auto", "text", "auto", alias = true, tools = true)), state = app.caboose.agent.ListState.Full), keep = false)
        app.caboose.ui.GatewayLink.set(app.caboose.data.ModelServer.FIRST, app.caboose.ui.Link.Ok, "1 model")
    }

    private fun addBox(address: String, provider: String) = runBlocking {
        val core = MailHub.accounts(ctx).save(MailAccount(address = address, imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "invented", provider = provider), "", System.currentTimeMillis())
        core.store.update { it.copy(read = true) }
    }

    private fun showShopping(): Long {
        val id = runBlocking { ShopDesk.start(ctx) }
        rule.setContent { CabooseTheme("light") { FolderPage(id) {} } }
        return id
    }

    @Test fun severalStartOff() {
        withModel(); addBox("lena.hartwig@mail.example", "Gmail"); addBox("lena@posteo.example", "Posteo")
        showShopping()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Find your orders in your mail?").fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(5_000) { rule.onAllNodes(isToggleable()).fetchSemanticsNodes().size == 2 }
        rule.onAllNodes(isToggleable()).fetchSemanticsNodes().indices.forEach { rule.onAllNodes(isToggleable())[it].assertIsOff() }
        rule.onNodeWithText("Find them").assertIsNotEnabled()
        rule.onNodeWithText("Gmail").assertExists()
        rule.onNodeWithText("Posteo").assertExists()
        rule.onNodeWithText("lena.hartwig@mail.example").assertExists()
        rule.onNodeWithText("lena@posteo.example").assertExists()
    }

    @Test fun findThemNeedsOneOn() {
        withModel(); addBox("lena.hartwig@mail.example", "Gmail"); addBox("lena@posteo.example", "Posteo")
        val id = showShopping()
        rule.waitUntil(5_000) { rule.onAllNodes(isToggleable()).fetchSemanticsNodes().size == 2 }
        rule.onNodeWithText("Find them").assertIsNotEnabled()
        rule.onAllNodes(isToggleable())[0].performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Find them") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(5_000) { runBlocking { FolderDesk.dao(ctx).one(id)!!.boxIds().isNotEmpty() } }
    }

    /** Marked received by mistake: Not here yet, Add tracking, Track the parcel, I have it, Undo. */
    @Test fun aReceivedOrderCanBePutBackOnItsWay() {
        val id = runBlocking { ShopBuild.apply(ctx, "order_came", "light", ChatVm(ctx.applicationContext as Application, SavedStateHandle())); shop.allPages().first { it.role == ShopPage.ORDER }.folderId }
        Links.wanted.value = null
        rule.setContent { CabooseTheme("light") { androidx.compose.foundation.layout.Box { FolderPage(id) {}; app.caboose.shop.OrderParcelHost() } } }
        fun there(t: String) = rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
        fun seen(t: String) { rule.waitUntil(10_000) { there(t) }; rule.onAllNodesWithText(t).onFirst().performScrollTo() }
        fun tap(t: String) { rule.waitUntil(10_000) { there(t) }; rule.onAllNodes(hasText(t) and hasClickAction()).onFirst().performClick() }
        seen("You said you have it")
        for (gone in listOf("I have it", "Not bought by me", "Order number", "Carrier")) assert(!there(gone)) { gone }
        assertEquals(1, rule.onAllNodesWithText("Received", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("parcel number", substring = true).fetchSemanticsNodes().size)
        seen("Not here yet"); tap("Not here yet")
        seen("With the carrier"); seen("Add tracking"); tap("Add tracking")
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).performTextInput("1Z999AA10123456784")
        tap("Save")
        seen("Track the parcel"); seen("I have it"); assert(!there("Not bought by me"))
        tap("I have it")
        seen("You said you have it"); assert(!there("Track the parcel"))
        tap("Undo")
        seen("Track the parcel"); seen("With the carrier")
        assertEquals(0L, runBlocking { shop.page(id)!!.receivedAt })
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
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Add").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Nothing watched yet. Caboose tells you when a price drops.").assertDoesNotExist()
        rule.onNodeWithText("No gift ideas yet.").assertDoesNotExist()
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

    /** A parcel number by hand: the carrier comes from its format, and the page then tracks the parcel on the carrier's own page. */
    @Test fun addTrackingByHandGivesTrackTheParcel() {
        var orderId = 0L
        runBlocking {
            val now = System.currentTimeMillis()
            val shoppingId = ShopDesk.start(ctx)
            val at = now - 86_400_000L
            orderId = folders.insert(Folder(name = "Marktfeld: Lumen Kettle K2", state = Folder.KEPT, createdAt = at, checkedAt = now, said = Folder.NONE))
            shop.putPage(ShopPage(folderId = orderId, role = ShopPage.ORDER, parentId = shoppingId, number = "", shop = ""))
            val m = folders.insertMail(FolderMail(folderId = orderId, account = "1", box = "all", uid = 1, sender = "service@paywell.example", senderName = "Paywell", subject = "Receipt for your payment", at = at,
                text = "You paid 1.350,00 € to Marktfeld.\nLumen Kettle K2\n", hosts = "paywell.example", place = FolderMail.IN, readAt = at))
            folders.insertEntries(listOf(FolderEntry(folderId = orderId, kind = "stage", value = "paid", quote = "You paid 1.350,00 € to Marktfeld.", sourceId = m, at = at)))
        }
        rule.setContent { CabooseTheme("light") { androidx.compose.foundation.layout.Box { FolderPage(orderId) {}; app.caboose.shop.OrderParcelHost() } } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Add tracking").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Track the parcel").assertDoesNotExist()
        rule.onNodeWithText("Add tracking").performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasSetTextAction() and hasContentDescription("Parcel number")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction() and hasContentDescription("Parcel number")).performTextInput("1Z999AA10123456784")
        rule.waitUntil(5_000) { rule.onAllNodesWithText("UPS, from the number's format").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Track the parcel").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("UPS, parcel number 1Z999AA10123456784").assertExists()
        rule.onNodeWithText("Add tracking").assertDoesNotExist()
    }

    @Test fun theOrderPageAfterWritingShowsMarkedAsAskedWithUndo() {
        var orderId = 0L
        runBlocking {
            val now = System.currentTimeMillis()
            val shoppingId = ShopDesk.start(ctx)
            val at = now - 3 * 86_400_000L
            orderId = folders.insert(Folder(name = "Voltwerk: Halden Arc 7700 16 GB", state = Folder.KEPT, createdAt = at, checkedAt = now, said = Folder.NONE))
            shop.putPage(ShopPage(folderId = orderId, role = ShopPage.ORDER, parentId = shoppingId, number = "VW-418833", shop = "voltwerk.example", lateAt = now))
            val m = folders.insertMail(FolderMail(folderId = orderId, account = "1", box = "all", uid = 1, sender = "orders@voltwerk.example", senderName = "Voltwerk", subject = "Your order is packed", at = at,
                text = "Order number: VW-418833\nStatus: Packed and ready for dispatch\n", hosts = "voltwerk.example", place = FolderMail.IN, readAt = at))
            folders.insertEntries(listOf(
                FolderEntry(folderId = orderId, kind = "number", label = "order", value = "VW-418833", quote = "Order number: VW-418833", sourceId = m, at = at),
                FolderEntry(folderId = orderId, kind = "stage", value = "packed", words = "Packed and ready for dispatch", quote = "Packed and ready for dispatch", sourceId = m, at = at),
            ))
        }
        rule.setContent { CabooseTheme("light") { FolderPage(orderId) {} } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Marked as asked").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Marked as asked").assertExists()
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(5_000) { runBlocking { shop.page(orderId)?.lateAt == 0L } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Marked as asked").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun anEmptyWatchingSectionIsOneLineAndOneButtonAndAPaypalOrderNamesNoAddress() {
        var id = 0L
        runBlocking {
            addBox("alex@example.com", "Fastmail")
            id = ShopDesk.start(ctx)
            shop.setFindAsked(id, ShopPage.ASK_NO)
            val now = System.currentTimeMillis()
            val oid = folders.insert(Folder(name = "Order: Gamma SSD 2 TB", state = Folder.KEPT, createdAt = now, checkedAt = now, said = Folder.NONE))
            shop.putPage(ShopPage(folderId = oid, role = ShopPage.ORDER, parentId = id, number = ""))
            val m = folders.insertMail(FolderMail(folderId = oid, account = "1", box = "all", uid = 1, sender = "service@paypal.example", senderName = "service@paypal.example", subject = "Receipt for your payment", at = now,
                text = "You paid 89.00 EUR.\nGamma SSD 2 TB\n", hosts = "paypal.example", place = FolderMail.IN, readAt = now))
            folders.insertEntries(listOf(
                FolderEntry(folderId = oid, kind = "stage", value = "paid", quote = "Receipt for your payment", sourceId = m, at = now),
                FolderEntry(folderId = oid, kind = "money", label = "paid", words = "PayPal", value = "89.00 EUR", quote = "You paid 89.00 EUR.", sourceId = m, at = now),
            ))
        }
        rule.setContent { CabooseTheme("light") { FolderPage(id) {} } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Gamma SSD 2 TB").fetchSemanticsNodes().isNotEmpty() }
        // A row never says how it was paid; the page of the order does.
        assertEquals(0, rule.onAllNodesWithText("PayPal", substring = true).fetchSemanticsNodes().size)
        rule.onNodeWithText("Nothing watched yet. Caboose tells you when a price drops.").assertDoesNotExist()
        rule.onNodeWithText("No gift ideas yet.").assertDoesNotExist()
        assertEquals(0, rule.onAllNodesWithText("service@", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun theTurnBannerShowsItsNoteAndDismisses() {
        var closed = false
        rule.setContent { CabooseTheme("light") {
            TurnBanner("Voltwerk's mail came from an address that takes no replies. Add the shop's address.") { closed = true }
        } }
        rule.onNodeWithText("Add the shop's address", substring = true).assertExists()
        rule.onNodeWithContentDescription("Dismiss").performClick()
        rule.runOnIdle { assert(closed) }
    }

    @Test fun theSeededLateOrderShowsAskVoltwerkAndWriteTheMailAtTheLargestFontScale() {
        lateinit var vmApp: AppVm
        runBlocking {
            val now = System.currentTimeMillis()
            val d = LocalDate.now()
            val core = MailHub.accounts(ctx).save(MailAccount(address = "alex@example.com", imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "invented", provider = "Fastmail"), "", now)
            core.store.update { it.copy(read = true) }
            val shoppingId = ShopDesk.start(ctx)
            val orderId = folders.insert(Folder(name = "Voltwerk: Halden Arc 7700 16 GB", state = Folder.KEPT, createdAt = now - 3 * 86_400_000L, checkedAt = now, said = Folder.NONE))
            shop.putPage(ShopPage(folderId = orderId, role = ShopPage.ORDER, parentId = shoppingId, number = "VW-418833", shop = "voltwerk.example", missingAt = now - 1000))
            val shopAt = d.minusDays(3).atTime(9, 12).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val carrierAt = d.minusDays(1).atTime(15, 10).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val m1 = folders.insertMail(FolderMail(folderId = orderId, account = core.id, box = "all", uid = 1, sender = "orders@voltwerk.example", senderName = "Voltwerk", subject = "Your Voltwerk order VW-418833", at = shopAt,
                text = "Order number: VW-418833\nStatus: Packed and ready for dispatch\nExpected delivery: ${ShopText.day(d.minusDays(1).toString())}\n", hosts = "voltwerk.example", place = FolderMail.IN, fits = "yes", byPerson = true, number = "VW-418833", readAt = shopAt))
            val m2 = folders.insertMail(FolderMail(folderId = orderId, account = core.id, box = "all", uid = 2, sender = "news@parcelway.example", senderName = "Parcelway", subject = "Parcel PW 0148 2271 9935", at = carrierAt,
                text = "Your parcel is on its way.\nParcel number: PW 0148 2271 9935\nPlease pay customs by today.\n", hosts = "parcelway.example", place = FolderMail.IN, fits = "yes", byPerson = true, number = "VW-418833", readAt = carrierAt))
            folders.insertEntries(listOf(
                FolderEntry(folderId = orderId, kind = "number", label = "order", value = "VW-418833", quote = "Order number: VW-418833", sourceId = m1, at = shopAt),
                FolderEntry(folderId = orderId, kind = "stage", value = "ordered", words = "Thank you for your order.", quote = "Order number: VW-418833", sourceId = m1, at = shopAt),
                FolderEntry(folderId = orderId, kind = "stage", value = "packed", words = "Packed and ready for dispatch", quote = "Packed and ready for dispatch", sourceId = m1, at = shopAt + 1000),
                FolderEntry(folderId = orderId, kind = "expect", value = d.minusDays(2).toString(), due = d.minusDays(1).toString(), quote = "Expected delivery: ${ShopText.day(d.minusDays(1).toString())}", sourceId = m1, at = shopAt),
                FolderEntry(folderId = orderId, kind = "number", label = "tracking", value = "PW 0148 2271 9935", who = "Parcelway", quote = "Parcel number: PW 0148 2271 9935", sourceId = m2, at = carrierAt),
                FolderEntry(folderId = orderId, kind = "act", value = "customs", words = "Please pay customs by today.", due = d.toString(), quote = "Please pay customs by today.", sourceId = m2, at = carrierAt),
            ))
        }
        rule.runOnIdle { vmApp = AppVm(ctx.applicationContext as android.app.Application).withPage() }
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) { CabooseTheme("light") {
                TimetableScreen(vmApp, Win(411, 900, 2f), onSettings = {}, onOpenChat = {})
            } }
        }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Ask Voltwerk about your order").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Ask Voltwerk about your order").assertExists()
        rule.onNodeWithText("Tell Voltwerk it did not come").assertExists()
        rule.onNodeWithText("Parcelway asks for customs").assertExists()
        rule.onAllNodesWithText("Write the mail").onFirst().assertExists()
        assertEquals(2, rule.onAllNodesWithText("I have it").fetchSemanticsNodes().size)
    }

    /** One tap starts the watch and opens its page, and Undo there leaves nothing of it. */
    @Test fun aSharedLinkIsWatchedWithOneTap() {
        val app = ctx.applicationContext as Application
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        // An address on the phone itself is never opened, so nothing is read here.
        val link = "http://127.0.0.1:1/product/tern-nv2"
        rule.runOnIdle {
            vmApp = AppVm(app).withPage()
            vmChat = ChatVm(app, SavedStateHandle()).withPage()
            // What is shared opens a new chat, away from the one that is open.
            vmChat.open("gift-ui-chat")
            Handoff.offer(Handoff.start(Handoff.ASK, link))
        }
        rule.setContent { CabooseTheme("light") {
            ChatScreen(vmChat, vmApp, onLibrary = null)
            WatchPageHost()
        } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Watch its price").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Watch its price").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(link, runBlocking { shop.priceWatches() }.single().link)
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(5_000) { runBlocking { shop.priceWatches() }.isEmpty() }
    }

    /** A name is typed, the sheet closes at once, and Your shopping links to Watching without duplicating the row. */
    @Test fun aWatchStartsFromANameWithOneField() {
        val id = runBlocking { ShopDesk.start(ctx).also { shop.setFindAsked(it, ShopPage.ASK_NO) } }
        rule.setContent { CabooseTheme("light") { FolderPage(id) {}; ShopWatchHost(); WatchPageHost(); app.caboose.watch.WatchHost(onOpenChat = {}, onOpenShop = {}) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Add a watch").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Add a watch").performScrollTo().performClick()
        val field = rule.onNodeWithContentDescription("What do you want to watch?")
        "DDR5 32GB für Café".forEach { field.performTextInput(it.toString()) }
        rule.onNodeWithText("Watch it").performClick()
        rule.waitUntil(5_000) { runBlocking { shop.priceWatches() }.singleOrNull()?.name == "DDR5 32GB für Café" }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Open in Watching").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, rule.onAllNodesWithText("DDR5 32GB für Café").fetchSemanticsNodes().size)
        rule.onNodeWithText("Open in Watching").performScrollTo().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("DDR5 32GB für Café").fetchSemanticsNodes().isNotEmpty() }
    }

    /** The page of a watch opened through Watching from Your shopping: take a shop out, set a price and stop, each with Undo. */
    @Test fun aWatchPageChangesAndEachChangeGoesBack() {
        val now = System.currentTimeMillis(); var w = 0L
        val id = runBlocking {
            val id = ShopDesk.start(ctx); shop.setFindAsked(id, ShopPage.ASK_NO)
            w = shop.insertPriceWatch(PriceWatch(folderId = id, name = "Orrin T3 headphones", words = "Orrin T3", kind = WatchRules.ONE, createdAt = now, nextDay = "2099-01-01"))
            for ((host, cents) in listOf("pixelmarkt.example" to 8490L, "bytehaus.example" to 9250L)) {
                val p = shop.insertWatch(ShopWatch(folderId = id, url = "https://$host/t3", host = host, title = "Orrin T3", createdAt = now, checkedAt = now, groupId = w))
                shop.insertPrice(ShopPrice(watchId = p, at = now, cents = cents, deliveryCents = 0))
            }
            id
        }
        fun await(t: String) = rule.waitUntil(8_000) { rule.onAllNodesWithText(t, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        rule.setContent { CabooseTheme("light") { FolderPage(id) {}; WatchPageHost(); app.caboose.watch.WatchHost(onOpenChat = {}, onOpenShop = {}) } }
        await("1 price watch in Watching"); rule.onNodeWithText("Open in Watching").performScrollTo().performClick()
        await("at Pixelmarkt, 2 shops"); rule.onNodeWithText("Orrin T3 headphones").performScrollTo().performClick()
        await("Watching 2 shops"); rule.onNodeWithContentDescription("Take out Bytehaus").performScrollTo().performClick()
        await("Taken out: Bytehaus"); assertEquals(1, runBlocking { shop.pagesOf(w) }.count { it.state == ShopWatch.ON }); rule.onNodeWithText("Undo").performClick(); await("Watching 2 shops")
        rule.onNodeWithText("Set a price").performScrollTo().performClick(); rule.onNodeWithContentDescription("It costs this or less").performTextInput("80 €"); rule.onNodeWithText("Set the price").performClick()
        await("costs 80"); assertEquals(8000L, runBlocking { shop.priceWatch(w) }!!.targetCents); rule.onNodeWithText("Undo").performClick(); await("clearly cheaper")
        rule.onNodeWithText("Stop watching").performScrollTo().performClick(); await("Stopped: Orrin T3"); rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(5_000) { runBlocking { shop.priceWatch(w) }!!.state == ShopWatch.ON }
    }

    @Test fun turnOnGiftOfferPickCalendarAndSeeGiftInYourTurn() {
        val app = ctx.applicationContext as Application
        val d = LocalDate.now()
        val events = listOf(GiftDays.Event("1", "mia", "Mia's birthday", d.plusDays(10).toString(), true, true))
        val calendars = listOf(GiftCalendarInfo(1L, "Family", "", true), GiftCalendarInfo(2L, "Holidays", "", false))
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        var answerId = 0L
        runBlocking {
            ShopBuild.giftSeed(calendars, events)
            val now = System.currentTimeMillis()
            val cid = "gift-ui-chat"
            val dao = AppDb.get(ctx).dao()
            dao.deleteMessages(cid); dao.deleteConversation(cid)
            dao.upsert(Conversation(cid, "Mia's birthday", now - 60_000, now))
            dao.insert(Message(conversationId = cid, role = "user", content = "When is Mia's birthday?", createdAt = now - 50_000))
            answerId = dao.insert(Message(conversationId = cid, role = "assistant", content = "Mia's birthday is on Sat 16 Jan.", createdAt = now - 40_000))
            GiftOffers.lines.value = mapOf(cid to GiftOffers.Line(answerId))
        }
        val turn = mutableStateOf(false)
        rule.runOnIdle {
            vmApp = AppVm(app).withPage()
            vmChat = ChatVm(app, SavedStateHandle()).withPage()
            vmChat.open("gift-ui-chat")
        }
        rule.setContent { CabooseTheme("light") {
            if (!turn.value) {
                ChatScreen(vmChat, vmApp, onLibrary = null)
                GiftCalendarHost()
            } else {
                TimetableScreen(vmApp, Win(411, 900, 1f), onSettings = {}, onOpenChat = {})
            }
        } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Turn it on").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Turn it on").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Holidays").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Holidays").performClick()
        rule.onNodeWithText("Done").performClick()
        rule.waitUntil(5_000) { runBlocking { Prefs.get(ctx).value.shopGifts && Prefs.get(ctx).value.giftCalendars == setOf(1L, 2L) } }
        rule.runOnIdle { turn.value = true }
        // Ten days ahead, so the gift is the first thing of Later, which opens with a tap.
        rule.waitUntil(5_000) { rule.onAllNodesWithText("A gift: Mia's birthday", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Show all").performClick()
        rule.onAllNodesWithText("A gift: Mia's birthday", substring = true).assertCountEquals(2)
        // The end-of-year row stands from 1 to 25 December only. GiftDays has the tests of its days.
    }
}
