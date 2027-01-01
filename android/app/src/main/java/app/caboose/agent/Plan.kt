package app.caboose.agent

import app.caboose.data.nfc
import kotlinx.serialization.json.*
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val core = mapOf(
    Tier.Minimal to listOf("web_search", "code_run", "memory_save", UiShow.NAME),
    Tier.Compact to listOf("web_search", "web_fetch", "code_run", "memory_save", "memory_search", UiShow.NAME, "skill"),
    Tier.Full to listOf("web_search", "web_fetch", "code_run", "memory_save", "memory_search", UiShow.NAME, "skill"),
)
/** One of the few tools that a chat of [tier] keeps longest. */
internal fun inCore(t: ToolDef, tier: Tier) = t.name in core.getValue(tier)
internal val contactsIntent = Regex(
    "(?<![\\p{L}\\p{N}])(?:" +
        "(?:contacts?|address book|phone ?number|birthday of|" +
        "my (?:mom|mum|mother|dad|father|sister|brother|partner|wife|husband|grandma|grandmother|grandpa|grandfather|aunt|uncle|cousin|boss|manager|assistant)|" +
        "(?:mom|mum|mother|dad|father|sister|brother|partner|wife|husband|grandma|grandmother|grandpa|grandfather|aunt|uncle|cousin).s (?:birthday|number|phone|email|address)|" +
        "[\\p{L}]+(?:'s|\u2019s|s['\u2019])\\s+(?:(?:home|work|office|postal|street|mailing|mobile|cell|telephone|phone|e-?mail)\\s+)*(?:birthday|number|phone|mobile|cell|e-?mail|address|contact\\s+(?:details|info))|" +
        "where\\s+(?:does\\s+(?!the\\b|a\\b|an\\b|i\\b|we\\b|you\\b|they\\b|it\\b|he\\b|she\\b|this\\b|that\\b)(?:my\\s+)?[\\p{L}]+(?:-[\\p{L}]+)*\\.?(?:\\s+[\\p{L}]+(?:-[\\p{L}]+)*\\.?){0,2}|do\\s+my\\s+[\\p{L}]+)\\s+live)(?![\\p{L}\\p{N}])|" +
        "(?:birthday|phone\\s+number|mobile\\s+number|cell\\s+number|telephone\\s+number|e-?mail\\s+address|postal\\s+address|home\\s+address|work\\s+address|street\\s+address|mailing\\s+address|contact\\s+(?:details|info)|(?<!web\\s)(?<!ip\\s)(?<!mac\\s)(?<!return\\s)(?<!url\\s)address)\\s+(?:of|for)\\s+(?!the\\b|a\\b|an\\b|this\\b|that\\b|your\\b|our\\b|it\\b|its\\b|me\\b|you\\b)|" +
        "(?:e-?mail|phone|mobile|cell)\\s+of\\s+(?!the\\b|a\\b|an\\b|this\\b|that\\b|your\\b|our\\b|it\\b|its\\b|me\\b|you\\b)" +
        ")",
    RegexOption.IGNORE_CASE,
)

