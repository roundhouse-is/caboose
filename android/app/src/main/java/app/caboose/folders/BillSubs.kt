package app.caboose.folders

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Subscriptions of Your bills (docs/design/bills-folder.md, slice 6): term, notice period and cancel-by from contracts, per month and per year,
 * Cancel, and the 14-day row. The server's model answers every field on a paper; code counts days, formats the line and checks a cancel link
 * against the sender's domain. When the model gives nothing, nothing is kept and no end date is guessed. The cases are under `subscriptions`
 * in bills.json, which both apps are held to. Pure.
 */
object BillSubs {
    const val KIND = "subscription"
    const val MONTH = "month"
    const val YEAR = "year"
    const val NONE = "none"

    /**
     * The fixed words appended to the reading instruction. Static, so the prompt prefix stays byte-stable. The fields are keys of one entry, which is how
     * models answer, see [BillPaper.READING]. Many write the entry of the bill and none of this kind, so what it is stands on that one.
     */
    const val READING = "Every entry of kind bill has three more keys, always all of them, on every bill and in this order, like " +
        "\"about\":\"Standard, films and series, monthly, StreamBox Ltd\",\"delicate\":\"no\",\"kind_of\":\"video\" or \"about\":\"Der Bote, Zeitung für die Gemeinde, Kirchenverlag\",\"delicate\":\"faith\",\"kind_of\":\"other\":\n" +
        "about: the whole line of the paper that says what is paid for, copied sign by sign and never shortened to its name, and then who sells it.\n" +
        "delicate: one of these eight words and never another one: faith, politics, health, care, love, sex, debts, no. Read the line in about to its end, look at who sells it and for whom it is made, and not only at its form. One word in it that touches one of these is enough. " +
        "faith: a church, a prayer, a religion or leaving one. politics: a party, a union, a campaign. health: an illness, the body, its weight, cycle or fertility, the mind, drinking, medicine, a therapy. care: looking after a person. love: dating, whom somebody loves, being gay or trans. sex: anything for adults only. debts: a loan, an instalment, help with debts. " +
        "That is so for a magazine, an app, music, a podcast, a video, a course and a membership too: an app for the cycle is health and not no, a paper of a party is politics and not no. " +
        "no: all that touches none of these, as most bills do: a music service, films, a phone, internet, power, gas, software for work or for pictures, a daily newspaper, a gym, rent, the insurance of a car or a home. That a bill has to be paid is no debt, and training in a gym is no matter of health.\n" +
        "kind_of: what the money is for, one of: music, video, phone, power, software, news, gym, rent, car insurance, home insurance, other. It is other when delicate is not no. " +
        "music is a service or a plan to hear music. video is a service or a plan for films, series or television. phone is a phone, a mobile plan, a landline or internet. power is power, gas, heating or an advance payment for them. software is a program, an app, a licence for one, or storage and other services online. " +
        "news is a newspaper or a magazine about the news. gym is a gym or a sports club. rent is the rent of a flat, a house or a garage. car insurance is the insurance of a car or a motorbike. home insurance is the insurance of a home, a household or what is in it. other is also for what is none of these ten.\n" +
        "subscription: one more entry, beside the one of kind bill, for a paper about something that is paid again and again: a subscription, a membership, a contract, rent, an insurance, power or a phone. value is what it is for. Its fields are keys of its own: " +
        "provider (the company that runs the subscription), what (up to 4 words for what it is for, like streaming), billing (month or year, how often it is charged), about, delicate and kind_of as above, " +
        "terms (the whole sentences of the paper that say when the contract began, how long it runs, how it renews or how it can be ended, copied sign by sign; the time that a bill is for is none of that), and only together with terms: " +
        "start (the day the contract or plan began, YYYY-MM-DD), " +
        "term (how long it runs before it can be ended, as a number and day, week, month or year, like 12 months, or none when it can be ended any time), " +
        "notice (how far before the end it has to be cancelled, as a number and day, week, month or year, like 1 month), " +
        "renewal (how long it renews for, as a number and day, week, month or year, like 12 months, or none), " +
        "cancel_by (a last day to cancel that the paper prints, YYYY-MM-DD), and cancel_url (a web address on the paper where this subscription can be cancelled, copied sign by sign). " +
        "Leave out terms, start, term, notice, renewal, cancel_by and cancel_url when the paper does not say them, as most bills do not. Do not work out any day; copy what is printed. Never guess them."

