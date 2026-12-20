package app.caboose.agent

import android.content.Context
import android.content.Intent
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderCare
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPapers
import app.caboose.folders.FolderState
import app.caboose.folders.FolderTold
import app.caboose.folders.FolderWatch
import app.caboose.folders.HealthOrders
import app.caboose.folders.HealthWords
import app.caboose.folders.MedicineInfo
import app.caboose.folders.MedLink
import app.caboose.folders.DiagnosisInfo
import app.caboose.folders.PracticeInfo
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.util.Locale

/**
 * Debug builds only: invented health folder fixtures from launch extras `seed_health`, `seed_health_theme` and `seed_health_region`.
 * All data is invented. Returns where the caller should go.
 */
object HealthBuild {
    private const val HEALTH_ID = "seed-health"

    fun read(ctx: Context, intent: Intent, chat: ChatVm): Boolean {
        val mode = intent.getStringExtra("seed_health")?.trim()?.lowercase() ?: return false
        if (mode !in setOf("start", "card", "mail-step", "someone", "someone-order", "someone-start", "page", "check", "order", "order-form", "order-mail", "redeem", "covered", "turn", "explain", "locked", "locked-page", "lock-settings")) return false
        val theme = intent.getStringExtra("seed_health_theme")?.trim()?.lowercase()
        val region = intent.getStringExtra("seed_health_region")?.trim()?.uppercase()?.takeIf { it in setOf("DE", "GB") } ?: "DE"
        Locale.setDefault(Locale.Builder().setLanguage("en").setRegion(region).build())
        val open = apply(ctx, mode, theme, region)
        if (open.start) {
            FolderDesk.start.value = app.caboose.folders.FolderStart(healthCard = open.card)
            return false
        }
        if (open.folderId != null && !open.turn && open.chatId == null) {
            app.caboose.surfaces.Links.wanted.value = app.caboose.surfaces.Place.Folder(open.folderId, if (open.order != null) "order:${open.order}" else "")
        }
        if (open.chatId != null) chat.open(open.chatId)
        return open.turn
    }

    data class Opened(val start: Boolean = false, val card: Boolean = false, val folderId: Long? = null, val order: Long? = null, val turn: Boolean = false, val chatId: String? = null, val screen: String? = null)

