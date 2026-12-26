package app.caboose.parcel

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import app.caboose.agent.TripBuild
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopPage
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalTime
import java.util.Base64

/**
 * Debug builds only: invented parcels to pick up from launch extra `seed_parcel`: `last` (its last day), `waiting`, `unsure`, `money`, `link` (a code that waits
 * for a tap), `locker`, `number` (no code), `order` (the page of its order), `shopping` (the page of Your shopping) or `empty`. `seed_parcel_open` opens its `page` or `code`.
 */
object ParcelBuild {
    private const val ID = "seed-parcel"
    private const val TEXT = "PW1|551200987705|K7F3"

    /** The folder to open, or 0. */
    fun read(ctx: Context, intent: Intent): Long {
        val mode = intent.getStringExtra("seed_parcel")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return 0
        val theme = intent.getStringExtra("seed_parcel_theme")?.trim()?.lowercase()
        TripBuild.todayOverride = LocalDate.of(2027, 1, if (mode in setOf("last", "order")) 13 else 8); TripBuild.timeOverride = LocalTime.of(10, 0)
        Prefs.get(ctx).update { (if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k") else it).copy(onboarded = true, theme = theme ?: it.theme) }
        return runBlocking(Dispatchers.IO) {
            val at = LocalDate.of(2027, 1, 7).atTime(9, 0).atZone(ParcelDesk.zone).toInstant().toEpochMilli(); val folders = AppDb.get(ctx).folders()
            folders.allOnce().filter { it.name == "Voltwerk: desk lamp" }.forEach { folders.drop(it.id) }
            ParcelDesk.change(ctx) { l -> l.filter { !it.id.startsWith(ID) } }
            var open = 0L; var order = ""
            if (mode == "order" || mode == "shopping") {
                val home = ShopDesk.start(ctx)
                val id = folders.insert(Folder(name = "Voltwerk: desk lamp", state = Folder.KEPT, createdAt = at, checkedAt = at, seenAt = at))
                ShopDesk.dao(ctx).putPage(ShopPage(id, ShopPage.ORDER, parentId = home, shop = "voltwerk.example", number = "VW-418833")); order = "$id"; open = if (mode == "order") id else home
            }
            val file = "$ID.png"; val small = QRCodeWriter().encode(TEXT, BarcodeFormat.QR_CODE, 150, 150)
            val bytes = ByteArrayOutputStream().also { o -> Bitmap.createBitmap(IntArray(150 * 150) { if (small[it % 150, it / 150]) Color.BLACK else Color.WHITE }, 150, 150, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, o) }.toByteArray()
            val base = Parcel(ID, "Parcelway", "551200987705", shop = "Voltwerk", order = order, kind = Parcel.SHOP, place = "Kiosk Lindenblatt", street = "Müllerstraße 12", postcode = "10117", town = "Musterstadt",
                until = ParcelUntil("2027-01-13", ParcelUntil.COUNTED, words = "7 Kalendertage", days = 7), hours = List(5) { "08:00-18:30" } + "09:00-14:00" + "",
                picture = file, raw = Base64.getEncoder().encodeToString(TEXT.toByteArray(Charsets.ISO_8859_1)), format = app.caboose.folders.TravelCodeFormat.QR, poor = true, bring = "Bring your identity card.", mails = listOf(ParcelMail(account = "1", box = "all", uid = 1, at = at, subject = "Ihr Paket liegt im Paketshop bereit")))
            val none = base.copy(picture = "", raw = "", format = "", poor = false)
            val list = when (mode) {
                "empty" -> emptyList()
                "unsure" -> listOf(none.copy(trust = Parcel.UNSURE, poses = true, order = ""))
                "money" -> listOf(none.copy(trust = Parcel.UNSURE, poses = true, asks = "money", askWords = "Pay 1.95 EUR", bring = ""))
                "link" -> listOf(none.copy(trust = Parcel.LIKELY, relay = "Firefox Relay", link = "https://img.parcelway.example/q/7"))
                "locker" -> listOf(none.copy(carrier = "Boxpoint", kind = Parcel.LOCKER, place = "Locker 214", code = "482913", hours = emptyList(), bring = "", until = ParcelUntil("2027-01-09", ParcelUntil.STATED, words = "until 9 January, 18:00")))
                "number" -> listOf(none)
                "shopping" -> listOf(base, none.copy(id = "$ID-2", number = "660311204418", shop = "", order = "", trust = Parcel.UNSURE, poses = true, asks = "money", askWords = "Pay 1.95 EUR", bring = ""))
                else -> listOf(base)
            }
            ParcelDesk.change(ctx) { it + list }
            if (list.any { it.picture.isNotEmpty() }) java.io.File(ctx.filesDir, "parcels").let { d -> d.mkdirs(); java.io.File(d, file).writeBytes(bytes) }
            when (intent.getStringExtra("seed_parcel_open")) { "page" -> ParcelDesk.open.value = ParcelDesk.Open(ID); "code" -> ParcelDesk.open.value = ParcelDesk.Open(ID, code = true) }
            open
        }
    }
}
