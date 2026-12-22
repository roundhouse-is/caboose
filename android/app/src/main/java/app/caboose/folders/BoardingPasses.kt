package app.caboose.folders

import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate

/** Supported barcode formats for travel tickets and boarding passes. */
object TravelCodeFormat {
    const val QR = "QR"
    const val AZTEC = "AZTEC"
    const val PDF417 = "PDF417"
    const val CODE128 = "CODE128"
}

/** A barcode detected on a page or read from a `.pkpass` file. */
@Serializable
data class DetectedCode(
    val page: Int,
    val format: String,
    val value: String,
    val cropPath: String,
    val blurry: Boolean,
    val isPass: Boolean = false,
    val pkpassBoarding: Boolean = false,
    val alt: String = "",
    @Required val raw: ByteArray = ByteArray(0),
)

/** One pass card shown on the trip page and in the full-screen code view. */
data class BoardingPassItem(
    val id: String,
    val paperId: Long,
    val fileId: Long,
    val page: Int,
    val kindLabel: String,
    val title: String,
    val whenLine: String,
    val placeLine: String,
    val who: String,
    val seat: String,
    val format: String,
    val value: String,
    val cropPath: String,
    val blurry: Boolean,
    val isPass: Boolean,
    val alt: String,
    val day: LocalDate?,
    val endDay: LocalDate?,
    val raw: ByteArray = ByteArray(0),
)

/** The ordered set of passes for a trip and whether the card should show today. */
data class BoardingPassDeck(
    val visible: Boolean,
    val initialIndex: Int,
    val passes: List<BoardingPassItem>,
) {
    companion object {
        val HIDDEN = BoardingPassDeck(false, 0, emptyList())
        const val REDRAWN_NOTE = "Redrawn from the code because the original was blurry."
    }
}

/** Filters out known payment QR payloads so bills are never treated as travel tickets. */
object TravelCodeFilter {
    fun isPaymentCode(value: String): Boolean {
        val trimmed = value.trimStart { it == '\uFEFF' || it.isWhitespace() }
        if (trimmed.startsWith("BCD\n") || trimmed.startsWith("BCD\r\n")) return true
        if (trimmed.startsWith("SPC\n") || trimmed.startsWith("SPC\r\n")) return true
        return trimmed.lowercase().startsWith("upi://")
    }
}

/** Pure sharpness and contrast check deciding whether a crop is too blurry and should be redrawn from raw bytes. */
object TravelCodeSharpness {
    fun isBlurry(grey: ByteArray, width: Int, height: Int, format: String): Boolean {
        if (width <= 0 || height <= 0 || grey.size < width * height) return true
        if (format == TravelCodeFormat.PDF417) {
            if (width < 160 || height < 40) return true
        } else {
            if (minOf(width, height) < 90) return true
        }
        val img: ByteArray
        val w: Int
        val h: Int
        if (maxOf(width, height) > 360) {
            val scale = 240.0 / maxOf(width, height)
            w = (width * scale).toInt().coerceAtLeast(16)
            h = (height * scale).toInt().coerceAtLeast(16)
            val down = ByteArray(w * h)
            for (y in 0 until h) {
                val sy0 = y * height / h
                val sy1 = maxOf(sy0 + 1, (y + 1) * height / h).coerceAtMost(height)
                for (x in 0 until w) {
                    val sx0 = x * width / w
                    val sx1 = maxOf(sx0 + 1, (x + 1) * width / w).coerceAtMost(width)
                    var sum = 0
                    var count = 0
                    for (sy in sy0 until sy1) {
                        val row = sy * width
                        for (sx in sx0 until sx1) {
                            sum += grey[row + sx].toInt() and 0xFF
                            count++
                        }
                    }
                    down[y * w + x] = (if (count > 0) sum / count else 0).toByte()
                }
            }
            img = down
        } else {
            img = grey
            w = width
            h = height
        }
        val x0 = w / 10
        val x1 = w - x0
        val y0 = h / 10
        val y1 = h - y0
        if (x1 - x0 < 4 || y1 - y0 < 4) return true

        val hist = IntArray(256)
        var total = 0
        for (y in y0 until y1) {
            val row = y * w
            for (x in x0 until x1) {
                hist[img[row + x].toInt() and 0xFF]++
                total++
            }
        }
        val p5Target = maxOf(1, total * 5 / 100)
        val p95Target = maxOf(1, total * 95 / 100)
        var acc = 0
        var p5 = 0
        var p95 = 255
        var got5 = false
        for (i in 0 until 256) {
            acc += hist[i]
            if (!got5 && acc >= p5Target) { p5 = i; got5 = true }
            if (acc >= p95Target) { p95 = i; break }
        }
        if (p95 - p5 < 60) return true

        var sumSq = 0.0
        var samples = 0
        for (y in (y0 + 1) until (y1 - 1)) {
            val row = y * w
            for (x in (x0 + 1) until (x1 - 1)) {
                val c = img[row + x].toInt() and 0xFF
                val lap = 4 * c -
                    (img[row + x - 1].toInt() and 0xFF) -
                    (img[row + x + 1].toInt() and 0xFF) -
                    (img[row - w + x].toInt() and 0xFF) -
                    (img[row + w + x].toInt() and 0xFF)
                sumSq += lap.toDouble() * lap.toDouble()
                samples++
            }
        }
        if (samples <= 0) return true
        return (sumSq / samples) < 250.0
    }
}