private val intents = listOf(
    "image_generate" to Regex("\\b(draw|drawing|image|picture|illustrat|render|logo|sketch|paint|wallpaper)", RegexOption.IGNORE_CASE),
    ClipTool.NAME to Regex("\\b(audio|clip|mp3|voice message|spoken)\\b", RegexOption.IGNORE_CASE),
    ReadOut.NAME to Regex("\\b(read (it|this|that|the \\w+|\\w+) (out|aloud|to me)|read out|listen|hear it)\\b", RegexOption.IGNORE_CASE),
    "calendar_add" to Regex("\\b(calendar|meeting|appointment|event|invite|schedule)", RegexOption.IGNORE_CASE),
    "calendar_change" to Regex("\\b(calendar|meeting|appointment|event|reschedul|postpone)", RegexOption.IGNORE_CASE),
    "calendar_read" to Regex("\\b(calendar|meeting|appointment|agenda|event|schedule|my day|busy|am i free|i.m free)", RegexOption.IGNORE_CASE),
    "contacts_read" to contactsIntent,
    "location_read" to Regex("\\b(where am i|where i am|near me|nearby|near here|around here|around me|how far|distance|closest|nearest|my (phone.?s? |current |exact )?(location|position)|where is my phone|i parked|did i park|are we there|am i there|wo bin ich|wo ich (gerade |jetzt )?bin|(meine[mnr]?|mein|den) (aktuellen? |genauen? )?(standort|position)|in (meiner|der) nähe|hier in der nähe|wie weit)\\b", RegexOption.IGNORE_CASE),
    app.caboose.weather.WeatherTool.NAME to Regex("\\b(weather|forecast)\\b", RegexOption.IGNORE_CASE),
    "maps_open" to Regex("\\b(directions?|navigate|navigation|route|maps?|get to|way to|near me|nearby|nearest|closest)\\b", RegexOption.IGNORE_CASE),
    "trip_follow" to Regex("\\b(tell me when (we|i)\\b|let me know when (we|i)\\b|follow (my|the|our) (trip|way|route)|(we|i) get (there|close))", RegexOption.IGNORE_CASE),
    "reminder_add" to Regex("\\b(remind (me|us)|reminders?|don.t let me forget)\\b", RegexOption.IGNORE_CASE),
    app.caboose.bills.BillTool.NAME to Regex("\\b(bills?|invoices?|pay(ing|ment)?|iban|bank transfer|rechnung(en)?|bezahlen|überweis\\w*)\\b", RegexOption.IGNORE_CASE),
    app.caboose.letters.LetterTool.NAME to Regex("\\b(letters?|deadlines?|notice|(want|need|ask|expect)s? (from|of) me|brief|schreiben|bescheid|frist|von mir)\\b", RegexOption.IGNORE_CASE),
    "alarm_set" to Regex("\\b(alarm|wake me|wake up)", RegexOption.IGNORE_CASE),
    "timer_set" to Regex("\\b(timer|countdown|in \\d+ ?(min|sec|hour))", RegexOption.IGNORE_CASE),
    "message_draft" to Regex("\\b(text|sms|message|whatsapp|tell (him|her|them|\\w+) )", RegexOption.IGNORE_CASE),
    app.caboose.messages.ChatTools.READ to Regex("\\b(whatsapp|sms|messages?|chat|group|said|summar|unread|repl(y|ied)|since)\\b", RegexOption.IGNORE_CASE),
    app.caboose.messages.ChatTools.DRAFT to Regex("\\b(whatsapp|sms|messages?|chat|group|draft|repl(y|ied)|write back|say)\\b", RegexOption.IGNORE_CASE),
    "open_url" to Regex("(\\bopen\\b|\\blaunch\\b|https?://|\\bwebsite\\b)", RegexOption.IGNORE_CASE),
    "device_info" to Regex("\\b(battery|charging|wi-?fi|network|connection)", RegexOption.IGNORE_CASE),
    // Research and URL intent. Trigger words are listed in docs/architecture/research-and-subagents.md.
    "web_fetch" to Regex("(https?://|\\bwww\\.|(?<!@)\\b[a-z0-9-]+\\.[a-z]{2,}|\\b(this|that|the) (page|link|article|site|url)\\b)", RegexOption.IGNORE_CASE),
    "delegate" to Regex("\\b(delegate|in parallel|sub-?agents?|helpers?|at the same time|independently)\\b", RegexOption.IGNORE_CASE),
    "research" to Regex("\\b(research|investigate|deep dive|look into|literature|citations?|cite|sources|write-?up|report on|compare)\\b", RegexOption.IGNORE_CASE),
    // Browser lane: pages that need a login, clicks or forms.
    "browser_open" to Regex("\\b(browse|browser|log ?in to|sign ?in to|log me in|sign me in|fill (in|out)|click (on|the))\\b", RegexOption.IGNORE_CASE),
    "browser_read" to Regex("\\b(browse|browser|log ?in to|sign ?in to|log me in|sign me in)\\b", RegexOption.IGNORE_CASE),
    "browser_click" to Regex("\\b(browse|browser|log ?in to|sign ?in to|log me in|sign me in|click (on|the))\\b", RegexOption.IGNORE_CASE),
    "browser_type" to Regex("\\b(browse|browser|log ?in to|sign ?in to|log me in|sign me in|fill (in|out))\\b", RegexOption.IGNORE_CASE),
    PastChats.NAME to Regex("\\b((past|earlier|previous|old|other|last) (chats?|conversations?)|last time|(did|had|have) (we|i) (already |ever )?(say|said|decided?|discuss(ed)?|talk(ed)?|ask(ed)?)|(we|i) (decided|discussed|talked about|asked you)|you (said|told me|suggested|recommended))\\b", RegexOption.IGNORE_CASE),
    "skill" to Regex("\\b(skills?|save this as|remember how|procedure|workflow)\\b", RegexOption.IGNORE_CASE),
    // Mail. Only present in the registry while an account is connected, so these words add nothing otherwise.
    "email_search" to Regex("\\b(e-?mails?|inbox|mailbox|gmail|unread|newsletters?|mail from)\\b", RegexOption.IGNORE_CASE),
    "email_read" to Regex("\\b(e-?mails?|inbox|mailbox|gmail|unread|newsletters?|mail from)\\b", RegexOption.IGNORE_CASE),
    "email_verification_code" to Regex("\\b(verification|one-?time|otp|2fa|passcode|security code|magic link|log ?in to|sign ?in to|log me in|sign me in|e-?mail(ed)? (me )?(a |the )?(code|link))\\b", RegexOption.IGNORE_CASE),
    "email_draft" to Regex("\\b(e-?mail|write to|reply to|draft (a |an )?(reply|message|mail))\\b", RegexOption.IGNORE_CASE),
    "email_send" to Regex("\\b(send (an? |the )?(e-?mail|mail|reply)|e-?mail (him|her|them|\\w+) |reply to)\\b", RegexOption.IGNORE_CASE),
    "email_watch" to Regex("\\b(tell me when|let me know when|notify me when|remind me if|no reply|hasn.t replied|watch (for )?(my )?(e-?mail|mail|inbox)|when .{1,30} (writes|e-?mails|replies))\\b", RegexOption.IGNORE_CASE),
    "folder" to Regex("\\b(keep track of|keep (an eye|tabs) on|track (my|the|our)|folders?|this trip|the trip|a trip)\\b", RegexOption.IGNORE_CASE),
    app.caboose.shop.ShopTool.NAME to Regex("\\b(watch|price|price alert|deal|deals|listing|gift|used|refurbished|preis|preisalarm|angebot|schn(ä|ae)ppchen|geschenk|gebraucht|general(ü|ue)berholt)\\b", RegexOption.IGNORE_CASE),
    app.caboose.watch.WatchTool.NAME to Regex("\\b(keep an eye on|watch (this|the|a|for)|standing watch|follow (this|the) (blog|log|feed|topic|page|news|flight|game|match)|monitor|track (flight|game|match|score|status|updates?)|alert me (when|if)|notify me (when|if)|tell me when .{1,40}(updates?|changes?|posts?|ships?|delays?|lands?|scores?|cancels?)|im auge behalten|auge behalten)\\b", RegexOption.IGNORE_CASE),
    // Only there while a computer is connected.
    app.caboose.computer.ComputerTools.FILES to Regex("\\b((my|the|mein(em|en)?) (computer|laptop|pc|rechner)|photos?|pictures?|fotos?|bilder|pdfs?|zip|files?|folders?|dateien|ordner)\\b", RegexOption.IGNORE_CASE),
    app.caboose.computer.ComputerTools.JOB to Regex("\\b(smaller|shrink|resize|rotate|turn|convert|jpe?g|png|pdfs?|join|merge|split|zip|unzip|unpack|kleiner|drehen|zusammenf(ü|ue)gen|teilen|entpacken)\\b", RegexOption.IGNORE_CASE),
    app.caboose.computer.ComputerTools.SORT to Regex("\\b(sort|tidy|organi[sz]e|sortier(e|en)?|aufr(ä|ae)umen)\\b", RegexOption.IGNORE_CASE),
    app.caboose.computer.ComputerTools.SITE to Regex("\\b(website|web ?page|account|renew|loans?|signed in|[a-z0-9-]+\\.[a-z]{2,}|webseite|konto|verl(ä|ae)ngern)\\b", RegexOption.IGNORE_CASE),
    app.caboose.computer.ComputerTools.ACT to Regex("\\b(renew|press|fill (in|out)|submit|book|cancel|verl(ä|ae)ngern|ausf(ü|ue)llen|absenden)\\b", RegexOption.IGNORE_CASE),
) + app.caboose.automation.ScreenLane.intents

