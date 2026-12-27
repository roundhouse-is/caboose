package app.caboose.shop

import android.content.Context
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPapers
import app.caboose.folders.FolderStart
import app.caboose.mail.AccountKind
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.mail.MailState
import app.caboose.mail.Mime
import app.caboose.net.RhModel
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Debug builds only: invents the shopping seeds for screenshots (`seed_shop`, `seed_shop_theme`). */
object ShopBuild {
    private var uid = 9000L
    private var seedGiftCalendars: List<GiftCalendarInfo>? = null
    private var seedGiftEvents: List<GiftDays.Event>? = null
    fun giftCalendars(ctx: Context): List<GiftCalendarInfo>? = seedGiftCalendars
    fun giftEvents(ctx: Context): List<GiftDays.Event>? = seedGiftEvents
    fun giftSeed(calendars: List<GiftCalendarInfo>, events: List<GiftDays.Event>) { seedGiftCalendars = calendars; seedGiftEvents = events }
    private val zone get() = ZoneId.systemDefault()
    private fun at(d: LocalDate, h: Int, m: Int): Long = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun today(): LocalDate = LocalDate.now()

    suspend fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm): String = withContext(Dispatchers.IO) {
        val prefs = Prefs.get(ctx)
        val before = prefs.value
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true, theme = theme ?: it.theme, shopNoticeDay = "", shopSearchDay = today().toString(), searchBy = app.caboose.agent.SearchKind.BuiltIn.id, searchOff = emptySet(), saidIn = app.caboose.data.PersonLanguage.name(before)) }
        Catalog.put(ModelServer.FIRST, SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = ListState.Full), keep = false)
        runCatching { app.caboose.ui.GatewayLink.set(ModelServer.FIRST, app.caboose.ui.Link.Ok, "1 model") }
        ShopOffer.lines.value = emptyMap()
        GiftOffers.lines.value = emptyMap()
        GiftDesk.calendarSheet.value = false
        seedGiftCalendars = null
        seedGiftEvents = null
        ShopDesk.dealOpen.value = null
        ShopDesk.watchOpen.value = null
        ShopDesk.returnOrder.value = null
        ShopDesk.addWatch.value = false
        ShopDesk.begun.value = null
        ShopDesk.ended.value = null
        PriceWatches.live.value = emptyMap()
        OrderParcelUi.open.value = null
        ShopSpend.listOpen.value = false
        ShopSpend.moved.value = emptyMap()
        FolderDesk.start.value = null
        clear(ctx)
        val db = AppDb.get(ctx)
        fun seedBox() {
            val mails = MailHub.accounts(ctx)
            mails.all.toList().forEach { mails.remove(it.id) }
            val a = mails.save(MailAccount(kind = AccountKind.imap_password, address = "alex@example.com", imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "pass", provider = "Example"), target = "", now = System.currentTimeMillis())
            a.setState(MailState.Connected, System.currentTimeMillis())
        }
        when (mode) {
            "start" -> { FolderDesk.start.value = FolderStart(step = 1); "start" }
            "empty" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                "folder:$id"
            }
            "find", "find_keeping", "find_kept" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_YES)
                val third = today().minusDays(4)
                fun mails(n: Int, sender: String, name: String, subject: String, day: LocalDate) = (1..n).map { i ->
                    FolderMail(account = "1", box = "all", uid = ++uid, sender = sender, senderName = name, subject = "$subject ($i)", at = at(day, 9 + i, 0), text = "$subject update $i.")
                }
                val card = ShopFind.Card(listOf(
                    ShopFind.Candidate("a", "Voltwerk", "voltwerk.example", "VW-418833", "Halden Arc 7700 16 GB", today().minusDays(3).toString(), mails(3, "orders@voltwerk.example", "Voltwerk", "Order VW-418833", today().minusDays(3)), false),
                    ShopFind.Candidate("b", "Fjellbrook", "fjellbrook.example", "FB-20931", "Merino socks, 3 pairs", today().minusDays(8).toString(), mails(2, "orders@fjellbrook.example", "Fjellbrook", "Order FB-20931", today().minusDays(8)), false),
                    ShopFind.Candidate("c", "Bytehaus", "bytehaus.example", "BH-77120", "Lumen P5 1 TB", third.toString(), mails(2, "orders@bytehaus.example", "Bytehaus", "Order BH-77120", third), false),
                    ShopFind.Candidate("d", "Kornhaus", "kornhaus.example", "", "Espresso beans 1 kg", today().minusDays(5).toString(), mails(1, "shop@kornhaus.example", "Kornhaus", "Payment received", today().minusDays(5)), true, why = "number"),
                ), 8)
                if (mode == "find_kept") {
                    seedVw(ctx, id); seedFjellbrook(ctx, id); seedLumenOrder(ctx, id)
                    ShopFind.state.value = mapOf(id to ShopFind.Found(kept = ShopFind.keptLine(3)))
                } else ShopFind.state.value = mapOf(id to ShopFind.Found(card = card, keeping = if (mode == "find_keeping") 3 else 0))
                "folder:$id"
            }
            // Three kept orders that are one, from before mails of one order were joined: they merge when the folder opens.
            "merged" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                seedVw(ctx, id)
                val d = today()
                listOf(Triple(d.minusDays(4), "Order confirmed", "ordered"), Triple(d.minusDays(4), "Payment received", "paid"), Triple(d.minusDays(2), "Your order is packed", "packed")).forEach { (day, subject, step) ->
                    val when_ = at(day, if (step == "paid") 11 else 9, 30)
                    val oid = newOrderFolder(ctx, id, "Kornhaus", "Espresso beans 1 kg", "", "kornhaus.example", when_)
                    val m = addMail(ctx, oid, "shop@kornhaus.example", "Kornhaus", subject, when_, "$subject\nEspresso beans 1 kg, 1 x 18.90 EUR\n", "kornhaus.example")
                    entry(oid, "stage", value = step, quote = subject, sourceId = m, at = when_)
                }
                "folder:$id"
            }
            // An order paid through PayPal whose shop no mail named, and no watch: the row says how it was paid, and Watching has one line.
            "paypal" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val when_ = at(today().minusDays(1), 11, 30)
                val oid = newOrderFolder(ctx, id, ShopOrders.UNKNOWN, "Gamma SSD 2 TB", "", "", when_)
                val m = addMail(ctx, oid, "service@paypal.example", "service@paypal.example", "Receipt for your payment", when_, "You paid 89.00 EUR.\nGamma SSD 2 TB\n", "paypal.example")
                entry(oid, "stage", value = "paid", quote = "Receipt for your payment", sourceId = m, at = when_)
                entry(oid, "money", label = "paid", words = "PayPal", value = "89.00 EUR", quote = "You paid 89.00 EUR.", sourceId = m, at = when_)
                "folder:$id"
            }
            "folder" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                seedVw(ctx, id)
                seedFjellbrook(ctx, id)
                seedLumenOrder(ctx, id)
                val deal = seedDealWatch(ctx, id)
                seedSecondWatch(ctx, id)
                "folder:$id"
            }
            // A camera paper of a carrier's customer receipt, as the phone read it: upright after a turn, or too poorly to show.
            "paper_turned", "paper_poor" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val now = System.currentTimeMillis(); val poor = mode == "paper_poor"
                val words = if (poor) "" else "Paketdienst Beispiel GmbH\nKundenbeleg Nummer 4711\nAbsender Muster Handel\nEmpfaenger Erika Beispiel\nGewicht 2,4 kg\nZustellung Donnerstag 14 Uhr\nEntgelt Paket 5,90 EUR\nSumme 5,90 EUR"
                val row = FolderPapers.added(id, FolderMail.CAMERA, "Customer receipt", now, words).copy(filesAt = now, readAt = now, reader = if (poor) app.caboose.scan.Reader.POOR else if (mode == "paper_turned") app.caboose.scan.Reader.PHONE else app.caboose.scan.Reader.SERVER)
                FolderDesk.openPaper.value = FolderDesk.dao(ctx).insertMail(row)
                "folder:$id"
            }
            "order" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val oid = seedVw(ctx, id)
                "folder:$oid"
            }
            // As an earlier version kept it: marked received on the day it was sent, the article as its parcel number and a token as its order number.
            "order_came" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val ordered = at(today().minusDays(2), 18, 40); val sent = at(today(), 7, 5); val linkCode = "12ab12ab12ab12ab12ab12ab12ab12ab"
                val oid = newOrderFolder(ctx, id, "kerzenhof.example", "12 x candle, white", linkCode, "kerzenhof.example", ordered, foundAt = sent)
                val m1 = addMail(ctx, oid, "shop@kerzenhof.example", "kerzenhof.example", "Thank you", ordered, "Thank you for your order.\n12 x candle, white: 23.90 EUR\nSee it here: https://kerzenhof.example/o/$linkCode\n", "kerzenhof.example")
                val m2 = addMail(ctx, oid, "shop@kerzenhof.example", "kerzenhof.example", "Your order was sent", sent, "Your order is on its way.\n12 x candle, white\nSee it here: https://kerzenhof.example/o/$linkCode\n", "kerzenhof.example")
                entry(oid, "number", label = "order", value = linkCode, quote = linkCode, sourceId = m1, at = ordered)
                entry(oid, "stage", value = "ordered", quote = "Thank you for your order.", sourceId = m1, at = ordered)
                entry(oid, "item", label = "12", words = "12 x candle, white", value = "23.90 EUR", quote = "12 x candle, white: 23.90 EUR", sourceId = m1, at = ordered)
                entry(oid, "stage", value = "carrier", quote = "Your order is on its way.", sourceId = m2, at = sent)
                entry(oid, "number", label = "tracking", value = "12 x candle, white", quote = "12 x candle, white", sourceId = m2, at = sent)
                ShopDesk.markReceived(ctx, oid)
                "folder:$oid"
            }
            // A marketplace order paid through a payment service, read from its receipt: no seller domain, no order number.
            "order_paid", "order_track" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val when_ = at(today().minusDays(1), 18, 40)
                val oid = newOrderFolder(ctx, id, "Marktfeld", "Lumen Kettle K2", "", "", when_)
                val text = "You paid 1.350,00 € to Marktfeld.\nLumen Kettle K2, condition: new\nQuantity: 1\nAmount: 1.344,00 €\nDelivery: 6,00 €\n"
                val m = addMail(ctx, oid, "service@paywell.example", "Paywell", "Receipt for your payment", when_, text, "paywell.example")
                entry(oid, "stage", value = "paid", quote = "You paid 1.350,00 € to Marktfeld.", sourceId = m, at = when_)
                entry(oid, "item", label = "1", words = "Lumen Kettle K2", value = "1.344,00 €", quote = "Amount: 1.344,00 €", sourceId = m, at = when_)
                entry(oid, "money", label = "delivery", value = "6,00 €", quote = "Delivery: 6,00 €", sourceId = m, at = when_)
                entry(oid, "money", label = "paid", words = "Paywell", value = "1.350,00 €", quote = "You paid 1.350,00 € to Marktfeld.", sourceId = m, at = when_)
                if (mode == "order_track") OrderParcelUi.open.value = oid
                "folder:$oid"
            }
            "order_more" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val oid = seedVw(ctx, id)
                val fdao = FolderDesk.dao(ctx)
                fdao.setSaid(oid, "Packed at Voltwerk, not yet with Parcelway. Voltwerk expects delivery between Mon 21 and Wed 23 Dec.")
                val paperId = fdao.insertMail(FolderMail(folderId = oid, account = "", box = app.caboose.folders.FolderPapers.BOX, uid = 0, sender = "orders@voltwerk.example", senderName = "Voltwerk", subject = "Invoice VW-418833.pdf", at = System.currentTimeMillis(), text = "Invoice for order VW-418833", place = FolderMail.IN, paper = FolderMail.ATTACHED, readAt = System.currentTimeMillis(), filesAt = System.currentTimeMillis()))
                val fileId = fdao.insertFile(app.caboose.folders.FolderFile(folderId = oid, mailId = paperId, name = "Invoice VW-418833.pdf", mime = app.caboose.folders.FolderFile.PDF, size = 12_000))
                fdao.setPaper(paperId, fileId)
                val screened = fdao.one(oid) ?: error("order")
                val trackId = fdao.insert(Folder(name = screened.shown, state = Folder.KEPT, createdAt = System.currentTimeMillis(), checkedAt = System.currentTimeMillis()))
                ShopDesk.dao(ctx).setTrackId(oid, trackId)
                "folder:$oid"
            }
            "asked" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val oid = seedVw(ctx, id)
                val d = today()
                val fdao = FolderDesk.dao(ctx)
                fdao.entriesOnce(oid).filter { it.kind == "expect" }.maxByOrNull { it.at }?.let { fdao.updateEntries(listOf(it.copy(value = d.minusDays(2).toString(), due = d.minusDays(1).toString()))) }
                ShopDesk.dao(ctx).setLateAt(oid, System.currentTimeMillis())
                "folder:$oid"
            }
            "noreply" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val oid = seedVw(ctx, id)
                val d = today()
                val fdao = FolderDesk.dao(ctx)
                fdao.entriesOnce(oid).filter { it.kind == "expect" }.maxByOrNull { it.at }?.let { fdao.updateEntries(listOf(it.copy(value = d.minusDays(2).toString(), due = d.minusDays(1).toString()))) }
                fdao.updateMails(fdao.mailsOnce(oid).map { m ->
                    if (!m.own && !m.isPaper && Mime.domain(m.sender).equals("voltwerk.example", true)) m.copy(sender = "no-reply@voltwerk.example") else m
                })
                "timetable"
            }
            "delivered" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val oid = seedFjellbrook(ctx, id)
                "folder:$oid"
            }
            "waiting", "waiting_row", "waiting_page" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val d = today()
                val created = at(d, 14, 5)
                val oid = FolderDesk.dao(ctx).insert(Folder(name = "Receipt", state = Folder.KEPT, createdAt = created, checkedAt = created, said = Folder.NONE))
                val png = android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=", android.util.Base64.DEFAULT)
                val key = java.security.MessageDigest.getInstance("SHA-256").digest(png).joinToString("") { "%02x".format(it) }
                ShopDesk.dao(ctx).putPage(ShopPage(folderId = oid, role = ShopPage.ORDER, parentId = id, number = "", shop = "", receiptKey = key))
                val tmp = java.io.File(ctx.cacheDir, "seed-waiting-receipt.png").apply { writeBytes(png) }
                app.caboose.folders.FolderFiles.add(ctx, oid, FolderMail.SHARED, listOf(android.net.Uri.fromFile(tmp)), "receipt.png", rest = false)
                tmp.delete()
                ShopDesk.dao(ctx).insertWaiting(WaitingItem(kind = WaitingDesk.RECEIPT, ref = oid, key = "seed-waiting", since = created, failures = 0, nextAt = System.currentTimeMillis() + 86_400_000L))
                if (mode == "waiting_page") "folder:$oid" else "folder:$id"
            }
            "receipt" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val d = today()
                val created = at(d, 10, 0)
                val oid = newOrderFolder(ctx, id, "Kornhaus", "Desk lamp", "", "", created)
                ctxRef = ctx
                val text = "Kornhaus GmbH\nReceipt\n${ShopText.day(d.toString())}\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\nPaid by card ending 4417\n"
                val pid = FolderDesk.dao(ctx).insertMail(FolderMail(folderId = oid, account = "", box = app.caboose.folders.FolderPapers.BOX, uid = ++uid, sender = "", senderName = "Kornhaus", subject = "Receipt", at = created,
                    text = text, place = FolderMail.IN, byPerson = true, paper = FolderMail.CAMERA, filesAt = created, readAt = created))
                val fid = FolderDesk.dao(ctx).insertFile(app.caboose.folders.FolderFile(folderId = oid, mailId = pid, name = "Receipt.jpg", mime = "image/jpeg", size = 12000))
                FolderDesk.dao(ctx).setPaper(pid, fid)
                entry(oid, "stage", value = "received", words = "Your receipt", quote = "Your receipt", sourceId = pid, at = created)
                entry(oid, "item", label = "1", words = "Desk lamp", value = "24.90 EUR", quote = "Desk lamp, 1 x 24.90 EUR", sourceId = pid, at = created)
                entry(oid, "money", label = "paid", words = "card ending 4417", value = "24.90 EUR", quote = "Total 24.90 EUR", sourceId = pid, at = created)
                FolderDesk.dao(ctx).setSaid(oid, Folder.NONE)
                "folder:$oid"
            }
            "share" -> {
                seedBox()
                ShopOffer.lines.value = emptyMap()
                app.caboose.surfaces.Handoff.offer(app.caboose.surfaces.Handoff.start(app.caboose.surfaces.Handoff.ASK, "https://bytehaus.example/p/tern-nv2-2tb"))
                "chat"
            }
            "shops", "items", "watch_cheaper", "watch_none", "watch_silent", "watch_off", "watch_doubt", "watch_broad", "watch_link", "watch_apart", "watches", "add_watch", "watch_card", "watch_card_looking", "piece", "draft" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                seedWatches(ctx, id, mode, chat)
            }
            "alert", "alert_row" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val dao = ShopDesk.dao(ctx)
                val d = today()
                val w = seedWatch(ctx, id, "Tern NV2 2 TB", WatchRules.ONE, listOf(Shop("pixelmarkt.example", "Tern NV2 2 TB", listOf(9990, 9900, 8490), 0)))
                val wid = dao.pagesOf(w).first().id
                dao.insertAlert(ShopAlert(watchId = wid, mailKey = "seed-alert", sender = "alerts@idealo.example", title = "Your price alarm: Tern NV2 SSD 2TB now 86.49 €", currency = "EUR", state = ShopAlert.ASKED, cents = 8649, at = at(d, 6, 58)))
                if (mode == "alert") ShopDesk.watchOpen.value = w
                "folder:$id"
            }
            "listing" -> {
                seedBox()
                prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse"))) }
                val now = System.currentTimeMillis()
                val dao = db.dao(); val cid = "seed-shop-chat"
                dao.deleteMessages(cid); dao.deleteConversation(cid)
                dao.upsert(Conversation(cid, "Listing check", now - 60_000L, now))
                dao.insert(Message(conversationId = cid, role = "user", content = "Check this listing: marktplatz.example/a/2231907", createdAt = now - 50_000L))
                dao.insert(Message(conversationId = cid, role = "assistant", kind = "text", content = "I checked the listing for warning signs.", createdAt = now - 40_000L))
                val note = ShopListingNote(
                    title = "\"Tern NV2 2 TB NEU OVP\"", price = ShopText.money(3900), place = "Harrowmere", host = "marktplatz.example", url = "https://marktplatz.example/a/2231907",
                    lines = listOf(
                        ShopListingNote.Line("Stop", "It asks for PayPal Friends: \"nur PayPal Freunde\"."),
                        ShopListingNote.Line("Ask", "The seller joined 12 days ago, with no ratings."),
                        ShopListingNote.Line("Seen", "A private seller: no 14-day return and no legal guarantee"),
                        ShopListingNote.Line("Seen", "Paying outside the marketplace loses its buyer protection"),
                    ), at = now,
                )
                dao.insert(Message(conversationId = cid, role = "system", kind = ShopListingNote.KIND, content = note.encode(), createdAt = now - 30_000L))
                chat.open(cid)
                "chat"
            }
            "chat" -> {
                seedBox()
                prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse"))) }
                val now = System.currentTimeMillis()
                val dao = db.dao(); val cid = "seed-shop-chat"
                dao.deleteMessages(cid); dao.deleteConversation(cid)
                dao.upsert(Conversation(cid, "Voltwerk order", now - 60_000L, now))
                dao.insert(Message(conversationId = cid, role = "user", content = "Where is my Voltwerk order VW-418833?", createdAt = now - 50_000L))
                val ans = dao.insert(Message(conversationId = cid, role = "assistant", content = "Voltwerk packed your order on Thu 17 Dec. Parcelway will take it from there. Voltwerk expects delivery between Mon 21 and Wed 23 Dec.", createdAt = now - 40_000L))
                val d = today()
                val mail = FolderMail(id = 1, account = "1", box = "all", uid = ++uid, sender = "orders@voltwerk.example", senderName = "Voltwerk", subject = "Your Voltwerk order VW-418833", at = at(d.minusDays(3), 9, 12),
                    text = vwText(d), hosts = "voltwerk.example", place = FolderMail.IN, fits = "yes", byPerson = true, number = "VW-418833", readAt = now)
                ShopOffer.lines.value = mapOf(cid to ShopOffer.Line(answer = ans, mail = "seed", state = ShopOffer.State.OFFER, shop = "Voltwerk", domain = "voltwerk.example", number = "VW-418833", item = "Halden Arc 7700 16 GB", mails = listOf(mail)))
                chat.open(cid)
                "chat"
            }
            "chat_card" -> {
                seedBox()
                prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse"))) }
                val now = System.currentTimeMillis()
                val dao = db.dao(); val cid = "seed-shop-chat"
                dao.deleteMessages(cid); dao.deleteConversation(cid)
                dao.upsert(Conversation(cid, "Voltwerk order", now - 60_000L, now))
                dao.insert(Message(conversationId = cid, role = "user", content = "Where is my Voltwerk order VW-418833?", createdAt = now - 50_000L))
                val ans = dao.insert(Message(conversationId = cid, role = "assistant", content = "Voltwerk packed your order on Thu 17 Dec. Parcelway will take it from there. Voltwerk expects delivery between Mon 21 and Wed 23 Dec.", createdAt = now - 40_000L))
                val d = today()
                val mail = FolderMail(id = 1, account = "1", box = "all", uid = ++uid, sender = "orders@voltwerk.example", senderName = "Voltwerk", subject = "Your Voltwerk order VW-418833", at = at(d.minusDays(3), 9, 12),
                    text = vwText(d), hosts = "voltwerk.example", place = FolderMail.IN, fits = "yes", byPerson = true, number = "VW-418833", readAt = now)
                ShopOffer.lines.value = mapOf(cid to ShopOffer.Line(
                    answer = ans, mail = "seed", state = ShopOffer.State.OFFER, shop = "Voltwerk", domain = "voltwerk.example", number = "VW-418833", item = "Halden Arc 7700 16 GB", mails = listOf(mail),
                    step = "packed", stepLabel = "Packed", stepWords = "Packed and ready for dispatch", parcel = "PW 0148 2271 9935", carrier = "Parcelway",
                    trackUrl = "https://parcelway.example/track?parcel=PW014822719935",
                ))
                chat.open(cid)
                "chat"
            }
            "deal" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val deal = seedDealWatch(ctx, id)
                postNotice(ctx, deal)
                ShopDesk.dealOpen.value = deal
                "folder:$id"
            }
            // Food and rides (docs/design/shopping.md): the folder with three orders after the row fixes and the quiet part, the list, a meal, a ride,
            // the receipt of the once re-sort, an order fixed, and a trip that links the food and rides of its days.
            "food", "food_list", "food_page", "ride_page", "food_moved", "order_fixed", "food_trip" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                ShopDesk.dao(ctx).setSortedAt(id, System.currentTimeMillis())
                val boltbox = seedFoodOrders(ctx, id)
                val spends = seedFoodRides(ctx, id)
                when (mode) {
                    "food_list" -> { ShopSpend.listOpen.value = true; "folder:$id" }
                    "food_page" -> "folder:${spends.first()}"
                    "ride_page" -> "folder:${spends[1]}"
                    "food_moved" -> { ShopSpend.moved.value = mapOf(id to spends.take(4)); "folder:$id" }
                    "order_fixed" -> "folder:$boltbox"
                    "food_trip" -> {
                        listOf(Triple("2027-03-18", "Bairro Kitchen", "Bacalhau box"), Triple("2027-03-19", "Tuktuk Go", ""), Triple("2027-03-20", "Bairro Kitchen", "Pastel box")).forEachIndexed { i, (day, shop, item) ->
                            val d = LocalDate.parse(day)
                            if (item.isEmpty()) seedSpend(ctx, id, ShopPage.RIDE, shop, "rides@tuktukgo.example", shop, d, 21, 5, emptyList(), "14.20 EUR", "card ending 4417", from = "Rua das Flores 14", to = "Alfama Viewpoint")
                            else seedSpend(ctx, id, ShopPage.FOOD, shop, "orders@dashly.example", "Dashly", d, 19, 10 + i, listOf(item to "18.40 EUR"), "21.30 EUR", "Google Pay")
                        }
                        "folder:${app.caboose.agent.TripBuild.apply(ctx, "", theme)}"
                    }
                    else -> "folder:$id"
                }
            }
            "turn" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                seedVw(ctx, id, expectedToday = true)
                seedFjellbrook(ctx, id)
                seedDealWatch(ctx, id)
                "timetable"
            }
            "late" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val oid = seedVw(ctx, id)
                val d = today()
                val fdao = FolderDesk.dao(ctx)
                ctxRef = ctx
                val mails = fdao.mailsOnce(oid)
                val carrierMail = mails.firstOrNull { Mime.domain(it.sender).endsWith("parcelway.example") } ?: mails.first()
                val expect = fdao.entriesOnce(oid).filter { it.kind == "expect" }.maxByOrNull { it.at }
                if (expect != null) fdao.updateEntries(listOf(expect.copy(value = d.minusDays(2).toString(), due = d.minusDays(1).toString())))
                fdao.updateEntries(fdao.entriesOnce(oid).filter { it.kind == "returns" }.map { it.copy(fix = FolderEntry.GONE) })
                ShopDesk.dao(ctx).setMissingAt(oid, at(d, 9, 0))
                entry(oid, "act", value = "customs", words = "Please pay customs by today.", due = d.toString(), quote = "Please pay customs by today.", sourceId = carrierMail.id, at = at(d, 8, 0))
                entry(oid, "event", label = "not_come", words = "You said it did not come, ${ShopText.day(d.toString())}", quote = "You said it did not come", sourceId = 0, at = at(d, 9, 0))
                "timetable"
            }
            "gift_offer" -> {
                seedBox()
                prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse")), shopGifts = false) }
                val now = System.currentTimeMillis()
                val dao = db.dao(); val cid = "seed-gift-chat"
                dao.deleteMessages(cid); dao.deleteConversation(cid)
                dao.upsert(Conversation(cid, "Mia's birthday", now - 60_000L, now))
                dao.insert(Message(conversationId = cid, role = "user", content = "When is Mia's birthday?", createdAt = now - 50_000L))
                val ans = dao.insert(Message(conversationId = cid, role = "assistant", content = "Mia's birthday is on Sat 16 Jan.", createdAt = now - 40_000L))
                giftSeeds()
                GiftOffers.lines.value = mapOf(cid to GiftOffers.Line(ans))
                prefs.update { it.copy(suggestionLedger = it.suggestionLedger.recordShown(app.caboose.suggestions.SuggestionKind.Gifts.id, now, cid, ans.toString())) }
                chat.open(cid)
                "chat"
            }
            "gift_turn" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                giftSeeds()
                prefs.update { it.copy(shopGifts = true, giftCalendars = setOf(1L)) }
                "timetable"
            }
            "gift_calendars" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                giftSeeds()
                prefs.update { it.copy(shopGifts = true, giftCalendars = setOf(1L)) }
                GiftDesk.calendarSheet.value = true
                "timetable"
            }
            "gift_settings" -> {
                giftSeeds()
                prefs.update { it.copy(shopGifts = true, giftCalendars = setOf(1L)) }
                "settings:Your shopping"
            }
            "gift_stopped" -> {
                giftSeeds()
                prefs.update { it.copy(shopGifts = true, giftCalendars = setOf(1L)) }
                val folder = ShopOrders.ensureShopping(ctx)
                val now = System.currentTimeMillis()
                listOf(Triple(ShopGift.BIRTHDAY, "Noah Lindqvist's birthday", "1:noah"), Triple(ShopGift.BIRTHDAY, "Wedding anniversary", "1:wedding"),
                    Triple(ShopGift.CHRISTMAS, GiftDays.END_TITLE, GiftDays.END_KEY)).forEachIndexed { i, (occasion, title, key) ->
                    GiftDesk.dao(ctx).insertGift(ShopGift(folderId = folder, occasion = occasion, title = title, day = "", eventKey = key, person = GiftStop.person(title),
                        idea = "", price = "", link = "", state = ShopGift.STOP, createdAt = now - 1000L * (3 - i)))
                }
                "settings:Your shopping"
            }
            "gift_ideas" -> {
                seedBox()
                prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse"))) }
                val now = System.currentTimeMillis()
                val dao = db.dao(); val cid = "seed-gift-chat"
                dao.deleteMessages(cid); dao.deleteConversation(cid)
                dao.upsert(Conversation(cid, "Gift ideas for Mia", now - 60_000L, now))
                dao.insert(Message(conversationId = cid, role = "user", content = "Gift ideas for Mia's birthday on Sat 16 Jan", createdAt = now - 50_000L))
                dao.insert(Message(conversationId = cid, role = "assistant", content = "Here are a few ideas for Mia. Keep any you like.", createdAt = now - 40_000L))
                val day = nextBirthdayDay()
                val target = GiftTarget(ShopGift.BIRTHDAY, "Mia's birthday", day.toString(), "cal1:mia", "")
                val note = ShopIdeasNote(
                    forWhom = "Mia", occasion = target.occasion, title = target.title, day = target.day, eventKey = target.eventKey, person = target.person, at = now,
                    ideas = listOf(
                        ShopIdeasNote.Idea("Blue enamel moka pot", "30 to 40 €", "https://pixelmarkt.example/moka-blue", from = "search"),
                        ShopIdeasNote.Idea("Merino hiking socks", "18 to 24 €", "https://fjellbrook.example/merino-socks", from = "search"),
                        ShopIdeasNote.Idea("Star map of her birthday", "25 to 35 €", ""),
                    ),
                )
                dao.insert(Message(conversationId = cid, role = "system", kind = ShopIdeasNote.KIND, content = note.encode(), createdAt = now - 30_000L))
                GiftChats.mark(ctx, cid, target)
                giftSeeds()
                chat.open(cid)
                "chat"
            }
            "gift_lists" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val dao = ShopDesk.dao(ctx)
                val now = System.currentTimeMillis()
                val day = nextBirthdayDay().toString()
                dao.insertGift(ShopGift(folderId = id, occasion = ShopGift.BIRTHDAY, title = "Mia's birthday", day = day, eventKey = "cal1:mia", person = "", idea = "Blue enamel moka pot", price = "34 €", link = "https://pixelmarkt.example/moka-blue", state = ShopGift.IDEA, createdAt = now - 5000))
                dao.insertGift(ShopGift(folderId = id, occasion = ShopGift.BIRTHDAY, title = "Mia's birthday", day = day, eventKey = "cal1:mia", person = "", idea = "Merino hiking socks", price = "18 to 24 €", link = "https://fjellbrook.example/merino-socks", state = ShopGift.BOUGHT, createdAt = now - 4000))
                val christmas = run { val d = today(); if (d.isAfter(LocalDate.of(d.year, 12, 25))) LocalDate.of(d.year + 1, 12, 25).toString() else LocalDate.of(d.year, 12, 25).toString() }
                dao.insertGift(ShopGift(folderId = id, occasion = ShopGift.CHRISTMAS, title = GiftDays.END_TITLE, day = christmas, eventKey = "christmas", person = "", idea = "Harbour Lanterns board game", price = "29 €", link = "https://bytehaus.example/harbour-lanterns", state = ShopGift.IDEA, createdAt = now - 3000))
                dao.insertGift(ShopGift(folderId = id, occasion = ShopGift.CHRISTMAS, title = GiftDays.END_TITLE, day = christmas, eventKey = "christmas", person = "", idea = "Linen apron", price = "22 €", link = "", state = ShopGift.GIVEN, createdAt = now - 2000))
                "folder:$id"
            }
            else -> ""
        }
    }

    private fun giftSeeds() {
        val d = today()
        seedGiftCalendars = listOf(GiftCalendarInfo(1L, "Family", "", true), GiftCalendarInfo(2L, "Holidays", "", false))
        seedGiftEvents = listOf(GiftDays.Event("1", "mia", "Mia's birthday", d.plusDays(10).toString(), true, true))
    }

    private fun nextBirthdayDay(): LocalDate {
        val d = today()
        val thisYear = LocalDate.of(d.year, 1, 16)
        return if (d.isAfter(thisYear)) LocalDate.of(d.year + 1, 1, 16) else thisYear
    }

    private suspend fun clear(ctx: Context) {
        val db = AppDb.get(ctx)
        val folders = FolderDesk.dao(ctx)
        db.shop().allPages().forEach { p -> runCatching { folders.drop(p.folderId) } }
        val cid = "seed-shop-chat"; db.dao().deleteMessages(cid); db.dao().deleteConversation(cid)
        ShopFind.state.value = emptyMap()
        ShopDesk.dao(ctx).clearRobots()
        ShopDesk.dao(ctx).clearGifts()
    }

    private suspend fun addMail(ctx: Context, fid: Long, sender: String, name: String, subject: String, at: Long, text: String, hosts: String = "", number: String = "", place: String = FolderMail.IN): Long =
        FolderDesk.dao(ctx).insertMail(FolderMail(folderId = fid, account = "1", box = "all", uid = ++uid, sender = sender, senderName = name, subject = subject, at = at, text = text, hosts = hosts, place = place, fits = "yes", byPerson = true, number = number, readAt = at))

    private lateinit var ctxRef: Context

    private suspend fun entry(fid: Long, kind: String, label: String = "", words: String = "", value: String = "", who: String = "", due: String = "", quote: String, sourceId: Long, at: Long, doubt: String = "") {
        FolderDesk.dao(ctxRef).insertEntries(listOf(FolderEntry(folderId = fid, kind = kind, label = label, words = words, value = value, who = who, due = due, quote = quote, sourceId = sourceId, at = at, doubt = doubt)))
    }

    private suspend fun newOrderFolder(ctx: Context, shoppingId: Long, shop: String, item: String, number: String, domain: String, created: Long, foundAt: Long = 0): Long {
        ctxRef = ctx
        val folderDao = FolderDesk.dao(ctx)
        val id = folderDao.insert(Folder(name = "$shop: $item", state = Folder.KEPT, createdAt = created, checkedAt = System.currentTimeMillis()))
        ShopDesk.dao(ctx).putPage(ShopPage(folderId = id, role = ShopPage.ORDER, parentId = shoppingId, number = number, shop = domain, findAsked = ShopPage.ASK_YES, foundAt = foundAt))
        return id
    }

    private fun vwText(d: LocalDate, todayOnly: Boolean = false): String {
        val from = if (todayOnly) d else d.plusDays(3)
        val to = if (todayOnly) d else d.plusDays(5)
        val expected = if (from == to) ShopText.day(from.toString()) else "${ShopText.day(from.toString())} to ${ShopText.day(to.toString())}"
        return "Hello,\nThank you for your order at Voltwerk.\nOrder number: VW-418833\nOrder date: ${ShopText.day(d.minusDays(3).toString())}\n\n" +
            "Halden Arc 7700 16 GB graphics card, 1 x 549.00 EUR\nDelivery: 5.90 EUR\nTotal paid: 554.90 EUR with card ending 4417\n\n" +
            "Expected delivery: $expected\nYou can return items within 30 days from the day they arrive.\n\n" +
            "Delivery address:\nAlex Example\n1 Sample Street\n12345 Exampletown\n"
    }

    private suspend fun seedVw(ctx: Context, shoppingId: Long, expectedToday: Boolean = false, foundAt: Long = 0): Long {
        ctxRef = ctx
        val d = today()
        val orderedAt = at(d.minusDays(3), 9, 12)
        val packedAt = at(d.minusDays(1), 14, 2)
        val carrierAt = at(d.minusDays(1), 15, 10)
        val id = newOrderFolder(ctx, shoppingId, "Voltwerk", "Halden Arc 7700 16 GB", "VW-418833", "voltwerk.example", orderedAt, foundAt)
        val m1 = addMail(ctx, id, "orders@voltwerk.example", "Voltwerk", "Your Voltwerk order VW-418833", orderedAt, vwText(d, expectedToday), "voltwerk.example", "VW-418833")
        val m2 = addMail(ctx, id, "orders@voltwerk.example", "Voltwerk", "Your order is packed", packedAt, "Order number: VW-418833\nStatus: Packed and ready for dispatch\nWe are preparing your order.\n", "voltwerk.example", "VW-418833")
        val m3 = addMail(ctx, id, "news@parcelway.example", "Parcelway", "Parcel PW 0148 2271 9935 is on its way", carrierAt, "Your parcel is on its way with Parcelway.\nParcel number: PW 0148 2271 9935\nTrack: https://parcelway.example/track?parcel=PW014822719935\n", "parcelway.example", "VW-418833")
        val from = if (expectedToday) d else d.plusDays(3); val to = if (expectedToday) d else d.plusDays(5)
        val quoteSpan = if (from == to) ShopText.day(from.toString()) else "${ShopText.day(from.toString())} to ${ShopText.day(to.toString())}"
        entry(id, "number", label = "order", value = "VW-418833", quote = "Order number: VW-418833", sourceId = m1, at = orderedAt)
        entry(id, "item", label = "1", words = "Halden Arc 7700 16 GB graphics card", value = "549.00 EUR", quote = "Halden Arc 7700 16 GB graphics card, 1 x 549.00 EUR", sourceId = m1, at = orderedAt)
        entry(id, "money", label = "paid", words = "card ending 4417", value = "554.90 EUR", quote = "Total paid: 554.90 EUR with card ending 4417", sourceId = m1, at = orderedAt)
        entry(id, "expect", value = from.toString(), due = to.toString(), quote = "Expected delivery: $quoteSpan", sourceId = m1, at = orderedAt)
        entry(id, "returns", label = "delivery", value = "30", quote = "You can return items within 30 days from the day they arrive.", sourceId = m1, at = orderedAt)
        entry(id, "number", label = "address", value = "Alex Example, 1 Sample Street, 12345 Exampletown", quote = "Delivery address: Alex Example 1 Sample Street 12345 Exampletown", sourceId = m1, at = orderedAt)
        entry(id, "stage", value = "ordered", words = "Thank you for your order at Voltwerk.", quote = "Thank you for your order at Voltwerk.", sourceId = m1, at = orderedAt)
        entry(id, "stage", value = "packed", words = "Packed and ready for dispatch", quote = "Packed and ready for dispatch", sourceId = m2, at = packedAt)
        entry(id, "number", label = "tracking", value = "PW 0148 2271 9935", who = "Parcelway", quote = "Parcel number: PW 0148 2271 9935", sourceId = m3, at = carrierAt)
        return id
    }

    private suspend fun seedFjellbrook(ctx: Context, shoppingId: Long): Long {
        ctxRef = ctx
        val d = today()
        val deliveredDay = d.minusDays(27)
        val deliveredAt = at(deliveredDay, 11, 0)
        val orderedAt = at(deliveredDay.minusDays(2), 9, 0)
        val id = newOrderFolder(ctx, shoppingId, "Fjellbrook", "Merino socks", "FB-20931", "fjellbrook.example", orderedAt)
        val text = "Hello,\nOrder number: FB-20931\nStatus: Delivered\nShipping address: Alex Example, 1 Sample Street, 12345 Exampletown\nMerino socks, 3 pairs, 1 x 59.90 EUR\nTotal paid: 64.80 EUR with card ending 4417\nDPD tracking number: 01234567890123\nYou can return items within 30 days from the day they arrive.\n"
        val m = addMail(ctx, id, "orders@fjellbrook.example", "Fjellbrook", "Your Fjellbrook order FB-20931", deliveredAt, text, "fjellbrook.example", "FB-20931")
        entry(id, "number", label = "order", value = "FB-20931", quote = "Order number: FB-20931", sourceId = m, at = orderedAt)
        entry(id, "item", label = "1", words = "Merino socks, 3 pairs", value = "59.90 EUR", quote = "Merino socks, 3 pairs, 1 x 59.90 EUR", sourceId = m, at = orderedAt)
        entry(id, "money", label = "paid", words = "card ending 4417", value = "64.80 EUR", quote = "Total paid: 64.80 EUR with card ending 4417", sourceId = m, at = orderedAt)
        entry(id, "returns", label = "delivery", value = "30", quote = "You can return items within 30 days from the day they arrive.", sourceId = m, at = orderedAt)
        entry(id, "number", label = "address", value = "Alex Example, 1 Sample Street, 12345 Exampletown", quote = "Shipping address: Alex Example, 1 Sample Street, 12345 Exampletown", sourceId = m, at = orderedAt)
        entry(id, "stage", value = "ordered", words = "Order placed", quote = "Order number: FB-20931", sourceId = m, at = orderedAt)
        entry(id, "stage", value = "delivered", words = "Your order was delivered.", quote = "Status: Delivered", sourceId = m, at = deliveredAt)
        entry(id, "number", label = "tracking", value = "01234567890123", who = "DPD", quote = "DPD tracking number: 01234567890123", sourceId = m, at = deliveredAt)
        return id
    }

    private suspend fun seedLumenOrder(ctx: Context, shoppingId: Long) {
        ctxRef = ctx
        val d = today(); val orderedAt = at(d.minusDays(2), 10, 0)
        val id = newOrderFolder(ctx, shoppingId, "Bytehaus", "Lumen P5 1 TB", "BH-77120", "bytehaus.example", orderedAt)
        val text = "Order number: BH-77120\nStatus: Packed and ready for dispatch\nLumen P5 1 TB SSD, 1 x 52.00 EUR\nTotal paid: 56.90 EUR\nExpected delivery: ${ShopText.day(d.plusDays(4).toString())}\nDelivery address: Alex Example, 1 Sample Street, 12345 Exampletown\n"
        val m = addMail(ctx, id, "orders@bytehaus.example", "Bytehaus", "Your order BH-77120", orderedAt, text, "bytehaus.example", "BH-77120")
        entry(id, "number", label = "order", value = "BH-77120", quote = "Order number: BH-77120", sourceId = m, at = orderedAt)
        entry(id, "item", label = "1", words = "Lumen P5 1 TB SSD", value = "52.00 EUR", quote = "Lumen P5 1 TB SSD, 1 x 52.00 EUR", sourceId = m, at = orderedAt)
        entry(id, "money", label = "paid", value = "56.90 EUR", quote = "Total paid: 56.90 EUR", sourceId = m, at = orderedAt)
        entry(id, "expect", value = d.plusDays(4).toString(), due = d.plusDays(4).toString(), quote = "Expected delivery: ${ShopText.day(d.plusDays(4).toString())}", sourceId = m, at = orderedAt)
        entry(id, "stage", value = "ordered", quote = "Order number: BH-77120", sourceId = m, at = orderedAt)
        entry(id, "stage", value = "packed", quote = "Status: Packed and ready for dispatch", sourceId = m, at = at(d.minusDays(1), 9, 0))
    }

    /** One shop of an invented watch. [cents]: a price for each check, one a day, the last of today. */
    private class Shop(val host: String, val title: String, val cents: List<Long>, val delivery: Long = -1, val state: String = ShopWatch.ON, val newDays: Long = 0, val note: String = "", val url: String = "https://$host/p/${title.lowercase().replace(Regex("[^a-z0-9]+"), "-")}")

    private suspend fun seedWatch(ctx: Context, folder: Long, name: String, kind: String, shops: List<Shop>, w: PriceWatch = PriceWatch(folderId = 0, name = "", createdAt = 0)): Long {
        val dao = ShopDesk.dao(ctx); val now = System.currentTimeMillis(); val days = shops.maxOfOrNull { it.cents.size } ?: 1
        val began = now - (days - 1) * 86_400_000L - 600_000L
        val id = dao.insertPriceWatch(w.copy(folderId = folder, name = name, words = w.words.ifEmpty { name }, kind = kind, createdAt = began, lookedAt = now - 300_000L, nextDay = w.nextDay.ifEmpty { today().plusDays(5).toString() }))
        for (x in shops) {
            val page = dao.insertWatch(ShopWatch(folderId = folder, url = x.url, host = x.host, title = x.title, state = x.state, createdAt = began, checkedAt = now - 300_000L, groupId = id, orderId = w.orderId, unit = w.unit, foundAt = if (x.newDays > 0) now - x.newDays * 86_400_000L else 0, note = x.note))
            x.cents.forEachIndexed { i, c -> dao.insertPrice(ShopPrice(watchId = page, at = now - 300_000L - (x.cents.size - 1 - i) * 86_400_000L, cents = c, deliveryCents = x.delivery)) }
        }
        dao.priceWatch(id)?.let { ShopCheckRunner.judge(ctx, it) }
        return id
    }
    private fun steady(c: Long, days: Int = 12) = List(days) { c }
    private val headphones = listOf(
        Shop("pixelmarkt.example", "Orrin T3 headphones, black", List(4) { 9900L } + List(4) { 9400L } + List(4) { 8990L }, 0),
        Shop("bytehaus.example", "Orrin T3 over-ear, black", steady(9250), 490),
        Shop("voltwerk.example", "ORRIN T3 black", steady(9900), 0))
    private val teapots = listOf(
        Shop("teehaus.example", "Teapot Alma, glass, 1 l, with warmer", steady(3690, 9), 0),
        Shop("kanneundkrug.example", "Glass teapot Fjord, 1.2 l, with warmer", steady(3950, 9), 490),
        Shop("millstreet.example", "Teapot set Lumi, glass, candle warmer", steady(4800, 9)),
        Shop("harbourhome.example", "Teapot Iva, glass, 1 l, warmer", listOf(5400, 5400), 0, newDays = 2))
    private val unsure = listOf(
        Shop("copperlane.example", "Tea warmer, steel, for all pots", listOf(1990), 390, ShopWatch.DOUBT),
        Shop("littlefern.example", "Glass teapot Runa, 0.8 l", listOf(2450), 0, ShopWatch.DOUBT, note = "Size not checked"))

    /** The states of a watch, each with invented shops. */
    private suspend fun seedWatches(ctx: Context, id: Long, mode: String, chat: ChatVm): String {
        val dao = ShopDesk.dao(ctx); val now = System.currentTimeMillis()
        fun blank(fault: String, link: String = "", read: Int = 0) = PriceWatch(folderId = 0, name = "", createdAt = 0, fault = fault, link = link, more = link.isEmpty(), read = read, empty = 1, nextDay = today().plusDays(1).toString())
        suspend fun show(w: Long): String { ShopDesk.watchOpen.value = w; return "folder:$id" }
        return when (mode) {
            "shops" -> show(seedWatch(ctx, id, "Orrin T3 headphones, black", WatchRules.ONE, headphones))
            // A price in dollars where all shops have euros, a shop that does not state the colour, and one that sells more than was asked.
            "watch_apart" -> show(seedWatch(ctx, id, "Orrin T3 headphones, black", WatchRules.ONE, headphones.mapIndexed { i, x -> when (i) { 0 -> Shop(x.host, "Orrin T3 headphones, black, with case, cable and stand", x.cents, x.delivery); 1 -> Shop(x.host, "Orrin T3 over-ear", x.cents, note = "Colour not checked"); else -> x } },
                PriceWatch(folderId = 0, name = "", createdAt = 0, targetCents = 15000, targetCurrency = "USD")))
            "items" -> show(seedWatch(ctx, id, "Glass teapot with a warmer", WatchRules.EACH, teapots + unsure))
            "watch_cheaper" -> show(seedWatch(ctx, id, "Glass teapot with a warmer", WatchRules.EACH, listOf(
                Shop("teehaus.example", "Teapot Alma, glass, 1 l, with warmer", steady(3690, 9), 0),
                Shop("kanneundkrug.example", "Glass teapot Fjord, 1.2 l, with warmer", steady(3950, 8) + 3150, 490),
                Shop("millstreet.example", "Teapot set Lumi, glass, candle warmer", steady(4800, 8) + 4200),
                Shop("birchlane.example", "Teapot Vera, 1.5 l, steel warmer", steady(6200, 8) + 5700, 0)) + (1..6).map { Shop("shop$it.example", "Teapot No. $it, glass", steady(6000L + it * 100, 9), 0) }))
            "watch_none" -> show(seedWatch(ctx, id, "Hand-blown glass teapot, 3 l", "", emptyList(), blank(WatchRules.NOTHING, read = 8)))
            "watch_silent" -> show(seedWatch(ctx, id, "Orrin T3 headphones, black", "", emptyList(), blank(WatchRules.SILENT)))
            "watch_off" -> { Prefs.get(ctx).update { p -> p.copy(searchOff = app.caboose.agent.SearchTable.freeOrder.map { it.id }.toSet() + app.caboose.agent.SearchKind.Wikipedia.id) }; show(seedWatch(ctx, id, "Orrin T3 headphones, black", "", emptyList(), blank(WatchRules.OFF))) }
            "watch_doubt" -> show(seedWatch(ctx, id, "Teapot with a warmer", "", unsure, blank(WatchRules.NOTHING, read = 6)))
            "watch_broad" -> show(seedWatch(ctx, id, "Something for the kitchen", "", emptyList(), blank(WatchRules.BROAD)))
            "watch_link" -> show(seedWatch(ctx, id, "Pixelmarkt", WatchRules.ONE, emptyList(), blank("noanswer", "https://pixelmarkt.example/orrin-t3")))
            "watches", "add_watch" -> {
                seedWatch(ctx, id, "Rain cape, blue, size M", WatchRules.EACH, listOf(4800L, 5200, 5900, 6100, 7400).mapIndexed { i, c -> Shop("tidewear$i.example", "Rain cape No. $i", listOf(c, c), 0) })
                seedWatch(ctx, id, "Orrin T3 headphones, black", WatchRules.ONE, headphones)
                val w = seedWatch(ctx, id, "Merino socks for Müller, size 42", "", emptyList())
                PriceWatches.live.value = mapOf(w to PriceWatches.Live(4, 9))
                val gift = seedWatch(ctx, id, "Glass teapot with a warmer", WatchRules.EACH, teapots)
                dao.insertGift(ShopGift(folderId = id, occasion = ShopGift.BIRTHDAY, title = "Mia's birthday", day = today().plusDays(21).toString(), eventKey = "seed-mia", person = "Mia", idea = "Glass teapot with a warmer", price = "", link = "", state = ShopGift.IDEA, createdAt = now, look = GiftLook(tried = now, own = true).encode()).copy(watchId = gift))
                ShopDesk.addWatch.value = mode == "add_watch"
                "folder:$id"
            }
            "watch_card", "watch_card_looking" -> {
                val w = seedWatch(ctx, id, "Orrin T3 headphones, black", WatchRules.ONE, if (mode == "watch_card") headphones.map { x -> Shop(x.host, x.title, x.cents.takeLast(1), x.delivery) } else emptyList())
                if (mode == "watch_card_looking") PriceWatches.live.value = mapOf(w to PriceWatches.Live(4, 9))
                val at = dao.priceWatch(w)!!.createdAt; val cid = "seed-shop-chat"; val m = AppDb.get(ctx).dao()
                m.deleteMessages(cid); m.deleteConversation(cid)
                m.upsert(Conversation(cid, "Headphones", now - 60_000L, now))
                m.insert(Message(conversationId = cid, role = "user", content = "Tell me when the Orrin T3 headphones in black get cheaper", createdAt = now - 50_000L))
                val step = app.caboose.agent.ToolStep(id = "w", name = ShopTool.NAME, status = "done", card = app.caboose.cards.FactCard(app.caboose.cards.FactCard.WATCH, at = at, title = "Orrin T3 headphones, black", ref = "$w", state = app.caboose.cards.FactCard.SET))
                m.insert(Message(conversationId = cid, role = "assistant", kind = "text", content = "Done. I look at the 3 shops once a day and tell you when the price drops.", toolJson = SavedSteps.encode(listOf(step)), createdAt = now - 40_000L))
                chat.open(cid)
                "chat"
            }
            "draft" -> {
                val cid = "seed-shop-chat"; val m = AppDb.get(ctx).dao()
                m.deleteMessages(cid); m.deleteConversation(cid)
                m.upsert(Conversation(cid, "Headphones", now - 60_000L, now))
                m.insert(Message(conversationId = cid, role = "user", content = "Watch the Orrin T3 headphones", createdAt = now - 50_000L))
                val picks = headphones.map { WatchPick(it.host, it.url, it.title, PriceRead.Price(it.cents.last(), "EUR", it.delivery, -1, it.title)) }
                m.insert(Message(conversationId = cid, role = "system", kind = ShopDraftNote.KIND, content = ShopDraftNote.watch("Orrin T3 headphones", "Orrin T3 headphones", picks[0].url, picks[0].host, picks[0].price, -1, picks).encode(), createdAt = now - 30_000L))
                chat.open(cid)
                "chat"
            }
            else -> {
                val orderedAt = at(LocalDate.of(2026, 3, 3), 10, 0)
                val oid = newOrderFolder(ctx, id, "Fjellbrook", "Merino socks, 6 pairs", "FB-55102", "fjellbrook.example", orderedAt)
                entry(oid, "item", label = "6", words = "Merino socks, 6 pairs", value = "34.98 EUR", quote = "Merino socks, 6 pairs, 6 x 5.83 EUR", sourceId = 0, at = orderedAt)
                entry(oid, "stage", value = "ordered", words = "Thank you for your order.", quote = "Order number: FB-55102", sourceId = 0, at = orderedAt)
                FolderDesk.dao(ctx).setSaid(oid, Folder.NONE)
                show(seedWatch(ctx, id, "Merino socks", WatchRules.ONE, listOf(Shop("fjellbrook.example", "Merino socks", listOf(2490), 490)), PriceWatch(folderId = 0, name = "", createdAt = 0, orderId = oid, unit = "pair")))
            }
        }
    }

    private suspend fun seedDealWatch(ctx: Context, shoppingId: Long): Long {
        val w = seedWatch(ctx, shoppingId, "Tern NV2 2 TB", WatchRules.ONE, listOf(Shop("pixelmarkt.example", "Tern NV2 2 TB", List(14) { if (it % 3 == 1) 9990L else 10490L } + 8000, 490)))
        return ShopDesk.dao(ctx).openDealsOnce().first { d -> ShopDesk.dao(ctx).watch(d.watchId)?.groupId == w }.id
    }
    private fun postNotice(ctx: Context, dealId: Long) {
        val c = ctx.applicationContext
        fun base() = androidx.core.app.NotificationCompat.Builder(c, app.caboose.work.Notif.CH_DEALS).setSmallIcon(app.caboose.R.drawable.ic_stat_caboose)
        val b = base().setContentTitle("Tern NV2 2 TB: 80 €").setContentText("At Pixelmarkt. Its lowest price until now was 99.90 €.").setAutoCancel(true)
            .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle("A deal from your watches").setContentText("Unlock to see it").build())
            .setContentIntent(app.caboose.surfaces.Links.pending(c, 8512, app.caboose.surfaces.Links.of(app.caboose.surfaces.Place.Shop(dealId))))
        app.caboose.surfaces.Shade.post(c, app.caboose.surfaces.Pile.alone("shop_deal"), 8511, b, tag = "shop_deal")
    }


    /** Three orders as the design draws them after the row fixes: a title and a step, an order with only a number, one paid with a card and no shop. */
    private suspend fun seedFoodOrders(ctx: Context, shoppingId: Long): Long {
        ctxRef = ctx
        val d = today()
        val kestrelAt = at(d.minusDays(5), 10, 0)
        val kestrel = newOrderFolder(ctx, shoppingId, ShopOrders.UNKNOWN, "Kestrel 2 TB SSD", "", "", kestrelAt)
        val km = addMail(ctx, kestrel, "service@mcard.example", "MCARD", "Your payment", kestrelAt, "You paid 89.00 EUR with MCARD x-4417.\nKestrel 2 TB SSD\n", "mcard.example")
        entry(kestrel, "money", label = "paid", words = "MCARD x-4417", value = "89.00 EUR", quote = "You paid 89.00 EUR with MCARD x-4417.", sourceId = km, at = kestrelAt)
        entry(kestrel, "stage", value = "delivered", quote = "You paid 89.00 EUR with MCARD x-4417.", sourceId = km, at = at(d.minusDays(3), 11, 0))
        val boltAt = at(d.minusDays(11), 9, 0)
        val bolt = newOrderFolder(ctx, shoppingId, "Boltbox", "01a297a3c9e4f7b2", "01a297a3c9e4f7b2", "boltbox.example", boltAt)
        val bm = addMail(ctx, bolt, "orders@boltbox.example", "Boltbox", "Order 01a297a3c9e4f7b2", boltAt, "Order 01a297a3c9e4f7b2\nTotal: 64.80 EUR, MCARD x-4417\n", "boltbox.example", "01a297a3c9e4f7b2")
        entry(bolt, "number", label = "order", value = "01a297a3c9e4f7b2", quote = "Order 01a297a3c9e4f7b2", sourceId = bm, at = boltAt)
        entry(bolt, "money", label = "paid", words = "MCARD x-4417", value = "64.80 EUR", quote = "Total: 64.80 EUR, MCARD x-4417", sourceId = bm, at = boltAt)
        entry(bolt, "stage", value = "ordered", quote = "Order 01a297a3c9e4f7b2", sourceId = bm, at = boltAt)
        ShopDesk.dao(ctx).setReceivedAt(bolt, at(d.minusDays(4), 12, 0))
        val nimbusAt = at(d.minusDays(1), 9, 0)
        val nimbus = newOrderFolder(ctx, shoppingId, "Voltwerk", "Nimbus mini PC N5", "VW-418840", "voltwerk.example", nimbusAt)
        val nm = addMail(ctx, nimbus, "orders@voltwerk.example", "Voltwerk", "Your Voltwerk order VW-418840", nimbusAt, "Thank you for your order at Voltwerk.\nOrder number: VW-418840\nNimbus mini PC N5, 1 x 399.00 EUR\nExpected delivery: ${ShopText.day(d.plusDays(2).toString())}\n", "voltwerk.example", "VW-418840")
        entry(nimbus, "number", label = "order", value = "VW-418840", quote = "Order number: VW-418840", sourceId = nm, at = nimbusAt)
        entry(nimbus, "item", label = "1", words = "Nimbus mini PC N5", value = "399.00 EUR", quote = "Nimbus mini PC N5, 1 x 399.00 EUR", sourceId = nm, at = nimbusAt)
        entry(nimbus, "expect", value = d.plusDays(2).toString(), due = d.plusDays(2).toString(), quote = "Expected delivery", sourceId = nm, at = nimbusAt)
        entry(nimbus, "stage", value = "ordered", words = "Thank you for your order at Voltwerk.", quote = "Thank you for your order at Voltwerk.", sourceId = nm, at = nimbusAt)
        seedSecondWatch(ctx, shoppingId)
        return bolt
    }

    /** One food delivery or ride as its mails left it: marked by the read, with its items or route and what was paid. */
    private suspend fun seedSpend(ctx: Context, shoppingId: Long, kind: String, shop: String, sender: String, senderName: String, day: LocalDate, h: Int, m: Int,
                                  items: List<Pair<String, String>>, paid: String, method: String, from: String = "", to: String = "", number: String = ""): Long {
        ctxRef = ctx
        val start = at(day, h, m); val end = start + 19 * 60_000L
        val title = items.firstOrNull()?.first ?: to
        val id = newOrderFolder(ctx, shoppingId, shop, title, number, if (senderName == shop) sender.substringAfter('@') else "", start)
        ShopDesk.dao(ctx).putPage(ShopDesk.dao(ctx).page(id)!!.copy(kind = kind, sender = sender.substringAfter('@'), findAsked = ShopPage.ASK_YES))
        val lines = items.joinToString("\n") { (n, a) -> "$n, $a" }
        val text = "Thank you for your order with $shop.\n" + (if (number.isNotEmpty()) "Order $number\n" else "") + lines + (if (from.isNotEmpty()) "\nFrom: $from\nTo: $to" else "") + "\nTotal: $paid, $method\n"
        val m1 = addMail(ctx, id, sender, senderName, "Your receipt from $senderName", start, text, sender.substringAfter('@'), number)
        if (kind == ShopPage.RIDE || items.size > 1) addMail(ctx, id, sender, senderName, if (kind == ShopPage.RIDE) "Your ride has ended" else "Your food is here", end, "Thank you.\nTotal: $paid\n", sender.substringAfter('@'), number)
        entry(id, Spend.KIND, value = kind, quote = kind, sourceId = m1, at = start)
        if (number.isNotEmpty()) entry(id, "number", label = "order", value = number, quote = "Order $number", sourceId = m1, at = start)
        items.forEach { (n, a) -> entry(id, "item", label = "1", words = n, value = a, quote = "$n, $a", sourceId = m1, at = start) }
        if (from.isNotEmpty()) entry(id, "route", label = "from", value = from, quote = from, sourceId = m1, at = start)
        if (to.isNotEmpty()) entry(id, "route", label = "to", value = to, quote = to, sourceId = m1, at = start)
        entry(id, "money", label = "paid", words = method, value = paid, quote = "Total: $paid, $method", sourceId = m1, at = start)
        return id
    }

    /** The design's December list and a November month. The first is the meal, the second the ride. */
    private suspend fun seedFoodRides(ctx: Context, shoppingId: Long): List<Long> {
        val d = today()
        val out = ArrayList<Long>()
        out += seedSpend(ctx, shoppingId, ShopPage.FOOD, "Lotus Kitchen", "orders@dashly.example", "Dashly", d, 17, 32, listOf("Pad Thai Box" to "13.90 EUR", "Fried egg" to "1.50 EUR", "Delivery and fees" to "3.73 EUR"), "19.13 EUR", "Google Pay", number = "4")
        out += seedSpend(ctx, shoppingId, ShopPage.RIDE, "Kwikride", "trips@kwikride.example", "Kwikride", d, 8, 12, listOf("Ride" to "11.40 EUR"), "11.40 EUR", "card ending 4417", from = "Lindenplatz 4", to = "Westpark Station")
        out += seedSpend(ctx, shoppingId, ShopPage.RIDE, "Zipp", "rides@zipp.example", "Zipp", d.minusDays(2), 12, 4, listOf("Scooter, 14 min" to "3.85 EUR"), "3.85 EUR", "card ending 4417")
        out += seedSpend(ctx, shoppingId, ShopPage.FOOD, "Lotus Kitchen", "orders@dashly.example", "Dashly", d.minusDays(3), 19, 10, listOf("Green curry" to "16.60 EUR", "2 spring rolls" to "8.00 EUR"), "24.60 EUR", "Google Pay")
        out += seedSpend(ctx, shoppingId, ShopPage.FOOD, "Kornkiste", "shop@kornkiste.example", "Kornkiste", d.minusDays(5), 10, 2, listOf("Groceries, 11 items" to "38.72 EUR"), "38.72 EUR", "card ending 4417")
        out += seedSpend(ctx, shoppingId, ShopPage.RIDE, "Velmora Transit", "tickets@velmora.example", "Velmora Transit", d.minusDays(6), 7, 50, listOf("Day ticket, zone A" to "7.90 EUR"), "7.90 EUR", "card ending 4417")
        out += seedSpend(ctx, shoppingId, ShopPage.FOOD, "Lotus Kitchen", "orders@dashly.example", "Dashly", d.minusDays(7), 20, 15, listOf("Pad Thai Box" to "13.90 EUR"), "17.63 EUR", "Google Pay")
        val nov = d.withDayOfMonth(1).minusMonths(1)
        out += seedSpend(ctx, shoppingId, ShopPage.FOOD, "Lotus Kitchen", "orders@dashly.example", "Dashly", nov.plusDays(27), 19, 0, listOf("Green curry" to "16.60 EUR"), "20.00 EUR", "Google Pay")
        out += seedSpend(ctx, shoppingId, ShopPage.RIDE, "Kwikride", "trips@kwikride.example", "Kwikride", nov.plusDays(2), 22, 40, listOf("Ride" to "9.00 EUR"), "9.00 EUR", "card ending 4417", from = "Westpark Station", to = "Lindenplatz 4")
        return out
    }

    private suspend fun seedSecondWatch(ctx: Context, shoppingId: Long) {
        seedWatch(ctx, shoppingId, "Lumen P5 1 TB", WatchRules.ONE, listOf(Shop("bytehaus.example", "Lumen P5 1 TB", listOf(5200, 5200), 0)))
    }
}