/** Builds the trip page boarding pass deck strictly from detected codes and model-read [Leg] facts. */
object BoardingPasses {
    private val nonMovingLegTypes = setOf(Leg.STAY, Leg.CAR, Leg.TABLE, Leg.OTHER)

    private data class LinkedRow(
        val item: BoardingPassItem,
        val begins: Instant,
        val riderIndex: Int,
        val paperId: Long,
        val page: Int,
    )

    private data class UnlinkedRow(
        val item: BoardingPassItem,
        val at: Long,
        val paperId: Long,
        val page: Int,
    )

    fun of(
        trip: FolderTrip?,
        frame: TripFrame?,
        state: FolderState,
        codesByPaper: Map<Long, List<DetectedCode>>,
        today: LocalDate,
    ): BoardingPassDeck {
        val linked = ArrayList<LinkedRow>()
        val unlinked = ArrayList<UnlinkedRow>()

        for (paper in state.papers) {
            if (paper.place != FolderMail.IN) continue
            val rawCodes = codesByPaper[paper.id].orEmpty()
            val filtered = dedupe(rawCodes.filter { it.value.isEmpty() || !TravelCodeFilter.isPaymentCode(it.value) })
            if (filtered.isEmpty()) continue

            val directEntries = state.timeline.filter { it.source == FolderEntry.MAIL && it.sourceId == paper.id && !it.gone }
            val matchedStops = matchStops(paper, trip, state)
            val activeMoving = matchedStops.filter { !it.leg.cancelled && it.leg.moves }
                .sortedWith(compareBy({ trip?.begins(it) ?: Instant.MIN }, { it.entry.id }))

            when {
                activeMoving.isNotEmpty() -> linked += expandLinked(paper, filtered, activeMoving, trip)
                matchedStops.isNotEmpty() || hasNonTravelEntry(directEntries) -> continue
                else -> for (code in filtered) {
                    val kind = if (code.pkpassBoarding) "Boarding pass" else "Ticket"
                    unlinked += UnlinkedRow(
                        BoardingPassItem(
                            id = "${paper.id}:${code.page}:0",
                            paperId = paper.id,
                            fileId = paper.file,
                            page = code.page,
                            kindLabel = kind,
                            title = "",
                            whenLine = "",
                            placeLine = "",
                            who = "",
                            seat = "",
                            format = code.format,
                            value = code.value,
                            cropPath = code.cropPath,
                            blurry = code.blurry,
                            isPass = code.isPass,
                            alt = code.alt,
                            day = null,
                            endDay = null,
                            raw = code.raw,
                        ),
                        paper.at,
                        paper.id,
                        code.page,
                    )
                }
            }
        }

        val sortedLinked = linked.sortedWith(
            compareBy<LinkedRow>({ it.begins }, { it.riderIndex }, { it.item.who.lowercase() }, { it.paperId }, { it.page })
        ).map { it.item }

        val sortedUnlinked = unlinked.sortedWith(
            compareBy<UnlinkedRow>({ it.at }, { it.paperId }, { it.page })
        ).map { it.item }

        val passes = sortedLinked + sortedUnlinked
        if (passes.isEmpty()) return BoardingPassDeck.HIDDEN

        val (start, end) = window(frame, trip, sortedLinked)
        if (start == null || end == null) return BoardingPassDeck.HIDDEN
        val visible = !today.isBefore(start.minusDays(1)) && !today.isAfter(end)
        if (!visible) return BoardingPassDeck(false, 0, passes)

        val initial = passes.indexOfFirst { item ->
            val last = item.endDay ?: item.day
            last != null && !last.isBefore(today)
        }.let { if (it < 0) 0 else it }
        return BoardingPassDeck(true, initial, passes)
    }

    private fun dedupe(codes: List<DetectedCode>): List<DetectedCode> {
        val seen = HashSet<String>()
        val out = ArrayList<DetectedCode>()
        for (c in codes) {
            if (c.value.isEmpty() || seen.add("${c.format}|${c.value}")) out += c
        }
        return out
    }