internal fun tailWords(s: String) = words(s)
private fun words(s: String) = Regex("[\\p{L}\\p{N}]{4,}").findAll(s.nfc().lowercase()).map { it.value }.toSet()

private fun remoteScore(t: ToolDef, text: String, tw: Set<String>) =
    words(t.name.replace('_', ' ') + " " + t.label + " " + t.description).count { it in tw } + if (t.group.lowercase() in text.lowercase()) 3 else 0

private val builtInGroups = setOf("Built in", "Phone", "Browser", app.caboose.computer.ComputerTools.GROUP)

/**
 * Names of the tools one message asks for by its words: intent words first, then remote keyword overlap by score. Mostly
 * English, so this is only used when no decision model answered, see [Sensor].
 */
fun ruleHits(all: List<ToolDef>, text: String): List<String> {
    fun worded(t: ToolDef) = builtIn(t) || t.group == "Email"
    val builtin = all.filter(::worded).map { it.name }.toSet()
    val tw = words(text)
    val intent = intents.filter { (n, re) -> n in builtin && re.containsMatchIn(text) }.map { it.first }
    val remote = all.filterNot(::worded).map { t -> t to remoteScore(t, text, tw) }.filter { it.second > 0 }
        .sortedWith(compareByDescending<Pair<ToolDef, Int>> { it.second }.thenBy { it.first.name }).map { it.first.name }
    return intent + remote
}

