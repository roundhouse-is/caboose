package app.caboose.agent

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.documents.Reports
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Debug-only fixtures for visual inspection and screenshots of research states. */
object ResearchSeed {
    suspend fun apply(ctx: Context, kind: String, chat: ChatVm) {
        val (chatId, docId) = withContext(Dispatchers.IO) { seed(ctx, kind) }
        chat.open(chatId)
        if (docId > 0L) chat.papers.open(chatId, docId)
    }

    private suspend fun seed(ctx: Context, kind: String): Pair<String, Long> {
        val db = AppDb.get(ctx)
        val dao = db.dao()
        val now = System.currentTimeMillis()
        val chatId = "seed-research-$kind"
        val q = "Which free euro checking account in Germany offers instant SEPA, physical card fees included, and mobile-first support?"
        dao.deleteMessages(chatId)
        dao.deleteConversation(chatId)
        dao.upsert(Conversation(id = chatId, title = "Checking account comparison", createdAt = now - 600_000L, updatedAt = now))
        dao.insert(Message(conversationId = chatId, role = "user", content = q, createdAt = now - 500_000L))

        val lines = listOf(
            ResearchLineState(
                id = "L1",
                question = "Monthly account fees and free SEPA instant rules",
                avenues = listOf(
                    PlanAvenue(SourceKind.Official.key, "price sheets and tariff PDFs", "official fee pages"),
                    PlanAvenue(SourceKind.Independent.key, "BaFin or consumer guidance on instant SEPA", "consumer tests"),
                ),
            ),
            ResearchLineState(
                id = "L2",
                question = "Physical debit card issue and ATM withdrawal limits",
                avenues = listOf(
                    PlanAvenue(SourceKind.Official.key, "debit card pricing schedules", "bank schedules"),
                    PlanAvenue(SourceKind.Independent.key, "cash withdrawal fee exceptions", "card terms"),
                ),
            ),
            ResearchLineState(
                id = "L3",
                question = "App-only support channels and outage reports",
                avenues = listOf(
                    PlanAvenue(SourceKind.Official.key, "documented support hours and phone fallback", "support pages"),
                    PlanAvenue(SourceKind.Press.key, "recent service incident summaries", "incident history"),
                ),
            ),
        )

        if (kind == "plan") {
            Prefs.get(ctx).flow.value
            val run = ResearchRun(
                question = q,
                status = ResearchRun.PLAN,
                subs = lines.map { it.question },
                lines = lines,
                depth = ResearchDepth.Normal.key,
                expected = ResearchJob.estimate(ResearchDepth.Normal, emptyList()).first,
                paidBy = "Tavily",
                perspectives = listOf("Consumer test criticism", "Fee edge cases"),
            )
            dao.insert(Message(conversationId = chatId, role = "system", kind = ResearchJob.KIND, content = ResearchJob.encode(run), createdAt = now - 400_000L))
            return chatId to 0L
        }

        if (kind == "running" || kind == "waiting" || kind == "refused") {
            val runLines = listOf(
                lines[0].copy(status = ResearchLineState.DONE, detail = "Checked 6 pages", claims = 5, sources = 3, views = 2),
                lines[1].copy(status = ResearchLineState.WORKING, detail = "Reading bank schedules · GiroDirect card terms", claims = 2, sources = 2, views = 1),
                lines[2].copy(status = ResearchLineState.WORKING, detail = "Searching support pages · phone fallback hours", claims = 1, sources = 1, views = 1),
            )
            val run = ResearchRun(
                question = q,
                status = ResearchRun.WORKING,
                stage = "Reading pages",
                startedAt = now - 125_000L,
                found = 9,
                checkedClaims = 8,
                disagreements = 1,
                subs = runLines.map { it.question },
                lines = runLines,
                depth = ResearchDepth.Normal.key,
                depthChosen = true,
            ).let {
                when (kind) {
                    "waiting" -> ResearchJob.waiting(it)
                    "refused" -> Prefs.get(ctx).value.let { s -> ResearchJob.waiting(it.copy(refusals = 2), s.keyTrouble(Jobs.research(s).server)) }
                    else -> it
                }
            }
            dao.insert(Message(conversationId = chatId, role = "system", kind = ResearchJob.KIND, content = ResearchJob.encode(run), createdAt = now - 125_000L))
            return chatId to 0L
        }

        val sources = listOf(
            SourceRecord(1, "https://nordbank.example/prices", "Nordbank Schedule of Prices", "nordbank.example", SourceKind.Official, "12 Dec 2026", SourceRecord.USED),
            SourceRecord(2, "https://finanzplus.example/tariff", "FinanzPlus Retail Tariff", "finanzplus.example", SourceKind.Official, "04 Dec 2026", SourceRecord.USED),
            SourceRecord(3, "https://girodirect.example/cards", "GiroDirect Card Overview", "girodirect.example", SourceKind.Official, "09 Dec 2026", SourceRecord.USED),
            SourceRecord(4, "https://verbrauchertest.example/sepa-2026", "Euro Consumer Banking Review", "verbrauchertest.example", SourceKind.Independent, "15 Dec 2026", SourceRecord.USED),
        )
        val c1 = GroundedClaim("C1", "L1", 1, sources[0].host, sources[0].kind, sources[0].date, "Nordbank charges 0 EUR per month with no minimum deposit.", "The standard checking plan carries a monthly account fee of 0 EUR regardless of incoming salary.", ClaimKind.Fact, state = ClaimState.Solid)
        val c2 = GroundedClaim("C2", "L1", 2, sources[1].host, sources[1].kind, sources[1].date, "FinanzPlus waives its 4.90 EUR monthly fee only above 700 EUR incoming transfers.", "A monthly maintenance fee of 4.90 EUR applies unless at least 700 EUR enters each calendar month.", ClaimKind.Fact, state = ClaimState.Solid)
        val c3 = GroundedClaim("C3", "L1", 4, sources[3].host, sources[3].kind, sources[3].date, "All three accounts support outgoing SEPA Instant transfers at 0 EUR.", "Outgoing SEPA Instant payments cost 0 EUR across Nordbank, FinanzPlus, and GiroDirect under EU rules.", ClaimKind.Fact, state = ClaimState.Solid)
        val c4 = GroundedClaim("C4", "L2", 1, sources[0].host, sources[0].kind, sources[0].date, "Nordbank includes a physical Visa debit card for a one-time 4.90 EUR dispatch fee.", "Issuing a physical Visa debit card incurs a single shipping charge of 4.90 EUR and 0 EUR annual fee.", ClaimKind.Fact, state = ClaimState.Solid)
        val c5 = GroundedClaim("C5", "L2", 3, sources[2].host, sources[2].kind, sources[2].date, "GiroDirect charges 1.90 EUR per month for a physical Mastercard.", "A physical Mastercard adds 1.90 EUR per month on top of the free virtual card.", ClaimKind.Fact, state = ClaimState.Solid)
        val c6 = GroundedClaim("C6", "L3", 1, sources[0].host, sources[0].kind, sources[0].date, "Nordbank offers in-app chat 07:00 to 22:00 CET plus an emergency blocking hotline.", "Support responds via encrypted app chat daily 07:00-22:00 CET; card blocking runs 24/7 by phone.", ClaimKind.Fact, state = ClaimState.Solid)
        val c7 = GroundedClaim("C7", "L3", 4, sources[3].host, sources[3].kind, sources[3].date, "Verbrauchertest noted longer weekend chat waits at Nordbank despite daily coverage.", "Holiday and weekend response times reached 45 minutes in November testing.", ClaimKind.Fact, state = ClaimState.Solid)
        val claims = listOf(c1, c2, c3, c4, c5, c6, c7)
        val table = ReportTable(
            title = "Monthly base fee comparison",
            cols = listOf("Bank", "Base fee (EUR)", "Card cost", "In-app chat"),
            rows = listOf(
                listOf("Nordbank", "0", "4.90 once", "07:00-22:00 CET"),
                listOf("FinanzPlus", "4.90", "0", "Mon-Fri 08:00-20:00"),
                listOf("GiroDirect", "0", "1.90/mo", "not found"),
            ),
        )
        val assembly = ReportAssembly(
            question = q,
            proposedTitle = "Free euro checking accounts with instant SEPA in Germany",
            depth = ResearchDepth.Normal,
            pagesRead = 14,
            minutes = 4,
            date = LocalDate.of(2026, 12, 17),
            light = LightResult(false, emptyList()),
            confidence = "Clear",
            verdict = "Nordbank has 0 EUR monthly fees with 0 EUR outgoing SEPA Instant and a one-time 4.90 EUR debit card fee [1][3][4]. FinanzPlus stays free only above 700 EUR monthly inflows [2], while GiroDirect charges 1.90 EUR per month for a physical card [3].",
            sections = listOf(
                ReportSection("Fees, cards, and support", "Nordbank keeps a 0 EUR base fee with a single 4.90 EUR physical card dispatch [1]. FinanzPlus charges 4.90 EUR below 700 EUR inflows [2], and GiroDirect charges 1.90 EUR/month for its card [3]. All three support 0 EUR outgoing SEPA Instant and daily app support, though weekend waits vary [4]."),
            ),
            table = table,
            claims = claims,
            disagreements = listOf(Disagreement("Support hours", c6, c7)),
            unknowns = listOf(ReportUnknown("GiroDirect live-chat response hours", "No published schedule was found on the support pages read.")),
            sources = sources,
            extractedCount = 8,
            unfoundedCount = 1,
            notConfirmedCount = 0,
            modelName = "Test research model",
        )
        val report = ResearchReport.assemble(assembly)
        val doc = Reports.store(db.documents(), chatId, report, now)
        val doneLines = lines.mapIndexed { idx, l -> l.copy(status = ResearchLineState.DONE, detail = "Checked ${5 - idx} pages", claims = 2, sources = 2, views = 1) }
        val run = ResearchRun(
            question = q,
            status = ResearchRun.DONE,
            startedAt = now - 240_000L,
            endedAt = now,
            found = 14,
            subs = doneLines.map { it.question },
            lines = doneLines,
            depth = ResearchDepth.Normal.key,
            depthChosen = true,
            checkedClaims = claims.size,
            disagreements = 1,
            sources = sources.map { it.url },
            docId = doc.doc,
        )
        dao.insert(Message(conversationId = chatId, role = "system", kind = ResearchJob.KIND, content = ResearchJob.encode(run), createdAt = now - 240_000L))
        dao.insert(Message(conversationId = chatId, role = "assistant", content = Reports.lead(report), createdAt = now))
        return chatId to doc.doc
    }
}
