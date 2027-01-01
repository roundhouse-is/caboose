package app.caboose.parcel

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.folders.TravelCodeScanner
import app.caboose.mail.MailFound
import app.caboose.mail.MsgId
import app.caboose.mail.PickRow
import app.caboose.mail.Tracking
import app.caboose.share.ShareFiles
import app.caboose.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Base64

private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** Where the parcel lies, for the map. Without a street there is no way there, only the place on the map. */
internal fun Parcel.address() = if (street.isEmpty()) "" else listOf(street, listOf(postcode, town).filter { it.isNotEmpty() }.joinToString(" ")).filter { it.isNotEmpty() }.joinToString(", ")
internal fun wayTo(ctx: Context, p: Parcel) { p.address().takeIf { it.isNotEmpty() }?.let { directions(ctx, listOf(p.place, it).filter { s -> s.isNotEmpty() }.joinToString(", ")) } }

/** The parcel that is to be picked up today, on top of Chats. */
@Composable
internal fun ParcelCard(p: Parcel, steps: ParcelActs) {
    val now = ParcelWatch.now().toLocalDateTime(); val region = ParcelDesk.region; val big = bigText(); val ctx = LocalContext.current
    val close = ParcelPlan.openNow(p, now, region)
    Panel(Modifier.clip(CardShape).clickable(role = Role.Button, onClickLabel = "Open the parcel", onClick = steps.open), border = C.amber, fill = C.amberBg) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Stencil("Go today", color = C.text)
            if (close.isNotEmpty()) Text(close.removePrefix("open today ").replaceFirstChar(Char::uppercase).let { if (it.startsWith("Until")) "Open ${it.lowercase()}" else it }, style = T.bold.copy(fontSize = if (big) 26.sp else 32.sp, lineHeight = if (big) 32.sp else 38.sp), color = C.text)
            Text("Pick up your parcel", style = T.bold.copy(fontSize = if (big) 22.sp else 24.sp, lineHeight = if (big) 28.sp else 30.sp), color = C.text)
            val buttons = @Composable {
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val m = if (big) Modifier.fillMaxWidth() else Modifier
                    PrimaryButton(ParcelPlan.show(p), m) { steps.code() }
                    if (p.address().isNotEmpty()) OutlineButton("Directions", m, spoken = "Directions to ${p.place.ifEmpty { p.street }}") { wayTo(ctx, p) }
                    OutlineButton("Picked up", m) { steps.picked() }
                }
            }
            if (big) buttons()
            if (p.place.isNotEmpty()) Text(p.place, style = T.bold, color = C.text)
            if (p.address().isNotEmpty()) Text(p.address(), style = T.body, color = C.text)
            Text(ParcelPlan.kept(p, now.toLocalDate()), style = T.body, color = C.text)
            if (p.news.isNotEmpty()) Text(ParcelPlan.news(p) + ".", style = T.body, color = C.text)
            listOf(if (p.shop.isEmpty()) "" else "From ${p.shop}", ParcelPlan.bring(p)).filter { it.isNotEmpty() }.joinToString(". ").let { if (it.isNotEmpty()) Text(it, style = T.body, color = C.text) }
            if (!big) buttons()
        }
    }
}
internal class ParcelActs(val open: () -> Unit, val code: () -> Unit, val picked: () -> Unit)

/** The page of a parcel and its code, over whatever is open. */
@Composable
fun ParcelHost() {
    val ctx = LocalContext.current; val at by ParcelDesk.open.collectAsStateWithLifecycle(); val all by remember { ParcelDesk.flow(ctx) }.collectAsStateWithLifecycle()
    val o = at ?: return; val p = all?.firstOrNull { it.id == o.id }
    // A notice can be about a parcel that is long gone.
    if (p == null) { LaunchedEffect(o) { ParcelDesk.open.value = null }; return }
    ParcelPage(p, o.mail) { ParcelDesk.open.value = null }
    if (o.code && p.state == Parcel.WAITING) ParcelCodePage(p) { ParcelDesk.open.value = o.copy(code = false) }
}

