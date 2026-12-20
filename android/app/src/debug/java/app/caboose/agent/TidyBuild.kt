package app.caboose.agent

import android.content.Context
import android.content.Intent
import app.caboose.data.AppDb
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.ExpenseInfo
import app.caboose.folders.Folder
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderExpenses
import app.caboose.folders.FolderMail
import app.caboose.folders.Leg
import app.caboose.folders.Spot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.ZoneId

/** Debug builds only: invented folders for the tidy-folder tests and screenshots (`seed_tidy`). Returns the folder to open. */
object TidyBuild {
    private val modes = setOf("move", "pick", "join", "tidy", "receipts", "empty")

    fun read(intent: Intent): Pair<String, String?>? =
        intent.getStringExtra("seed_tidy")?.trim()?.lowercase()?.takeIf { it in modes }
            ?.let { it to intent.getStringExtra("seed_tidy_theme")?.trim()?.lowercase() }

    fun apply(ctx: Context, mode: String, theme: String?): Long = runBlocking(Dispatchers.IO) {
        val prefs = Prefs.get(ctx)
        prefs.update { st ->
            st.copy(
                servers = if (st.servers.isEmpty()) listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")) else st.servers,
                onboarded = true, theme = theme ?: st.theme,
            )
        }
        val fdao = AppDb.get(ctx).folders()
        fdao.allOnce().forEach { fdao.drop(it.id) }
        val now = System.currentTimeMillis(); val zone = ZoneId.systemDefault()
        fun at(iso: String) = Instant.parse(iso).toEpochMilli()
        suspend fun folder(name: String, state: String = Folder.KEPT, created: Long = now - 5000) =
            fdao.insert(Folder(name = name, state = state, createdAt = created, checkedAt = now, seenAt = now, said = Folder.NONE))
        fun mail(id: Long, folderId: Long, from: String, name: String, subject: String, at: String, msg: String, text: String, number: String = "") =
            FolderMail(folderId = folderId, account = "1", box = "all", uid = id, messageId = msg, sender = from, senderName = name,
                subject = subject, at = at(at), text = text, fits = "yes", number = number, place = FolderMail.IN,
                readAt = at(at) + 1000, filesAt = at(at) + 1000, byPerson = false)

        when (mode) {
            "empty" -> return@runBlocking 0L
            "move" -> {
                val papers = folder("Car papers")
                val car = folder("Car service", created = now - 9000)
                folder("Old taxi papers", Folder.CLOSED, now - 20000)
                val garage = fdao.insertMail(mail(1, papers, "service@garage-nordlicht.example", "Garage Nordlicht", "Service due for CA-8841",
                    "2026-12-10T09:00:00Z", "<garage@nordlicht.example>", "Your car CA-8841 is due for service at the garage in Lyon."))
                val carMail = fdao.insertMail(mail(4, car, "service@garage-nordlicht.example", "Garage Nordlicht", "Booking CA-8841",
                    "2026-12-01T09:00:00Z", "<car@nordlicht.example>", "We booked your car CA-8841 for service.", "CA-8841"))
                fdao.insertEntries(listOf(
                    FolderEntry(folderId = papers, source = FolderEntry.MAIL, sourceId = garage, kind = "number", label = "booking", words = "Booking number",
                        value = "CA-8841", quote = "Your car CA-8841 is due for service at the garage in Lyon.", at = at("2026-12-10T09:00:00Z")),
                    FolderEntry(folderId = car, source = FolderEntry.MAIL, sourceId = carMail, kind = "number", label = "booking", words = "Booking number",
                        value = "CA-8841", quote = "We booked your car CA-8841 for service.", at = at("2026-12-01T09:00:00Z")),
                    FolderEntry(folderId = car, source = FolderEntry.MAIL, sourceId = carMail, kind = "step", who = "them", words = "Garage Nordlicht services the car",
                        quote = "We booked your car CA-8841 for service.", at = at("2026-12-01T09:00:00Z"), due = "2026-12-21"),
                ))
                return@runBlocking papers
            }
            "tidy" -> {
                val trip = folder("Trip to Lyon")
                val car = folder("Car service", created = now - 9000)
                folder("Old taxi papers", Folder.CLOSED, now - 20000)
                val garage = fdao.insertMail(mail(1, trip, "service@garage-nordlicht.example", "Garage Nordlicht", "Service due for CA-8841",
                    "2026-12-10T09:00:00Z", "<garage@nordlicht.example>", "Your car CA-8841 is due for service at the garage in Lyon."))
                val taxi = fdao.insertMail(mail(2, trip, "receipts@taxis-lyon.example", "Taxis Lyon", "Your ride receipt",
                    "2026-11-02T09:30:00Z", "<taxi@taxis.example>", "Thank you for riding with Taxis Lyon on 2 November 2026. Total paid: 18.40 EUR."))
                val hotel = fdao.insertMail(mail(3, trip, "desk@hotel-rivage.example", "Hotel Rivage", "Booking LY-20418",
                    "2026-12-05T08:00:00Z", "<hotel@rivage.example>", "Hotel Rivage, Lyon. Check-in 12 March 2027, check-out 16 March 2027. Total paid: 410.00 EUR."))
                val carMail = fdao.insertMail(mail(4, car, "service@garage-nordlicht.example", "Garage Nordlicht", "Booking CA-8841",
                    "2026-12-01T09:00:00Z", "<car@nordlicht.example>", "We booked your car CA-8841 for service.", "CA-8841"))
                fdao.insertEntries(listOf(
                    FolderEntry(folderId = trip, source = FolderEntry.MAIL, sourceId = hotel, kind = Leg.KIND, words = "Hotel Rivage",
                        value = "2027-03-12T15:00", quote = "Check-in 12 March 2027, check-out 16 March 2027.",
                        at = at("2026-12-05T08:00:00Z"),
                        plan = Leg(type = Leg.STAY, name = "Hotel Rivage", from = Spot("Lyon", "LYS", zone = "Europe/Paris"), end = "2027-03-16T11:00").text),
                    FolderEntry(folderId = trip, source = FolderEntry.ADDED, kind = Leg.KIND, words = "Train home", value = "2027-03-16T18:00",
                        quote = "Train home on 16 March 2027 at 18:00.", at = at("2026-12-10T08:00:00Z"),
                        plan = Leg(type = Leg.TRAIN, number = "T1", from = Spot("Lyon", "LYS", zone = "Europe/Paris"), to = Spot("Paris", "PAR"), end = "2027-03-16T22:00").text),
                    FolderEntry(folderId = trip, source = FolderEntry.MAIL, sourceId = hotel, kind = "money", label = "paid", words = "Hotel Rivage",
                        value = "410.00 EUR", quote = "Total paid: 410.00 EUR.", at = at("2026-12-05T08:00:00Z"),
                        plan = FolderExpenses.encodeInfo(ExpenseInfo(day = "2027-03-12", merchant = "Hotel Rivage"))),
                    FolderEntry(folderId = trip, source = FolderEntry.MAIL, sourceId = garage, kind = "number", label = "booking", words = "Booking number",
                        value = "CA-8841", quote = "Your car CA-8841 is due for service at the garage in Lyon.", at = at("2026-12-10T09:00:00Z")),
                    FolderEntry(folderId = trip, source = FolderEntry.SAID, sourceId = 900, kind = "event", words = "Called the garage", quote = "I called the garage today",
                        at = at("2026-12-14T10:00:00Z"), fix = FolderEntry.MINE, fixedAt = at("2026-12-14T10:00:00Z")),
                    FolderEntry(folderId = car, source = FolderEntry.MAIL, sourceId = carMail, kind = "number", label = "booking", words = "Booking number",
                        value = "CA-8841", quote = "We booked your car CA-8841 for service.", at = at("2026-12-01T09:00:00Z")),
                    FolderEntry(folderId = car, source = FolderEntry.MAIL, sourceId = carMail, kind = "step", who = "them", words = "Garage Nordlicht services the car",
                        quote = "We booked your car CA-8841 for service.", at = at("2026-12-01T09:00:00Z"), due = "2026-12-21"),
                ))
                return@runBlocking trip
            }
            "pick" -> {
                val wash = folder("Washing machine")
                val car = folder("Car service", created = now - 9000)
                val a = fdao.insertMail(mail(1, wash, "orders@appliance.example", "Appliance Shop", "Order 30-118, washer",
                    "2026-12-01T09:00:00Z", "<a1@appliance.example>", "Order 30-118: washer.", "30-118"))
                val b = fdao.insertMail(mail(2, wash, "orders@appliance.example", "Appliance Shop", "Delivery slot for 30-118",
                    "2026-12-02T09:00:00Z", "<a2@appliance.example>", "Delivery of order 30-118 on Friday.", "30-118"))
                val c = fdao.insertMail(mail(3, wash, "orders@appliance.example", "Appliance Shop", "Order 30-207, dryer",
                    "2026-12-10T09:00:00Z", "<b1@appliance.example>", "Order 30-207: dryer.", "30-207"))
                fdao.insertMail(mail(4, wash, "orders@appliance.example", "Appliance Shop", "Delivery slot for 30-207",
                    "2026-12-11T09:00:00Z", "<b2@appliance.example>", "Delivery of order 30-207 on Monday.", "30-207"))
                fdao.insertMail(mail(5, car, "service@garage-nordlicht.example", "Garage Nordlicht", "Booking CA-8841",
                    "2026-12-01T09:00:00Z", "<car@nordlicht.example>", "We booked your car CA-8841 for service.", "CA-8841"))
                fdao.insertEntries(listOf(
                    FolderEntry(folderId = wash, source = FolderEntry.MAIL, sourceId = a, kind = "number", label = "order", words = "Order number",
                        value = "30-118", quote = "Order 30-118: washer.", at = at("2026-12-01T09:00:00Z")),
                    FolderEntry(folderId = wash, source = FolderEntry.MAIL, sourceId = c, kind = "number", label = "order", words = "Order number",
                        value = "30-207", quote = "Order 30-207: dryer.", at = at("2026-12-10T09:00:00Z")),
                ))
                return@runBlocking wash
            }
            "join" -> {
                val wash = folder("Washing machine", created = now - 20000)
                val other = folder("New washing machine", created = now - 9000)
                folder("Dryer claim", created = now - 3000)
                val m1 = fdao.insertMail(mail(1, wash, "help@shop.example", "Shop", "Claim KL-4471",
                    "2026-12-01T09:00:00Z", "<wash1@shop.example>", "Your claim KL-4471 is open.", "KL-4471"))
                val m2 = fdao.insertMail(mail(2, other, "help@shop.example", "Shop", "Repair visit for KL-4471",
                    "2026-12-02T09:00:00Z", "<wash2@shop.example>", "A repair visit is booked for claim KL-4471.", "KL-4471"))
                fdao.insertEntries(listOf(
                    FolderEntry(folderId = wash, source = FolderEntry.MAIL, sourceId = m1, kind = "number", label = "case", words = "Case number",
                        value = "KL-4471", quote = "Your claim KL-4471 is open.", at = at("2026-12-01T09:00:00Z")),
                    FolderEntry(folderId = other, source = FolderEntry.MAIL, sourceId = m2, kind = "event", words = "Repair visit booked",
                        quote = "A repair visit is booked for claim KL-4471.", at = at("2026-12-02T09:00:00Z")),
                ))
                return@runBlocking wash
            }
            "receipts" -> {
                val trip = folder("Trip to Lyon")
                val hotel = fdao.insertMail(mail(1, trip, "desk@hotel-rivage.example", "Hotel Rivage", "Booking LY-20418",
                    "2026-12-05T08:00:00Z", "<hotel@rivage.example>", "Hotel Rivage, Lyon. Check-in 12 December 2026, check-out 16 December 2026. Total paid: 410.00 EUR."))
                fdao.insertEntries(listOf(
                    FolderEntry(folderId = trip, source = FolderEntry.MAIL, sourceId = hotel, kind = Leg.KIND, words = "Hotel Rivage",
                        value = "2026-12-12T15:00", quote = "Check-in 12 December 2026, check-out 16 December 2026.",
                        at = at("2026-12-05T08:00:00Z"),
                        plan = Leg(type = Leg.STAY, name = "Hotel Rivage", from = Spot("Lyon", "LYS", zone = "Europe/Paris"), end = "2026-12-16T11:00").text),
                    FolderEntry(folderId = trip, source = FolderEntry.ADDED, kind = Leg.KIND, words = "Train home", value = "2026-12-16T18:00",
                        quote = "Train home on 16 December 2026 at 18:00.", at = at("2026-12-10T08:00:00Z"),
                        plan = Leg(type = Leg.TRAIN, number = "T1", from = Spot("Lyon", "LYS", zone = "Europe/Paris"), to = Spot("Paris", "PAR"), end = "2026-12-16T22:00").text),
                ))
                val offer = app.caboose.folders.ReceiptOffer(
                    account = "1", box = "all", uid = 9, messageId = "<taxi@taxis-lyon.example>",
                    subject = "Your ride receipt", sender = "receipts@taxis-lyon.example",
                    senderName = "Taxis Lyon", at = at("2026-12-14T21:15:00Z"), amount = "18.40 EUR",
                )
                fdao.setTold(trip, app.caboose.folders.FolderTold.write(app.caboose.folders.FolderTold(receipts = listOf(offer))))
                return@runBlocking trip
            }
            else -> return@runBlocking 0L
        }
    }
}
