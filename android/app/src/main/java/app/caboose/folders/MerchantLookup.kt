package app.caboose.folders

import android.content.Context
import app.caboose.agent.Builtins
import app.caboose.agent.SearchWhere
import app.caboose.agent.Searching
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.shop.ShopDesk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 3-step merchant category resolver for Your bills (Approved Decision 4):
 * 1. Local first: owner override, delicate gate, bill reading, earlier bills, earlier orders,
 *    past mails, About me / memories, saved People.
 * 2. Automatic web lookup (ON by default, tap-only opt-out): sends ONLY the sanitized bare
 *    merchant name and ISO country code over the existing [Searching] chain. Never sends amounts,
 *    IBANs, invoice numbers, addresses, mail text, or customer names. Delicate/medical bills
 *    never leave the phone, even when manually requested.
 * 3. Fallback: if unsure (< 0.6 local, < 0.7 web), offline, or refused, stays Uncategorised
 *    with a manual Look up retry.
 */
object MerchantLookup {
    const val MIN_LOCAL = 0.6
    const val MIN_WEB = 0.7

    data class LocalEvidence(
        val earlierBills: List<BillCase> = emptyList(),
        val orderTexts: List<String> = emptyList(),
        val mailTexts: List<String> = emptyList(),
        val memories: List<String> = emptyList(),
        val peopleTexts: List<String> = emptyList(),
    )

    data class JudgeResult(val category: String, val confidence: Double)

    sealed interface Outcome {
        data class Found(val key: String, val source: String, val confidence: Double, val usedWeb: Boolean) : Outcome
        data object DelicateBlocked : Outcome
        data object Unsure : Outcome
        data object OfflineOrRefused : Outcome
    }

    private val EMAIL = Regex("""\S+@\S+""")
    private val URL = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val IBAN = Regex("""\b[A-Z]{2}\d{2}(?:\s?[A-Z0-9]){10,30}\b""", RegexOption.IGNORE_CASE)
    private val MONEY = Regex("""\b\d[\d.,]*[.,]\d{2}\b""")
    private val LONG_DIGITS = Regex("""\d{4,}""")
    private val INVOICE_TAG = Regex("""(?i)\b(?:inv|invoice|rechnungs?(?:nr)?|ref|order|txn|id)[#:\s-]*[A-Z0-9/-]*\d[A-Z0-9/-]*\b""")
    private val CUR_TOKENS = Regex("""(?i)\b(?:EUR|USD|GBP|CHF|INR|Rs\.?)\b|[€$£₹]""")
    private val NON_NAME = Regex("""[^\p{L}\p{N}&.' -]+""")

    private val KEYWORD_CATEGORIES: List<Pair<String, Regex>> = listOf(
        BillCategories.PHONE_INTERNET to Regex("""(?i)\b(telecom|mobile\s+plan|mobilfunk|internet|broadband|fiber|dsl|landline|sim\s+card|phone\s+plan)\b"""),
        BillCategories.POWER_RENT to Regex("""(?i)\b(electricity|power|gas|strom|heating|fernwärme|water\s+utility|stadtwerk|rent|miete|hausverw|landlord|housing)\b"""),
        BillCategories.SOFTWARE_CLOUD to Regex("""(?i)\b(software|saas|cloud|hosting|domain|domains|dns|server|vps|api|llm|ai\s+plan|developer\s+tool|code\s+editor|app\s+subscription)\b"""),
        BillCategories.MEDIA to Regex("""(?i)\b(streaming|music|video|movies|series|podcast|newspaper|magazine|news\s+subscription|presse)\b"""),
        BillCategories.INSURANCE to Regex("""(?i)\b(insurance|versicherung|car\s+insurance|home\s+insurance|haftpflicht|kfz|hausrat)\b"""),
        BillCategories.GYM_CLUBS to Regex("""(?i)\b(gym|fitness|studio|sports?\s+club|verein|mitgliedschaft|athletics)\b"""),
    )