/** Tools that come with the app, as opposed to those of a connected account or server. */
fun builtIn(t: ToolDef) = t.group in builtInGroups

/** A connected service is a server or Nowledge Mem, not the app's own tools or mail. */
fun connectedService(t: ToolDef) = !builtIn(t) && t.group != app.caboose.mail.MailTools.GROUP

/** A connected service with one or two tools, such as Nowledge Mem, is a small service. */
fun smallService(all: List<ToolDef>, t: ToolDef) = connectedService(t) && all.count { it.group == t.group } in 1..2

/** Costs of small services summed to keep their share of the base bounded; one eighth of the tool room at most. */
private const val SMALL_SHARE = 8

/** The tools of small connected services that join the base, smallest service first, while their total cost stays within the share. */
fun smallServiceTools(all: List<ToolDef>, b: Budget): Set<String> {
    val cap = b.toolTokens / SMALL_SHARE
    val chosen = HashSet<String>()
    var used = 0
    val services = all.filter { smallService(all, it) }.groupBy { it.group }.entries.mapIndexed { i, e -> Triple(e.value, toolCost(e.value, b.tier), i) }
    for ((group, cost, _) in services.sortedWith(compareBy({ it.second }, { it.third }))) {
        if (used + cost <= cap) { chosen += group.map { it.name }; used += cost }
    }
    return chosen
}

/** What every chat with this budget starts with: all built-in tools and small connected services where the window is large enough, a small fixed set elsewhere. */
fun baseTools(all: List<ToolDef>, b: Budget): List<ToolDef> = when {
    b.emptyBase -> emptyList()
    b.allBuiltIn && b.ctx >= 128_000 -> smallServiceTools(all, b).let { small -> all.filter { builtIn(it) || it.name in small } }
    b.allBuiltIn -> all.filter(::builtIn)
    else -> core.getValue(b.tier).mapNotNull { n -> all.firstOrNull { it.name == n } }
}

