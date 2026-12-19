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
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderTold
import app.caboose.folders.Leg
import app.caboose.folders.ReceiptOffer
import app.caboose.folders.Spot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.ZoneId

/**
 * Debug builds only: invented trip receipts and expenses for screenshots from launch extras `seed_trip` (`before` or `after`)
 * and `seed_trip_theme` (`light` or `dark`). All data is invented. Returns the folder id to open.
 */
object TripBuild {
    private const val NAME = "Lisbon trip"

    fun read(intent: Intent): Pair<String, String?>? =
        intent.getStringExtra("seed_trip")?.trim()?.lowercase()?.takeIf { it in setOf("before", "after") }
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
        fdao.allOnce().filter { it.name == NAME }.forEach { fdao.drop(it.id) }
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