    /** The fields that the reading may give, as keys of an entry or as the label of one of its own. */
    private val FIELDS = listOf("provider", "what", "billing", "delicate", "kind_of", "start", "term", "notice", "renewal", "cancel_by", "cancel_url")
    /** What is said of the whole paper, in words that need not stand on it. */
    private val OF_ALL = setOf("what", "billing", "delicate", "kind_of")

    /** The number in [mails] of the paper that the subscription entry [o] is about, which the model gave for the one with the number [n]: the mail or the paper of it that has its sentence. */
    fun home(o: JsonObject, n: Int, mails: List<FolderMail>): Int {
        val m = mails[n]; val papers = if (m.isPaper) emptyList() else mails.indices.filter { mails[it].part == m.id }; if (papers.isEmpty()) return n
        val quote = o.text("quote"); val said = quote.ifEmpty { o.text("provider") }
        return if (said.isEmpty() || FolderCheck.find(m.text, said) != null) n else papers.firstOrNull { FolderCheck.find(mails[it].text, said) != null } ?: n
    }

    /**
     * The fields that stand as keys on the entry [o] of a subscription or a bill, each as an entry of its own for the same checks as any other, with
     * the line of [text] it stands in. A field that has to be printed and stands nowhere is left out: models give a term or a link to cancel that no paper has.
     */
    fun entries(o: JsonObject, text: String, sent: LocalDate): List<JsonObject> {
        val mail = o["mail"] ?: return emptyList(); val quote = o.text("quote").takeIf { it.isNotEmpty() && FolderCheck.find(text, it) != null }
        if (o.text("kind").lowercase() == KIND && o.text("label").lowercase() in FIELDS) return emptyList()
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }; val terms = o.text("terms").takeIf { said(text, it) }
        return FIELDS.mapNotNull { k ->
            val v = o.text(k).ifEmpty { return@mapNotNull null }
            val from = when (k) {
                in OF_ALL -> quote ?: lines.firstOrNull()
                "provider", "cancel_url" -> lines.firstOrNull { it.contains(v, true) }
                // The time that a bill is for has two days, and neither is a day of the contract.
                "start", "cancel_by" -> terms?.takeIf { FolderCheck.day(v, it, sent, paper = text) && !RANGE.containsMatchIn(it) }
                else -> terms?.takeIf { t -> if (v.equals(NONE, true)) ENDING.containsMatchIn(t) else period(v)?.let { p -> (p != MONTHLY || k == "notice" || ENDING.containsMatchIn(t)) && TIME.findAll(t).any { period("${it.groupValues[1]} ${it.groupValues[2]}") == p } } == true }
            } ?: return@mapNotNull null
            JsonObject(mapOf("mail" to mail, "kind" to JsonPrimitive(KIND), "label" to JsonPrimitive(k), "value" to JsonPrimitive(v), "quote" to JsonPrimitive(from.take(600))))
        }
    }
    /** One month is what most plans are paid for, so it is a term only where the paper speaks of ending it. */
    private val MONTHLY = Period(1, "month")
    private val TIME = Regex("(\\d+)[ -]?(\\p{L}+)")
    private val RANGE = Regex("\\d\\s*(-|\u2013|to|until|bis|au|al)\\s*\\d", RegexOption.IGNORE_CASE)
    /** That it can be ended any time is kept only from a sentence about ending it: models say so of every bill that is paid by the month. */
    private val ENDING = Regex("cancel|terminat|any ?time|kündig|kuendig|kündbar|jederzeit|résili|disdet|opzeg", RegexOption.IGNORE_CASE)

    /** True when [quote] is a sentence of [text] and not a part of one: "1 Monat" behind the name of a plan is the time that was paid and no contract. */
    private fun said(text: String, quote: String): Boolean {
        if (quote.isEmpty()) return false; val at = FolderCheck.find(text, quote)?.first ?: return false
        return text.take(at).trimEnd(' ', '\t').let { it.isEmpty() || it.last() in "\n.!?;:" }
    }
    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    /**
     * The kinds of things a price of which says nothing delicate about the person, so that About me may count it. The model that reads the paper names the
     * kind. Everything else is [OTHER], and so is a kind that is not here: a new one is counted only when somebody adds it.
     */
    val harmless = setOf("music", "video", "phone", "internet", "power", "software", "domain", "cloud", "news", "gym", "rent", "car insurance", "home insurance")
    const val OTHER = "other"

    /** One printed field with its sentence on the paper. */
    @Serializable data class Clause(val value: String = "", val quote: String = "")

    /** What the model said of one paper, kept on the bill's step as JSON. Blank where it said nothing. */
    @Serializable data class Data(
        val provider: String = "", val what: String = "", val billing: String = "", val start: Clause = Clause(),
        val term: Clause = Clause(), val notice: Clause = Clause(), val renewal: Clause = Clause(),
        val cancelBy: Clause = Clause(), val cancelUrl: Clause = Clause(),
        /** One of [harmless], or [OTHER]. Blank on a paper that was read before there was a kind. */
        val kind: String = "",
        /** True when the model flagged this bill as delicate (faith, politics, health, care, love, sex, debts). Never leaves the phone. */
        val delicate: Boolean = false,
    ) {
        /** The fields of [other] take the place of blank ones, so a contract added later fills what was missing. */
        fun merged(other: Data) = Data(
            provider = other.provider.ifEmpty { provider }, what = other.what.ifEmpty { what }, billing = other.billing.ifEmpty { billing },
            start = other.start.takeUnless { it.value.isEmpty() } ?: start, term = other.term.takeUnless { it.value.isEmpty() } ?: term,
            notice = other.notice.takeUnless { it.value.isEmpty() } ?: notice, renewal = other.renewal.takeUnless { it.value.isEmpty() } ?: renewal,
            cancelBy = other.cancelBy.takeUnless { it.value.isEmpty() } ?: cancelBy, cancelUrl = other.cancelUrl.takeUnless { it.value.isEmpty() } ?: cancelUrl,
            kind = other.kind.ifEmpty { kind },
            delicate = other.delicate || delicate,
        )
    }

    private data class Period(val n: Int, val unit: String)

    private fun period(value: String): Period? {
        val parts = value.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size != 2) return null
        val n = parts[0].toIntOrNull() ?: return null
        if (n < 0) return null
        val unit = when (parts[1]) {
            "day", "days", "tag", "tage", "tagen", "jour", "jours" -> "day"
            "week", "weeks", "woche", "wochen", "semaine", "semaines" -> "week"
            "month", "months", "monat", "monate", "monaten", "mois", "mes", "meses", "mese", "mesi" -> "month"
            "year", "years", "jahr", "jahre", "jahren", "an", "ans", "año", "años", "anno", "anni" -> "year"
            else -> return null
        }
        return Period(n, unit)
    }

    private fun months(p: Period?): Int = when (p?.unit) {
        "month" -> p.n
        "year" -> p.n * 12
        else -> 0
    }

    private fun addDay(d: LocalDate, p: Period) = when (p.unit) {
        "day" -> d.plusDays(p.n.toLong())
        "week" -> d.plusWeeks(p.n.toLong())
        "month" -> d.plusMonths(p.n.toLong())
        else -> d.plusYears(p.n.toLong())
    }

    private fun subDay(d: LocalDate, p: Period) = when (p.unit) {
        "day" -> d.minusDays(p.n.toLong())
        "week" -> d.minusWeeks(p.n.toLong())
        "month" -> d.minusMonths(p.n.toLong())
        else -> d.minusYears(p.n.toLong())
    }

    /** A link to cancel or to pay is used only when it is on the domain of the sender of its paper. */
    internal fun url(value: String, sender: String): String {
        val raw = value.trim()
        if (!raw.startsWith("http://") && !raw.startsWith("https://")) return ""
        val host = runCatching { URI(raw).host }.getOrNull()?.lowercase().orEmpty()
        val domain = sender.trim().substringAfter('@', "").lowercase()
        if (host.isEmpty() || domain.isEmpty()) return ""
        return if (host == domain || host.endsWith(".$domain")) raw else ""
    }

    /** The entries of kind [KIND] of [paper] that the checks of the reading kept. [sender] is the sender of its mail, to check a cancel link. */
    fun read(entries: List<FolderEntry>, paper: Long, sender: String = ""): Data {
        val mine = entries.filter { it.kind == KIND && it.sourceId == paper && it.doubt.isEmpty() && !it.gone && it.value.isNotBlank() }
        fun clause(label: String) = mine.firstOrNull { it.label == label }?.let { Clause(it.value.trim(), it.quote.trim()) } ?: Clause()
        /** [c] with its time in the words that the page shows, whatever language the model took them in. */
        fun time(c: Clause, none: Boolean) = if (none && c.value.equals(NONE, true)) c.copy(value = NONE) else period(c.value)?.let { c.copy(value = "${it.n} ${it.unit}${if (it.n == 1) "" else "s"}") } ?: Clause()
        fun day(c: Clause) = if (FolderCheck.date(c.value) != null) c else Clause()
        val billing = clause("billing").value.lowercase().let { if (it.startsWith(MONTH) || it.startsWith("monat")) MONTH else if (it.startsWith(YEAR) || it.startsWith("jahr") || it.startsWith("jähr")) YEAR else "" }
        val cancel = clause("cancel_url").let { c -> val ok = url(c.value, sender); if (ok.isEmpty()) Clause() else Clause(ok, c.quote) }
        fun all(label: String) = mine.filter { it.label == label }.map { it.value.trim().lowercase().replace('_', ' ') }
        return Data(clause("provider").value, clause("what").value, billing, day(clause("start")), time(clause("term"), true), time(clause("notice"), false), time(clause("renewal"), true),
            day(clause("cancel_by")), cancel, kind(all("kind_of"), all("delicate")), all("delicate").any { it in DELICATE })
    }

    /**
     * What a paper is, from all that the model [said] of it and whether it is [delicate]. Both have to say that it is harmless. Blank
     * when one of them is missing or is a word that was not asked for: nothing is known then.
     */
    private fun kind(said: List<String>, delicate: List<String>): String = when {
        said.any { it !in harmless } || delicate.any { it in DELICATE } -> OTHER
        said.isEmpty() || delicate.isEmpty() || delicate.any { it !in NO } -> ""
        else -> said.first()
    }
    private val DELICATE = setOf("faith", "politics", "health", "care", "love", "sex", "debts")
    private val NO = setOf("no", "none", "false")

    /** One subscription of Your bills, drawn from its case. */
    data class Sub(
        val id: Long, val name: String, val what: String, val money: String, val next: String, val end: String,
        val cancelBy: LocalDate?, val yearly: Boolean, val cancelUrl: String, val sub: Data, val case: BillCase,
        /** On the subscription card: how to cancel (notice, cancel link) when read, else "Not in the papers yet". */
        val howToEnd: String = "Not in the papers yet",
        /** On the subscription card: when the term ends (and cancel-by day when earlier), or empty when not known. */
        val ends: String = "",
    ) {
        val displayName get() = if (what.isEmpty()) name else "$name, $what"
    }

    /** A cancel row of Your turn, from the day 14 days before its cancel-by day until the day itself. */
    data class CancelRow(val id: String, val title: String, val dueDay: LocalDate, val cancelBy: LocalDate)

    /** What a subscription shows and how it ends. Days are counted in code, never by the model. */
    fun sub(c: BillCase, today: LocalDate): Sub {
        val i = c.info; val d = i.sub
        val cents = BillTotals.cents(i.amount)
        val perMonth = when { cents == null -> null; d.billing == MONTH -> cents; d.billing == YEAR -> (cents + 6) / 12; else -> null }
        val perYear = when { cents == null -> null; d.billing == MONTH -> cents * 12; d.billing == YEAR -> cents; else -> null }
        val money = when {
            perMonth == null || perYear == null -> BillTotals.shown(i.amount, i.currency)
            else -> "${BillTotals.text(BillTotals.Money(i.currency, perMonth))} a month, ${BillTotals.text(BillTotals.Money(i.currency, perYear))} a year"
        }
        val due = i.due.ifEmpty { null }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val next = due?.let { shortDay(it, today) }.orEmpty()
        val termNone = d.term.value.equals(NONE, true)
        val printed = FolderCheck.date(d.cancelBy.value)
        val start = FolderCheck.date(d.start.value)
        val termPeriod = period(d.term.value)
        val noticePeriod = period(d.notice.value)
        val notice = noticePeriod ?: Period(0, "day")
        val termEnd = if (start != null && termPeriod != null) addDay(start, termPeriod).minusDays(1) else null
        val computed = if (printed == null && termEnd != null) subDay(termEnd, notice) else null
        val cancelBy = printed ?: computed
        val end = when {
            cancelBy != null -> "Cancel by ${longDay(cancelBy, today)}"
            termNone && d.billing == MONTH -> "Cancel any time, ends at month end"
            termNone && d.billing == YEAR -> "Cancel any time, ends at year end"
            termNone -> "Cancel any time"
            else -> "End date not known"
        }
        val cancelHost = d.cancelUrl.value.takeIf { it.isNotEmpty() }?.let { runCatching { URI(it).host }.getOrNull()?.lowercase().orEmpty() }.orEmpty()
        val howParts = buildList {
            when {
                termNone && noticePeriod != null && noticePeriod.n > 0 -> add("Cancel any time, ${d.notice.value.trim()} notice")
                termNone -> add("Cancel any time")
                noticePeriod != null && noticePeriod.n == 0 -> add("No notice period")
                noticePeriod != null -> add("${d.notice.value.trim()} notice")
            }
            if (cancelHost.isNotEmpty()) add("online at $cancelHost")
        }
        val howToEnd = if (howParts.isEmpty()) "Not in the papers yet" else howParts.joinToString(", ").replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ENGLISH) else it.toString() }
        val ends = when {
            termEnd != null && cancelBy != null && cancelBy != termEnd -> "${longDay(termEnd, today)}, cancel by ${longDay(cancelBy, today)}"
            termEnd != null -> longDay(termEnd, today)
            cancelBy != null -> "Cancel by ${longDay(cancelBy, today)}"
            termNone && d.billing == MONTH -> "At month end"
            termNone && d.billing == YEAR -> "At year end"
            else -> ""
        }
        val yearly = months(termPeriod) >= 12 || months(period(d.renewal.value)) >= 12 || d.billing == YEAR
        return Sub(c.id, c.name, d.what, money, next, end, cancelBy, yearly, d.cancelUrl.value, d, c, howToEnd, ends)
    }

    /** The subscriptions of a folder, soonest next charge first, with those without a day after them. */
    fun of(cases: List<BillCase>, today: LocalDate): List<Sub> =
        cases.filter { it.section == BillSections.SUBSCRIPTIONS }.map { sub(it, today) }
            .sortedWith(compareBy({ it.case.due == null }, { it.case.due }, { it.id }))

    /** The line at the top of the section, per currency, per month and per year: "41.99 EUR a month, 503.88 EUR a year". Null when none has a period. */
    fun total(subs: List<Sub>): String? {
        val known = subs.filter { it.case.section == BillSections.SUBSCRIPTIONS && it.money.isNotEmpty() && it.case.info.sub.billing.isNotEmpty() && !it.case.info.check }
        val by = known.groupBy { it.case.info.currency }.toSortedMap()
        val lines = by.mapNotNull { (currency, list) ->
            val cents = list.sumOf { it.case.info.let { i -> BillTotals.cents(i.amount) ?: 0L } }
            val month = when (list.first().case.info.sub.billing) { MONTH -> cents; YEAR -> (cents + 6) / 12; else -> return@mapNotNull null }
            val year = when (list.first().case.info.sub.billing) { MONTH -> cents * 12; YEAR -> cents; else -> return@mapNotNull null }
            "${BillTotals.text(BillTotals.Money(currency, month))} a month, ${BillTotals.text(BillTotals.Money(currency, year))} a year"
        }
        return lines.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    /** The cancel row of a yearly contract from 14 days before its cancel-by day until the day itself, unless kept for that term. */
    fun cancelRow(s: Sub, today: LocalDate, kept: Set<String> = emptySet()): CancelRow? {
        val by = s.cancelBy ?: return null
        if (!s.yearly || today < by.minusDays(14) || today > by) return null
        val id = "cancel:${s.id}:$by"
        if (id in kept) return null
        return CancelRow(id, "Cancel ${s.name} by ${shortDay(by, today)}, if you want to", by.minusDays(14), by)
    }

    /** The line with Undo once the person keeps the subscription of a [cancelRow] with this [title]: "Cloud Vault: kept". */
    fun kept(title: String): String = BillsPage.did(title.removePrefix("Cancel ").substringBeforeLast(" by "), "Kept")

    /** The cancellation mail written from the contract: subject and body. Sent only through email.send and its ask. */
    fun cancelDraft(s: Sub): Pair<String, String> =
        "Cancel ${s.name}" to "Hello,\n\nI would like to cancel my subscription, ${s.name}.\n\nPlease confirm the cancellation and tell me when it ends.\n\nThank you."

    private fun shortDay(d: LocalDate, today: LocalDate) = FolderBill.day(d, today)
    private fun longDay(d: LocalDate, today: LocalDate) = d.format(LONG_YEAR)
    private val LONG_YEAR = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
}