/**
 * Which tools this chat carries. Pure in (the tool list, the budget, [extra]).
 * [extra] is what the chat has been given beyond the base set, in the order it arrived (see [Sensor] and [ToolKit]). It only
 * grows, and each tool is taken or left by what came before it, so a later one can only add and never pushes out one already
 * carried. The result is in registry order, so the tool block, at the head of the prompt, does not change between turns.
 * [kept] tools were already carried or given and keep their place without the reserve. From 128k on the reserve is
 * bounded to the margin on the block, so one odd request cannot shut out every tool for a week; below that it is as main.
 * A tool that gave way stands in [extra] too, see [GaveWay], and is no part of the base of this chat any more.
 */
fun planTools(all: List<ToolDef>, b: Budget, extra: Collection<String> = emptySet(), reserve: Int = ToolRoom.margin(all, b), kept: Set<String> = emptySet(), shape: ToolShape = ToolShape.of(all, b)): List<ToolDef> {
    val now = if (b.ctx < 128_000) shape.without(GaveWay.of(extra), all, b) else shape
    val keep = now.tools.map { it.name }.toMutableSet()
    // Where every built-in tool is in the base, the count is of what comes on top, so the built-ins cannot use it up. The tokens still bound the block.
    val cap = if (b.allBuiltIn) shape.tools.size + b.maxTools else b.maxTools
    val limited = if (b.ctx >= 128_000) minOf(reserve.coerceAtLeast(0), ToolRoom.margin(shape.base + shape.more, b.allBuiltIn)) else reserve
    var room = b.toolTokens - now.base - now.more
    for (t in withPartners(extra).mapNotNull { n -> all.firstOrNull { it.name == n } }) {
        if (t.name in keep) continue
        if (keep.size >= cap) break
        val cost = toolCost(t, b.tier)
        if (cost + (if (t.name in kept) 0 else limited) <= room) { keep += t.name; room -= cost }
    }
    return all.filter { it.name in keep }
}


/**
 * Tools that are of no use alone: a page that was opened has to be read and clicked, a mail that was found has to be read. The folders come
 * with a mail search, since their tool is to be asked before one.
 */
private val partners = mapOf("email_search" to listOf("email_read", app.caboose.folders.FolderTool.NAME)) + app.caboose.browser.BrowserTools.names.associateWith { app.caboose.browser.BrowserTools.names.toList() }
fun withPartners(names: Collection<String>): Set<String> = names.flatMapTo(LinkedHashSet()) { n -> listOf(n) + partners[n].orEmpty() }

/** Where the user lives and what is remembered about them else decide the language of a short message such as a row of numbers. Only words right behind the message keep a model from that, see docs/architecture/context-engine.md. */
private const val TONGUE = "Write the reply, cards and documents in the language of the user's words above, not in the one of their home, memories or files, unless they ask for another."

private val offsetWords = DateTimeFormatter.ofPattern("OOOO", Locale.ENGLISH)
private val shiftDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/**
 * The phone's clock as the model reads it: how far it is from others, and when that changes within a year, so that a time months ahead is
 * right. Never the name of the zone: it has a city in it, and models took that for where the person is.
 * [shift]: a small voice model took the day of the change for the day of a trip, so it gets the offset alone.
 */
internal fun clockWords(now: ZonedDateTime, shift: Boolean = true): String {
    if (now.zone.normalized() is ZoneOffset) return now.zone.id
    val next = if (!shift) null else now.zone.rules.nextTransition(now.toInstant())?.takeIf { it.instant < now.plusYears(1).toInstant() && it.offsetBefore != it.offsetAfter }
    return now.format(offsetWords) + next?.instant?.atZone(now.zone)?.let { ", from ${it.format(shiftDay)} ${it.format(offsetWords)}" }.orEmpty()
}