@Composable
private fun ParcelPage(p: Parcel, atMail: Boolean, onClose: () -> Unit) = FullScreenDialog(C.bg, onClose) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val now = ParcelWatch.now().toLocalDateTime(); val region = ParcelDesk.region; val phase = ParcelPlan.phase(p, now, region, ParcelDesk.zone)
    var mail by remember { mutableStateOf(p.mails.firstOrNull().takeIf { atMail }) }
    val unsure = p.unsure && p.state == Parcel.WAITING
    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
        ScreenBar(if (unsure) "A mail about a parcel" else listOf("Parcel", p.carrier).filter { it.isNotEmpty() }.joinToString(", "), calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onClose) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when {
                p.state != Parcel.WAITING -> Over(p)
                unsure -> Unsure(p)
                else -> {
                    Text(if (p.kind == Parcel.NEIGHBOUR) "At your neighbour" else ParcelPlan.title(p, phase).ifEmpty { "Pick up your parcel" }, Modifier.semantics { heading() }, style = T.bold.copy(fontSize = 24.sp, lineHeight = 30.sp), color = C.text)
                    if (p.kind != Parcel.NEIGHBOUR) PrimaryButton(ParcelPlan.show(p), Modifier.fillMaxWidth()) { ParcelDesk.open.value = ParcelDesk.Open(p.id, code = true) }
                }
            }
            if (p.state == Parcel.WAITING && p.real && p.trust == Parcel.UNSURE) {
                Row(
                    Modifier.fillMaxWidth().clip(CardShape).background(C.text).padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Marked as real", style = T.small, color = C.bg, modifier = Modifier.weight(1f))
                    TextAction("Undo", C.bg, "Undo, mark this parcel as not sure again") { scope.launch { ParcelDesk.back(ctx, p.id) } }
                }
            }
            val place = p.place.isNotEmpty() || p.address().isNotEmpty()
            if (place) Panel { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (p.place.isNotEmpty()) Text(p.place, style = T.bold, color = C.text)
                if (p.address().isNotEmpty()) Text(p.address(), style = T.body, color = C.text)
                if (!p.unsure && p.address().isNotEmpty() && p.state == Parcel.WAITING) OutlineButton("Directions", spoken = "Directions to ${p.place.ifEmpty { p.street }}") { wayTo(ctx, p) }
                if (p.hours.size == 7) {
                    if (p.state == Parcel.WAITING) ParcelPlan.openNow(p, now, region).let { if (it.isNotEmpty()) Text(it.replaceFirstChar(Char::uppercase), style = T.bold, color = C.text) }
                    Hours(p)
                } else if (p.state == Parcel.WAITING && p.kind != Parcel.LOCKER && p.kind != Parcel.NEIGHBOUR) Text("The mail gives no opening hours, and many shops are closed on Sunday.", style = T.body, color = C.text)
            } }
            if (p.state == Parcel.WAITING && p.news.isNotEmpty()) Text(ParcelPlan.news(p) + ". Open it to be sure.", style = T.bold, color = C.text)
            if (p.state == Parcel.WAITING && p.kind != Parcel.NEIGHBOUR && !(unsure && (p.until.day.isEmpty() || p.asks.isNotEmpty()))) Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(ParcelPlan.kept(p, now.toLocalDate()), style = T.bold, color = C.text)
                ParcelPlan.rule(p).ifEmpty { if (p.until.day.isEmpty()) "" else ParcelPlan.quote(p) }.let { if (it.isNotEmpty()) Text(it, style = T.small, color = C.text2) }
            }
            if (p.forName.isNotEmpty()) Text("For ${p.forName}", style = T.body, color = C.text)
            if (p.bring.isNotEmpty()) Text(ParcelPlan.bring(p).ifEmpty { p.bring }, style = T.body, color = C.text)
            if (p.real && p.asks.isNotEmpty() && p.state == Parcel.WAITING) Text(ParcelPlan.asked(p), style = T.body, color = C.text)
            if (p.number.isNotEmpty()) Number(p)
            if (unsure && p.code.isNotEmpty()) Line("Code in the mail", p.code)
            ParcelPlan.sender(p).let { if (it.isNotEmpty() && !unsure) Text(it, style = T.small, color = C.text2) }
            p.order.toLongOrNull()?.let { id -> TextAction("Open the order", C.text) { onClose(); app.caboose.surfaces.Links.wanted.value = app.caboose.surfaces.Place.Folder(id) } }
            p.mails.firstOrNull()?.let { m -> TextAction("Open mail", C.text) { mail = m } }
        }
        if (p.state == Parcel.WAITING) {
            Rule(thick = true)
            fun say(s: String) { scope.launch { ParcelDesk.say(ctx, p.id, s) } }
            Box(Modifier.fillMaxWidth().padding(16.dp)) {
                if (unsure) ButtonPair { OutlineButton("Not mine") { say(Parcel.NOT_MINE) }; OutlineButton("It is real") { scope.launch { ParcelDesk.real(ctx, p.id) } } }
                else ButtonPair { OutlineButton("Not my parcel") { say(Parcel.NOT_MINE) }; OutlineButton("Picked up") { say(Parcel.PICKED) } }
            }
        }
    }
    mail?.let { m -> ParcelMailPage(m) { mail = null } }
}