    private fun matchStops(paper: FolderMail, trip: FolderTrip?, state: FolderState): List<Stop> {
        trip ?: return emptyList()
        val direct = trip.stops.filter { stop ->
            state.chain(stop.entry).any { it.source == FolderEntry.MAIL && it.sourceId == paper.id }
        }
        if (direct.isNotEmpty()) return direct
        if (paper.part == 0L) return emptyList()
        return trip.stops.filter { stop -> paper.part in trip.mails(stop) }
    }

    private fun hasNonTravelEntry(entries: List<FolderEntry>): Boolean = entries.any { e ->
        if (e.kind == "bill" || e.kind == "invoice" || FolderBill.of(e) != null) true
        else e.kind == Leg.KIND && Leg.of(e)?.let { it.type in nonMovingLegTypes || it.cancelled } == true
    }

    private fun expandLinked(
        paper: FolderMail,
        codes: List<DetectedCode>,
        stops: List<Stop>,
        trip: FolderTrip?,
    ): List<LinkedRow> {
        val out = ArrayList<LinkedRow>()
        if (stops.size == 1) {
            val stop = stops[0]
            val riders = stop.leg.people
            val begins = trip?.begins(stop) ?: Instant.MIN
            for ((i, code) in codes.withIndex()) {
                val (who, seat, rIndex) = when {
                    codes.size > 1 && codes.size == riders.size -> Triple(riders[i].name, riders[i].seat, i)
                    riders.size == 1 -> Triple(riders[0].name, riders[0].seat, 0)
                    codes.size == 1 && riders.isNotEmpty() -> Triple(riders.joinToString(", ") { it.name }, "", 0)
                    else -> Triple("", "", i)
                }
                out += LinkedRow(makeItem(paper, code, stop, who, seat, rIndex), begins, rIndex, paper.id, code.page)
            }
        } else {
            for ((i, code) in codes.withIndex()) {
                val stop = if (codes.size == stops.size) stops[i] else stops[0]
                val begins = trip?.begins(stop) ?: Instant.MIN
                val who = if (stop.leg.people.size == 1) stop.leg.people[0].name else stop.leg.people.joinToString(", ") { it.name }
                val seat = if (stop.leg.people.size == 1) stop.leg.people[0].seat else ""
                out += LinkedRow(makeItem(paper, code, stop, who, seat, 0), begins, 0, paper.id, code.page)
            }
        }
        return out
    }

    private fun makeItem(
        paper: FolderMail,
        code: DetectedCode,
        stop: Stop,
        who: String,
        seat: String,
        riderIndex: Int,
    ): BoardingPassItem {
        val leg = stop.leg
        val kind = if (leg.type == Leg.FLIGHT || code.pkpassBoarding) "Boarding pass" else "Ticket"
        val title = leg.title(stop.entry.words)
        val whenLine = TripFrame.short(stop.day) + (stop.time?.let { ", $it" } ?: "")
        return BoardingPassItem(
            id = "${paper.id}:${code.page}:$riderIndex",
            paperId = paper.id,
            fileId = paper.file,
            page = code.page,
            kindLabel = kind,
            title = title,
            whenLine = whenLine,
            placeLine = place(leg),
            who = who,
            seat = seat,
            format = code.format,
            value = code.value,
            cropPath = code.cropPath,
            blurry = code.blurry,
            isPass = code.isPass,
            alt = code.alt,
            day = stop.day,
            endDay = stop.endDay,
            raw = code.raw,
        )
    }

    private fun place(leg: Leg): String {
        val spot = leg.from
        val main = if (leg.type == Leg.FLIGHT) spot.code.ifEmpty { spot.name } else spot.name.ifEmpty { spot.code }
        return listOf(
            main,
            if (spot.terminal.isEmpty()) "" else "terminal ${spot.terminal}",
            if (spot.gate.isEmpty()) "" else if (leg.type == Leg.FLIGHT) "gate ${spot.gate}" else "platform ${spot.gate}",
        ).filter { it.isNotEmpty() }.joinToString(", ")
    }

    private fun window(frame: TripFrame?, trip: FolderTrip?, linked: List<BoardingPassItem>): Pair<LocalDate?, LocalDate?> {
        val starts = ArrayList<LocalDate>()
        val ends = ArrayList<LocalDate>()
        if (frame != null && !frame.month && frame.first != null) {
            starts += frame.first
            ends += frame.last ?: frame.first
        }
        for (item in linked) {
            item.day?.let { d ->
                starts += d
                ends += item.endDay ?: d
            }
        }
        if (starts.isEmpty() && trip != null) {
            val active = trip.stops.filter { !it.leg.cancelled }
            val minD = active.minOfOrNull { it.day }
            val maxD = active.maxOfOrNull { it.endDay ?: it.day }
            if (minD != null && maxD != null) {
                starts += minD
                ends += maxD
            }
        }
        return starts.minOrNull() to ends.maxOrNull()
    }
}