/** The volatile suffix for one user message: the time, the phone's country and language, what About me has for it, and which language to write in. Every message has the time: "the next train" needs it in any language. The next days are there because models get the weekday of a date wrong, or want to run code to find it. */
fun buildTail(userText: String, system: String, memories: List<String>, now: ZonedDateTime, /** See [clockWords]. */ shift: Boolean = true, ranked: Boolean = false, skillHint: String = "", spoken: Boolean = false, guide: String = "", phone: SearchWhere? = null, /** The town the phone is in, see [app.caboose.place.TownNow]. */ here: String = "", /** A scheduled run sent the message. */ run: Boolean = false, /** At most so many of [memories]. */ most: Int = 3, /** What no longer counts, see [AboutMe.gone]. */ note: String = ""): String {
    val parts = mutableListOf<String>()
    if (guide.isEmpty()) {
        parts += "Now: " + now.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.ENGLISH)) + " " + clockWords(now, shift) +
            ". Next days: tomorrow " + (1L..6L).joinToString(", ") { (if (it == 2L) "the day after tomorrow " else "") + now.plusDays(it).let { d -> d.format(DateTimeFormatter.ofPattern(if (d.year == now.year) "EEE d MMM" else "EEE d MMM yyyy", Locale.ENGLISH)) } } + "."
    }
    // Without it a postcode reads as a US ZIP and a doctor is looked for in another country's health service.
    phone?.let { SearchWhere.line(it) }?.takeIf { it.isNotEmpty() }?.let { parts += it }
    if (here.isNotEmpty()) parts += here
    val tw = words(userText)
    if (tw.isNotEmpty() || ranked) {
        // [ranked]: they were already matched to this message and to what the chat was told. What counts again is told again, also when [system] names it.
        val hits = memories.filter { ranked || it !in system && words(it).any { w -> w in tw } }.take(most)
        if (hits.isNotEmpty()) parts += "Also known: " + hits.joinToString("; ") { it.take(160).trimEnd('.') } + "."
    }
    if (note.isNotEmpty()) parts += note
    // A photo alone has no words to go by.
    val hasTongue = userText.any { it.isLetter() }
    if (hasTongue && guide.isEmpty()) parts += TONGUE
    val bg = if (parts.isEmpty()) "" else "\n\n[Background, do not mention unless asked. ${parts.joinToString(" ")}]"
    val withGuide = if (guide.isEmpty()) bg else bg + "\n\n" + guide + if (hasTongue) "\n\n" + TONGUE else ""
    val body = withGuide + (if (spoken) "\n\n" + LiveText.TAIL else "") + (if (run) "\n\n" + RunCheck.LINE else "")
    return if (skillHint.isEmpty()) body else "$body\n\n$skillHint"
}

/** Appends [tail] to the first text part (or the plain string) of a user message; everything else is untouched. */
fun withTail(msg: JsonObject, tail: String): JsonObject {
    if (tail.isEmpty()) return msg
    return buildJsonObject {
        msg.forEach { (k, v) ->
            if (k != "content") put(k, v)
            else when (v) {
                is JsonPrimitive -> put("content", v.content + tail)
                is JsonArray -> {
                    var done = false
                    put("content", JsonArray(v.map { p ->
                        val o = p.jsonObject
                        if (!done && o["type"]?.jsonPrimitive?.contentOrNull == "text") { done = true; buildJsonObject { put("type", "text"); put("text", o["text"]!!.jsonPrimitive.content + tail) } } else p
                    }))
                }
                else -> put(k, v)
            }
        }
    }
}

/** Head and tail are kept with a fixed marker, so a capped result is the same bytes every time it is replayed. */
internal const val CUT_OUT = " characters left out]…"
fun capResult(r: String, max: Int): String =
    if (r.length <= max) r else r.take(max * 2 / 3) + "\n…[${r.length - max}$CUT_OUT\n" + r.takeLast(max / 3)
