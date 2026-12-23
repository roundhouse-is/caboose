package app.caboose.agent

import android.content.Context
import android.content.Intent
import app.caboose.agent.AgentEvent
import app.caboose.agent.Catalog
import app.caboose.agent.MadeRows
import app.caboose.agent.SavedList
import app.caboose.agent.ToolEnv
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import app.caboose.folders.Folder
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderReceipt
import app.caboose.folders.FolderTool
import app.caboose.net.parseModels
import app.caboose.turns.Turn
import app.caboose.turns.Turns
import app.caboose.ui.LiveTurn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.net.InetAddress
import java.net.ServerSocket

/**
 * Debug builds only: invented folders with questions asked from their page, for the Work tests and screenshots (`seed_work`). Returns the
 * folder to open and where on it: "" for the page, "ask:<chat>" for the sheet of a question, "all" for Show all. "going" and "steps" are
 * a question that looks in the mail and adds a ticket, still being written and done, with what the model wrote between its calls.
 */
object WorkBuild {
    private val modes = setOf("new", "busy", "failed", "sheet", "closed", "all", "none", "going", "steps", "pasted")

    /** The answer that stands in for one still being written, see [stop]. */
    private var standIn: Turn? = null
    /** The model of the pasted plan's note, see [stub]. */
    private var stub: ServerSocket? = null

    /** Ends the stand-in answer and the stub server, so that no test leaves one running. */
    fun stop() { standIn?.job?.cancel(); standIn = null; runCatching { stub?.close() }; stub = null }

    private const val STUB_MODEL = """{"id":"deepseek","owned_by":"roundhouse-alias","modality":"text","context_length":128000,"supported_parameters":["max_tokens","temperature","top_p","stop","seed","reasoning","include_reasoning"],"roundhouse":{"kind":"alias","target":{"kind":"cloud","model":"go/deepseek"},"runs":"cloud","caps":{"vision":true,"reasoning":true}}}"""
    private const val STUB_MODELS = """{"object":"list","data":[$STUB_MODEL]}"""

