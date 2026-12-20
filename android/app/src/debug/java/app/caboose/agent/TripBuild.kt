package app.caboose.agent

import android.content.Context
import android.content.Intent
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.ExpenseInfo
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderExpenses
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderFiles
import app.caboose.folders.FolderFit
import app.caboose.folders.FolderPapers
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderTold
import app.caboose.folders.Leg
import app.caboose.folders.ReceiptOffer
import app.caboose.folders.Spot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Debug builds only: invented trip receipts and expenses for screenshots from launch extras `seed_trip` (`before`, `after`, or `frame` for
 * a trip of three stops with its frame, or `start` for step 1 of a new folder with the line of a trip, `calendar` and `where` for steps 2 and 3 of a
 * new trip, `when` for a trip whose card asks When?, `known` for one whose card brings the days once, `outside` for a Dresden trip whose
 * days were set and an older train ticket that waits under Not sure about)
 * and `seed_trip_theme` (`light` or `dark`). All data is invented. Returns the folder id to open.
 */
object TripBuild {
    const val OUTSIDE = "outside"
    private const val NAME = "Lisbon trip"
    private const val FRAME = "Norland trip"
    private const val DRESDEN = "Dresden trip"

    /** Three stays, a train between two of them and a flight out for two travellers; the line names the first town. */
    private suspend fun frame(ctx: Context, now: Long): Long {
        val fdao = AppDb.get(ctx).folders()
        fun at(iso: String) = Instant.parse(iso).toEpochMilli()
        val stated = app.caboose.folders.TripData(listOf("Selvhaven").map { app.caboose.folders.TripStated(it, source = app.caboose.folders.TripStated.LINE) }, seen = listOf("Selvhaven"))
        val id = fdao.insert(Folder(name = FRAME, given = "Selvhaven trip December 2026", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, trip = stated.text, kind = Folder.TRIP))
        suspend fun mail(uid: Long, sender: String, name: String, subject: String, day: String, text: String) = fdao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = uid,
            messageId = "<seed-$uid@trip.example>", sender = sender, senderName = name, subject = subject, at = at("${day}T09:00:00Z"), text = text, fits = "yes", place = FolderMail.IN, readAt = at("${day}T09:05:00Z")))
        suspend fun stay(uid: Long, name: String, town: String, a: String, b: String, day: String): FolderEntry {
            val m = mail(uid, "booking@stays.example", name, "Your stay at $name", day, "$name, $town. Check-in $a, check-out $b.")
            return FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = m, kind = Leg.KIND, words = name, value = a, quote = "$name, $town. Check-in $a, check-out $b.", at = at("${day}T09:00:00Z"),
                plan = Leg(type = Leg.STAY, name = name, from = Spot(name, address = "Strandgata $uid, 88$uid $town, Norland", zone = "Europe/Oslo"), end = b).text)
        }
        val fly = mail(10, "tickets@nordvind.example", "Nordvind", "Your flight to Selvhaven", "2026-11-28", "Flight NV 210 Berlin to Selvhaven on 2026-12-23 at 08:15.")
        val rail = mail(11, "tickets@rail.example", "Norland Rail", "Your train to Kornmark", "2026-12-03", "Train R 41 Selvhaven to Kornmark on 2026-12-26 at 11:04.")
        fdao.insertEntries(listOf(
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = fly, kind = Leg.KIND, words = "Flight to Selvhaven", value = "2026-12-23T08:15", quote = "Flight NV 210 Berlin to Selvhaven on 2026-12-23 at 08:15.", at = at("2026-11-28T09:00:00Z"),
                plan = Leg(type = Leg.FLIGHT, number = "NV 210", from = Spot("Berlin", "BER", zone = "Europe/Berlin"), to = Spot("Selvhaven", "SLV", zone = "Europe/Oslo"), end = "2026-12-23T10:40", people = listOf(app.caboose.folders.Rider("Ola Berg"), app.caboose.folders.Rider("Mia Berg"))).text),
            stay(1, "Hotel Brygga", "Selvhaven", "2026-12-23", "2026-12-26", "2026-12-01"),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = rail, kind = Leg.KIND, words = "Train to Kornmark", value = "2026-12-26T11:04", quote = "Train R 41 Selvhaven to Kornmark on 2026-12-26 at 11:04.", at = at("2026-12-03T09:00:00Z"),
                plan = Leg(type = Leg.TRAIN, number = "R 41", from = Spot("Selvhaven", zone = "Europe/Oslo"), to = Spot("Kornmark", zone = "Europe/Oslo"), end = "2026-12-26T13:20").text),
            stay(2, "Pension Lind", "Kornmark", "2026-12-26", "2026-12-28", "2026-12-04"),
            stay(3, "Tindvik Fjordhotell", "Tindvik", "2026-12-28", "2026-12-30", "2026-12-05"),
        ))
        return id
    }

    /** A Dresden trip with days the person set and an older Hamburg to Munich train ticket in Not sure about. */
    private suspend fun outside(ctx: Context, now: Long): Long {
        val fdao = AppDb.get(ctx).folders()
        fun at(iso: String) = Instant.parse(iso).toEpochMilli()
        val stated = app.caboose.folders.TripData(listOf(app.caboose.folders.TripStated("Dresden", "2027-01-09", "2027-01-11", app.caboose.folders.TripStated.MINE)),
            from = "2027-01-09", to = "2027-01-11", seen = listOf("Dresden"))
        val id = fdao.insert(Folder(name = DRESDEN, given = DRESDEN, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, trip = stated.text, kind = Folder.TRIP))
        val stayText = "Hotel Kieselhof, Dresden. Check-in 9 January 2027, check-out 11 January 2027."
        val hm = fdao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, messageId = "<stay-dresden@hotel-kieselhof.example>",
            sender = "booking@hotel-kieselhof.example", senderName = "Hotel Kieselhof", subject = "Your stay at Hotel Kieselhof", at = at("2026-12-08T09:00:00Z"),
            text = stayText, fits = "yes", place = FolderMail.IN, readAt = at("2026-12-08T09:05:00Z"), filesAt = at("2026-12-08T09:05:00Z")))
        val paperAt = at("2026-12-12T10:00:00Z")
        val title = "Train ticket, Hamburg to Munich"
        val paperText = "Train ticket, Hamburg to Munich. Train ICE 512 on 2 December 2026 at 09:00 from Hamburg Hbf to Munich Hbf."
        val paper = FolderPapers.added(id, FolderMail.SHARED, "Pass_5190_2026__K.pdf", paperAt, paperText).copy(
            place = FolderMail.WAITS, why = FolderFit.OTHER + "Another trip to Munich, 2 Dec?", title = title, readAt = paperAt, filesAt = paperAt, foundAt = paperAt)
        val pid = fdao.insertMail(paper)
        val pdf = "%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Count 1/Kids[3 0 R]>>endobj\n3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n".toByteArray()
        val fileRow = FolderFile(folderId = id, mailId = pid, name = "Pass_5190_2026__K.pdf", mime = FolderFile.PDF, size = pdf.size.toLong())
        val fileId = fdao.insertFile(fileRow)
        fdao.setPaper(pid, fileId)
        val stored = FolderFiles.file(ctx, fileRow.copy(id = fileId))
        stored.parentFile?.mkdirs(); stored.writeBytes(pdf)
        fdao.insertEntries(listOf(
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = hm, kind = Leg.KIND, words = "Hotel Kieselhof", value = "2027-01-09T15:00", quote = stayText, at = at("2026-12-08T09:00:00Z"),
                plan = Leg(type = Leg.STAY, name = "Hotel Kieselhof", from = Spot("Hotel Kieselhof", address = "Kieselgasse 12, 01067 Dresden", zone = "Europe/Berlin"), end = "2027-01-11T11:00").text),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = pid, kind = Leg.KIND, words = "Train to Munich", value = "2026-12-02T09:00",
                quote = "Train ICE 512 on 2 December 2026 at 09:00 from Hamburg Hbf to Munich Hbf.", at = paperAt,
                plan = Leg(type = Leg.TRAIN, number = "ICE 512", booking = "RN-4071", from = Spot("Hamburg Hbf", zone = "Europe/Berlin"), to = Spot("Munich Hbf", zone = "Europe/Berlin"), end = "2026-12-02T13:00").text)
        ))
        return id
    }

    fun read(intent: Intent): Pair<String, String?>? =
        intent.getStringExtra("seed_trip")?.trim()?.lowercase()?.takeIf { it in setOf("before", "after", "frame", "start", "calendar", "where", "when", "known", OUTSIDE) }
            ?.let { it to intent.getStringExtra("seed_trip_theme")?.trim()?.lowercase() }

    fun apply(ctx: Context, mode: String, theme: String?): Long = runBlocking(Dispatchers.IO) {
        val prefs = Prefs.get(ctx)
        prefs.update { st ->
            st.copy(
                servers = if (st.servers.isEmpty()) listOf(app.caboose.data.ModelServer(app.caboose.data.ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")) else st.servers,
                onboarded = true, theme = theme ?: st.theme,
                saidIn = app.caboose.data.PersonLanguage.name(st.language),
            )
        }
        val db = AppDb.get(ctx); val fdao = db.folders(); val dao = db.dao()
        val now = System.currentTimeMillis(); val zone = ZoneId.systemDefault()
        fun at(iso: String) = Instant.parse(iso).toEpochMilli()
        fdao.allOnce().filter { it.name == NAME || it.name == FRAME || it.name == DRESDEN }.forEach { fdao.drop(it.id) }
        if (mode == OUTSIDE) return@runBlocking outside(ctx, now)
        if (mode == "frame") return@runBlocking frame(ctx, now)
        if (mode == "known") {
            // The person said Not sure yet, and the bookings now give the days, so the card comes back once.
            val id = frame(ctx, now)
            fdao.setTrip(id, app.caboose.folders.TripData.of(fdao.allOnce().first { it.id == id }.trip).copy(unsure = true).text)
            return@runBlocking id
        }
        if (mode == "start") {
            // The town is invented, so the geocoder is told it.
            FolderDesk.places = { _, w -> w == "Selvhaven" }
            FolderDesk.start.value = app.caboose.folders.FolderStart(about = "Selvhaven trip December 2026")
            return@runBlocking 0L
        }
        if (mode == "calendar") {
            // Step 2 of a trip whose line names its town: Your calendar, off, and two steps.
            FolderDesk.places = { _, w -> w == "Selvhaven" }
            FolderDesk.start.value = app.caboose.folders.FolderStart(step = 2, about = "Selvhaven trip December 2026", trip = true)
            return@runBlocking 0L
        }
        if (mode == "where") {
            FolderDesk.places = { _, _ -> false }
            FolderDesk.start.value = app.caboose.folders.FolderStart(step = 3, about = "Trip", trip = true)
            return@runBlocking 0L
        }
        if (mode == "when") {
            // A trip after its first look with nothing that gives the days, so the card asks When?.
            return@runBlocking fdao.insert(Folder(name = FRAME, given = "Trip", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.TRIP))
        }
        dao.deleteMessages("seed-trip"); dao.deleteConversation("seed-trip")

        val id = fdao.insert(Folder(name = NAME, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        val trainMail = fdao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, messageId = "<train-1@rail.example>",
            sender = "tickets@rail.example", senderName = "Rail Line", subject = "Your train tickets to Lisbon", at = at("2026-12-01T09:00:00Z"),
            text = "London to Lisbon, train IC 12 on 18 March 2027 at 09:00.\nLisbon to London, train IC 19 on 21 March 2027 at 18:00.",
            fits = "yes", place = FolderMail.IN, readAt = at("2026-12-01T09:05:00Z")))
        val hotelMail = fdao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 2, messageId = "<stay-1@stays.example>",
            sender = "reservations@stays.example", senderName = "Hotel Miradouro", subject = "Your stay at Hotel Miradouro", at = at("2026-12-02T09:00:00Z"),
            text = "Hotel Miradouro, Lisbon. Check-in 18 March 2027 at 15:00, check-out 21 March 2027 at 11:00.\nTotal paid: 450.30 EUR.",
            fits = "yes", place = FolderMail.IN, readAt = at("2026-12-02T09:05:00Z")))
        fdao.insertEntries(listOf(
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = trainMail, kind = Leg.KIND, words = "Train to Lisbon",
                value = "2027-03-18T09:00", quote = "London to Lisbon, train IC 12 on 18 March 2027 at 09:00.", at = at("2026-12-01T09:00:00Z"),
                plan = Leg(type = Leg.TRAIN, number = "IC 12", from = Spot("London", "LON", zone = "Europe/London"), to = Spot("Lisbon", "LIS", zone = "Europe/Lisbon"), end = "2027-03-18T17:00").text),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = hotelMail, kind = Leg.KIND, words = "Hotel Miradouro",
                value = "2027-03-18T15:00", quote = "Check-in 18 March 2027 at 15:00, check-out 21 March 2027 at 11:00.", at = at("2026-12-02T09:00:00Z"),
                plan = Leg(type = Leg.STAY, name = "Hotel Miradouro", from = Spot("Hotel Miradouro", address = "Rua das Flores 14, Lisbon", zone = "Europe/Lisbon"), end = "2027-03-21T11:00").text),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = trainMail, kind = Leg.KIND, words = "Train home",
                value = "2027-03-21T18:00", quote = "Lisbon to London, train IC 19 on 21 March 2027 at 18:00.", at = at("2026-12-01T09:00:00Z"),
                plan = Leg(type = Leg.TRAIN, number = "IC 19", from = Spot("Lisbon", "LIS", zone = "Europe/Lisbon"), to = Spot("London", "LON", zone = "Europe/London"), end = "2027-03-21T23:00").text),
        ))

        fun offer(uid: Long, subject: String, sender: String, name: String, at: String, amount: String, msg: String) =
            ReceiptOffer("1", "all", uid, msg, subject, sender, name, at(at), amount)
        val travelOffers = listOf(
            offer(91, "Your ride receipt", "receipts@taxis.example", "Taxis Lisboa", "2027-03-18T21:15:00Z", "14.20 EUR", "<ride-91@rides.example>"),
            offer(92, "Hotel Miradouro receipt", "billing@stays.example", "Hotel Miradouro", "2027-03-18T15:05:00Z", "450.30 EUR", "<stay-92@stays.example>"),
        )
        val badOffers = listOf(
            offer(81, "Your software subscription receipt", "billing@softly.example", "Softly", "2027-03-19T08:00:00Z", "12.00 EUR", "<soft-81@billing.example>"),
            offer(82, "Order confirmation: desk lamp", "orders@shop.example", "Online Shop", "2027-03-19T09:10:00Z", "39.90 EUR", "<order-82@shop.example>"),
            offer(83, "Your purchase receipt", "store@shop.example", "Corner Shop", "2027-03-19T10:20:00Z", "8.40 EUR", "<buy-83@shop.example>"),
            offer(84, "Payment to Buildwell Supplies", "accounts@buildwell.example", "Buildwell Supplies", "2027-03-19T11:30:00Z", "2400.00 EUR", "<build-84@buildwell.example>"),
            offer(85, "Your cloud storage receipt", "billing@cloud.example", "Cloud Storage", "2027-03-19T12:00:00Z", "9.99 EUR", "<cloud-85@cloud.example>"),
            offer(86, "Electricity bill payment receipt", "billing@power.example", "City Power", "2027-03-19T13:00:00Z", "74.00 EUR", "<power-86@power.example>"),
            offer(87, "Streaming plan receipt", "billing@films.example", "Films Plus", "2027-03-19T14:00:00Z", "11.99 EUR", "<films-87@films.example>"),
            offer(88, "Furniture shop order confirmation", "orders@furniture.example", "Home Furniture", "2027-03-19T15:00:00Z", "189.00 EUR", "<furn-88@furniture.example>"),
            offer(89, "Garden centre purchase receipt", "store@garden.example", "Garden Centre", "2027-03-19T16:00:00Z", "24.50 EUR", "<garden-89@garden.example>"),
            offer(90, "Home insurance receipt", "billing@homeinsure.example", "Home Insurance", "2027-03-19T17:00:00Z", "32.00 EUR", "<insure-90@homeinsure.example>"),
            offer(93, "Tradesman invoice for kitchen work", "accounts@trades.example", "Kitchen Trades", "2027-03-19T18:00:00Z", "640.00 EUR", "<trades-93@trades.example>"),
            offer(94, "Software licence invoice", "billing@softly.example", "Softly", "2027-03-19T19:00:00Z", "99.00 EUR", "<lic-94@billing.example>"),
        )
        fdao.setTold(id, FolderTold.write(FolderTold(receipts = if (mode == "before") badOffers + travelOffers else travelOffers)))
        // The pending offers are mails found by the search but not kept yet. Their text lets the picker's details page show them.
        val lisbon = ZoneId.of("Europe/Lisbon")
        fun detailText(o: ReceiptOffer, place: String): String {
            val whenText = Instant.ofEpochMilli(o.at).atZone(lisbon).format(DateTimeFormatter.ofPattern("d MMMM yyyy 'at' HH:mm", Locale.ENGLISH))
            return listOfNotNull(
                o.senderName.ifBlank { o.subject }.ifBlank { "Receipt" },
                place.takeIf { it.isNotBlank() }?.let { "Place: $it" },
                whenText,
                "Total paid: ${o.amount}".takeIf { o.amount.isNotBlank() },
                "Thank you.",
            ).joinToString("\n")
        }
        suspend fun backing(o: ReceiptOffer, place: String) = fdao.insertMail(FolderMail(
            folderId = id, account = o.account, box = o.box, uid = o.uid, messageId = o.messageId,
            sender = o.sender, senderName = o.senderName, subject = o.subject, at = o.at,
            text = detailText(o, place), fits = "no", place = FolderMail.OUT, readAt = o.at,
        ))
        badOffers.forEach { backing(it, "") }
        travelOffers.forEach { backing(it, "Lisbon") }

        fun expense(label: String, amount: String, day: String, merchant: String, paidWith: String = "") = FolderEntry(
            folderId = id, source = FolderEntry.ADDED, kind = "money", label = label, words = merchant, value = amount, quote = "",
            at = at("${day}T12:00:00Z"), fix = FolderEntry.MINE, fixedAt = now,
            plan = FolderExpenses.encodeInfo(ExpenseInfo(day = day, merchant = merchant, paidWith = paidWith)),
        )
        val entries = mutableListOf(
            expense("paid", "450.30 EUR", "2027-03-18", "Hotel Miradouro", "card ending 4417"),
            expense("paid", "18.50 GBP", "2027-03-18", "Gatwick Express"),
        )
        if (mode == "before") entries += expense("paid", "72.00 EUR", "2026-11-18", "Rail refund")
        else entries += expense("refund", "15.00 EUR", "2027-03-20", "Rail refund")
        fdao.insertEntries(entries)
        id
    }
}
