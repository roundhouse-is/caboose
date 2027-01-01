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
import app.caboose.folders.DoctorDesk
import app.caboose.folders.DoctorFind
import app.caboose.folders.DoctorTool
import app.caboose.folders.HealthPeople
import app.caboose.folders.NoticeInfo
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

    /** The year of 2 January in the notices of the seeded practice, so that they are never past: a notice goes with its last day. */
    fun noticeYear(today: LocalDate = LocalDate.now()): Int = if (today.monthValue == 1 && today.dayOfMonth <= 2) today.year else today.year + 1

    fun read(ctx: Context, intent: Intent, chat: ChatVm): Boolean {
        val mode = intent.getStringExtra("seed_health")?.trim()?.lowercase() ?: return false
        if (mode !in setOf("start", "card", "mail-step", "someone", "someone-order", "someone-start", "bring", "bring-first", "bring-busy", "missing", "page", "page-diagnoses", "check", "order", "order-form", "order-mail", "redeem", "covered", "turn", "explain", "locked", "locked-page", "lock-settings", "people", "people-empty", "person-add", "role", "find-start", "find-referral", "find-running", "cards", "no-results", "referral-paper", "book", "booked", "doctor-chat", "doctor-plan", "book-when", "book-when-time", "book-mail", "book-reason", "doctor-running", "doctor-nothing", "doctors", "doctors-add")) return false
        val theme = intent.getStringExtra("seed_health_theme")?.trim()?.lowercase()
        val region = intent.getStringExtra("seed_health_region")?.trim()?.uppercase()?.takeIf { it in setOf("DE", "GB") } ?: "DE"
        Locale.setDefault(Locale.Builder().setLanguage("en").setRegion(region).build())
        val open = apply(ctx, mode, theme, region)
        if (open.start) {
            FolderDesk.start.value = app.caboose.folders.FolderStart(healthCard = open.card)
            return false
        }
        if (open.folderId != null && !open.turn && open.chatId == null) {
            app.caboose.surfaces.Links.wanted.value = app.caboose.surfaces.Place.Folder(open.folderId, if (open.order != null) "order:${open.order}" else open.at)
        }
        if (open.chatId != null) chat.open(open.chatId)
        return open.turn
    }

    data class Opened(val start: Boolean = false, val card: Boolean = false, val folderId: Long? = null, val order: Long? = null, val at: String = "", val turn: Boolean = false, val chatId: String? = null, val screen: String? = null)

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

            suspend fun person(folder: Long, name: String, what: String, role: String = "", phone: String = "", place: String = "", sourceId: Long = 0L, label: String = "doctor", quote: String = "Added by you", added: Boolean = false): Long {
                val at = now
                return fdao.insertEntries(listOf(FolderEntry(folderId = folder, kind = "person", label = label, value = name, words = what, quote = quote,
                    source = if (added || sourceId == 0L) FolderEntry.ADDED else FolderEntry.MAIL, sourceId = sourceId, at = at, confirmed = true,
                    fix = if (added || sourceId == 0L) FolderEntry.MINE else "", fixedAt = if (added || sourceId == 0L) at else 0,
                    plan = HealthPeople.encode(HealthPeople.PersonInfo(role = role, phone = phone, place = place, code = if (label == "referral") "123456789012" else ""))))).single()
            }
            fun docPage(kind: String = "official", host: String = "hautpraxis-beispiel.example", facts: Map<String, String>, lists: Map<String, List<String>> = emptyMap(), reviews: DoctorFind.ReviewInfo? = null, themes: List<DoctorFind.ThemeInfo> = emptyList()) =
                DoctorFind.DoctorPageInfo(url = "https://$host/", host = host, kind = kind, read = today.toString(), ok = true, facts = facts, lists = lists, quotes = emptyMap(), reviews = reviews, themes = themes)
            suspend fun seedPeople(fid: Long, withReferral: Boolean = true): Long {
                val paper = addPaper(fid, "Arztbrief Praxis Beispiel", "Praxis Beispiel\nÜberweisung an Dermatologie, Terminservicestelle 123456789012\nDr Lena Beispiel, Hausärztin\nDr Max Muster, Dermatologe\nDr Anna Beispiel, Radiologin", infoDate(-9))
                fdao.setTold(fid, FolderTold.write(FolderTold(health = listOf(paper))))
                person(fid, "Dr Lena Beispiel", "Hausärztin", role = "gp", phone = "0221 5550100", sourceId = paper, quote = "Dr Lena Beispiel, Hausärztin")
                val preferred = person(fid, "Dr Max Muster", "Dermatologe", role = "preferred", place = "Hautpraxis Muster, Ringstraße 4", sourceId = paper, quote = "Dr Max Muster, Dermatologe")
                person(fid, "Dr Anna Beispiel", "Radiologin", place = "Radiologie am Ring", sourceId = paper, quote = "Dr Anna Beispiel, Radiologin")
                person(fid, "Apotheke Beispiel", "Apotheke", role = "pharmacy", place = "Marktplatz 1", added = true)
                fdao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "notice", label = "away", words = "Dr. Max Muster ist vom 04.01.${noticeYear(today)} bis 15.01.${noticeYear(today)} nicht da.",
                    value = "Dr Max Muster away 4 to 15 Jan", quote = "Dr. Max Muster ist vom 04.01.${noticeYear(today)} bis 15.01.${noticeYear(today)} nicht da.", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE, fixedAt = now,
                    plan = HealthOrders.encodeNotice(NoticeInfo(kind = "away", from = "${noticeYear(today)}-01-04", to = "${noticeYear(today)}-01-15", doctor = "Dr Max Muster", seen = today.toString())))))
                if (withReferral) person(fid, "Dermatologie", "Abklärung eines Muttermals", label = "referral", sourceId = paper, quote = "Überweisung an Dermatologie, Terminservicestelle 123456789012")
                return preferred
            }
            suspend fun seedCard(folder: Long, info: DoctorFind.CandidateInfo): Long {
                return fdao.insertEntries(listOf(FolderEntry(folderId = folder, kind = "candidate", value = info.name, words = listOf(info.kind, info.practice, info.address).filter { it.isNotBlank() }.joinToString(", "),
                    quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, confirmed = true, plan = DoctorFind.encodeCandidate(info)))).single()
            }

            when (mode) {
                "doctors", "doctors-add" -> {
                    // Altbruck, Oberwiesen and everyone here are invented, as on the design page.
                    AppDb.get(ctx).notSuggested().clear()
                    fdao.allOnce().filter { it.name == HealthWords.TITLE || it.name == "Your health" }.forEach { fdao.drop(it.id) }
                    val fid = fdao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
                    fdao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "person", label = "practice", value = "Hausarztpraxis Lind", words = "Dr Mara Lind, family doctor", quote = "",
                        source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE, fixedAt = now,
                        plan = HealthOrders.encodePractice(PracticeInfo(phone = "0555 2201 11", address = "Rosengasse 2, Altbruck", site = "https://praxis-lind.example/")))))
                    fdao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "person", label = "doctor", value = "Dr Jonas Feld", words = "Zahnarztpraxis Feld", quote = "Added by you",
                        source = FolderEntry.ADDED, sourceId = 0, at = now, confirmed = true, fix = FolderEntry.MINE, fixedAt = now,
                        plan = HealthPeople.encode(HealthPeople.PersonInfo(role = "dentist", phone = "0555 2290 75", address = "Bahnhofstrasse 30, Altbruck")))))
                    val oLat = 50.10; val oLon = 8.60
                    fun page(host: String, facts: Map<String, String>, lists: Map<String, List<String>> = emptyMap(), reviews: DoctorFind.ReviewInfo? = null, themes: List<DoctorFind.ThemeInfo> = emptyList()) = docPage(host = host, facts = facts, lists = lists, reviews = reviews, themes = themes)
                    val varga = DoctorFind.CandidateInfo(name = "Dr Ines Varga", kind = "Family doctor", address = "Lindenweg 4, Altbruck", lat = 50.1054, lon = 8.60, originLat = oLat, originLon = oLon,
                        insurance = "public", read = today.toString(), registerUrl = "https://116117.example/varga", searched = "gp",
                        pages = listOf(page("praxis-varga.example", mapOf("name" to "Dr Ines Varga", "address" to "Lindenweg 4, Altbruck", "new_patients" to "yes", "open_now" to "Open until 18:00", "hours" to "Open now until 18:00", "phone" to "0555 2201 40"),
                            lists = mapOf("insurance" to listOf("public", "private"), "booking" to listOf("online", "phone")),
                            reviews = DoctorFind.ReviewInfo("example-reviews.de", "4.5", "5", 41, 19), themes = listOf(DoctorFind.ThemeInfo("waiting", 6, "Man wartet."))),
                            page("a.example", emptyMap()), page("b.example", emptyMap()), page("c.example", emptyMap()), page("d.example", emptyMap()), page("e.example", emptyMap()), page("f.example", emptyMap()), page("g.example", emptyMap()), page("h.example", emptyMap())))
                    val markt = DoctorFind.CandidateInfo(name = "Marktplatz Practice", kind = "Family doctor", address = "Marktplatz 2, Altbruck", lat = 50.1099, lon = 8.60, originLat = oLat, originLon = oLon,
                        insurance = "public", read = today.toString(), searched = "gp",
                        pages = listOf(page("marktplatz-praxis.example", mapOf("name" to "Marktplatz Practice", "address" to "Marktplatz 2, Altbruck", "open_now" to "Open Saturday 09:00 to 12:00", "phone" to "0555 2201 77"))))
                    val brenner = DoctorFind.CandidateInfo(name = "Dr Otto Brenner", kind = "Family doctor", address = "Kirchgasse 17, Oberwiesen", lat = 50.1612, lon = 8.60, originLat = oLat, originLon = oLon,
                        insurance = "public", read = today.toString(), searched = "gp",
                        pages = listOf(page("praxis-brenner.example", mapOf("name" to "Dr Otto Brenner", "address" to "Kirchgasse 17, Oberwiesen", "new_patients" to "no", "phone" to "0555 2290 11"))))
                    val far = DoctorFind.CandidateInfo(name = "Praxis am Weiher", kind = "Family doctor", address = "Weiherweg 9, Seefeld-Nord", insurance = "public", read = today.toString(), searched = "gp",
                        pages = listOf(page("praxis-weiher.example", mapOf("name" to "Praxis am Weiher", "address" to "Weiherweg 9, Seefeld-Nord"))))
                    seedCard(fid, varga); seedCard(fid, markt); seedCard(fid, brenner); seedCard(fid, far)
                    DoctorDesk.states.value = mapOf(fid to DoctorDesk.Status(running = false, done = 4, total = 4, spec = DoctorDesk.Spec(kind = "gp", town = "Altbruck", region = "DE", insurance = "public", depth = 6)))
                    out = Opened(folderId = fid, at = if (mode == "doctors-add") "add-doctor" else "care")
                }
                "people", "people-empty", "person-add", "role", "find-start", "find-referral", "find-running", "cards", "no-results", "referral-paper" -> {
                    fdao.allOnce().filter { it.name == HealthWords.TITLE || it.name == "Your health" }.forEach { fdao.drop(it.id) }
                    val fid = fdao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
                    practice(fid)
                    val at = when (mode) {
                        "person-add" -> "add-person"
                        "role" -> "role:0"
                        "find-start" -> "find"
                        "find-referral" -> "find:Dermatologie"
                        else -> ""
                    }
                    if (mode != "people-empty") {
                        val preferred = seedPeople(fid)
                        if (mode == "role") { out = Opened(folderId = fid, at = "role:$preferred") }
                    }
                    if (mode == "people" || mode == "people-empty") out = Opened(folderId = fid, at = "care")
                    if (mode == "person-add") out = Opened(folderId = fid, at = at)
                    if (mode == "find-start" || mode == "find-referral") out = Opened(folderId = fid, at = at)
                    if (mode == "find-running") {
                        DoctorDesk.states.value = mapOf(fid to DoctorDesk.Status(running = true, done = 1, total = 4, line = "Reading hautsite.example...", spec = DoctorDesk.Spec(kind = "dermatologist", town = "Köln", region = "DE", insurance = "public", depth = 6)))
                        out = Opened(folderId = fid, at = "care")
                    }
                    if (mode == "no-results") {
                        DoctorDesk.states.value = mapOf(fid to DoctorDesk.Status(running = false, noResults = HealthWords.noDoctors("dermatologists", "public"),
                            spec = DoctorDesk.Spec(kind = "dermatologist", town = "Köln", region = "DE", insurance = "public", depth = 6)))
                        out = Opened(folderId = fid, at = "care")
                    }
                    if (mode == "cards") {
                        val full = DoctorFind.CandidateInfo(
                            name = "Dr Lena Haut", kind = "Dermatologin", practice = "Hautpraxis Beispiel", address = "Ringstraße 4, 50667 Köln",
                            lat = 50.957, lon = 6.96, originLat = 50.938, originLon = 6.96, insurance = "public", read = today.toString(),
                            registerUrl = "https://116117.example/arzt",
                            pages = listOf(
                                docPage(host = "hautpraxis-beispiel.example", facts = mapOf("name" to "Dr Lena Haut", "kind" to "Dermatologin", "practice" to "Hautpraxis Beispiel", "address" to "Ringstraße 4, 50667 Köln", "new_patients" to "yes", "phone" to "0221 5550101", "hours" to "Open now until 12:00"),
                                    lists = mapOf("insurance" to listOf("public", "private"), "languages" to listOf("German", "English"), "booking" to listOf("online", "phone")),
                                    reviews = DoctorFind.ReviewInfo("example-reviews.de", "4.4", "5", 87, 23), themes = listOf(DoctorFind.ThemeInfo("waiting", 9, "Man wartet lange."))),
                                docPage(kind = "register", host = "116117.example", facts = mapOf("name" to "Dr Lena Haut", "address" to "Ringstraße 4, 50667 Köln"), lists = mapOf("insurance" to listOf("public")))
                            ))
                        val sparse = DoctorFind.CandidateInfo(
                            name = "Dr Max Muster", kind = "Hausarzt", practice = "Praxis Muster", address = "Musterweg 2, 12345 Musterstadt",
                            insurance = "public", read = today.toString(),
                            pages = listOf(docPage(host = "praxis-muster.example", facts = mapOf("name" to "Dr Max Muster", "kind" to "Hausarzt", "practice" to "Praxis Muster", "address" to "Musterweg 2, 12345 Musterstadt", "phone" to "0221 5550199"),
                                lists = mapOf("insurance" to listOf("public"))))
                        )
                        val closed = DoctorFind.CandidateInfo(
                            name = "Dr Erika Muster", kind = "Dermatologin", practice = "Praxis am Markt", address = "Marktplatz 3, 50667 Köln",
                            lat = 50.94, lon = 6.96, originLat = 50.938, originLon = 6.96, insurance = "public", read = today.minusDays(1).toString(), registerUrl = "https://116117.example/arzt",
                            pages = listOf(docPage(host = "praxis-markt.example", facts = mapOf("name" to "Dr Erika Muster", "kind" to "Dermatologin", "practice" to "Praxis am Markt", "address" to "Marktplatz 3, 50667 Köln", "new_patients" to "no", "closed" to "21 Dec to 3 Jan", "phone" to "0221 5550102"),
                                lists = mapOf("insurance" to listOf("private", "self_pay"), "languages" to listOf("German"), "booking" to listOf("mail")))),
                            )
                        seedCard(fid, full); seedCard(fid, sparse); seedCard(fid, closed)
                        out = Opened(folderId = fid, at = "care")
                    }
                    if (mode == "referral-paper") out = Opened(folderId = fid, at = "documents")
                }
                "book", "booked", "doctor-chat", "doctor-plan", "book-when", "book-when-time", "book-mail", "book-reason", "doctor-running", "doctor-nothing" -> {
                    fdao.allOnce().filter { it.name == HealthWords.TITLE || it.name == "Your health" }.forEach { fdao.drop(it.id) }
                    val fid = fdao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
                    practice(fid)
                    if (mode != "booked") seedPeople(fid)
                    val ins = if (region == "GB") "nhs" else "public"
                    val dermatologist = DoctorFind.CandidateInfo(
                        name = "Dr Lena Beispiel", kind = "Dermatologin", practice = "Hautpraxis Beispiel", address = "Ringstraße 4, 50667 Köln",
                        lat = 50.957, lon = 6.96, originLat = 50.938, originLon = 6.96, insurance = ins, read = today.toString(),
                        registerUrl = "https://116117.example/arzt",
                        pages = listOf(
                            docPage(host = "hautpraxis-beispiel.example", facts = mapOf(
                                "name" to "Dr Lena Beispiel", "kind" to "Dermatologin", "practice" to "Hautpraxis Beispiel", "address" to "Ringstraße 4, 50667 Köln",
                                "new_patients" to "yes", "phone" to "0221 5550101", "mail" to "termine@hautpraxis-beispiel.example",
                                "hours" to "Mo bis Fr 8 bis 12", "open_now" to "Open now until 12:00",
                            ), lists = mapOf("insurance" to listOf("public", "private"), "languages" to listOf("German", "English"),
                                "booking" to listOf("online https://hautpraxis-beispiel.example/termine", "phone", "mail", "form https://hautpraxis-beispiel.example/form"))),
                            docPage(kind = "register", host = "116117.example", facts = mapOf("name" to "Dr Lena Beispiel", "address" to "Ringstraße 4, 50667 Köln"), lists = mapOf("insurance" to listOf("public")))
                        ))
                    val max = DoctorFind.CandidateInfo(
                        name = "Dr Max Muster", kind = "Hausarzt", practice = "Praxis Muster", address = "Musterweg 2, 12345 Musterstadt",
                        insurance = ins, read = today.toString(),
                        pages = listOf(docPage(host = "praxis-muster.example", facts = mapOf("name" to "Dr Max Muster", "kind" to "Hausarzt", "practice" to "Praxis Muster", "address" to "Musterweg 2, 12345 Musterstadt", "phone" to "0221 5550199"),
                            lists = mapOf("insurance" to listOf("public"))))
                    )
                    val erika = DoctorFind.CandidateInfo(
                        name = "Dr Erika Muster", kind = "Dermatologin", practice = "Praxis am Markt", address = "Marktplatz 3, 50667 Köln",
                        lat = 50.94, lon = 6.96, originLat = 50.938, originLon = 6.96, insurance = ins, read = today.minusDays(1).toString(), registerUrl = "https://116117.example/arzt",
                        pages = listOf(docPage(host = "praxis-markt.example", facts = mapOf("name" to "Dr Erika Muster", "kind" to "Dermatologin", "practice" to "Praxis am Markt", "address" to "Marktplatz 3, 50667 Köln", "new_patients" to "no", "closed" to "21 Dec to 3 Jan", "phone" to "0221 5550102"),
                            lists = mapOf("insurance" to listOf("private", "self_pay"), "languages" to listOf("German"), "booking" to listOf("mail"))))
                    )
                    when (mode) {
                        "book", "book-when", "book-when-time", "book-mail", "book-reason" -> {
                            val cardId = seedCard(fid, dermatologist)
                            val prefix = when (mode) { "book-when" -> "bookwhen:"; "book-when-time" -> "bookwhentime:"; "book-mail" -> "bookmail:"; "book-reason" -> "bookreason:"; else -> "book:" }
                            out = Opened(folderId = fid, at = "$prefix$cardId")
                        }
                        "booked" -> {
                            val p1 = addPaper(fid, "Arztbrief Praxis Beispiel", "Praxis Beispiel\nÜberweisung an Dermatologie, Terminservicestelle 123456789012\nBei Verdacht auf ein Muttermal.", infoDate(-9))
                            addPaper(fid, "Laborbefund Beispiel", "Klinik Example, Labor\nBlutzucker 6.1 mmol/l\nGesamtcholesterin 5.2 mmol/l\nEmpfehlung: Kontrolle in 6 Monaten.", infoDate(-2))
                            person(fid, "Dermatologie", "Abklärung eines Muttermals", label = "referral", sourceId = p1, quote = "Überweisung an Dermatologie, Terminservicestelle 123456789012")
                            person(fid, "Dr Lena Beispiel", "Dermatologin, Hautpraxis Beispiel, Ringstraße 4, 50667 Köln", place = "Hautpraxis Beispiel, Ringstraße 4, 50667 Köln", added = true)
                            fdao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "appointment", label = "doctor", words = HealthWords.appointmentWith("Dr Lena Beispiel"),
                                value = "${today}T23:59", quote = "Added by you", source = FolderEntry.ADDED, sourceId = 0, at = now,
                                confirmed = true, fix = FolderEntry.MINE, fixedAt = now)))
                            out = Opened(folderId = fid, at = "documents")
                        }
                        else -> {
                            val status = when (mode) {
                                "doctor-plan" -> DoctorTool.ChatState.PLAN
                                "doctor-running" -> DoctorTool.ChatState.RUNNING
                                "doctor-nothing" -> DoctorTool.ChatState.NO_RESULTS
                                else -> DoctorTool.ChatState.DONE
                            }
                            val state = DoctorTool.ChatState(
                                kind = if (mode == "doctor-plan") "dermatologist" else "Dermatologin",
                                place = "Köln", languages = listOf("English", "German"), region = region,
                                insurance = if (mode == "doctor-plan") "" else ins,
                                status = status,
                                line = if (mode == "doctor-running") "Reading hautsite.example..." else "",
                                message = if (mode == "doctor-nothing") HealthWords.noDoctors("dermatologists", ins) else "",
                                cards = if (mode == "doctor-chat" || mode == "booked") listOf(dermatologist, max, erika) else emptyList(),
                            )
                            dao.upsert(Conversation(HEALTH_ID, "Find a dermatologist", now - 60_000, now))
                            dao.insert(Message(conversationId = HEALTH_ID, role = "user", content = "Find an English-speaking dermatologist near me", createdAt = now - 50_000))
                            if (mode == "doctor-chat") {
                                dao.insert(Message(conversationId = HEALTH_ID, role = "assistant", content = "Here are three dermatologists near Köln.", createdAt = now - 40_000))
                                dao.insert(Message(conversationId = HEALTH_ID, role = "system", content = DoctorTool.encode(state), createdAt = now - 30_000, kind = DoctorTool.KIND))
                            } else {
                                dao.insert(Message(conversationId = HEALTH_ID, role = "system", content = DoctorTool.encode(state), createdAt = now - 30_000, kind = DoctorTool.KIND))
                            }
                            out = Opened(folderId = fid, chatId = HEALTH_ID)
                        }
                    }
                    // Keep the folder page opened only for folder states; chat states open the chat.
                    if (out.chatId != null) { /* chat opened by caller */ }
                }
                "page", "page-diagnoses", "order", "order-form", "order-mail", "redeem", "covered" -> {
                    val fid = fdao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH, told = FolderTold.write(FolderTold())))
                    val pInfo = when (mode) {
                        "order-form" -> PracticeInfo(phone = "0221 5550100", page = "https://praxis-beispiel.example/aktuelles", form = "https://praxis-beispiel.example/rezept", ways = listOf("form"))
                        "order-mail" -> PracticeInfo(phone = "0221 5550100", mail = "rezepte@praxis-beispiel.example", ways = listOf("mail"))
                        else -> PracticeInfo(phone = "0221 5550100")
                    }
                    fdao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "person", label = "practice", value = "Praxis Beispiel", quote = "",
                        source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodePractice(pInfo))))
                    val p1 = addPaper(fid, "Arztbrief Praxis Beispiel", "Praxis Beispiel\n${infoDate(-9)}\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)\nMedikation:\nRamipril 5 mg 1-0-0 bei arterieller Hypertonie", infoDate(-9))
                    val p2 = addPaper(fid, "Laborbefund Beispiel", "Klinik Example, Labor\n${infoDate(-2)}\nBlutzucker 6.1 mmol/l\nGesamtcholesterin 5.2 mmol/l\nEmpfehlung: Kontrolle in 6 Monaten.", infoDate(-2))
                    val f1 = fdao.insertFile(app.caboose.folders.FolderFile(folderId = fid, mailId = p1, name = "Arztbrief Praxis Beispiel.pdf", mime = app.caboose.folders.FolderFile.PDF, size = 42_000L))
                    val f2 = fdao.insertFile(app.caboose.folders.FolderFile(folderId = fid, mailId = p2, name = "Laborbefund Beispiel.pdf", mime = app.caboose.folders.FolderFile.PDF, size = 42_000L))
                    fdao.setPaper(p1, f1)
                    fdao.setPaper(p2, f2)
                    val d1 = diagnosis(fid, "Arterielle Hypertonie", "High blood pressure", "I10.90", "G", "letter", infoDate(-42), quote = "Arterielle Hypertonie", sourceId = p1)
                    diagnosis(fid, "V. a. Bandscheibenprotrusion L4/5 links", "Suspected bulging disc at L4/5, left", "M51.2", "V", "", infoDate(-90), quote = "V. a. Bandscheibenprotrusion L4/5 links", sourceId = p2)
                    diagnosis(fid, "Bandscheibenprotrusion L4/5 links", "Bulging disc at L4/5, left", "M51.2", "G", "", infoDate(-14), quote = "Bandscheibenprotrusion L4/5 links", sourceId = p2)
                    diagnosis(fid, "Verdacht auf Gastritis", "Suspected stomach lining inflammation", "K29.7", "A", "", infoDate(-60), quote = "Verdacht auf Gastritis", sourceId = p1)
                    val ram = medicine(fid, "Ramipril", "5 mg", MedicineInfo(per_day = "1", pack = "28", began = infoDate(-20).toString(), needs = "5", stage = "order",
                        links = listOf(MedLink(d1, "letter", infoDate(-42).toString()))), infoDate(-9), quote = "Ramipril 5 mg 1-0-0", sourceId = p1)
                    medicine(fid, "Metformin", "500 mg", MedicineInfo(per_day = "2", pack = "100", began = infoDate(-45).toString(), needs = "5", stage = "collect", ordered = today.toString()), infoDate(-45), quote = "Metformin 500 mg 1-0-1", sourceId = p1)
                    medicine(fid, "Pantoprazol", "20 mg", MedicineInfo(as_needed = true, pack = "14", began = infoDate(-5).toString(), needs = "5", stage = "order"), infoDate(-5), quote = "Pantoprazol 20 mg bei Bedarf", sourceId = p1)
                    fdao.setTold(fid, FolderTold.write(FolderTold(health = listOf(p1, p2), covered = if (mode == "covered") listOf(p1) else emptyList())))
                    fdao.setSaid(fid, Folder.NONE)
                    out = when {
                        mode.startsWith("order") -> Opened(folderId = fid, order = ram)
                        mode == "page-diagnoses" -> Opened(folderId = fid, at = "diagnoses")
                        else -> Opened(folderId = fid)
                    }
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
                    out = Opened(folderId = fid, at = "review")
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
                    care.notice(fid, false)?.let { FolderWatch.show(ctx, it) }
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
                "bring", "bring-first", "bring-busy" -> {
                    val fid = fdao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
                    practice(fid)
                    val p1 = addPaper(fid, "Arztbrief Praxis Beispiel", "Praxis Dr. Beispiel\nRamipril 5 mg 1-0-0", infoDate(-9))
                    val p2 = addPaper(fid, "Laborbefund Beispiel", "Laborbefund vom 14.12.2026\nBlutzucker 6.1 mmol/l", infoDate(-2))
                    medicine(fid, "Ramipril", "5 mg", MedicineInfo(per_day = "1", pack = "28", began = infoDate(-2).toString(), needs = "5", stage = "order"), infoDate(-2), quote = "Ramipril 5 mg 1-0-0", sourceId = p1, sure = false)
                    fdao.setTold(fid, FolderTold.write(FolderTold(health = listOf(p1, p2))))
                    fdao.setSaid(fid, Folder.NONE)
                    if (mode == "bring") {
                        FolderDesk.bringState.value = mapOf(fid to FolderDesk.BringState(endLine = HealthWords.broughtIn(2, 1)))
                    } else if (mode == "bring-busy") {
                        FolderDesk.bringState.value = mapOf(fid to FolderDesk.BringState(reading = 2, total = 5))
                    }
                    out = Opened(folderId = fid, at = "documents")
                }
                "missing" -> {
                    val fid = fdao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
                    val at = infoDate(-5).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                    val mp = fdao.insertMail(FolderPapers.added(fid, FolderMail.SHARED, "Arztbrief Praxis Beispiel", at, "Praxis Beispiel\nRamipril 5 mg 1-0-0").copy(readAt = at, filesAt = at, file = 0L))
                    fdao.setTold(fid, FolderTold.write(FolderTold(health = listOf(mp))))
                    fdao.setSaid(fid, Folder.NONE)
                    out = Opened(folderId = fid, at = "documents")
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