    /** A local stand-in for the server, which lists one model and answers every question with [answer]. */
    private fun stub(answer: String): String {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        runCatching { stub?.close() }
        stub = server
        val event = buildJsonObject { put("model", "stand-in"); putJsonArray("choices") { addJsonObject { put("index", 0); putJsonObject("delta") { put("content", answer) }; put("finish_reason", "stop") } } }.toString()
        val sse = "data: $event\n\ndata: [DONE]\n\n"
        Thread {
            while (!server.isClosed) {
                val c = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    c.use { s ->
                        val input = s.getInputStream().bufferedReader(Charsets.UTF_8)
                        val line = input.readLine().orEmpty()
                        var len = 0
                        while (true) {
                            val h = input.readLine() ?: break
                            if (h.isEmpty()) break
                            if (h.startsWith("content-length:", true)) len = h.substringAfter(':').trim().toIntOrNull() ?: 0
                        }
                        if (len > 0) input.read(CharArray(len))
                        val path = line.split(' ').getOrNull(1).orEmpty()
                        val (code, type, body) = when {
                            path.startsWith("/v1/models") -> Triple(200, "application/json", STUB_MODELS)
                            path.startsWith("/v1/chat/completions") -> Triple(200, "text/event-stream", sse)
                            else -> Triple(404, "application/json", "{}")
                        }
                        val bytes = body.toByteArray()
                        s.getOutputStream().apply {
                            write("HTTP/1.1 $code OK\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(bytes); flush()
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        return "http://127.0.0.1:${server.localPort}/"
    }

    fun read(intent: Intent): Pair<String, String?>? =
        intent.getStringExtra("seed_work")?.trim()?.lowercase()?.takeIf { it in modes }
            ?.let { it to intent.getStringExtra("seed_work_theme")?.trim()?.lowercase() }

    fun apply(ctx: Context, mode: String, theme: String?): Pair<Long, String> = runBlocking(Dispatchers.IO) {
        val hadStub = stub != null
        stop()
        if (hadStub) Prefs.get(ctx).update { it.copy(servers = emptyList()) }
        // A server that answers, as one that does not puts the offline line on the pictures of the steps. Nothing is sent in these two.
        val url = if (mode in setOf("steps", "going") && Prefs.get(ctx).value.servers.isEmpty()) stub("Done.") else null
        Prefs.get(ctx).update { st ->
            st.copy(servers = if (mode == "none") emptyList() else if (st.servers.isEmpty()) listOf(ModelServer(ModelServer.FIRST, url ?: "http://127.0.0.1:1/", "Roundhouse")) else st.servers,
                jobs = if (url != null) mapOf(ModelJob.Chat to JobPick("", "deepseek")) else st.jobs, onboarded = true, theme = theme ?: st.theme)
        }
        val db = AppDb.get(ctx); val fdao = db.folders(); val dao = db.dao()
        fdao.allOnce().forEach { f -> dao.exchangesOnce(f.id).forEach { dao.deleteMessages(it.id); dao.deleteConversation(it.id) }; fdao.drop(f.id) }
        val now = if (mode == "pasted") java.time.Instant.parse("2027-01-02T08:00:00Z").toEpochMilli() else System.currentTimeMillis(); val min = 60_000L; val hour = 60 * min; val day = 24 * hour
        val made = now - 30 * day
        suspend fun folder(name: String, kind: String = "") = fdao.insert(Folder(name = name, kind = kind, state = Folder.KEPT, createdAt = made, checkedAt = now, seenAt = now, said = Folder.NONE))
        var n = 0
        /** One question of [f]: the person's words, the answer, and whether it was opened since. */
        suspend fun asked(f: Long, title: String, q: String, a: String?, at: Long, seen: Boolean = true, fault: String? = null, closed: Boolean = true): String {
            val id = "work-${++n}"
            dao.upsert(Conversation(id, title, at - 2 * min, at, folder = f, closedAt = if (closed) at + min else 0))
            dao.insert(Message(conversationId = id, role = "user", content = q, createdAt = at - 2 * min))
            val answer = if (a != null) dao.insert(Message(conversationId = id, role = "assistant", content = a, createdAt = at)) else 0L
            if (fault != null) dao.insert(Message(conversationId = id, role = "assistant", content = fault, createdAt = at, kind = "error"))
            if (seen && answer > 0) Prefs.get(ctx).update { it.copy(chatSeen = it.chatSeen + (id to answer)) }
            return id
        }
        suspend fun noted(f: Long, chat: String, words: String, value: String, quote: String, at: Long, old: String? = null): Long {
            val e = FolderEntry(folderId = f, source = FolderEntry.SAID, kind = "event", words = words, value = value, quote = quote, at = at, fix = FolderEntry.MINE)
            val ids = fdao.insertEntries(listOf(e))
            // A receipt names its folder by id and by when it was made.
            val r = if (old == null) FolderReceipt(f, made, "note", entries = ids) else FolderReceipt(f, made, "change", entries = ids, oldEntries = listOf(e.copy(id = ids.first(), value = old)))
            dao.insert(Message(conversationId = chat, role = "system", content = FolderTool.receiptText(r), createdAt = at, kind = FolderTool.KIND))
            return ids.first()
        }
        suspend fun trip(): Long {
            val f = folder("Winter trip to Kornmark", Folder.TRIP)
            fdao.insertEntries(listOf(FolderEntry(folderId = f, source = FolderEntry.SAID, kind = "step", who = "person", words = "Tell Pension Lind when you arrive", quote = "Tell us when you arrive", at = now - 2 * day, due = java.time.LocalDate.now().plusDays(7).toString())))
            return f
        }
        when (mode) {
            "new", "none" -> trip() to ""
            "failed" -> {
                val f = folder("Bike insurance claim")
                asked(f, "When does the assessor come?", "When does the assessor come?", null, now - 20 * min, fault = "Your server did not answer. Your question is kept.")
                f to ""
            }
            "busy", "all" -> {
                val f = trip()
                for (i in 9 downTo 1) asked(f, listOf("Packing list", "Does the Pension take cards?", "Trains, not planes", "Ski hire prices", "Snow chains", "Late arrival", "Dinner near the station", "Lift pass days", "Luggage on the train")[i - 1],
                    "Question $i", listOf("Warm socks, the rail pass, a charger.", "Yes, cards and cash.", "Travel by train.", "About 30 EUR a day.", "Needed above 1,200 m.", "The desk is open until 22:00.", "Two places within 5 minutes.", "Three days are cheaper than two single days.", "One big bag and one small bag each.")[i - 1],
                    now - (4 + i) * day)
                // An answer still being written after the sheet was closed: it stays open until the next seed or [stop].
                val room = asked(f, "Cheaper room for the second night", "Find a cheaper room for the second night.", null, now - 19 * min)
                standIn = Turn(chat = room).also { t ->
                    t.live.value = LiveTurn(working = "Reading 3 of 5 hotel pages")
                    Turns.start(t) { awaitCancellation() }
                }
                asked(f, "Late check-in mail to Pension Lind", "Write them that we come late.", null, now - 40 * min, fault = "Your server did not answer. Your question is kept.")
                asked(f, "Snow on the pass road", "Is the pass road open?", "Road open, chains advised.", now - 26 * hour)
                val trains = asked(f, "Trains back on Monday", "Which train back on Monday is quickest?", "The 10:42 via Ostrelde: 4 h 10, 64 EUR each. The direct 09:15 takes 4 h 50 and costs 58 EUR.", now - 16 * min, seen = false, closed = false)
                noted(f, trains, "Train back", "Mon 11 Jan, 10:42 via Ostrelde", "Take the 10:42 then.", now - 15 * min)
                f to (if (mode == "all") "all" else "")
            }
            "sheet", "closed" -> {
                val f = trip()
                val trains = asked(f, "Trains back on Monday", "Which train back on Monday is quickest?", "The 10:42 via Ostrelde: 4 h 10, 64 EUR each. The direct 09:15 takes 4 h 50 and costs 58 EUR.", now - 3 * hour, closed = mode == "closed")
                dao.insert(Message(conversationId = trains, role = "user", content = "Take the 10:42 then. Actually the 11:42, we sleep longer.", createdAt = now - 2 * hour))
                noted(f, trains, "Train back", "Mon 11 Jan, 11:42 via Ostrelde", "Actually the 11:42, we sleep longer.", now - 2 * hour + 1000, old = "Mon 11 Jan, 10:42 via Ostrelde")
                val last = dao.insert(Message(conversationId = trains, role = "assistant", content = "Changed it to the 11:42.", createdAt = now - 2 * hour + 2000))
                if (mode == "sheet") {
                    // An answer came after the person last looked: the New line stands above it.
                    Prefs.get(ctx).update { it.copy(chatSeen = it.chatSeen + (trains to last)) }
                    dao.insert(Message(conversationId = trains, role = "assistant", content = "The 11:42 has seats left in coach 3.", createdAt = now - 30 * min))
                } else Prefs.get(ctx).update { it.copy(chatSeen = it.chatSeen + (trains to last)) }
                f to "ask:$trains"
            }
            "going", "steps" -> {
                val f = trip()
                // The ticket is in the folder by now, so its mail id reads as its subject.
                fdao.insertMails(listOf(app.caboose.folders.FolderMail(folderId = f, account = "1", box = "inbox", uid = 4471, sender = "tickets@rail-nord.example", senderName = "Rail Nord", subject = "Fwd: Your ticket to Kornmark", at = now - day, text = "Your ticket.", place = app.caboose.folders.FolderMail.IN)))
                // Its own chat id for each mode, so a sheet that showed one opens the other afresh.
                if (mode == "going") n = 50
                val ask = asked(f, "Forwarded train ticket", "Check mail for a forwarded train ticket and add it", null, now - 2 * min, closed = false)
                val steps = listOf(
                    ToolStep("s1", FolderTool.NAME, """{"action":"read","name":"","search":"ticket","words":"","all":false}""", "done", ms = 400, said = "I will look in the folder first."),
                    ToolStep("s2", "email.search", """{"query":"train ticket","from":"","limit":""}""", "done", ms = 1200, said = "I did not find a ticket in the folder (f$f). I will now search your mail."),
                    ToolStep("s3", "email.read", """{"id":"1-i4471","attachment":"","pages":"","search":""}""", if (mode == "steps") "done" else "running", ms = 900, said = "I found it in mail 1-i4471. Let me read the whole message."),
                ) + if (mode == "steps") listOf(ToolStep("s4", FolderTool.NAME, """{"action":"add","name":"","mail":"1-i4471","paper":"","to":"","all":false}""", "done", ms = 700, said = "I will add it to the folder (id f$f).", acted = true)) else emptyList()
                if (mode == "steps") dao.insert(Message(conversationId = ask, role = "assistant", content = "Added your train ticket from mail 1-i4471 to the folder: Rail Nord, Mon 11 Jan, 10:42 via Ostrelde, coach 3, seat 54.", createdAt = now - min, toolJson = SavedSteps.encode(steps)))
                else standIn = Turn(chat = ask).also { t ->
                    t.live.value = LiveTurn(steps = steps, working = "Reading the mail")
                    Turns.start(t) { awaitCancellation() }
                }
                f to "ask:$ask"
            }
            "pasted" -> {
                // A plan pasted in the chat of the folder New job, noted through the folder tool and its reading, not seeded as a card.
                val f = folder("New job")
                fdao.insertEntries(listOf(
                    FolderEntry(folderId = f, source = FolderEntry.MAIL, kind = "appointment", words = "IT training", value = "2027-01-05T09:00", quote = "IT training", at = now - day),
                    FolderEntry(folderId = f, source = FolderEntry.MAIL, kind = "appointment", words = "Onboarding", value = "2027-01-06T08:30", quote = "Onboarding", at = now - day),
                ))
                val pasted = "Hallo, here is the plan for the new job:\nit would be the 5th: 9.00 to 12.00 IT with A and B, 13.30 to 14.30 software training, then 15.00 to 16.00 safety talk\non the 6th: 8.30 to 11.00 onboarding"
                val lines = DocText.ofLines(pasted)
                val content = "Please note this plan in the folder.\n\n" + DocMessage.compose(listOf(Triple("paste.txt", DocMessage.id(), DocText(lines.unit, lines.pages, lines.total, pasted = true))), 32_000)
                val chat = "work-pasted"
                dao.upsert(Conversation(chat, "Pasted plan for the new job", now - 2 * min, now, folder = f, closedAt = 0))
                dao.insert(Message(conversationId = chat, role = "user", content = content, createdAt = now - 2 * min))
                val answer = """{"entries":[{"mail":"1","kind":"appointment","words":"IT training","value":"2027-02-05T09:00","quote":"9.00 to 12.00 IT with A and B"},{"mail":"1","kind":"appointment","words":"Software training","value":"2027-02-05T13:30","quote":"13.30 to 14.30 software training"},{"mail":"1","kind":"appointment","words":"Safety talk","value":"2027-02-05T15:00","quote":"15.00 to 16.00 safety talk"},{"mail":"1","kind":"appointment","words":"Onboarding","value":"2027-02-06T08:30","quote":"8.30 to 11.00 onboarding"}]}"""
                val url = stub(answer)
                val list = SavedList(parseModels(STUB_MODELS), url = url, at = now)
                Catalog.put(ModelServer.FIRST, list, keep = false)
                Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, "Stub")), jobs = mapOf(ModelJob.Chat to JobPick("", "deepseek")), onboarded = true, restored = false, autoMode = false, memOn = false, instructions = "", toolPerm = emptyMap(), toolOn = emptyMap()) }
                val offers = ArrayList<AgentEvent.Offer>()
                val env = ToolEnv(ctx, db, Prefs.get(ctx), show = { ev -> if (ev is AgentEvent.Offer) offers += ev }, chat = chat, call = "seed-note")
                FolderTool.def.run(buildJsonObject { put("action", "note"); put("name", "New job"); put("words", "9.00 to 12.00 IT with A and B") }, env)
                offers.forEach { ev -> MadeRows.row(ev, chat, now - min)?.let { dao.insert(it) } }
                dao.insert(Message(conversationId = chat, role = "assistant", content = "Noted the sessions on 5 and 6 January in the folder.", createdAt = now))
                f to "ask:$chat"
            }
            else -> 0L to ""
        }
    }
}