    /**
     * Strips anything that is not a bare merchant name before any web query can leave the phone.
     * Removes emails, URLs, IBANs, invoice/reference IDs, currency tokens, decimal amounts,
     * and digit runs of 4 or more digits.
     */
    fun webQuery(merchantName: String): String {
        val cleaned = merchantName
            .replace(EMAIL, " ")
            .replace(URL, " ")
            .replace(IBAN, " ")
            .replace(INVOICE_TAG, " ")
            .replace(MONEY, " ")
            .replace(CUR_TOKENS, " ")
            .replace(LONG_DIGITS, " ")
            .replace(NON_NAME, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(80)
        return cleaned
    }

    /** True only when [query] is safe to transmit: non-blank and free of PII/financial tokens. */
    fun isSafeWebQuery(query: String): Boolean {
        if (query.isBlank() || '@' in query) return false
        if (IBAN.containsMatchIn(query) || MONEY.containsMatchIn(query) || LONG_DIGITS.containsMatchIn(query)) return false
        if (CUR_TOKENS.containsMatchIn(query) || URL.containsMatchIn(query)) return false
        return query.any(Char::isLetter)
    }

    /** Deterministic keyword hint over snippets or local text. Never assigns delicate/medical categories. */
    fun classifyText(snippets: List<String>): JudgeResult? {
        val joined = snippets.joinToString("\n")
        if (joined.isBlank()) return null
        val scores = KEYWORD_CATEGORIES.map { (key, rx) -> key to rx.findAll(joined).count() }.filter { it.second > 0 }
        if (scores.isEmpty()) return null
        val best = scores.maxByOrNull { it.second } ?: return null
        val total = scores.sumOf { it.second }.toDouble()
        val share = best.second / total
        if (scores.size > 1 && share < 0.7) return null
        return JudgeResult(best.first, if (best.second >= 2) 0.85 else 0.72)
    }

    /**
     * Runs the full 3-step ladder for [target].
     * Local sources always run first; web lookup runs only when still unknown, not delicate,
     * and allowed by [autoLookupEnabled] or [userTapped].
     */
    suspend fun resolve(
        target: BillCase,
        overrides: Map<String, String>,
        cache: Map<String, BillCategories.CachedCategory>,
        local: LocalEvidence,
        autoLookupEnabled: Boolean,
        userTapped: Boolean = false,
        countryCode: String = SearchWhere.phone().country,
        search: suspend (query: String, where: SearchWhere) -> List<Builtins.Hit>,
        judgeLocal: suspend (merchant: String, texts: List<String>) -> JudgeResult? = { _, t -> classifyText(t) },
        judgeWeb: suspend (merchant: String, snippets: List<String>) -> JudgeResult? = { _, s -> classifyText(s) },
    ): Outcome {
        val mk = BillSections.merchantKey(target.read)
        if (mk.isEmpty()) return Outcome.Unsure
        // Step 0: owner override and hard delicate/medical gate.
        overrides[mk]?.takeIf { it in BillCategories.shelves.map { s -> s.key } }?.let {
            return Outcome.Found(it, BillCategories.SRC_YOU, 1.0, usedWeb = false)
        }
        if (BillCategories.isDelicate(target)) return Outcome.DelicateBlocked
        BillCategories.fromSubKind(target.info.sub.kind)?.let {
            return Outcome.Found(it, BillCategories.SRC_BILL, 0.9, usedWeb = false)
        }
        // Return cached result when not manually retrying.
        if (!userTapped) {
            cache[mk]?.takeIf { it.category in BillCategories.assignableKeys }?.let { hit ->
                val min = if (hit.source == BillCategories.SRC_WEB) MIN_WEB else MIN_LOCAL
                return if (hit.confidence >= min) Outcome.Found(hit.category, hit.source, hit.confidence, usedWeb = hit.source == BillCategories.SRC_WEB)
                else Outcome.Unsure
            }
        }

        // Step 1: local-first thorough check (stops at first source with confidence >= 0.6).
        local.earlierBills
            .filter { it.id != target.id && BillSections.merchantKey(it.read) == mk }
            .firstNotNullOfOrNull { BillCategories.fromSubKind(it.info.sub.kind) }
            ?.let { return Outcome.Found(it, BillCategories.SRC_BILLS, 0.85, usedWeb = false) }

        val needle = target.read.trim().takeIf { it.length >= 3 }.orEmpty()
        suspend fun checkLocal(texts: List<String>, source: String): Outcome.Found? {
            if (needle.isEmpty()) return null
            val hits = texts.filter { it.contains(needle, ignoreCase = true) || BillSections.merchantKey(it).contains(mk) }
            if (hits.isEmpty()) return null
            val j = judgeLocal(needle, hits) ?: return null
            return if (j.category in BillCategories.assignableKeys && j.confidence >= MIN_LOCAL) {
                Outcome.Found(j.category, source, j.confidence, usedWeb = false)
            } else null
        }

        checkLocal(local.orderTexts, BillCategories.SRC_ORDERS)?.let { return it }
        checkLocal(local.mailTexts, BillCategories.SRC_MAIL)?.let { return it }
        checkLocal(local.memories, BillCategories.SRC_ABOUT_ME)?.let { return it }
        checkLocal(local.peopleTexts, BillCategories.SRC_PEOPLE)?.let { return it }

        // Step 2: automatic web lookup with ONLY bare merchant name + country code.
        if (!autoLookupEnabled && !userTapped) return Outcome.Unsure
        val query = webQuery(target.read.ifEmpty { target.name })
        if (!isSafeWebQuery(query)) return Outcome.Unsure
        val where = SearchWhere(country = SearchWhere.code(countryCode), language = "en")
        val hits = try {
            search(query, where)
        } catch (_: Exception) {
            return Outcome.OfflineOrRefused
        }
        if (hits.isEmpty()) return Outcome.Unsure
        val snippets = hits.take(5).map { listOf(it.title, it.snippet).filter { s -> s.isNotBlank() }.joinToString(": ") }
        val judged = judgeWeb(query, snippets) ?: return Outcome.Unsure
        return if (judged.category in BillCategories.assignableKeys && judged.confidence >= MIN_WEB) {
            Outcome.Found(judged.category, BillCategories.SRC_WEB, judged.confidence, usedWeb = true)
        } else Outcome.Unsure
    }

    /** Convenience runner that gathers local evidence from Room, calls [Searching], and caches the outcome in [FolderTold]. */
    suspend fun runForBill(
        ctx: Context,
        folderId: Long,
        target: BillCase,
        allCases: List<BillCase>,
        userTapped: Boolean = false,
    ): Outcome = withContext(Dispatchers.IO) {
        val db = AppDb.get(ctx)
        val fDao = db.folders()
        val f = fDao.one(folderId) ?: return@withContext Outcome.Unsure
        val told = FolderTold.of(f)
        val settings = Prefs.get(ctx).value
        val mailTexts = fDao.mailsOnce(folderId).filter { !it.own }.map { "${it.senderName} ${it.subject}" }
        val orderTexts = runCatching {
            val shopDao = ShopDesk.dao(ctx)
            val shop = shopDao.shoppingOnce() ?: return@runCatching emptyList()
            shopDao.ordersOnce(shop.id).flatMap { o ->
                fDao.entriesOnce(o.folderId).filter { it.kind == "item" }.map { it.words }
            }
        }.getOrDefault(emptyList())
        val memories = runCatching { db.dao().memoriesOnce().map { it.text } }.getOrDefault(emptyList())
        val peopleTexts = runCatching {
            fDao.allOnce().filter { it.kind == Folder.PEOPLE }.flatMap { pf ->
                fDao.entriesOnce(pf.id).map { "${it.words} ${it.value}" }
            }
        }.getOrDefault(emptyList())
        val searching = Searching(settings)
        val outcome = resolve(
            target = target,
            overrides = told.categoryOverrides,
            cache = told.merchantCategories,
            local = LocalEvidence(
                earlierBills = allCases,
                orderTexts = orderTexts,
                mailTexts = mailTexts,
                memories = memories,
                peopleTexts = peopleTexts,
            ),
            autoLookupEnabled = settings.resolveMerchantsAuto,
            userTapped = userTapped,
            countryCode = SearchWhere.phone(settings.language).country,
            search = { q, w -> searching.hits(q, w) },
        )
        val mk = BillSections.merchantKey(target.read)
        if (mk.isNotEmpty() && outcome !is Outcome.DelicateBlocked && outcome !is Outcome.OfflineOrRefused) {
            val cached = when (outcome) {
                is Outcome.Found -> if (outcome.source != BillCategories.SRC_YOU && outcome.source != BillCategories.SRC_BILL) {
                    BillCategories.CachedCategory(outcome.key, outcome.source, outcome.confidence, System.currentTimeMillis())
                } else null
                Outcome.Unsure -> BillCategories.CachedCategory(BillCategories.UNCATEGORISED, BillCategories.SRC_NONE, 0.0, System.currentTimeMillis())
                else -> null
            }
            if (cached != null) {
                FolderWork.writing.withLock {
                    val cur = fDao.one(folderId) ?: return@withLock
                    val t = FolderTold.of(cur)
                    fDao.setTold(folderId, FolderTold.write(t.copy(merchantCategories = t.merchantCategories + (mk to cached))))
                }
            }
        }
        outcome
    }
}