/** What became of it, with the way back for what the person said. */
@Composable
private fun Over(p: Parcel) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    Text(when (p.state) { Parcel.PICKED -> "Picked up"; Parcel.BACK -> "It went back to the sender"; else -> "Not your parcel" }, Modifier.semantics { heading() }, style = T.bold.copy(fontSize = 24.sp, lineHeight = 30.sp), color = C.text)
    if (p.mine) OutlineButton("Undo") { scope.launch { ParcelDesk.back(ctx, p.id) } }
}

@Composable
private fun Unsure(p: Parcel) = Panel(border = C.amber, fill = C.amberBg) {
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (p.asks.isEmpty()) "Not sure this one is real" else "New. Check it", Modifier.semantics { heading() }, style = T.bold, color = if (p.asks.isEmpty()) C.text else C.accentText)
        Text(ParcelPlan.asked(p).ifEmpty { ParcelPlan.sender(p) }, style = T.body, color = C.text)
    }
}

@Composable
private fun Line(label: String, value: String) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(label, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text2)
    SelectionContainer { Text(value, style = T.mono.copy(fontSize = 20.sp, lineHeight = 28.sp), color = C.text) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Number(p: Parcel) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val ctx = LocalContext.current
    Line(if (p.kind == Parcel.SELLER) "Order number" else "Parcel number", p.shown)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlineButton("Copy", spoken = "Copy the number") { ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("parcel", p.shown)) }
        // The page of the carrier from our own list. A link of the mail is never offered.
        Tracking.carriers.firstOrNull { it.name == p.carrier && it.number.matches(p.number) }?.let { c -> OutlineButton(if (p.unsure) "Open ${c.name}" else "Track", spoken = "Track with ${c.name}") {
            ShareFiles.startOrSay(ctx, android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(c.url(p.number))), false) } }
    }
}

/** The week, with equal days together. */
@Composable
private fun Hours(p: Parcel) {
    val lines = remember(p.hours) { buildList { var i = 0; while (i < 7) { var j = i; while (j < 6 && p.hours[j + 1] == p.hours[i]) j++; add((if (i == j) DAYS[i] else "${DAYS[i]} to ${DAYS[j]}") to ParcelPlan.hours(p.hours[i])); i = j + 1 } } }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        lines.forEach { (d, h) -> Text("$d  $h", style = T.body, color = C.text) }
        Text("From the mail. Holidays can differ.", style = T.small, color = C.text2)
    }
}

/** What the counter or the locker wants to see, large and on white. It needs no network. */
@Composable
private fun ParcelCodePage(p: Parcel, onClose: () -> Unit) = CodeDialog(onClose) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val big = bigText()
    var original by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var failed by remember { mutableStateOf(false) }
    val picture by produceState<Pair<Bitmap?, Bitmap?>?>(null, p.picture) { value = withContext(Dispatchers.IO) {
        val b = ParcelDesk.picture(ctx, p)?.let(ParcelCode::bitmap)
        b to if (p.poor && p.raw.isNotEmpty()) TravelCodeScanner.redraw(Base64.getDecoder().decode(p.raw), p.format)?.let(::drawn) else null
    } }
    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { IconBtn(Ic.Close, "Close", onClick = onClose) }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            @Composable fun line(s: String, bold: Boolean = false) = Text(s, style = if (bold) T.bold else T.body, color = C.text, textAlign = TextAlign.Center)
            val shot = picture; val redrawn = shot?.second
            val b = if (original) shot?.first else redrawn ?: shot?.first
            when {
                p.code.isNotEmpty() -> { line(if (p.kind == Parcel.LOCKER) "Type this at the locker" else "Show this code", true); Huge(p.code) }
                p.picture.isEmpty() && p.link.isNotEmpty() -> {
                    if (p.number.isNotEmpty()) Huge(p.shown)
                    line("The mail only links to its picture. Getting it tells the sender your internet address, and that you opened the mail.")
                    if (failed) line("The picture did not load. Show the parcel number, or open the mail.", true)
                    if (busy) TaskLine("Getting the code") else PrimaryButton(if (failed) "Try again" else "Get the code") { busy = true; scope.launch { failed = !ParcelDesk.getCode(ctx, p.id); busy = false } }
                }
                p.picture.isEmpty() -> { line("The mail has no code. Show this number.", true); Huge(p.shown.ifEmpty { p.place }) }
            }
            if (p.picture.isNotEmpty() && b != null) {
                val wide = b.width > b.height * 3 / 2
                Image(b.asImageBitmap(), "Code for ${p.place.ifEmpty { "the pick-up" }}", Modifier.fillMaxWidth().widthIn(max = if (wide) 560.dp else 380.dp).aspectRatio(b.width.toFloat() / b.height), contentScale = ContentScale.Fit, filterQuality = FilterQuality.None)
                if (redrawn != null) { Text(if (original) "The picture as it is in the mail." else "Drawn again from the picture in the mail.", style = T.small, color = C.text2, textAlign = TextAlign.Center); TextAction(if (original) "Drawn again" else "Original", C.text) { original = !original } }
            } else if (p.picture.isNotEmpty() && shot != null) line("The picture could not be read. Show the parcel number, or open the mail.")
            if (p.number.isNotEmpty() && (p.code.isNotEmpty() || p.picture.isNotEmpty())) Text(p.shown, style = T.mono.copy(fontSize = if (big) 24.sp else 20.sp, lineHeight = if (big) 32.sp else 28.sp), color = C.text, textAlign = TextAlign.Center)
            if (ParcelPlan.bring(p).isNotEmpty()) line("Have your identity card ready", true)
            line(listOf(p.carrier, if (p.forName.isEmpty()) "" else "for ${p.forName}").filter { it.isNotEmpty() }.joinToString(", "))
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) { OutlineButton("Picked up", Modifier.fillMaxWidth()) { scope.launch { ParcelDesk.say(ctx, p.id, Parcel.PICKED); onClose() } } }
    }
}