    fun apply(ctx: Context, mode: String, theme: String?, region: String): Opened {
        if (mode == "start" || mode == "card" || mode == "mail-step" || mode == "lock-settings") {
            runBlocking(Dispatchers.IO) {
                val fdao = AppDb.get(ctx).folders()
                fdao.allOnce().filter { it.name == HealthWords.TITLE || it.kind == Folder.HEALTH }.forEach { fdao.drop(it.id) }
                Prefs.get(ctx).update { st ->
                    st.copy(
                        servers = if (st.servers.isEmpty()) listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")) else st.servers.map { if (it.name == "127.0.0.1") it.copy(name = "Roundhouse") else it },
                        onboarded = true, theme = theme ?: st.theme, saidIn = app.caboose.data.PersonLanguage.name(st.language),
                    )
                }
            }
            if (mode == "lock-settings") return Opened(screen = "settings")
            return Opened(start = true, card = mode == "card" || mode == "mail-step")
        }
        var out = Opened()
        runBlocking(Dispatchers.IO) {
            val prefs = Prefs.get(ctx)
            prefs.update { st ->
                st.copy(
                    servers = if (st.servers.isEmpty()) listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")) else st.servers,
                    onboarded = true, theme = theme ?: st.theme, saidIn = app.caboose.data.PersonLanguage.name(st.language),
                )
            }
            val db = AppDb.get(ctx); val dao = db.dao(); val fdao = db.folders()
            val now = System.currentTimeMillis(); val today = LocalDate.now()
            // Drop an earlier seed health folder.
            fdao.allOnce().filter { it.kind == Folder.HEALTH && it.name == HealthWords.TITLE }.forEach { fdao.drop(it.id) }
            dao.deleteMessages(HEALTH_ID); dao.deleteConversation(HEALTH_ID)
            ExplainChats.forget(ctx, HEALTH_ID)

            fun infoDate(days: Long) = today.plusDays(days)
            fun beganOrderingToday(today: LocalDate, pack: Int, perDay: Int): LocalDate {
                // Find a start whose order day is today.
                for (d in 0L..20L) {
                    val r = today.plusDays(d)
                    val ob = HealthOrders.orderBy(r, 5)
                    if (ob == today) return r.minusDays((pack / perDay).toLong() - 1)
                }
                val r = today.plusDays(6); return r.minusDays((pack / perDay).toLong() - 1)
            }
            // Paper rows, with words. A paper is one row with paper=DOC and added by the person.
            suspend fun addPaper(folder: Long, name: String, text: String, day: LocalDate): Long {
                val at = day.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                return fdao.insertMail(FolderPapers.added(folder, FolderMail.DOC, name, at, text).copy(readAt = at, filesAt = at))
            }
            suspend fun practice(folder: Long) = fdao.insertEntries(listOf(FolderEntry(folderId = folder, kind = "person", label = "practice", value = "Praxis Beispiel", quote = "",
                source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodePractice(PracticeInfo("0221 5550100")))))
            suspend fun medicine(folder: Long, name: String, strength: String, info: MedicineInfo, day: LocalDate, quote: String = "", sourceId: Long = 0L, sure: Boolean = true): Long {
                val at = day.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                return fdao.insertEntries(listOf(FolderEntry(folderId = folder, kind = "medicine", value = name, words = strength, quote = quote,
                    source = if (sourceId > 0) FolderEntry.MAIL else FolderEntry.ADDED, sourceId = sourceId, at = at,
                    confirmed = sure, fix = if (sure) FolderEntry.MINE else "", fixedAt = if (sure) at else 0, doubt = if (sure) "" else FolderEntry.AWAITS,
                    plan = HealthOrders.encodeInfo(info)))).single()
            }
            suspend fun diagnosis(folder: Long, words: String, translation: String, code: String, certainty: String, chronic: String, date: LocalDate, quote: String = "", sourceId: Long = 0L, sure: Boolean = true): Long {
                val at = date.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                return fdao.insertEntries(listOf(FolderEntry(folderId = folder, kind = "diagnosis", value = words, words = translation, quote = quote,
                    source = if (sourceId > 0) FolderEntry.MAIL else FolderEntry.ADDED, sourceId = sourceId, at = at,
                    confirmed = sure, fix = if (sure) FolderEntry.MINE else "", fixedAt = if (sure) at else 0, doubt = if (sure) "" else FolderEntry.AWAITS,
                    plan = HealthOrders.encodeDiagnosis(DiagnosisInfo(code, certainty, "", chronic, if (chronic == "letter") quote else "", date.toString()))))).single()
            }

            when (mode) {
                "page", "order", "order-form", "order-mail", "redeem", "covered" -> {
                    val fid = fdao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH, told = FolderTold.write(FolderTold())))
                    val pInfo = when (mode) {
                        "order-form" -> PracticeInfo(phone = "0221 5550100", page = "https://praxis-beispiel.example/aktuelles", form = "https://praxis-beispiel.example/rezept", ways = listOf("form"))
                        "order-mail" -> PracticeInfo(phone = "0221 5550100", mail = "rezepte@praxis-beispiel.example", ways = listOf("mail"))
                        else -> PracticeInfo(phone = "0221 5550100")
                    }
                    fdao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "person", label = "practice", value = "Praxis Beispiel", quote = "",
                        source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodePractice(pInfo))))
                    val p1 = addPaper(fid, "Arztbrief Praxis Beispiel", "Praxis Dr. Beispiel\nMusterstraße 1, 50667 Köln\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)\nV. a. Bandscheibenprotrusion L4/5 links M51.2 V\nMedikation:\nRamipril 5 mg 1-0-0 bei arterieller Hypertonie\nPantoprazol 20 mg bei Bedarf", infoDate(-9))
                    val p2 = addPaper(fid, "Laborbefund 14.12.2026", "Laborbefund vom 14.12.2026\nBlutzucker 6.1 mmol/l\nGesamtcholesterin 5.2 mmol/l\nEmpfehlung: Kontrolle in 6 Monaten.", infoDate(-1))
                    val d1 = diagnosis(fid, "Arterielle Hypertonie", "High blood pressure", "I10.90", "G", "letter", infoDate(-9), quote = "Arterielle Hypertonie I10.90 G (Dauerdiagnose)", sourceId = p1)
                    val d2a = diagnosis(fid, "V. a. Bandscheibenprotrusion L4/5 links", "Suspected bulging disc at L4/5, left", "M51.2", "V", "", infoDate(-60), quote = "V. a. Bandscheibenprotrusion L4/5 links M51.2 V", sourceId = p1)
                    val d2b = diagnosis(fid, "Bandscheibenprotrusion L4/5 links", "Bulging disc at L4/5, left", "M51.2", "G", "", infoDate(-20), quote = "Bandscheibenprotrusion L4/5 links", sourceId = p2)
                    val d3 = diagnosis(fid, "Verdacht auf Gastritis", "Suspected inflammation of the stomach lining", "K29.7", "A", "", infoDate(-150), quote = "Verdacht auf Gastritis K29.7 A", sourceId = p1)
                    val began = beganOrderingToday(today, 28, 1)
                    val ram = medicine(fid, "Ramipril", "5 mg", MedicineInfo(per_day = "1", pack = "28", began = began.toString(), needs = "5", stage = "order",
                        links = listOf(MedLink(d1, "letter", infoDate(-9).toString()))), infoDate(-9), quote = "Ramipril 5 mg 1-0-0 bei arterieller Hypertonie", sourceId = p1)
                    val orderedAt = run {
                        var picked = today.minusDays(7)
                        for (d in 0L..16L) {
                            val o = today.minusDays(d)
                            if (HealthOrders.workdaysAfter(o, 5) >= today) picked = o
                        }
                        picked
                    }
                    val ordered = orderedAt
                    medicine(fid, "Metformin", "500 mg", MedicineInfo(per_day = "2", pack = "100", began = infoDate(-18).toString(), needs = "5", stage = "collect", ordered = ordered.toString()), infoDate(-18), quote = "Metformin 500 mg 1-0-1", sourceId = p1)
                    medicine(fid, "Pantoprazol", "20 mg", MedicineInfo(as_needed = true, pack = "14", began = infoDate(-5).toString(), needs = "5", stage = "order"), infoDate(-5), quote = "Pantoprazol 20 mg bei Bedarf", sourceId = p1)
                    fdao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "appointment", words = "Kontrolle bei Dr. Beispiel", value = infoDate(30).toString(), quote = "Kontrolle in 6 Monaten.", sourceId = p2, at = infoDate(-1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())))
                    fdao.setTold(fid, FolderTold.write(FolderTold(health = listOf(p1, p2), covered = if (mode == "covered") listOf(p1) else emptyList())))
                    fdao.setSaid(fid, Folder.NONE)
                    out = if (mode.startsWith("order")) Opened(folderId = fid, order = ram) else Opened(folderId = fid)
                }
                "check" -> {
                    fdao.allOnce().filter { it.name == HealthWords.TITLE }.forEach { fdao.drop(it.id) }
                    val fid = fdao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
                    practice(fid)
                    val p = addPaper(fid, "Arztbrief Praxis Beispiel", "Praxis Dr. Beispiel\nDiagnosen:\nArterielle Hypertonie I10.90 G\nMedikation:\nRamipril 5 mg 1-0-0", infoDate(-1))
                    medicine(fid, "Ramipril", "5 mg", MedicineInfo(per_day = "1", pack = "28", began = infoDate(-1).toString(), needs = "5", stage = "order"), infoDate(-1), quote = "Ramipril 5 mg 1-0-0", sourceId = p, sure = false)
                    diagnosis(fid, "Arterielle Hypertonie", "High blood pressure", "I10.90", "G", "", infoDate(-1), quote = "Arterielle Hypertonie I10.90 G", sourceId = p, sure = false)
                    fdao.setTold(fid, FolderTold.write(FolderTold(health = listOf(p))))
                    fdao.setSaid(fid, Folder.NONE)
                    out = Opened(folderId = fid)
                }
                "turn" -> {
                    fdao.allOnce().filter { it.name == HealthWords.TITLE }.forEach { fdao.drop(it.id) }
                    val fid = fdao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
                    practice(fid)
                    val began = beganOrderingToday(today, 28, 1)
                    medicine(fid, "Ramipril", "5 mg", MedicineInfo(per_day = "1", pack = "28", began = began.toString(), needs = "5", stage = "order"), infoDate(-1))
                    val orderedAt = run {
                        var picked = today.minusDays(7)
                        for (d in 0L..16L) { val o = today.minusDays(d); if (HealthOrders.workdaysAfter(o, 5) >= today) picked = o }
                        picked
                    }
                    medicine(fid, "Metformin", "500 mg", MedicineInfo(per_day = "2", pack = "100", began = infoDate(-18).toString(), needs = "5", stage = "collect", ordered = orderedAt.toString()), infoDate(-18))
                    fdao.setSaid(fid, Folder.NONE)
                    // Debug seed: show the order-day notice right away for the acceptance picture.
                    val care = FolderCare(FolderDesk.work(ctx))
                    care.notice(fid, false, false)?.let { FolderWatch.show(ctx, it) }
                    out = Opened(folderId = fid, turn = true)
                }
                "locked", "locked-page" -> {
                    val fid = fdao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
                    practice(fid)
                    val p = addPaper(fid, "Arztbrief Praxis Beispiel", "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G\nMedikation:\nRamipril 5 mg 1-0-0", infoDate(-9))
                    medicine(fid, "Ramipril", "5 mg", MedicineInfo(per_day = "1", pack = "28", began = beganOrderingToday(today, 28, 1).toString(), needs = "5", stage = "order"), infoDate(-9), quote = "Ramipril 5 mg 1-0-0", sourceId = p)
                    fdao.setTold(fid, FolderTold.write(FolderTold(health = listOf(p))))
                    fdao.setSaid(fid, Folder.NONE)
                    AppLock.forgetOpen()
                    out = if (mode == "locked-page") Opened(folderId = fid) else Opened(screen = "list")
                }
                "someone", "someone-order" -> {
                    val name = HealthWords.someoneHealth("Mum")
                    fdao.allOnce().filter { it.kind == Folder.HEALTH && it.name == name }.forEach { fdao.drop(it.id) }
                    val fid = fdao.insert(Folder(name = name, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
                    fdao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "person", label = "patient", value = "Mum", quote = "Added by you", source = FolderEntry.ADDED, at = now, fix = FolderEntry.MINE, fixedAt = now, confirmed = true)))
                    practice(fid)
                    val ram = medicine(fid, "Ramipril", "5 mg", MedicineInfo(per_day = "1", pack = "28", began = beganOrderingToday(today, 28, 1).toString(), needs = "5", stage = "order"), infoDate(-9))
                    fdao.setSaid(fid, Folder.NONE)
                    out = if (mode == "someone-order") Opened(folderId = fid, order = ram) else Opened(folderId = fid)
                }
                "someone-start" -> {
                    fdao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
                    out = Opened(start = true, card = false)
                }
                "explain" -> {
                    fdao.allOnce().filter { it.name == HealthWords.TITLE }.forEach { fdao.drop(it.id) }
                    val fid = fdao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
                    practice(fid)
                    val p = addPaper(fid, "Arztbrief Praxis Beispiel", "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G\nV. a. Bandscheibenprotrusion L4/5 links M51.2 V\nMedikation:\nRamipril 5 mg 1-0-0 bei arterieller Hypertonie", infoDate(-9))
                    diagnosis(fid, "Arterielle Hypertonie", "High blood pressure", "I10.90", "G", "letter", infoDate(-9), quote = "Arterielle Hypertonie I10.90 G", sourceId = p)
                    fdao.setTold(fid, FolderTold.write(FolderTold(health = listOf(p))))
                    fdao.setSaid(fid, Folder.NONE)
                    val answer = "1. The paper\nA doctor's letter from Praxis Dr. Beispiel, dated 3 November 2026. It lists the diagnoses and medicines.\n\n2. In short\nThe letter states arterial hypertension and suspected bulging of the disc at L4/5 on the left.\n\n3. The report in plain words\nDiagnoses: Arterielle Hypertonie I10.90 G (Dauerdiagnose). V. a. Bandscheibenprotrusion L4/5 links M51.2 V.\n\n4. Words in it\nArterielle Hypertonie: high blood pressure. Bandscheibenprotrusion: a disc bulges a little beyond its usual edge.\n\n5. What the report says about urgency\nThe report does not say how urgent this is. Your doctor can.\n\n6. In general, not about you\nHigh blood pressure is common and is usually checked at regular intervals. A suspected disc bulge is often looked at again if symptoms continue.\n\n7. Questions for your doctor\nWas the blood pressure measured in the practice? Does the suspected disc bulge need a scan? When should the medicines be reviewed?"
                    val cid = HEALTH_ID
                    dao.upsert(Conversation(cid, HealthWords.explainTitle("Arztbrief Praxis Beispiel"), now - 60_000, now))
                    dao.insert(Message(conversationId = cid, role = "user", content = HealthWords.EXPLAIN_ASK, createdAt = now - 50_000))
                    dao.insert(Message(conversationId = cid, role = "assistant", content = answer, createdAt = now - 40_000))
                    ExplainChats.record(ctx, cid, ExplainInfo(fid, p, HealthWords.TITLE, "Arztbrief Praxis Beispiel"))
                    out = Opened(folderId = fid, chatId = cid)
                }
            }
        }
        return out
    }
}
