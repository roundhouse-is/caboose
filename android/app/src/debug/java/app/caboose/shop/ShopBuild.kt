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
    private val zone get() = ZoneId.systemDefault()
    private fun at(d: LocalDate, h: Int, m: Int): Long = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun today(): LocalDate = LocalDate.now()

    suspend fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm): String = withContext(Dispatchers.IO) {
        val prefs = Prefs.get(ctx)
        val before = prefs.value
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true, theme = theme ?: it.theme, shopNoticeDay = "", saidIn = app.caboose.data.PersonLanguage.name(before)) }
        Catalog.put(ModelServer.FIRST, SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = ListState.Full), keep = false)
        runCatching { app.caboose.ui.GatewayLink.set(ModelServer.FIRST, app.caboose.ui.Link.Ok, "1 model") }
        ShopOffer.lines.value = emptyMap()
        ShopDesk.dealOpen.value = null
        ShopDesk.watchOpen.value = null
        ShopDesk.returnOrder.value = null
        ShopDesk.watchSheet.value = null
        FolderDesk.start.value = null
        clear(ctx)
        val db = AppDb.get(ctx)
        fun seedBox() {
            val mails = MailHub.accounts(ctx)
            mails.all.toList().forEach { mails.remove(it.id) }
            val a = mails.save(MailAccount(kind = AccountKind.imap_password, address = "alex@example.com", imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "pass", provider = "Fastmail"), target = "", now = System.currentTimeMillis())
            a.setState(MailState.Connected, System.currentTimeMillis())
        }
        when (mode) {
            "start" -> { FolderDesk.start.value = FolderStart(step = 1); "start" }
            "empty" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                "folder:$id"
            }
            "find" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_YES)
                val third = today().minusDays(4)
                val card = ShopFind.Card(listOf(
                    ShopFind.Candidate("a", "Voltwerk", "voltwerk.example", "VW-418833", "Halden Arc 7700 16 GB", today().minusDays(3).toString(), emptyList(), false),
                    ShopFind.Candidate("b", "Fjellbrook", "fjellbrook.example", "FB-20931", "Merino socks, 3 pairs", today().minusDays(8).toString(), emptyList(), false),
                    ShopFind.Candidate("c", "Bytehaus", "bytehaus.example", "BH-77120", "Lumen P5 1 TB", third.toString(), emptyList(), false),
                ), 9)
                ShopFind.state.value = mapOf(id to ShopFind.Found(card = card))
                "folder:$id"
            }
            "folder" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                seedVw(ctx, id)
                seedFjellbrook(ctx, id)
                seedLumenOrder(ctx, id)
                val deal = seedDealWatch(ctx, id, true, System.currentTimeMillis())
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
            "draft" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val draft = WatchDraft("https://bytehaus.example/p/tern-nv2-2tb", "bytehaus.example", "Tern NV2 2 TB", PriceRead.Price(10490, "EUR", 490, -1, "Tern NV2 2 TB"), -1)
                ShopDesk.watchSheet.value = ShopDesk.WatchSheet(id, draft)
                "folder:$id"
            }
            "deal" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                val deal = seedDealWatch(ctx, id, true, System.currentTimeMillis())
                postNotice(ctx, deal)
                ShopDesk.dealOpen.value = deal
                "folder:$id"
            }
            "turn" -> {
                seedBox()
                val id = ShopDesk.start(ctx)
                ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO)
                seedVw(ctx, id, expectedToday = true)
                seedFjellbrook(ctx, id)
                seedDealWatch(ctx, id, true, System.currentTimeMillis())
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
            else -> ""
        }
    }

    private suspend fun clear(ctx: Context) {
        val db = AppDb.get(ctx)
        val folders = FolderDesk.dao(ctx)
        db.shop().allPages().forEach { p -> runCatching { folders.drop(p.folderId) } }
        val cid = "seed-shop-chat"; db.dao().deleteMessages(cid); db.dao().deleteConversation(cid)
        ShopFind.state.value = emptyMap()
        ShopDesk.dao(ctx).clearRobots()
    }

    private suspend fun addMail(ctx: Context, fid: Long, sender: String, name: String, subject: String, at: Long, text: String, hosts: String = "", number: String = "", place: String = FolderMail.IN): Long =
        FolderDesk.dao(ctx).insertMail(FolderMail(folderId = fid, account = "1", box = "all", uid = ++uid, sender = sender, senderName = name, subject = subject, at = at, text = text, hosts = hosts, place = place, fits = "yes", byPerson = true, number = number, readAt = at))

    private lateinit var ctxRef: Context

    private suspend fun entry(fid: Long, kind: String, label: String = "", words: String = "", value: String = "", who: String = "", due: String = "", quote: String, sourceId: Long, at: Long, doubt: String = "") {
        FolderDesk.dao(ctxRef).insertEntries(listOf(FolderEntry(folderId = fid, kind = kind, label = label, words = words, value = value, who = who, due = due, quote = quote, sourceId = sourceId, at = at, doubt = doubt)))
    }

    private suspend fun newOrderFolder(ctx: Context, shoppingId: Long, shop: String, item: String, number: String, domain: String, created: Long, foundAt: Long = 0): Long {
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

    private suspend fun seedDealWatch(ctx: Context, shoppingId: Long, withDeal: Boolean, dealAt: Long): Long {
        val dao = ShopDesk.dao(ctx)
        val d = today()
        val first = at(d.minusDays(14), 7, 10)
        val checked = System.currentTimeMillis() - 300_000L
        val id = dao.insertWatch(ShopWatch(folderId = shoppingId, url = "https://pixelmarkt.example/tern-nv2", host = "pixelmarkt.example", title = "Tern NV2 2 TB", currency = "EUR", markCents = -1, state = ShopWatch.ON, createdAt = first, checkedAt = checked, etag = "\"p\"", modified = ""))
        var lastId = 0L
        for (i in 0 until 15) {
            val day = d.minusDays((14 - i).toLong())
            val cents = when { i == 14 -> 8000L; i % 3 == 0 -> 10490L; i % 3 == 1 -> 9990L; else -> 10490L }
            val delivery = if (i == 14) 490L else 0L
            lastId = dao.insertPrice(ShopPrice(watchId = id, at = at(day, 7, 10 + (i % 5)), cents = cents, deliveryCents = delivery, listCents = -1, currency = "EUR", source = ShopPrice.PAGE))
        }
        return if (withDeal) dao.insertDeal(ShopDeal(watchId = id, priceId = lastId, cents = 8490, at = dealAt, verdict = "lowest")) else 0L
    }

    private fun postNotice(ctx: Context, dealId: Long) {
        val c = ctx.applicationContext
        fun base() = androidx.core.app.NotificationCompat.Builder(c, app.caboose.work.Notif.CH_DEALS).setSmallIcon(app.caboose.R.drawable.ic_stat_caboose)
        val b = base().setContentTitle("A deal from your watches").setContentText("Tern NV2 2 TB").setAutoCancel(true)
            .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle("A deal from your watches").setContentText("Unlock to see it").build())
            .setContentIntent(app.caboose.surfaces.Links.pending(c, 8512, app.caboose.surfaces.Links.of(app.caboose.surfaces.Place.Shop(dealId))))
        app.caboose.surfaces.Shade.post(c, app.caboose.surfaces.Pile.alone("shop_deal"), 8511, b, tag = "shop_deal")
    }

    private suspend fun seedSecondWatch(ctx: Context, shoppingId: Long) {
        val dao = ShopDesk.dao(ctx)
        val d = today()
        val checked = System.currentTimeMillis() - 300_000L
        val id = dao.insertWatch(ShopWatch(folderId = shoppingId, url = "https://bytehaus.example/p/lumen-p5", host = "bytehaus.example", title = "Lumen P5 1 TB", currency = "EUR", markCents = 5000, state = ShopWatch.ON, createdAt = at(d.minusDays(5), 8, 0), checkedAt = checked))
        dao.insertPrice(ShopPrice(watchId = id, at = checked, cents = 5200, deliveryCents = 0, listCents = -1, currency = "EUR", source = ShopPrice.PAGE))
    }
}