/** In groups that a person can read out, each on its line when it is wide. */
@Composable
private fun Huge(s: String) = Text(if (s.any { !it.isLetterOrDigit() } || s.length < 8) s else s.chunked(4).joinToString(" "), Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { contentDescription = s.toList().joinToString(" ") },
    style = T.mono.copy(fontSize = if (bigText()) 40.sp else 48.sp, lineHeight = if (bigText()) 50.sp else 58.sp, fontWeight = FontWeight.Bold), color = C.text, textAlign = TextAlign.Center)

private fun drawn(m: com.google.zxing.common.BitMatrix): Bitmap = Bitmap.createBitmap(IntArray(m.width * m.height) { if (m[it % m.width, it / m.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }, m.width, m.height, Bitmap.Config.ARGB_8888)

/** The mail of a parcel, from the mailbox. */
@Composable
private fun ParcelMailPage(m: ParcelMail, onBack: () -> Unit) = FullScreenDialog(C.bg, onBack) {
    val ctx = LocalContext.current; var mail by remember { mutableStateOf<PickRow?>(null) }; var fault by remember { mutableStateOf("") }; var turn by remember { mutableIntStateOf(0) }
    LaunchedEffect(turn) { fault = ""; try { mail = withContext(Dispatchers.IO) { MailFound.open(ctx, MsgId(m.account, m.box, m.uid).toString()) }; if (mail == null) fault = "This mail is not in your mailbox any more." } catch (e: CancellationException) { throw e } catch (_: Exception) { fault = "The mail could not be opened." } }
    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
        ScreenBar("Mail", calm = true, leading = { IconBtn(Ic.Back, "Back to the parcel", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val r = mail
            if (r != null) MailToRead(r) else { Text(m.subject, style = headText(), color = C.text)
                if (fault.isEmpty()) TaskLine("Getting the mail") else { Text(fault, style = T.body, color = C.text); OutlineButton("Try again") { turn++ } } }
        }
    }
}

/** The parcels on the page of Your shopping, or those of one [order] on its own page. */
@Composable
internal fun ParcelsPart(order: Long? = null) {
    val ctx = LocalContext.current; val all by remember { ParcelDesk.flow(ctx) }.collectAsStateWithLifecycle()
    val now = ParcelWatch.now().toLocalDateTime(); val region = ParcelDesk.region; val zone = ParcelDesk.zone
    val l = all.orEmpty().filter { (order == null || it.order == "$order") && ParcelPlan.phase(it, now, region, zone) != ParcelPlan.GONE }
    if (l.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (order == null) Stencil("To pick up", C.text2, Modifier.semantics { heading() })
        l.forEach { p -> key(p.id) {
            val bad = p.unsure && p.asks.isNotEmpty(); val phase = ParcelPlan.phase(p, now, region, zone)
            Panel(Modifier.clip(CardShape).clickable(role = Role.Button, onClickLabel = "Open the parcel") { ParcelDesk.open.value = ParcelDesk.Open(p.id) }, border = if (bad) C.amber else C.line, fill = if (bad) C.amberBg else C.surface) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (bad) Text("New. Check it", style = T.bold, color = C.accentText) else Text(listOf("Parcel", p.carrier).filter { it.isNotEmpty() }.joinToString(", "), style = T.bold, color = C.text)
                    Text(if (bad) ParcelPlan.asked(p) else ParcelPlan.detail(p, now, region, zone, phase), style = T.body, color = C.text)
                    if (!p.unsure && p.kind != Parcel.NEIGHBOUR) OutlineButton(ParcelPlan.show(p)) { ParcelDesk.open.value = ParcelDesk.Open(p.id, code = true) }
                }
            }
        } }
    }
}
