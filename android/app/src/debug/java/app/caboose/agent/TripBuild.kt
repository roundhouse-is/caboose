package app.caboose.agent

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.CoverPart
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
import app.caboose.folders.Rider
import app.caboose.folders.Spot
import app.caboose.folders.DetectedCode
import app.caboose.folders.TermFact
import app.caboose.folders.TravelCodeFormat
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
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
    const val BOARDING_ONE = "boarding_one"
    const val BOARDING_TWO = "boarding_two"
    const val BOARDING_CUTOUT = "boarding_cutout"
    const val NOMAIL = "nomail"
    const val FAILMAIL = "failmail"
    /** A Tindvik trip from two screenshots of boarding passes, one of which names no day. */
    const val PASS = "pass"
    /** A Brightwater trip with a rental whose mail names only the town, and the branch that the lookup found on the company's site. */
    const val RENTAL = "rental"
    const val TICKETS = "tickets"
    /** A rail trip whose mail cancels the return trip, with tickets that do not print which way they are: the page asks which one. */
    const val CANCEL_ASK = "cancel_ask"
    /** The same after the decision model chose the way back. */
    const val CANCELLED = "cancelled"
    const val ONBALL = "onball"
    const val ONBALL_TRAINS = "onballtrains"
    const val ONBALL_AFTER = "onballafter"
    const val ONBALL_RETURN = "onballreturn"
    const val ONBALL_HEALTH = "onballhealth"
    const val ONBALL_FLIGHT = "onballflight"
    const val ONBALL_VISITS = "onballvisits"
    const val ONBALL_ONE_WAY = "onballoneway"
    const val ONBALL_HOTEL = "onballhotel"
    const val ONBALL_PAPER = "onballpaper"
    const val ONBALL_EARLIER = "onballearlier"
    const val ONBALL_EVE = "onballeve"
    const val ONBALL_STAY = "onballstay"
    /** [ONBALL_EARLIER] today at 10:00, with a train tomorrow and a folder of steps: one missed, one of today, one of tomorrow and one in two weeks. */
    const val ONBALL_DAY = "onballday"
    /** The same day at eight in the evening, with a flight at six the next morning. */
    const val ONBALL_DAY_EVE = "onballdayeve"
    /** The same day, with a train in two weeks that was cancelled. */
    const val ONBALL_DAY_LOST = "onballdaylost"
    private val DAYS = setOf(ONBALL_DAY, ONBALL_DAY_EVE, ONBALL_DAY_LOST)
    private const val STEPS = "Flat on Elm Street"
    /** Two rail tickets with a code each, for two people, and trains that the tickets do not cover. */
    const val TICKET_DAY = "ticketday"
    /** Only a boarding pass for a flight today, that says when boarding begins and not when it leaves. */
    const val FLIGHT_DAY = "flightday"
    /** The same with the departure that the person wrote, after boarding and before it. */
    const val FLIGHT_BOTH = "flightboth"; const val FLIGHT_CLASH = "flightclash"
    /** [TICKET_DAY] with a web link code beside the code of the way out. */
    const val TICKET_DAY_LINK = "ticketday_link"
    @Volatile var todayOverride: LocalDate? = null
    /** The time of [todayOverride], 10:00 when it is null. */
    @Volatile var timeOverride: LocalTime? = null
    private const val NAME = "Lisbon trip"
    private const val FRAME = "Norland trip"
    private const val DRESDEN = "Dresden trip"
    private const val BERGEN = "Bergen trip"
    private const val TINDVIK = "Tindvik trip"
    private const val NUMBERS_NAME = "Nordhafen car hire"
    const val NUMBERS = "numbers"
    private const val BRIGHTWATER = "Brightwater trip"

    /** Extra `travel_times`: where a debug build asks for travel times. Without it none is asked, so that no test and no invented trip reaches a public service. */
    @Volatile private var travel = ""
    fun travel(ctx: Context): String = travel
    fun today(): LocalDate = todayOverride ?: LocalDate.now()
    fun now(): Instant = todayOverride?.atTime(timeOverride ?: LocalTime.of(10, 0))?.atZone(ZoneId.systemDefault())?.toInstant() ?: Instant.now()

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

    /** Generates an invented single-page ticket PDF containing crisp vector barcode modules. */
    private fun makeTicketPdf(
        header: String,
        lines: List<String>,
        payload: String,
        format: BarcodeFormat,
        /** A web address as a second, smaller code at the foot. */ link: String = "",
    ): ByteArray {
        val pageW = 612
        val pageH = 792
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, 1).create())
        val canvas = page.canvas
        canvas.drawColor(Color.WHITE)

        val hPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(header, 48f, 68f, hPaint)

        val lPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = 15f
        }
        lines.forEachIndexed { i, line ->
            canvas.drawText(line, 48f, 106f + i * 24f, lPaint)
        }

        fun code(payload: String, format: BarcodeFormat, targetSide: Float, oy: Float) {
            val matrix = MultiFormatWriter().encode(payload, format, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
            val cell = targetSide / maxOf(matrix.width, matrix.height).coerceAtLeast(1)
            val ox = (pageW - cell * matrix.width) / 2f
            val bPaint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
            for (my in 0 until matrix.height) {
                for (mx in 0 until matrix.width) {
                    if (!matrix[mx, my]) continue
                    canvas.drawRect(
                        ox + mx * cell,
                        oy + my * cell,
                        ox + (mx + 1) * cell,
                        oy + (my + 1) * cell,
                        bPaint,
                    )
                }
            }
        }
        code(payload, format, 260f, 250f)
        if (link.isNotEmpty()) code(link, BarcodeFormat.QR_CODE, 160f, 580f)
        doc.finishPage(page)
        val out = ByteArrayOutputStream()
        doc.writeTo(out)
        doc.close()
        return out.toByteArray()
    }

    /** A blurred PDF417 code on white, for a card whose cut-out cannot be redrawn. */
    private fun blurryPdf417Png(): ByteArray {
        val payload = "M1BERG/OLA            EAB12CD BERSLVNV 0210 357Y012B0001 100"
        val matrix = MultiFormatWriter().encode(payload, BarcodeFormat.PDF_417, 600, 180, mapOf(EncodeHintType.MARGIN to 2))
        val pad = 40
        val w = matrix.width + pad * 2
        val h = matrix.height + pad * 2
        val src = IntArray(w * h) { Color.WHITE }
        for (my in 0 until matrix.height) for (mx in 0 until matrix.width) {
            if (matrix[mx, my]) src[(pad + my) * w + pad + mx] = Color.BLACK
        }
        val radius = 2
        val blurred = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0
            var count = 0
            for (dy in -radius..radius) {
                val py = (y + dy).coerceIn(0, h - 1)
                for (dx in -radius..radius) {
                    val px = (x + dx).coerceIn(0, w - 1)
                    sum += src[py * w + px] and 0xFF
                    count++
                }
            }
            val v = sum / count
            blurred[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val bmp = Bitmap.createBitmap(blurred, w, h, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    /** Stores [png] as the cached blurry PDF417 cut-out of [fileId] with no raw bytes. */
    private fun writeCutoutCache(ctx: Context, fileId: Long, size: Long, png: ByteArray, value: String) {
        val dir = File(ctx.cacheDir, "boarding-codes").apply { mkdirs() }
        val crop = File(dir, "${fileId}-${size}_p0_0.png")
        crop.writeBytes(png)
        val code = DetectedCode(page = 0, format = TravelCodeFormat.PDF417, value = value, cropPath = crop.absolutePath, blurry = true)
        File(dir, "${fileId}-${size}.json").writeText(Json.encodeToString(listOf(code)))
    }

    /** Seeds the Selvhaven trip on the day before departure with one or two real-barcode ticket PDFs. */
    private suspend fun boarding(ctx: Context, now: Long, two: Boolean, cutout: Boolean = false): Long {
        if (todayOverride == null) todayOverride = LocalDate.of(2026, 12, 22)
        val id = frame(ctx, now)
        val fdao = AppDb.get(ctx).folders()
        fun at(iso: String) = Instant.parse(iso).toEpochMilli()
        val pAt = at("2026-12-20T10:00:00Z")

        val oldEntries = fdao.entriesOnce(id)
        val flyEntry = oldEntries.firstOrNull { it.kind == Leg.KIND && Leg.of(it)?.type == Leg.FLIGHT }
        val railEntry = oldEntries.firstOrNull { it.kind == Leg.KIND && Leg.of(it)?.type == Leg.TRAIN }

        suspend fun addPdf(fileName: String, title: String, text: String, pdfBytes: ByteArray, mime: String = FolderFile.PDF): Pair<Long, Long> {
            val row = FolderPapers.added(id, FolderMail.SHARED, fileName, pAt, text).copy(
                place = FolderMail.IN,
                title = title,
                readAt = pAt,
                filesAt = pAt,
                foundAt = pAt,
            )
            val pid = fdao.insertMail(row)
            val fileRow = FolderFile(folderId = id, mailId = pid, name = fileName, mime = mime, size = pdfBytes.size.toLong())
            val fid = fdao.insertFile(fileRow)
            fdao.setPaper(pid, fid)
            val stored = FolderFiles.file(ctx, fileRow.copy(id = fid))
            stored.parentFile?.mkdirs()
            stored.writeBytes(pdfBytes)
            return pid to fid
        }

        val bpBytes = if (cutout) {
            blurryPdf417Png()
        } else {
            makeTicketPdf(
                header = "Nordvind Boarding Pass",
                lines = listOf("Flight NV 210 BER to SLV", "Wed 23 Dec 2026, 08:15", "Ola Berg, seat 12A"),
                payload = "M1BERG/OLA            EAB12CD BERSLVNV 0210 357Y012A0001 100",
                format = BarcodeFormat.AZTEC,
            )
        }
        val (bpMailId, bpFileId) = addPdf(
            fileName = if (cutout) "NV210-Ola.png" else "NV210-Ola.pdf",
            title = "Boarding pass NV 210",
            text = "Nordvind Boarding Pass. Flight NV 210 BER to SLV, Wed 23 Dec 2026, 08:15. Ola Berg, seat 12A.",
            pdfBytes = bpBytes,
            mime = if (cutout) "image/png" else FolderFile.PDF,
        )
        if (cutout) {
            writeCutoutCache(
                ctx, bpFileId, bpBytes.size.toLong(), bpBytes,
                "M1BERG/OLA            EAB12CD BERSLVNV 0210 357Y012B0001 100",
            )
        }
        if (flyEntry != null) fdao.dropEntries(listOf(flyEntry.id))
        val bpLeg = Leg(
            type = Leg.FLIGHT,
            number = "NV 210",
            from = Spot("Berlin", "BER", terminal = "1", gate = "B4", zone = "Europe/Berlin"),
            to = Spot("Selvhaven", "SLV", zone = "Europe/Oslo"),
            end = "2026-12-23T10:40",
            people = listOf(Rider("Ola Berg", seat = "12A")),
        )
        fdao.insertEntries(listOf(
            FolderEntry(
                folderId = id,
                source = FolderEntry.MAIL,
                sourceId = bpMailId,
                kind = Leg.KIND,
                words = "Flight to Selvhaven",
                value = "2026-12-23T08:15",
                quote = "Flight NV 210 BER to SLV, Wed 23 Dec 2026, 08:15. Ola Berg, seat 12A.",
                at = pAt,
                plan = bpLeg.text,
            ),
        ))

        if (two) {
            val trainBytes = makeTicketPdf(
                header = "Norland Rail Ticket",
                lines = listOf("Train R 41 Selvhaven to Kornmark", "Sat 26 Dec 2026, 11:04", "Mia Berg, seat 42"),
                payload = "NR-R41-SLV-KMK-20261226-MIA-42",
                format = BarcodeFormat.QR_CODE,
            )
            val (trainMailId, _) = addPdf(
                fileName = "R41-Mia.pdf",
                title = "Train ticket R 41",
                text = "Norland Rail Ticket. Train R 41 Selvhaven to Kornmark, Sat 26 Dec 2026, 11:04. Mia Berg, seat 42.",
                pdfBytes = trainBytes,
            )
            if (railEntry != null) fdao.dropEntries(listOf(railEntry.id))
            val trainLeg = Leg(
                type = Leg.TRAIN,
                number = "R 41",
                from = Spot("Selvhaven", zone = "Europe/Oslo"),
                to = Spot("Kornmark", zone = "Europe/Oslo"),
                end = "2026-12-26T13:20",
                people = listOf(Rider("Mia Berg", seat = "42")),
            )
            fdao.insertEntries(listOf(
                FolderEntry(
                    folderId = id,
                    source = FolderEntry.MAIL,
                    sourceId = trainMailId,
                    kind = Leg.KIND,
                    words = "Train to Kornmark",
                    value = "2026-12-26T11:04",
                    quote = "Train R 41 Selvhaven to Kornmark, Sat 26 Dec 2026, 11:04. Mia Berg, seat 42.",
                    at = pAt,
                    plan = trainLeg.text,
                ),
            ))
        }
        return id
    }

    /** A Bergen trip folder with one hand-added rail ticket paper and either no mailbox or a failing connected mailbox. */
    private suspend fun paperTrip(ctx: Context, now: Long, withMail: Boolean): Long {
        val fdao = AppDb.get(ctx).folders()
        val stated = app.caboose.folders.TripData(
            listOf(app.caboose.folders.TripStated("Bergen", "2027-02-14", "2027-02-17", app.caboose.folders.TripStated.MINE)),
            from = "2027-02-14", to = "2027-02-17", seen = listOf("Bergen"),
        )
        val id = fdao.insert(Folder(
            name = BERGEN, given = BERGEN, state = Folder.KEPT, createdAt = now,
            checkedAt = if (withMail) now else 0L, seenAt = now, said = Folder.NONE,
            trip = stated.text, kind = Folder.TRIP, boxes = if (withMail) "1" else "",
        ))
        val paperText = "Rail ticket, Oslo to Bergen. Booking number QK4P2M. Order number 914-5521873306(2)."
        val paper = FolderPapers.added(id, FolderMail.SHARED, "Pass_2041_K.pdf", now, paperText).copy(
            title = "Rail ticket, Oslo to Bergen", readAt = now, filesAt = now,
        )
        val pid = fdao.insertMail(paper)
        val pdf = "%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Count 1/Kids[3 0 R]>>endobj\n3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n".toByteArray()
        val fileRow = FolderFile(folderId = id, mailId = pid, name = "Pass_2041_K.pdf", mime = FolderFile.PDF, size = pdf.size.toLong())
        val fileId = fdao.insertFile(fileRow)
        fdao.setPaper(pid, fileId)
        val stored = FolderFiles.file(ctx, fileRow.copy(id = fileId))
        stored.parentFile?.mkdirs(); stored.writeBytes(pdf)
        fdao.insertEntries(listOf(
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = pid, kind = "number", label = "booking",
                words = "Booking number", value = "QK4P2M", quote = "Booking number QK4P2M.", at = now),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = pid, kind = "number", label = "order",
                words = "Order number", value = "914-5521873306(2)", quote = "Order number 914-5521873306(2).", at = now),
        ))
        if (withMail) {
            val mail = app.caboose.mail.MailHub.accounts(ctx)
            if (mail.all.none { it.address == "alex@example.com" }) {
                val core = mail.save(app.caboose.mail.MailAccount(address = "alex@example.com", imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "invented", provider = "Fastmail"), "", now)
                core.store.update { it.copy(read = true) }
            }
            FolderDesk.busy.value = FolderDesk.busy.value + (id to app.caboose.folders.FolderBusy(fault = "Your mailbox could not be reached.", mail = true))
        }
        return id
    }

    /** Two screenshots of boarding passes and no mailbox: one names its day and terminal, the other no day, so its flight is doubtful. */
    private suspend fun passTrip(ctx: Context, now: Long): Long {
        val fdao = AppDb.get(ctx).folders()
        val id = fdao.insert(Folder(name = TINDVIK, given = TINDVIK, state = Folder.KEPT, createdAt = now, checkedAt = 0L, seenAt = now, said = Folder.NONE, kind = Folder.TRIP))
        val pdf = "%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Count 1/Kids[3 0 R]>>endobj\n3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n".toByteArray()
        suspend fun paper(name: String, text: String): Long {
            val pid = fdao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, name, now, text).copy(readAt = now, filesAt = now))
            val row = FolderFile(folderId = id, mailId = pid, name = "$name.pdf", mime = FolderFile.PDF, size = pdf.size.toLong())
            val fileId = fdao.insertFile(row); fdao.setPaper(pid, fileId)
            FolderFiles.file(ctx, row.copy(id = fileId)).apply { parentFile?.mkdirs(); writeBytes(pdf) }
            return pid
        }
        val out = paper("Boarding pass NV418", "BOARDING PASS\nNordvind Air\nFlight NV418\nMon 21 Dec 2026\nKornmark (KRM) Departs 11:15 Terminal 1\nTindvik (TDV) Arrives 12:50\nBooking QPL7RZ\nSeat 14C")
        val back = paper("Boarding pass NV421", "BOARDING PASS\nNordvind Air\nFlight NV421\nTindvik (TDV) to Kornmark (KRM)\nBooking QPL7RZ\nSeat 9A")
        val there = Leg(Leg.FLIGHT, "NV418", "Nordvind Air", "QPL7RZ", Spot("Kornmark", "KRM", terminal = "Terminal 1"), Spot("Tindvik", "TDV"), end = "2026-12-21T12:50", people = listOf(Rider("Alex Lund", "14C")))
        val home = Leg(Leg.FLIGHT, "NV421", "Nordvind Air", "QPL7RZ", Spot("Tindvik", "TDV"), Spot("Kornmark", "KRM"))
        fdao.insertEntries(listOf(
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = out, kind = Leg.KIND, words = "Flight NV418 to Tindvik", value = "2026-12-21T11:15", quote = "Kornmark (KRM) Departs 11:15 Terminal 1", at = now, plan = there.text),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = back, kind = Leg.KIND, words = "Flight NV421 to Kornmark", value = "2026-12-27T15:10", quote = "Flight NV421", at = now, plan = home.text, doubt = FolderEntry.COMPARE),
        ))
        return id
    }

    /**
     * The invented Nordhafen car hire with its booking mail and the general terms of the company, read before numbers were held to the
     * person's own matter. Its rental agreement was read across its two columns, so the page says so once for that paper.
     */
    private suspend fun numbers(ctx: Context, now: Long): Long {
        val fdao = AppDb.get(ctx).folders()
        fdao.allOnce().filter { it.name == NUMBERS_NAME }.forEach { fdao.drop(it.id) }
        val id = fdao.insert(Folder(name = NUMBERS_NAME, given = NUMBERS_NAME, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, trip = app.caboose.folders.TripData(seen = emptyList()).text, kind = Folder.TRIP))
        val mailText = "Dear Mira Okafor,\nThank you for your booking LK-58213 with Larkspur Car Hire.\nPick-up: Nordhafen Airport, 14 May 2027 at 10:00.\nFor questions about your booking call +49 30 5550 7788.\nYour voucher VC-4410 is attached.\nLarkspur Car Hire GmbH, HRB 123456, Nordhafen register court."
        val agreement = "Rental agreement Larkspur Car Hire\nYour rental agreement number is Pick-up at the Nordhafen Airport desk,\nRA-77120 for the car below. open from 7:00 to 22:00 every day."
        // Read the day before, so nothing of it is new since the last look.
        val t = now - 86_400_000L
        val mail = fdao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, messageId = "<seed-numbers-1@hire.example>", sender = "bookings@hire.example", senderName = "Larkspur Car Hire",
            subject = "Your booking LK-58213", at = t, text = mailText, fits = "yes", place = FolderMail.IN, readAt = t))
        val paper = fdao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 2, messageId = "<seed-numbers-2@hire.example>", sender = "bookings@hire.example", senderName = "Larkspur Car Hire",
            subject = "Rental agreement.pdf", at = t, text = agreement, fits = "yes", place = FolderMail.IN, readAt = t, filesAt = t, paper = FolderMail.ATTACHED, part = mail))
        fun number(source: Long, label: String, words: String, value: String, quote: String, doubt: String = "", n: Int) =
            FolderEntry(folderId = id, kind = "number", label = label, words = words, value = value, quote = quote, source = FolderEntry.MAIL, sourceId = source, at = t + n, doubt = doubt)
        fdao.insertEntries(listOf(
            number(mail, "booking", "Booking number", "LK-58213", "Thank you for your booking LK-58213 with Larkspur Car Hire.", n = 0),
            number(mail, "phone", "Larkspur Car Hire", "+49 30 5550 7788", "For questions about your booking call +49 30 5550 7788.", n = 1),
            number(mail, "other", "Voucher", "VC-4410", "Your voucher VC-4410 is attached.", n = 2),
            number(paper, "other", "Rental agreement", "RA-77120", "Your rental agreement number is RA-77120 for the car below.", FolderEntry.COMPARE, n = 3),
        ))
        return id
    }

    /** The invented Ammerfeld to Tindvik pair of tickets on the day of the way out, with Next, both cards and Not booked yet. */
    private suspend fun tickets(ctx: Context, now: Long): Long {
        if (todayOverride == null) todayOverride = LocalDate.of(2027, 2, 9)
        val fdao = AppDb.get(ctx).folders()
        fun at(iso: String) = Instant.parse(iso).toEpochMilli()
        val stated = app.caboose.folders.TripData(listOf(app.caboose.folders.TripStated("Tindvik", "2027-02-09", "2027-02-14", app.caboose.folders.TripStated.MINE)),
            from = "2027-02-09", to = "2027-02-14", seen = listOf("Tindvik"))
        val id = fdao.insert(Folder(name = "Ammerfeld to Tindvik", given = "Ammerfeld to Tindvik", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, trip = stated.text, kind = Folder.TRIP))
        val cover = "Die Fahrkarte ist für diesen Abschnitt nicht gültig."
        val outText = "Online-Ticket\nFahrkarte Beispielbahn\nGültigkeit: 09.02.2027 00:00 Uhr bis 10.02.2027 10:00 Uhr\nAuftragsnummer: 700100200300\n$cover"
        val backText = "Online-Ticket\nFahrkarte Beispielbahn\nGültigkeit: 14.02.2027 00:00 Uhr bis 15.02.2027 10:00 Uhr\nAuftragsnummer: 700100200300\n$cover"
        val pAt = at("2026-12-22T09:00:00Z")
        suspend fun paper(name: String, text: String): Long = fdao.insertMail(FolderPapers.added(id, FolderMail.SHARED, name, pAt, text).copy(readAt = pAt))
        val out = paper("way-out.pdf", outText); val back = paper("way-back.pdf", backText)
        fun plan(source: Long, start: String, words: String, leg: Leg, doubt: String = "") = FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = source, kind = Leg.KIND, words = words, value = start, quote = words, at = pAt + 1, doubt = doubt, plan = leg.text)
        fun term(source: Long, n: Int, topic: String, label: String, summary: String, quote: String, detail: Map<String, String> = emptyMap()) = FolderEntry(
            folderId = id, kind = TermFact.KIND, label = label, words = label, value = summary, quote = quote, source = FolderEntry.MAIL, sourceId = source, at = pAt + 10 + n,
            plan = TermFact(agreement_kind = "train", agreement_id = "700100200300", parties = "Fahrkarte Beispielbahn", topic = topic, label = label, summary = summary, detail = detail, quote = quote).text())
        val reOut = Leg(Leg.TRAIN, "RE96", "", "700100200300", Spot("Nordhafen Hbf", gate = "3"), Spot("Tindvik"), "2027-02-09T20:47").copy(notCovered = true, coverQuote = cover)
        val reBack = Leg(Leg.TRAIN, "RE95", "", "700100200300", Spot("Tindvik"), Spot("Kornmark Hbf"), "2027-02-14T10:43").copy(notCovered = true, coverQuote = cover)
        fun coverStep(source: Long, n: Int, leg: Leg, start: String) = FolderEntry(
            folderId = id, source = FolderEntry.MAIL, sourceId = source, kind = "step", label = "cover", who = "person", words = leg.coverStep(start), quote = cover, value = "", at = pAt + 20 + n,
            plan = CoverPart(start, leg.from.name.ifEmpty { leg.from.code }, leg.to.name.ifEmpty { leg.to.code }).text())
        fdao.insertEntries(listOf(
            plan(out, "2027-02-09T13:14", "Train to Nordhafen Hbf", Leg(Leg.TRAIN, "ICE 9903", "", "700100200300", Spot("Ammerfeld Hbf"), Spot("Nordhafen Hbf"), "2027-02-09T17:52")),
            plan(out, "2027-02-09T14:00", "Train to Tindvik", Leg(Leg.TRAIN, "RE98", "", "700100200300", Spot("Ammerfeld Hbf"), Spot("Tindvik"), "2027-02-09T17:30"), doubt = FolderEntry.COMPARE),
            plan(out, "2027-02-09T18:09", "Train to Tindvik", reOut),
            plan(back, "2027-02-14T09:33", "Train to Kornmark Hbf", reBack),
            plan(out, "2027-02-09T15:00", "Hotel Fjord", Leg(Leg.STAY, "", "Hotel Fjord", "700100200300", Spot("Hotel Fjord", address = "Fjordvegen 4, Tindvik", zone = "Europe/Oslo"), Spot(), "2027-02-14T10:00")),
            plan(out, "2027-02-10T09:03", "Train to Kornmark Hbf", Leg(Leg.TRAIN, "RE97", "", "700100200300", Spot("Tindvik"), Spot("Kornmark Hbf"), "2027-02-10T10:13"), doubt = FolderEntry.COMPARE),
            coverStep(out, 1, reOut, "2027-02-09T18:09"),
            coverStep(back, 2, reBack, "2027-02-14T09:33"),
            term(out, 1, "plan_tier", "Fare", "Sparpreis Beispiel (Hinfahrt)", "Sparpreis Beispiel (Hinfahrt)", mapOf("direction" to "out")),
            term(out, 2, "dates_term", "Valid", "9 Feb 2027, 00:00 to 10 Feb 2027, 10:00", "09.02.2027 00:00 Uhr bis 10.02.2027 10:00 Uhr", mapOf("start" to "2027-02-09T00:00", "end" to "2027-02-10T10:00", "direction" to "out")),
            term(out, 3, "rights.changes", "Train binding", "Fixed to ICE 9903", "Zugbindung ICE 9903, 13:14 Uhr am 09.02.2027", mapOf("departs" to "2027-02-09T13:14", "leaves_from" to "Ammerfeld Hbf")),
            term(out, 4, "bring", "What to bring", "Photo ID", "Ihre Fahrkarte ist nur gültig mit einem amtlichen Lichtbildausweis."),
            term(back, 5, "plan_tier", "Fare", "Sparpreis Beispiel (Rückfahrt)", "Sparpreis Beispiel (Rückfahrt)", mapOf("direction" to "back")),
            term(back, 6, "dates_term", "Valid", "14 Feb 2027, 00:00 to 15 Feb 2027, 10:00", "14.02.2027 00:00 Uhr bis 15.02.2027 10:00 Uhr", mapOf("start" to "2027-02-14T00:00", "end" to "2027-02-15T10:00", "direction" to "back")),
            term(back, 7, "rights.changes", "Train binding", "Fixed to ICE 9598", "Zugbindung ICE 9598, 11:03 Uhr am 14.02.2027", mapOf("departs" to "2027-02-14T11:03", "leaves_from" to "Kornmark Hbf")),
            term(back, 8, "bring", "What to bring", "Photo ID", "Ihre Fahrkarte ist nur gültig mit einem amtlichen Lichtbildausweis."),
        ))
        return id
    }

    /**
     * The way out on 9 February and the way back on the 14th, each on its own paper with an invented code and one order number. The way out
     * is for two people with seats and asks for a photo ID. Each paper has one train that its ticket does not cover.
     */
    /** What the reading keeps of the pass in flight-card.json, with its paper. */
    private suspend fun flightDay(ctx: Context, now: Long, leaves: String = ""): Long {
        val day = today(); val fdao = AppDb.get(ctx).folders(); val at = day.minusDays(1).atTime(18, 0).atZone(ZoneId.of("Europe/Oslo")).toInstant().toEpochMilli()
        val printed = day.format(java.time.format.DateTimeFormatter.ofPattern("ddMMM", java.util.Locale.ENGLISH)).uppercase()
        val id = fdao.insert(Folder(name = "Lisbon in winter", given = "Lisbon in winter", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.TRIP))
        val lines = listOf("MUELLER/ANNA MRS", "BERGEN BGO TO LISBON LIS", "FLIGHT NV 0482   $printed", "TERMINAL 1   GATE B12", "BOARDING 11:00", "SEAT 14C")
        val pdf = makeTicketPdf("NORDVIND AIR BOARDING PASS", lines, "M1MUELLER/ANNA MRS    EK7PXQ2 BGOLISNV 0482 %03dY014C0042 100".format(day.dayOfYear), BarcodeFormat.AZTEC)
        val pid = fdao.insertMail(FolderPapers.added(id, FolderMail.SHARED, "boarding-pass.pdf", at, lines.joinToString("\n")).copy(title = "Boarding pass", readAt = at, filesAt = at, termsAt = at))
        val row = FolderFile(folderId = id, mailId = pid, name = "boarding-pass.pdf", mime = FolderFile.PDF, size = pdf.size.toLong())
        val fileId = fdao.insertFile(row); fdao.setPaper(pid, fileId)
        FolderFiles.file(ctx, row.copy(id = fileId)).apply { parentFile?.mkdirs(); writeBytes(pdf) }
        fdao.insertEntries(listOf(
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = pid, kind = Leg.KIND, words = "Flight to Lisbon", value = "$day$leaves", quote = lines[2], at = at, fix = if (leaves.isEmpty()) "" else FolderEntry.MINE, was = if (leaves.isEmpty()) "" else "$day",
                plan = Leg(Leg.FLIGHT, "NV 0482", "", "K7PXQ2", Spot("BERGEN", "BGO", "Terminal 1", gate = "B12", zone = "Europe/Oslo"), Spot("LISBON", "LIS", zone = "Europe/Lisbon"), boards = "11:00",
                    people = listOf(Rider("MUELLER/ANNA MRS", "14C"), Rider("Anna Müller", "14C"))).text),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = pid, kind = TermFact.KIND, label = "What to bring", words = "What to bring", value = "Passport", quote = "Passport", at = at,
                plan = TermFact(agreement_kind = "flight", agreement_id = "K7PXQ2", parties = "Nordvind Air", topic = "bring", label = "What to bring", summary = "Passport", quote = "Passport").text()),
        ))
        return id
    }

    private suspend fun ticketDay(ctx: Context, now: Long, link: Boolean): Long {
        if (todayOverride == null) todayOverride = LocalDate.of(2027, 2, 9)
        val fdao = AppDb.get(ctx).folders()
        val pAt = Instant.parse("2026-12-22T09:00:00Z").toEpochMilli(); val order = "700100200300"
        val stated = app.caboose.folders.TripData(listOf(app.caboose.folders.TripStated("Tindvik", "2027-02-09", "2027-02-14", app.caboose.folders.TripStated.MINE)),
            from = "2027-02-09", to = "2027-02-14", seen = listOf("Tindvik"))
        val id = fdao.insert(Folder(name = "Ammerfeld to Tindvik", given = "Ammerfeld to Tindvik", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, trip = stated.text, kind = Folder.TRIP))
        val cover = "The ticket is not valid on this section."
        suspend fun paper(name: String, title: String, lines: List<String>, payload: String, web: String = ""): Long {
            val pdf = makeTicketPdf("Nordbahn online ticket", lines, payload, BarcodeFormat.QR_CODE, web)
            val pid = fdao.insertMail(FolderPapers.added(id, FolderMail.SHARED, name, pAt, (lines + "Order $order" + cover).joinToString("\n")).copy(title = title, readAt = pAt, filesAt = pAt, termsAt = pAt))
            val row = FolderFile(folderId = id, mailId = pid, name = name, mime = FolderFile.PDF, size = pdf.size.toLong())
            val fileId = fdao.insertFile(row); fdao.setPaper(pid, fileId)
            FolderFiles.file(ctx, row.copy(id = fileId)).apply { parentFile?.mkdirs(); writeBytes(pdf) }
            return pid
        }
        val out = paper("way-out.pdf", "Ticket, way out", listOf("Ammerfeld to Nordhafen, 9 Feb 2027, 13:14", "ICE 9903, 2 people, coach 23"), "INVENTED-WAY-OUT-0902", if (link) "https://nordbahn.example/app" else "")
        val back = paper("way-back.pdf", "Ticket, way back", listOf("Kornmark to Ammerfeld, 14 Feb 2027, 11:03", "ICE 9598, 2 people"), "INVENTED-WAY-BACK-1402")
        fun train(source: Long, start: String, leg: Leg) = FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = source, kind = Leg.KIND, words = "Train to ${leg.to.name}", value = start, quote = leg.number, at = pAt + 1, plan = leg.text)
        fun rail(number: String, from: String, to: String, end: String, people: List<Rider> = emptyList()) = Leg(Leg.TRAIN, number, "", order, Spot(from, zone = "Europe/Berlin"), Spot(to, zone = "Europe/Berlin"), end, people = people)
        fun step(source: Long, n: Int, leg: Leg, start: String) = FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = source, kind = "step", label = CoverPart.LABEL, who = "person", words = leg.coverStep(start), quote = cover, at = pAt + 20 + n,
            plan = CoverPart(start, leg.from.name, leg.to.name).text())
        fun term(source: Long, n: Int, topic: String, label: String, summary: String, detail: Map<String, String> = emptyMap()) = FolderEntry(folderId = id, kind = TermFact.KIND, label = label, words = label, value = summary, quote = summary, source = FolderEntry.MAIL, sourceId = source, at = pAt + 10 + n,
            plan = TermFact(agreement_kind = "train", agreement_id = order, parties = "Nordbahn", topic = topic, label = label, summary = summary, detail = detail, quote = summary).text())
        val lateOut = rail("RE96", "Nordhafen Hbf", "Tindvik", "2027-02-09T20:47").copy(notCovered = true, coverQuote = cover)
        val earlyBack = rail("RE95", "Tindvik", "Kornmark Hbf", "2027-02-14T10:43").copy(notCovered = true, coverQuote = cover)
        fdao.insertEntries(listOf(
            train(out, "2027-02-09T13:14", rail("ICE 9903", "Ammerfeld Hbf", "Nordhafen Hbf", "2027-02-09T17:52", listOf(Rider("Mara Beispiel", "23/51"), Rider("", "23/53")))),
            train(out, "2027-02-09T18:09", lateOut), step(out, 1, lateOut, "2027-02-09T18:09"),
            train(back, "2027-02-14T09:33", earlyBack), step(back, 2, earlyBack, "2027-02-14T09:33"),
            train(back, "2027-02-14T11:03", rail("ICE 9598", "Kornmark Hbf", "Ammerfeld Hbf", "2027-02-14T15:42", listOf(Rider("Mara Beispiel"), Rider("")))),
            term(out, 1, "plan_tier", "Fare", "Saver, way out", mapOf("direction" to "out")),
            term(out, 2, "dates_term", "Valid", "9 Feb 2027 to 10 Feb 2027, 10:00", mapOf("start" to "2027-02-09T00:00", "end" to "2027-02-10T10:00", "direction" to "out")),
            term(out, 3, "bring", "What to bring", "Photo ID"),
            term(back, 4, "plan_tier", "Fare", "Saver, way back", mapOf("direction" to "back")),
            term(back, 5, "dates_term", "Valid", "14 Feb 2027 to 15 Feb 2027, 10:00", mapOf("start" to "2027-02-14T00:00", "end" to "2027-02-15T10:00", "direction" to "back")),
        ))
        return id
    }

    /** The invented flight BX412 with its terms, for the terms summary, All terms, source sheet and chat answer shots. */
    private suspend fun cancelled(ctx: Context, now: Long, chosen: Boolean): Long {
        val fdao = AppDb.get(ctx).folders()
        fdao.allOnce().filter { it.name == CANCEL_TRIP }.forEach { fdao.drop(it.id) }
        val id = fdao.insert(Folder(name = CANCEL_TRIP, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.TRIP))
        suspend fun mail(uid: Long, subject: String, iso: String, text: String) = Instant.parse(iso).toEpochMilli().let { at -> fdao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = uid, messageId = "<seed-cancel-$uid@rail.example>", sender = "tickets@nordbahn.example",
            senderName = "Nordbahn", subject = subject, at = at, text = text, fits = "yes", place = FolderMail.IN, readAt = at, filesAt = at, termsAt = at, hintAt = at)) to at }
        fun term(from: Pair<Long, Long>, n: Int, topic: String, label: String, summary: String, quote: String, effect: String = TermFact.BASE, detail: Map<String, String> = emptyMap()) =
            FolderEntry(folderId = id, kind = TermFact.KIND, label = topic, words = label, value = summary, quote = quote, sourceId = from.first, at = from.second + n,
                plan = TermFact(agreement_kind = "train", agreement_id = "700100200300", parties = "Nordbahn", topic = topic, effect = effect, label = label, summary = summary, detail = detail, quote = quote).text())
        fun train(from: Pair<Long, Long>, start: String, end: String, a: String, b: String, number: String, quote: String) =
            FolderEntry(folderId = id, kind = Leg.KIND, words = "Train to $b", value = start, quote = quote, sourceId = from.first, at = from.second,
                plan = Leg(type = Leg.TRAIN, number = number, name = "Nordbahn", booking = "700100200300", from = Spot(a), to = Spot(b), end = end).text)
        val out = mail(1, "Your ticket for 9 Feb", "2026-12-20T09:00:00Z", "Ammerfeld Hbf 13:14, Nordhafen Hbf 17:52, ICE 9001, 9 Feb 2027. Super saver. No refund.")
        val back = mail(2, "Your ticket for 14 Feb", "2026-12-20T09:05:00Z", "Nordhafen Hbf 11:03, Ammerfeld Hbf 15:40, ICE 9002, 14 Feb 2027. Saver. Refund with a fee of 10.00 EUR.")
        val cancel = mail(3, "Your return trip is cancelled", "2027-01-05T10:00:00Z", "Order 700100200300. Your return trip is cancelled. You get your money back in 14 days.")
        fdao.insertEntries(listOf(
            train(out, "2027-02-09T13:14", "2027-02-09T17:52", "Ammerfeld Hbf", "Nordhafen Hbf", "ICE 9001", "Ammerfeld Hbf 13:14, Nordhafen Hbf 17:52, ICE 9001, 9 Feb 2027."),
            term(out, 1, "plan_tier", "Fare", "Super saver", "Super saver."), term(out, 2, "rights.refunds", "Refunds", "No refund", "No refund."),
            train(back, "2027-02-14T11:03", "2027-02-14T15:40", "Nordhafen Hbf", "Ammerfeld Hbf", "ICE 9002", "Nordhafen Hbf 11:03, Ammerfeld Hbf 15:40, ICE 9002, 14 Feb 2027."),
            term(back, 1, "plan_tier", "Fare", "Saver", "Saver."), term(back, 2, "rights.refunds", "Refunds", "Refund with a fee of 10.00 EUR", "Refund with a fee of 10.00 EUR."),
            term(cancel, 1, "agreement", "Cancellation", "Your return trip is cancelled", "Your return trip is cancelled.", TermFact.CANCELS, mapOf("direction" to "back")),
        ))
        val said = if (chosen) app.caboose.folders.CancelTold(cancel.first, back.first, "train:700100200300", by = app.caboose.folders.CancelTold.MODEL) else app.caboose.folders.CancelTold(cancel.first, by = app.caboose.folders.CancelTold.ASK)
        fdao.setTold(id, FolderTold.write(FolderTold(cancels = listOf(said))))
        return id
    }
    private const val CANCEL_TRIP = "Nordhafen by rail"

    private suspend fun terms(ctx: Context, now: Long, withChat: Boolean): Long {
        val db = AppDb.get(ctx); val fdao = db.folders(); val dao = db.dao()
        fun at(iso: String) = Instant.parse(iso).toEpochMilli()
        val stated = app.caboose.folders.TripData(seen = emptyList())
        fdao.allOnce().filter { it.name == "Nordhavn trip" }.forEach { fdao.drop(it.id) }
        val id = fdao.insert(Folder(name = "Nordhavn trip", given = "Nordhavn to Sodervik", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, trip = stated.text, kind = Folder.TRIP))
        val confirmationText = "Beispiel Air booking BX412. Economy Light.\nCabin bag: 1 bag, 40 x 30 x 15 cm, 8 kg.\nFree change until 21 Dec 2026, 14:00.\nChanges after 21 Dec 2026: 45.00 EUR.\nRefunds: airport taxes only after cancel.\nFull baggage rules: https://airline.example/baggage-rules\nSeat fee: 0.00 EUR."
        val seatText = "Seat fee: 14.00 EUR for seat 12A."
        val passText = "Welcome aboard! Duty-free offers inside. Economy Light. Incheckat bagage / Checked baggage: 1 x 23 kg. Gate closes 15 min before departure."
        suspend fun mail(uid: Long, sender: String, name: String, subject: String, whenIso: String, text: String, paper: String = "", part: Long = 0): Long =
            fdao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = uid, messageId = "<seed-terms-$uid@trip.example>", sender = sender, senderName = name, subject = subject,
                at = at(whenIso), text = text, fits = "yes", place = FolderMail.IN, readAt = at(whenIso), filesAt = if (paper.isNotEmpty()) at(whenIso) else 0, paper = paper, part = part, termsAt = now))
        val confirm = mail(1, "confirmations@airline.example", "Booking confirmation", "Your booking BX412", "2026-11-04T09:00:00Z", confirmationText)
        val seat = mail(2, "billing@airline.example", "Seat receipt", "Seat receipt", "2026-11-18T10:00:00Z", seatText)
        val pass = mail(3, "confirmations@airline.example", "Booking confirmation", "Boarding pass.pdf", "2026-12-19T09:00:00Z", passText, paper = FolderMail.ATTACHED, part = confirm)
        fun term(source: Long, whenMs: Long, topic: String, label: String, summary: String, quote: String, detail: Map<String, String> = emptyMap(), link: String = "") =
            FolderEntry(folderId = id, kind = TermFact.KIND, label = label, words = label, value = summary, quote = quote, source = FolderEntry.MAIL, sourceId = source, at = whenMs,
                plan = TermFact(agreement_kind = "flight", agreement_id = "K7M9P2", parties = "Beispiel Air", topic = topic, effect = TermFact.BASE, scope = TermFact.AGREEMENT, leg = "BX412",
                    label = label, summary = summary, detail = detail, quote = quote, terms_link = link).text())
        val t4 = at("2026-11-04T09:00:00Z"); val t18 = at("2026-11-18T10:00:00Z"); val t19 = at("2026-12-19T09:00:00Z")
        fdao.insertEntries(listOf(
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = confirm, kind = Leg.KIND, words = "Flight to Sodervik", value = "2026-12-21T14:00",
                quote = "Beispiel Air booking BX412. Economy Light.", at = t4,
                plan = Leg(type = Leg.FLIGHT, number = "BX412", name = "Beispiel Air", booking = "K7M9P2", from = Spot("Nordhavn", "NOR", zone = "Europe/Oslo"), to = Spot("Sodervik", "SOD", zone = "Europe/Oslo"),
                    end = "2026-12-21T16:30", people = listOf(app.caboose.folders.Rider("Ola Berg"))).text),
            term(confirm, t4, "allowance.bag_cabin", "Cabin bag", "1 bag, 40 x 30 x 15 cm, 8 kg", "Cabin bag: 1 bag, 40 x 30 x 15 cm, 8 kg.", link = "https://airline.example/baggage-rules"),
            term(confirm, t4 + 1, "rights.cancel_free", "Free change", "Change without fee until Mon 21 Dec 2026, 14:00", "Free change until 21 Dec 2026, 14:00.", detail = mapOf("until" to "2026-12-21T14:00")),
            term(confirm, t4 + 2, "rights.changes", "Changes", "45.00 EUR after Mon 21 Dec", "Changes after 21 Dec 2026: 45.00 EUR.", detail = mapOf("amount" to "45.00 EUR")),
            term(confirm, t4 + 3, "rights.refunds", "Refunds", "Airport taxes only after cancel", "Refunds: airport taxes only after cancel."),
            term(confirm, t4 + 4, "price.seat_fee", "Seat fee", "0.00 EUR", "Seat fee: 0.00 EUR.", detail = mapOf("amount" to "0.00 EUR")),
            term(seat, t18, "price.seat_fee", "Seat fee", "14.00 EUR", "Seat fee: 14.00 EUR for seat 12A.", detail = mapOf("amount" to "14.00 EUR")),
            term(pass, t19, "plan_tier", "Fare", "Economy Light", "Economy Light."),
            term(pass, t19 + 1, "allowance.bag_checked", "Checked bag", "1 bag, 23 kg", "Incheckat bagage / Checked baggage: 1 x 23 kg.",
                detail = mapOf("count" to "1", "weight" to "23 kg", "language_note" to "Shown in English from the Swedish and English line.")),
            term(pass, t19 + 2, "deadlines.gate", "Gate closes", "15 min before departure", "Gate closes 15 min before departure."),
        ))
        if (withChat) {
            val cid = "seed-terms"; dao.deleteMessages(cid); dao.deleteConversation(cid)
            dao.upsert(app.caboose.data.Conversation(cid, "Flight BX412 baggage", now, now))
            dao.insert(app.caboose.data.Message(conversationId = cid, role = "user", content = "Can I bring my games console on flight BX412?", createdAt = now))
            val answer = "On flight BX412 you have 1 under-seat bag (40 x 30 x 15 cm, 8 kg, Booking confirmation, 4 Nov) and 1 checked bag (23 kg, Boarding pass.pdf, 19 Dec).\n\n" +
                "> \"Incheckat bagage / Checked baggage: 1 x 23 kg.\"\n> Boarding pass.pdf, 19 Dec 2026\n\n" +
                "I did not find any rule about games consoles or electronics in those papers. Your Booking confirmation (4 Nov) refers to airline.example for full baggage rules, which Caboose did not read. Want me to read it?"
            dao.insert(app.caboose.data.Message(conversationId = cid, role = "assistant", content = answer, createdAt = now + 1000, model = "small-9b"))
        }
        return id
    }

    /** The rental of [RENTAL], with its car terms. */
    private suspend fun rental(ctx: Context, now: Long): Long {
        val fdao = AppDb.get(ctx).folders()
        fun at(iso: String) = Instant.parse(iso).toEpochMilli()
        val id = fdao.insert(Folder(name = BRIGHTWATER, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, trip = app.caboose.folders.TripData(seen = emptyList()).text, kind = Folder.TRIP))
        val quote = "Pick-up in Brightwater on 27 December 2026 at 10:00."
        val text = "Thank you for booking with Kestrel Cars. Booking number KC-48213.\n$quote Return on 30 December 2026 at 18:00.\nPlease bring your driving licence and a credit card for the deposit.\nDeposit: 300.00 EUR, held on your card.\nFuel: full to full."
        val t = at("2026-12-21T09:00:00Z")
        val m = fdao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, messageId = "<seed-rental-1@trip.example>", sender = "infos@mail.kestrelcars.example", senderName = "Kestrel Infos",
            subject = "Your Kestrel Cars booking KC-48213", at = t, text = text, fits = "yes", place = FolderMail.IN, readAt = t, termsAt = now))
        val found = app.caboose.folders.TripPlace("Kestrel Cars Brightwater Harbour", "4 Harbour Road, 7410 Brightwater", "Brightwater", 54.3121, 10.1204, "Mon-Sat 08:00-18:00", "kestrelcars.example", "2026-12-21")
        fun term(n: Int, topic: String, label: String, summary: String, quote: String) = FolderEntry(folderId = id, kind = TermFact.KIND, label = label, words = label, value = summary, quote = quote, source = FolderEntry.MAIL, sourceId = m, at = t + n,
            plan = TermFact(agreement_kind = "car", agreement_id = "KC-48213", parties = "Kestrel Cars", topic = topic, effect = TermFact.BASE, scope = TermFact.AGREEMENT, label = label, summary = summary, quote = quote).text())
        fdao.insertEntries(listOf(
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = m, kind = Leg.KIND, words = "Rental car", value = "2026-12-27T10:00", quote = quote, at = t,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-48213", from = Spot("Brightwater"), end = "2026-12-30T18:00").text, place = app.caboose.folders.TripPlace.text(found)),
            term(1, "bring", "What to bring", "Driving licence, credit card for the deposit", "Please bring your driving licence and a credit card for the deposit."),
            term(2, "price.deposit", "Deposit", "300.00 EUR, held on your card", "Deposit: 300.00 EUR, held on your card."),
            term(3, "allowance.fuel", "Fuel", "Full to full", "Fuel: full to full."),
        ))
        return id
    }

    /** The invented trip of the On the ball screenshots: today's car pick-up first, yesterday's train over, beside three folders with missed steps. */
    private suspend fun onball(ctx: Context, now: Long): Long {
        val fdao = AppDb.get(ctx).folders()
        fun at(iso: String) = Instant.parse(iso).toEpochMilli()
        val today = today()
        fun day(d: LocalDate, hour: Int, minute: Int) = d.atTime(hour, minute).toString().take(16)
        val id = fdao.insert(Folder(name = "Selvhaven in December", given = "Selvhaven in December", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE,
            trip = app.caboose.folders.TripData(listOf(app.caboose.folders.TripStated("Selvhaven", today.minusDays(1).toString(), today.plusDays(4).toString(), app.caboose.folders.TripStated.MINE)),
                from = today.minusDays(1).toString(), to = today.plusDays(4).toString(), seen = listOf("Selvhaven")).text, kind = Folder.TRIP))
        val sent = at("${today.minusDays(10)}T09:00:00Z")
        val carText = "Thank you for booking with Kestrel Cars. Booking number KC-7719. Pick-up in Selvhaven on ${today} at 11:30. Return on ${today.plusDays(4)} at 17:00. Please bring your driving licence and a credit card. Deposit: 250 EUR, held on the card."
        val carMail = fdao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, messageId = "<onball-car@hire.example>", sender = "bookings@kestrel-cars.example",
            senderName = "Kestrel Cars", subject = "Your Kestrel Cars booking KC-7719", at = sent, text = carText, fits = "yes", place = FolderMail.IN, readAt = sent, termsAt = now))
        val trainText = "Your ticket for train R 41 Selvhaven to Kornmark on ${today.minusDays(1)} at 08:00. Valid on that day only."
        val trainMail = fdao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 2, messageId = "<onball-train@rail.example>", sender = "tickets@norland-rail.example",
            senderName = "Norland Rail", subject = "Your train ticket", at = sent + 1000, text = trainText, fits = "yes", place = FolderMail.IN, readAt = sent + 1000, termsAt = now))
        fun term(source: Long, n: Int, kind: String, topic: String, label: String, summary: String, quote: String, detail: Map<String, String> = emptyMap()) = FolderEntry(
            folderId = id, kind = TermFact.KIND, label = label, words = label, value = summary, quote = quote, source = FolderEntry.MAIL, sourceId = source, at = sent + n,
            plan = TermFact(agreement_kind = kind, agreement_id = if (kind == "car") "KC-7719" else "RT-0912", parties = if (kind == "car") "Kestrel Cars" else "Norland Rail",
                topic = topic, label = label, summary = summary, detail = detail, quote = quote).text())
        fdao.insertEntries(listOf(
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = trainMail, kind = Leg.KIND, words = "Train to Kornmark", value = day(today.minusDays(1), 8, 0),
                quote = trainText, at = sent + 1000, plan = Leg(type = Leg.TRAIN, number = "R 41", booking = "RT-0912", from = Spot("Selvhaven", zone = "Europe/Berlin"),
                    to = Spot("Kornmark", zone = "Europe/Berlin"), end = day(today.minusDays(1), 9, 20)).text),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = carMail, kind = Leg.KIND, words = "Rental car", value = day(today, 11, 30),
                quote = "Pick-up in Selvhaven on $today at 11:30.", at = sent, plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719",
                    from = Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven", phone = "+49 30 5550 7788", hours = "Mon-Sat 08:00-18:00", zone = "Europe/Berlin"),
                    end = day(today.plusDays(4), 17, 0)).text),
            term(trainMail, 1, "train", "dates_term", "Valid", "only ${today.minusDays(1)}", "Valid on that day only.", mapOf("start" to today.minusDays(1).toString(), "end" to today.minusDays(1).toString())),
            term(trainMail, 2, "train", "bring", "What to bring", "Photo ID of the traveller", trainText),
            term(carMail, 3, "car", "bring", "What to bring", "Driving licence, credit card in your name", carText),
            term(carMail, 4, "car", "bring", "What to bring", "Driving licence and a credit card", carText),
            term(carMail, 5, "car", "price.deposit", "Deposit", "250 EUR, held on the card", carText),
        ))
        listOf("Bike service", "Boiler service", "Kitchen repair").forEachIndexed { i, name ->
            val fid = fdao.insert(Folder(name = name, given = name, state = Folder.KEPT, createdAt = now - (i + 1) * 60_000L, checkedAt = now, seenAt = now, said = Folder.NONE))
            fdao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "step", who = "person", words = "Reply to the quote for $name",
                due = today.minusDays(1L + i).toString(), quote = "Reply to the quote.", source = FolderEntry.ADDED, sourceId = 0, at = now - 86_400_000L)))
        }
        val dao = AppDb.get(ctx).dao()
        dao.deleteMessages("seed-onball"); dao.deleteConversation("seed-onball")
        dao.upsert(app.caboose.data.Conversation("seed-onball", "Boiler service quote", now - 600_000L, now - 600_000L))
        dao.insert(app.caboose.data.Message(conversationId = "seed-onball", role = "user", content = "Is 240 EUR fair for a yearly boiler service?", createdAt = now - 590_000L))
        return id
    }

    /** Extra states of On the ball: two trains under one number, after a pick-up tomorrow, a return, and a locked health folder. */
    private suspend fun onballExtra(ctx: Context, mode: String): Long {
        // The steps count from the day of the phone.
        todayOverride = if (mode in DAYS) LocalDate.now() else LocalDate.of(2027, 3, 17); if (mode == ONBALL_DAY_EVE) timeOverride = LocalTime.of(20, 0)
        val today = today()
        val fdao = AppDb.get(ctx).folders()
        fun at(iso: String) = Instant.parse(iso).toEpochMilli()
        fun day(d: LocalDate, hour: Int, minute: Int) = d.atTime(hour, minute).toString().take(16)
        val sent = at("${today.minusDays(10)}T09:00:00Z")
        suspend fun trip(name: String, from: LocalDate, to: LocalDate): Long = fdao.insert(Folder(name = name, given = name, state = Folder.KEPT,
            createdAt = sent, checkedAt = sent, seenAt = sent, said = Folder.NONE, kind = Folder.TRIP,
            trip = app.caboose.folders.TripData(listOf(app.caboose.folders.TripStated("Selvhaven", from.toString(), to.toString(), app.caboose.folders.TripStated.MINE)),
                from = from.toString(), to = to.toString(), seen = listOf("Selvhaven")).text))
        suspend fun mail(fid: Long, uid: Long, sender: String, name: String, subject: String, text: String): Long = fdao.insertMail(FolderMail(folderId = fid,
            account = "1", box = "all", uid = uid, messageId = "<$mode-$uid@trip.example>", sender = sender, senderName = name, subject = subject,
            at = sent, text = text, fits = "yes", place = FolderMail.IN, readAt = sent, termsAt = sent))
        fun plan(fid: Long, mail: Long, words: String, value: String, quote: String, leg: Leg) = FolderEntry(folderId = fid, source = FolderEntry.MAIL,
            sourceId = mail, kind = Leg.KIND, words = words, value = value, quote = quote, at = sent, plan = leg.text)
        fun carLeg(start: LocalDate, end: LocalDate) = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719",
            from = Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven", phone = "+49 30 5550 7788", hours = "Mon-Sat 08:00-18:00", zone = "Europe/Berlin"),
            end = day(end, 17, 0))
        fun terms(fid: Long, mail: Long, kind: String, id: String, topic: String, label: String, summary: String, quote: String, n: Int) = FolderEntry(
            folderId = fid, kind = TermFact.KIND, label = label, words = label, value = summary, quote = quote, source = FolderEntry.MAIL,
            sourceId = mail, at = sent + n, plan = TermFact(agreement_kind = kind, agreement_id = id, parties = if (kind == "car") "Kestrel Cars" else "Norland Rail",
                topic = topic, label = label, summary = summary, quote = quote).text())
        if (mode == ONBALL_HEALTH) {
            // The rows of Chats and of search count from the day of the phone.
            todayOverride = null
            val today = LocalDate.now()
            val id = fdao.insert(Folder(name = "Your health", given = "Your health", state = Folder.KEPT, createdAt = sent, checkedAt = sent,
                seenAt = sent, said = Folder.NONE, kind = Folder.HEALTH))
            val m = mail(id, 1, "clinic@lindenhof.example", "Lindenhof practice", "Your appointment", "Appointment on ${today} at 09:30.")
            fdao.insertEntries(listOf("Dr. Linde" to 9, "Blood test" to 11).map { (words, hour) -> FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = m,
                kind = "appointment", words = words, value = day(today, hour, 30), quote = "Appointment on ${today} at 09:30.", at = sent) })
            return id
        }
        if (mode == ONBALL_FLIGHT) {
            val id = trip("Oslo flight day", today, today.plusDays(2))
            val m1 = mail(id, 1, "tickets@nordvind.example", "Nordvind", "Your flight NV 210", "Flight NV 210 Selvhaven to Oslo at 16:00, boarding 15:20.")
            val m2 = mail(id, 2, "stay@hotel-brygga.example", "Hotel Brygga", "Your room", "Check in from 15:00.")
            fdao.insertEntries(listOf(
                plan(id, m2, "Hotel", day(today, 15, 0), "Check in from 15:00.", Leg(type = Leg.STAY, name = "Hotel Brygga", booking = "ST-1",
                    from = Spot("Hotel Brygga", address = "1 Quay Lane, Oslo", zone = "Europe/Oslo"), end = day(today.plusDays(2), 11, 0))),
                plan(id, m1, "Flight", day(today, 16, 0), "Flight NV 210 Selvhaven to Oslo at 16:00.", Leg(type = Leg.FLIGHT, number = "NV 210", booking = "FL7Q2K",
                    from = Spot("Selvhaven Airport", code = "SLV", terminal = "1", gate = "B12", zone = "Europe/Berlin"),
                    to = Spot("Oslo Airport", code = "OSL", zone = "Europe/Oslo"), end = day(today, 18, 5), boards = "15:20", closes = "15:45")),
            ))
            return id
        }
        if (mode == ONBALL_VISITS) {
            val id = trip("Selvhaven visits", today, today)
            val m = mail(id, 1, "orders@selvhaven-visits.example", "Selvhaven Visits", "Your order T-55", "Order T-55: Harbour museum 11:00, Fortress tour 14:00.")
            val square = Spot("Castle Square", address = "1 Castle Square, Selvhaven", zone = "Europe/Berlin")
            fdao.insertEntries(listOf("Harbour museum" to 11, "Fortress tour" to 14).map { (name, hour) ->
                plan(id, m, name, day(today, hour, 0), "$name $hour:00", Leg(type = Leg.OTHER, name = name, booking = "T-55", from = square))
            })
            return id
        }
        if (mode == ONBALL_ONE_WAY) {
            val id = trip("Brightwater one way", today.minusDays(4), today)
            val m = mail(id, 1, "bookings@kestrel-cars.example", "Kestrel Cars", "Your Kestrel Cars booking KC-7719", "Return at Oslo Airport at 17:00.")
            fdao.insertEntries(listOf(
                plan(id, m, "Rental car", day(today.minusDays(4), 11, 30), "Return at Oslo Airport at 17:00.", Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719",
                    from = Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven", zone = "Europe/Berlin"), to = Spot("Oslo Airport", zone = "Europe/Oslo"), end = day(today, 17, 0))),
                terms(id, m, "car", "KC-7719", "bring", "What to bring", "Driving licence and a credit card", "Bring your driving licence and a credit card.", 1),
                terms(id, m, "car", "KC-7719", "price.deposit", "Deposit", "250 EUR, held on the card", "Deposit: 250 EUR, held on the card.", 2),
            ))
            return id
        }
        if (mode == ONBALL_HOTEL || mode == ONBALL_STAY) {
            // The first has only the town of the hotel, and the second an address and a telephone for four nights.
            val end = today.plusDays(if (mode == ONBALL_STAY) 4 else 2); val id = trip("Selvhaven stay", today, end)
            val m = mail(id, 1, "stay@casa-azulina.example", "Casa Azulina", "Your room", "Casa Azulina in Selvhaven, check in from 15:00.")
            fdao.insertEntries(listOf(plan(id, m, "Hotel", day(today, 15, 0), "Check in from 15:00.", Leg(type = Leg.STAY, name = "Casa Azulina", booking = "ST-4410",
                from = if (mode == ONBALL_STAY) Spot("Casa Azulina", address = "1 Quay Lane, 7410 Selvhaven", phone = "+49 30 5550 2214", zone = "Europe/Berlin") else Spot("Selvhaven", zone = "Europe/Berlin"), end = day(end, 11, 0)))))
            return id
        }
        if (mode == ONBALL_TRAINS) {
            val id = trip("Tindvik rail day", today, today)
            val m1 = mail(id, 1, "tickets@norland-rail.example", "Norland Rail", "Train R 41", "Train R 41 Selvhaven to Kornmark at 12:00.")
            val m2 = mail(id, 2, "tickets@nordvind.example", "Nordvind", "Train RE 96", "Train RE 96 Selvhaven to Tindvik at 18:00.")
            fdao.insertEntries(listOf(
                plan(id, m1, "Train to Kornmark", day(today, 12, 0), "Train R 41 Selvhaven to Kornmark at 12:00.",
                    Leg(type = Leg.TRAIN, number = "R 41", booking = "RT-0912", from = Spot("Selvhaven Hbf", address = "Station Road 1", zone = "Europe/Berlin"),
                        to = Spot("Kornmark", zone = "Europe/Berlin"), end = day(today, 13, 20))),
                plan(id, m2, "Train to Tindvik", day(today, 18, 0), "Train RE 96 Selvhaven to Tindvik at 18:00.",
                    Leg(type = Leg.TRAIN, number = "RE 96", booking = "RT-0912", from = Spot("Selvhaven Hbf", address = "Station Road 1", zone = "Europe/Berlin"),
                        to = Spot("Tindvik", zone = "Europe/Berlin"), end = day(today, 19, 30))),
            ))
            return id
        }
        if (mode == ONBALL_EARLIER || mode in DAYS) {
            // A train of the early morning that nobody closed, and the car at 11:30, which has to come back with a full tank.
            val id = trip("Brightwater pickup", today, today.plusDays(4))
            val trainMail = mail(id, 1, "tickets@norland-rail.example", "Norland Rail", "Your train ticket", "Train R 41 Tindvik to Selvhaven on $today at 05:10.")
            val carMail = mail(id, 2, "bookings@kestrel-cars.example", "Kestrel Cars", "Your Kestrel Cars booking KC-7719",
                "Booking number KC-7719. Pick-up in Selvhaven on $today at 11:30. Return on ${today.plusDays(4)} at 17:00.")
            fdao.insertEntries(listOf(
                plan(id, trainMail, "Train to Selvhaven", day(today, 5, 10), "Train R 41 Tindvik to Selvhaven on $today at 05:10.",
                    Leg(type = Leg.TRAIN, number = "R 41", booking = "RT-0912", from = Spot("Tindvik", zone = "Europe/Berlin"), to = Spot("Selvhaven", zone = "Europe/Berlin"), end = day(today, 6, 20))),
                plan(id, carMail, "Rental car", day(today, 11, 30), "Pick-up in Selvhaven on $today at 11:30.", carLeg(today, today.plusDays(4))),
                terms(id, carMail, "car", "KC-7719", "bring", "What to bring", "Driving licence and a credit card", "Bring your driving licence and a credit card.", 1),
                terms(id, carMail, "car", "KC-7719", "price.deposit", "Deposit", "250 EUR, held on the card", "Deposit: 250 EUR, held on the card.", 2),
                terms(id, carMail, "car", "KC-7719", "allowance.fuel", "Fuel", "Bring it back with a full tank", "Bring it back with a full tank.", 3),
            ))
            if (mode in DAYS) {
                val next = mail(id, 3, "tickets@norland-rail.example", "Norland Rail", "Your train ticket", "Train R 43 Selvhaven to Kornmark on ${today.plusDays(1)} at 09:00.")
                fdao.insertEntries(listOf(plan(id, next, "Train to Kornmark", day(today.plusDays(1), 9, 0), "Train R 43 Selvhaven to Kornmark on ${today.plusDays(1)} at 09:00.",
                    Leg(type = Leg.TRAIN, number = "R 43", booking = "RT-0913", from = Spot("Selvhaven", zone = "Europe/Berlin"), to = Spot("Kornmark", zone = "Europe/Berlin"), end = day(today.plusDays(1), 10, 20)))))
                if (mode == ONBALL_DAY_EVE) mail(id, 4, "tickets@nordvind.example", "Nordvind", "Your flight NV 210", "Flight NV 210 Selvhaven to Oslo on ${today.plusDays(1)} at 06:00.").let { m ->
                    fdao.insertEntries(listOf(plan(id, m, "Flight to Oslo", day(today.plusDays(1), 6, 0), "Flight NV 210 Selvhaven to Oslo on ${today.plusDays(1)} at 06:00.",
                        Leg(type = Leg.FLIGHT, number = "NV 210", booking = "FL7Q2K", from = Spot("Selvhaven Airport", code = "SLV", zone = "Europe/Berlin"), to = Spot("Oslo Airport", code = "OSL", zone = "Europe/Oslo"), end = day(today.plusDays(1), 7, 40))))) }
                if (mode == ONBALL_DAY_LOST) mail(id, 4, "tickets@norland-rail.example", "Norland Rail", "Your train is cancelled", "Train R 60 Kornmark to Tindvik on ${today.plusDays(14)} at 08:15 is cancelled.").let { m ->
                    fdao.insertEntries(listOf(plan(id, m, "Train to Tindvik", day(today.plusDays(14), 8, 15), "Train R 60 Kornmark to Tindvik on ${today.plusDays(14)} at 08:15 is cancelled.",
                        Leg(type = Leg.TRAIN, number = "R 60", booking = "RT-0960", from = Spot("Kornmark", zone = "Europe/Berlin"), to = Spot("Tindvik", zone = "Europe/Berlin"), cancelled = true)))) }
                val flat = fdao.insert(Folder(name = STEPS, given = STEPS, state = Folder.KEPT, createdAt = sent, checkedAt = sent, seenAt = sent, said = Folder.NONE))
                val m = mail(flat, 1, "office@oakridge.example", "Oakridge Homes", "Your contract", "Please sign the contract, send the meter reading and pay the deposit.")
                fdao.insertEntries(listOf("Send the meter reading" to -2L, "Sign the flat contract" to 0L, "Call about the keys" to 1L, "Buy a gift for Ada" to 14L).map { (words, days) ->
                    FolderEntry(folderId = flat, source = FolderEntry.MAIL, sourceId = m, kind = "step", who = "person", words = words, quote = "Please sign the contract", at = sent, due = today.plusDays(days).toString()) })
            }
            return id
        }
        if (mode == ONBALL_AFTER) {
            val id = trip("Brightwater pickup", today, today.plusDays(4))
            val carMail = mail(id, 1, "bookings@kestrel-cars.example", "Kestrel Cars", "Your Kestrel Cars booking KC-7719",
                "Booking number KC-7719. Pick-up in Selvhaven on $today at 11:30. Return on ${today.plusDays(4)} at 17:00.")
            val trainMail = mail(id, 2, "tickets@norland-rail.example", "Norland Rail", "Your train ticket",
                "Train R 41 Tindvik to Kornmark on ${today.plusDays(1)} at 09:00.")
            fdao.insertEntries(listOf(
                plan(id, carMail, "Rental car", day(today, 11, 30), "Pick-up in Selvhaven on $today at 11:30.", carLeg(today, today.plusDays(4))),
                plan(id, trainMail, "Train to Kornmark", day(today.plusDays(1), 9, 0), "Train R 41 Tindvik to Kornmark on ${today.plusDays(1)} at 09:00.",
                    Leg(type = Leg.TRAIN, number = "R 41", booking = "RT-0912", from = Spot("Tindvik", zone = "Europe/Berlin"),
                        to = Spot("Kornmark", zone = "Europe/Berlin"), end = day(today.plusDays(1), 10, 20))),
                terms(id, carMail, "car", "KC-7719", "bring", "What to bring", "Driving licence and a credit card", "Bring your driving licence and a credit card.", 1),
                terms(id, carMail, "car", "KC-7719", "price.deposit", "Deposit", "250 EUR, held on the card", "Deposit: 250 EUR, held on the card.", 2),
            ))
            return id
        }
        val back = if (mode == ONBALL_EVE) today.plusDays(1) else today
        val id = trip("Brightwater car return", today.minusDays(4), back)
        val carMail = mail(id, 1, "bookings@kestrel-cars.example", "Kestrel Cars", "Your Kestrel Cars booking KC-7719",
            "Booking number KC-7719. Pick-up on ${today.minusDays(4)} at 11:30. Return on $back at 17:00.")
        fdao.insertEntries(listOf(
            plan(id, carMail, "Rental car", day(today.minusDays(4), 11, 30), "Pick-up on ${today.minusDays(4)} at 11:30.", carLeg(today.minusDays(4), back)),
            terms(id, carMail, "car", "KC-7719", "bring", "What to bring", "Driving licence and a credit card", "Bring your driving licence and a credit card.", 1),
            terms(id, carMail, "car", "KC-7719", "price.deposit", "Deposit", "250 EUR, held on the card", "Deposit: 250 EUR, held on the card.", 2),
        ))
        if (mode == ONBALL_EVE) fdao.insertEntries(listOf(terms(id, carMail, "car", "KC-7719", "allowance.fuel", "Fuel", "Bring it back with a full tank", "Bring it back with a full tank.", 3)))
        // The mail that came with the paper names no branch.
        if (mode == ONBALL_PAPER) {
            val note = mail(id, 2, "bookings@kestrel-cars.example", "Kestrel Cars", "Your booking KC-7719", "Your car from Kestrel Cars, voucher attached.")
            fdao.insertEntries(listOf(plan(id, note, "Rental car", day(today.minusDays(4), 11, 30), "Your car from Kestrel Cars",
                Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719", end = day(today, 17, 0)))))
        }
        return id
    }

    fun times(intent: Intent) {
        intent.getStringExtra("travel_times")?.let { travel = if (it == "on") app.caboose.place.Transitous.BASE else it }
    }

    fun read(intent: Intent): Pair<String, String?>? {
        intent.getStringExtra("seed_trip_today")?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            todayOverride = runCatching { LocalDate.parse(raw) }.getOrNull()
        }
        timeOverride = intent.getStringExtra("seed_trip_time")?.trim()?.let { raw -> runCatching { LocalTime.parse(raw) }.getOrNull() }
        val mode = intent.getStringExtra("seed_trip")?.trim()?.lowercase() ?: return null
        val allowed = setOf("before", "after", "frame", "start", "calendar", "where", "when", "known", OUTSIDE, BOARDING_ONE, BOARDING_TWO, BOARDING_CUTOUT, NOMAIL, FAILMAIL, PASS, RENTAL, "terms", "terms_chat", NUMBERS, TICKETS, TICKET_DAY, TICKET_DAY_LINK, FLIGHT_DAY, FLIGHT_BOTH, FLIGHT_CLASH, CANCEL_ASK, CANCELLED,ONBALL, ONBALL_TRAINS, ONBALL_AFTER, ONBALL_RETURN, ONBALL_HEALTH, ONBALL_FLIGHT, ONBALL_VISITS, ONBALL_ONE_WAY, ONBALL_HOTEL, ONBALL_PAPER, ONBALL_EARLIER, ONBALL_EVE, ONBALL_STAY) + DAYS
        return mode.takeIf { it in allowed }?.let { it to intent.getStringExtra("seed_trip_theme")?.trim()?.lowercase() }
    }

    /**
     * Makes the trip of [mode] and gives its folder. A trip folder closes by itself 14 days after its trip. The made trips have fixed days, so they are
     * marked as closed once, as after Open again, and stay open whatever day a test runs on.
     */
    fun apply(ctx: Context, mode: String, theme: String?): Long = made(ctx, mode, theme).also {
        runBlocking(Dispatchers.IO) {
            val dao = AppDb.get(ctx).folders()
            for (f in dao.allOnce()) if (f.kind == Folder.TRIP && f.state == Folder.KEPT) dao.setTrip(f.id, app.caboose.folders.TripData.of(f.trip).copy(closed = true).text)
        }
    }

    private fun made(ctx: Context, mode: String, theme: String?): Long = runBlocking(Dispatchers.IO) {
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
        fdao.allOnce().filter { it.name in setOf(NAME, FRAME, DRESDEN, BERGEN, TINDVIK, BRIGHTWATER, "Ammerfeld to Tindvik", "Selvhaven in March", "Selvhaven in December", "Tindvik rail day", STEPS, "Brightwater pickup", "Brightwater car return", "Oslo flight day", "Selvhaven visits", "Brightwater one way", "Selvhaven stay", "Your health", "Bike service", "Boiler service", "Kitchen repair") }.forEach { fdao.drop(it.id) }
        if (mode in setOf(ONBALL_TRAINS, ONBALL_AFTER, ONBALL_RETURN, ONBALL_HEALTH, ONBALL_FLIGHT, ONBALL_VISITS, ONBALL_ONE_WAY, ONBALL_HOTEL, ONBALL_PAPER, ONBALL_EARLIER, ONBALL_EVE, ONBALL_STAY) + DAYS) return@runBlocking onballExtra(ctx, mode)
        if (mode == ONBALL) return@runBlocking onball(ctx, now)
        if (mode == TICKETS) return@runBlocking tickets(ctx, now)
        if (mode == FLIGHT_DAY) return@runBlocking flightDay(ctx, now)
        if (mode == FLIGHT_BOTH || mode == FLIGHT_CLASH) return@runBlocking flightDay(ctx, now, if (mode == FLIGHT_BOTH) "T11:30" else "T10:30")
        if (mode == TICKET_DAY || mode == TICKET_DAY_LINK) return@runBlocking ticketDay(ctx, now, link = mode == TICKET_DAY_LINK)
        if (mode == CANCEL_ASK || mode == CANCELLED) return@runBlocking cancelled(ctx, now, chosen = mode == CANCELLED)
        if (mode == NOMAIL) return@runBlocking paperTrip(ctx, now, withMail = false)
        if (mode == FAILMAIL) return@runBlocking paperTrip(ctx, now, withMail = true)
        if (mode == PASS) return@runBlocking passTrip(ctx, now)
        if (mode == RENTAL) return@runBlocking rental(ctx, now)
        if (mode == OUTSIDE) return@runBlocking outside(ctx, now)
        if (mode == BOARDING_ONE) return@runBlocking boarding(ctx, now, two = false)
        if (mode == BOARDING_TWO) return@runBlocking boarding(ctx, now, two = true)
        if (mode == BOARDING_CUTOUT) return@runBlocking boarding(ctx, now, two = false, cutout = true)
        if (mode == NUMBERS) return@runBlocking numbers(ctx, now)
        if (mode == "terms" || mode == "terms_chat") return@runBlocking terms(ctx, now, withChat = mode == "terms_chat")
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
