package app.caboose.realtime

import app.caboose.agent.LiveText
import app.caboose.agent.RtSetup
import app.caboose.agent.TextCalls
import app.caboose.net.RhModel
import app.caboose.net.Scored
import app.caboose.net.Word
import app.caboose.net.parseList
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cases in `realtime.json`, which both apps run. */
class RtTalkTest {
    private val cases = Json.parseToJsonElement(javaClass.getResource("/realtime.json")!!.readText()).jsonObject
    private fun each(k: String) = cases[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    private fun config(c: JsonObject) = RtConfig(c.s("instructions"), c["tools"]!!.jsonArray,
        c["history"]!!.jsonArray.map { it.jsonObject.let { h -> h.s("role") to h.s("text") } }, c["rate"]!!.jsonPrimitive.int, c["max_rounds"]!!.jsonPrimitive.int,
        c["transcribe"]?.jsonPrimitive?.contentOrNull, c["interrupt"]?.jsonPrimitive?.boolean ?: true)

    private fun input(e: JsonObject): RtIn = when {
        "server" in e -> RtIn.Server(e["server"]!!.jsonObject)
        "played_ms" in e -> RtIn.Played(e["played_ms"]!!.jsonPrimitive.long)
        "played_all" in e -> RtIn.PlayedAll
        "interrupt" in e -> RtIn.Interrupt
        "since_ms" in e -> RtIn.Since(e["since_ms"]!!.jsonPrimitive.long)
        "sounding" in e -> RtIn.Sounding(e["sounding"]!!.jsonPrimitive.boolean)
        "guard" in e -> when (e.s("guard")) { "open" -> RtIn.Loud; "confirm" -> RtIn.Confirmed; else -> RtIn.Quiet }
        "spoke" in e -> RtIn.Spoke
        "enough" in e -> RtIn.Enough
        "sound" in e -> RtIn.Sound(ByteArray(e["sound"]!!.jsonPrimitive.int))
        "ended" in e -> RtIn.Ended(e["ended"]!!.jsonPrimitive.boolean)
        "owes" in e -> RtIn.Owes(e["of"]!!.jsonPrimitive.int, e["owes"]!!.jsonPrimitive.boolean)
        "weighed" in e -> RtIn.Weighed(e["weighed"]!!.jsonPrimitive.int, Meant.valueOf(e.s("meant").uppercase()))
        "unanswered" in e -> RtIn.Unanswered(e["unanswered"]!!.jsonPrimitive.int)
        "results" in e -> RtIn.Results(e["results"]!!.jsonArray.map { it.jsonObject.let { r -> r.s("call_id") to r.s("output") } })
        else -> RtIn.Tail(e.s("tail"))
    }

    private fun turnJson(t: RtTurn) = buildJsonObject {
        put("user", t.user); put("assistant", t.assistant)
        putJsonArray("calls") { t.calls.forEach { c -> addJsonObject { put("call_id", c.callId); put("name", c.name); put("arguments", c.arguments); put("output", c.output); if (c.written) put("written", true) } } }
        put("cut", t.cut); put("key", t.key); if (t.app) put("app", true)
    }
    /** The key of a turn is held to the case only where the case states it. */
    private fun like(want: JsonElement, got: JsonObject) = if ("key" in want.jsonObject) got else JsonObject(got - "key")

    @Test fun everyTalkSendsAndSavesWhatItsCaseSays() {
        assertEquals(92, each("talks").size)
        each("talks").forEach(::holds)
    }

    @Test fun whatTheAppSaysForALostAnswerIsTheSameOnBothPhones() = cases["lost"]!!.jsonObject.let {
        assertEquals(it.s("words"), RtWire.LOST); assertEquals(it["ms"]!!.jsonPrimitive.long, RtWire.LOST_MS)
    }

    @Test fun severalQuestionsAreAskedInOneCall() = assertEquals("""{"question":"Time in Tokyo? And \"Lima\"?"}""", RtWire.together(listOf("Time in Tokyo?", "And \"Lima\"?")))

    /** Red while a session that states no turn detection was refused. */
    @Test fun aTalkWithAServerThatHearsNoTurnsSendsAndSavesWhatItsCaseSays() {
        turnless("own", 28)
    }

    /** Red while an answer that only promised to look was the end of the turn. */
    @Test fun aPromiseWithoutACallGetsTheCall() = kotlinx.coroutines.runBlocking {
        turnless("owes", 16)
        val owes = cases["owes"]!!.jsonObject
        assertEquals(owes.s("question"), RtOwes.QUESTION)
        assertEquals(owes.s("waits"), RtOwes.WAITS)
        assertEquals(owes.s("claims"), RtOwes.CLAIMS)
        assertEquals(owes.s("reasoning"), RtOwes.REASONING)
        assertEquals(owes["reasoning_at"]!!.jsonPrimitive.double, RtOwes.REASONING_AT, 0.0)
        val owesCases = owes["cases"]!!.jsonArray.map { it.jsonObject }
        assertEquals(12, owesCases.size)
        for (c in owesCases) {
            val words = c["words"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty().toMutableList()
            val got = RtOwes.ask(
                c.s("person"),
                c.s("assistant"),
                c["only_claims"]?.jsonPrimitive?.boolean ?: false,
                { _, _, _ ->
                    c["odds"]?.let { odds ->
                        Scored.Of(buildJsonObject {
                            odds.jsonObject.forEach { (k, v) -> putJsonObject(k) { put("noul", v) } }
                        })
                    } ?: Scored.Missing
                },
            ) { q, _, _ ->
                assertTrue(q in listOf(RtOwes.QUESTION, RtOwes.WAITS, RtOwes.CLAIMS, RtOwes.REASONING))
                val next = words.removeAt(0)
                Word.entries.first { it.name.lowercase() == next }
            }
            assertEquals(c.s("name"), c["owes"]!!.jsonPrimitive.boolean, got)
            assertEquals(c.s("name"), emptyList<String>(), words)
        }
    }

    private fun turnless(set: String, n: Int) {
        val own = cases[set]!!.jsonObject; val opened = own["opened"]!!.jsonObject
        val talks = own["talks"]!!.jsonArray.map { it.jsonObject }
        assertEquals(n, talks.size)
        for (c in talks) {
            fun all(k: String) = if ("open" in c) c[k]!!.jsonArray else JsonArray(opened[k]!!.jsonArray + c[k]!!.jsonArray)
            holds(JsonObject(c + mapOf("config" to own["config"]!!, "events" to JsonArray((c["open"] ?: own["open"]!!).jsonArray + c["events"]!!.jsonArray), "sent" to all("sent"), "effects" to all("effects"))))
        }
    }

    @Test fun theEarOfThePhoneHearsWhatItsCaseSays() {
        assertEquals(13, each("ear").size)
        for (case in each("ear")) {
            val guard = EchoGuard(); val ear = TurnEar("soft" in case); val heard = mutableListOf<String>(); var sounds = 0; var part = 0
            for (f in case["frames"]!!.jsonArray.map { it.jsonObject }) repeat(f["n"]!!.jsonPrimitive.int) {
                val mic = f["mic"]!!.jsonPrimitive.float
                val go = guard.hear(byteArrayOf(1, 0), mic, f["out"]!!.jsonPrimitive.float, f["headset"]?.jsonPrimitive?.boolean ?: false); val sig = guard.signal()
                for (o in if ("muted" in f) ear.mute() else ear.hear(go, mic, guard.whose, sig)) when (o) {
                    TurnEar.Out.Start -> heard += "start $part"
                    is TurnEar.Out.Sound -> { sounds++; assertEquals(case.s("name") + ": never silence in place of the answer's sound", 1.toByte(), o.pcm[0]) }
                    is TurnEar.Out.End -> heard += (if (o.real) "end " else "nobody ") + part
                }
                part++
            }
            assertEquals(case.s("name"), case["heard"]!!.jsonArray.map { it.jsonPrimitive.content }, heard)
            assertEquals(case.s("name"), case["sounds"]!!.jsonPrimitive.int, sounds)
        }
    }

    @Test fun earlierTurnsGoInTheInstructionsCutToALength() {
        assertEquals(2, each("earlier").size)
        for (c in each("earlier")) assertEquals(c.s("name"), c.s("text"), LiveText.earlier(c["history"]!!.jsonArray.map { it.jsonObject.let { h -> h.s("role") to h.s("text") } }))
        assertTrue(LiveText.earlier(listOf("user" to "🙂".repeat(801))).endsWith("\nUser: " + "🙂".repeat(800) + "…"))
        // The newest that fit: 800 letters and "User: " each.
        val many = LiveText.earlier(List(10) { "user" to "$it".repeat(800) }).lines().filter { it.startsWith("User: ") }
        assertEquals(listOf("3", "4", "5", "6", "7", "8", "9"), many.map { it.takeLast(1) })
    }

    private fun holds(case: JsonObject) {
        val name = case.s("name")
        val talk = RtTalk(config(case["config"]!!.jsonObject))
        val sent = mutableListOf<JsonElement>(); val effects = mutableListOf<String>(); val turns = mutableListOf<JsonElement>()
        for (e in case["events"]!!.jsonArray) for (o in talk.step(input(e.jsonObject))) when (o) {
            is RtOut.Send -> sent += o.event
            RtOut.Ready -> effects += "ready"
            RtOut.NeedTail -> effects += "tail"
            is RtOut.Play -> effects += "play ${o.pcm.size}"
            RtOut.Stop -> effects += "stop"
            is RtOut.Duck -> effects += if (o.on) "duck" else "restore"
            is RtOut.Calls -> effects += "calls " + o.calls.joinToString(",") { it.name }
            is RtOut.Saved -> { effects += "turn"; turns += turnJson(o.turn) }
            is RtOut.Reheard -> effects += "reheard ${o.key}: ${o.user}"
            is RtOut.Failed -> effects += "failed ${o.code}"
            is RtOut.Sound -> effects += "sound ${o.pcm.size}"
            is RtOut.Write -> effects += "write ${o.id} ${o.pcm.size}"
            is RtOut.Judge -> effects += "judge ${o.of}${if (o.claims) " claims" else ""}: ${o.answer}"
            is RtOut.Weigh -> effects += "weigh ${o.of} ${o.calls.joinToString(",") { it.name }} ${o.pcm.size}"
            RtOut.Halt -> effects += "halt"
            is RtOut.Say -> effects += "say ${o.words}"
            is RtOut.Wait -> effects += "wait ${o.of}"
        }
        assertEquals(name, case["sent"]!!.jsonArray.toList(), sent)
        if ("lost" in case) assertEquals(name, case.s("lost"), talk.lost)
        assertEquals(name, case["effects"]!!.jsonArray.map { it.jsonPrimitive.content }, effects)
        val want = case["turns"]!!.jsonArray.toList()
        assertEquals(name, want, turns.mapIndexed { i, t -> want.getOrNull(i)?.let { w -> like(w, t.jsonObject) } ?: t })
    }

    /** What an answer is judged by, and what a call of the app carries, where the server writes the person's words down after the answer. */
    @Test fun aPromiseIsJudgedWithWhatThePersonSaidAndAYesToAQuestionRunsItsCall() {
        val case = each("talks").first { it.s("name") == "one word after a question of the answer runs its call" }
        val talk = RtTalk(config(case["config"]!!.jsonObject)); val events = case["events"]!!.jsonArray.map { it.jsonObject }
        fun json(s: String) = RtIn.Server(Json.parseToJsonElement(s).jsonObject)
        fun answer(r: String, i: String, words: String) = listOf(
            json("""{"type":"response.created","response":{"id":"$r"}}"""),
            json("""{"type":"response.output_item.added","response_id":"$r","item":{"id":"$i","type":"message"}}"""),
            json("""{"type":"response.output_audio.delta","response_id":"$r","item_id":"$i","delta":"AAAA"}"""),
            json("""{"type":"response.output_audio_transcript.delta","response_id":"$r","item_id":"$i","delta":"$words"}"""),
            json("""{"type":"response.done","response":{"id":"$r","status":"completed","output":[{"type":"message","id":"$i"}]}}"""))
        // The question "Shall I look it up?", heard, and what the person says to it, up to the answer.
        val said = events.indexOfLast { "server" in it && it["server"]!!.jsonObject.s("type") == "input_audio_buffer.committed" }
        events.take(said + 1).forEach { talk.step(input(it)) }
        assertEquals(emptyList<RtOut>(), answer("r1", "i1", "Let me look.").flatMap { talk.step(it) }.filterIsInstance<RtOut.Judge>())
        val judge = talk.step(json("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"u1","content_index":0,"transcript":"Yes."}""")).filterIsInstance<RtOut.Judge>().single()
        assertEquals("Yes." to "Let me look.", judge.person to judge.answer)
        talk.step(RtIn.Owes(judge.of, true)); talk.step(json("""{"type":"response.created","response":{"id":"r2"}}"""))
        val out = talk.step(json("""{"type":"response.done","response":{"id":"r2","status":"completed","output":[{"type":"function_call","call_id":"c1","name":"ask","arguments":"{}"}]}}"""))
        assertEquals("Red while the promise took the place of the question", listOf("Yes."), out.filterIsInstance<RtOut.Calls>().single().calls.map { it.person })
    }

    /** The question, its options and what follows from each answer. Words nobody understood are one more question. */
    @Test fun wordsDuringALookUpAreCalledOffMoreOrNothing() = kotlinx.coroutines.runBlocking {
        val m = cases["meant"]!!.jsonObject
        assertEquals(m.s("question"), RtMeant.QUESTION)
        assertEquals(m["options"]!!.jsonArray.map { it.jsonArray.map { x -> x.jsonPrimitive.content }.let { x -> x[0] to x[1] } }, RtMeant.OPTIONS.toList())
        assertEquals(listOf(m.s("is_off"), m.s("is_instead"), m.s("is_nothing")), listOf(RtMeant.IS_OFF, RtMeant.IS_INSTEAD, RtMeant.IS_NOTHING))
        assertEquals(14, m["cases"]!!.jsonArray.size)
        for (c in m["cases"]!!.jsonArray.map { it.jsonObject }) {
            val words = c["words"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty().toMutableList()
            val got = RtMeant.ask("Get my phone location.", c.s("said"), { _, state, _ ->
                assertEquals(setOf("asked", "said"), state.keys)
                c["odds"]?.let { Scored.Of(buildJsonObject { putJsonObject(RtMeant.NAME) { put("probabilities", it) } }) } ?: if ("silent" in c) Scored.Silent else Scored.Missing
            }) { q, _, _ -> assertTrue(q in listOf(RtMeant.IS_OFF, RtMeant.IS_INSTEAD, RtMeant.IS_NOTHING)); Word.entries.first { it.name.lowercase() == words.first() }.also { words.removeAt(0) } }
            assertEquals(c.s("name"), c.s("meant"), got.name.lowercase())
            assertEquals(c.s("name"), emptyList<String>(), words)
        }
    }

    @Test fun wordsOfALookUpStayOnThePhoneFromTheirBeginningToTheirEnd() {
        assertEquals(6, each("hold").size)
        for (c in each("hold")) {
            val hold = RtHold()
            val kept = c["parts"]!!.jsonArray.map { it.jsonArray }.map { p ->
                val pcm = TurnEar.Out.Sound(ByteArray(2))
                val heard = when (p[0].jsonPrimitive.content) { "start" -> listOf(TurnEar.Out.Start, pcm, pcm); "end" -> listOf(pcm, TurnEar.Out.End(true)); else -> emptyList() }
                if (hold.keeps(heard, p[1].jsonPrimitive.boolean, p[0].jsonPrimitive.content == "stir")) "1" else "0"
            }
            assertEquals(c.s("name"), c.s("kept"), kept.joinToString(""))
        }
    }

    @Test fun onlyTheSameWordsSayNothingNew() {
        assertEquals(8, each("same").size)
        for (c in each("same")) assertEquals(c.s("name"), c["same"]!!.jsonPrimitive.boolean, RtWire.same(c.s("result"), c.s("said")))
    }

    @Test fun aCallRunsOnARequestOrOnAWordAfterAQuestion() {
        assertEquals(16, each("acts").size)
        for (c in each("acts")) assertEquals(c.s("name"), c["acts"]!!.jsonPrimitive.boolean, RtWire.acts(c.s("heard"), c.s("before")))
    }

    @Test fun aRefusalCountsAsLongAsItsCauseLasts() {
        assertEquals(8, each("loads").size)
        for (c in each("loads")) assertEquals(c.s("name"), c["loads"]!!.jsonPrimitive.boolean, RtProbe.loads(c["list"].toString(), c.s("model")))
        assertTrue(each("refusals").isNotEmpty())
        for (c in each("refusals")) assertEquals(c.s("name"), c.s("lasts"), RtProbe.no(c["status"]!!.jsonPrimitive.int, c.s("code")).name.lowercase())
    }

    @Test fun aLostAnswerIsToldInTheWordsOfAChat() {
        assertEquals(4, each("lost_lines").size)
        for (c in each("lost_lines")) assertEquals(c.s("line"), RtProbe.lostLine(c.s("code")))
    }

    /** Red while only the code of an error counted. */
    @Test fun anErrorIsJudgedByItsCodeAndItsType() {
        assertEquals(10, each("errors").size)
        for (c in each("errors")) assertEquals(c.s("name"), c.s("lasts"), RtProbe.no(0, RtProbe.code(buildJsonObject { put("error", c["error"]!!) })).name.lowercase())
    }

    /**
     * The talk "one word after a question of the answer runs its call", with what the phone tells before the word is heard and with another
     * word. Red while a question waited for ever, and while "up" after "look it up?" was an answer.
     */
    @Test fun aWordAnswersAQuestionOnlySoonAndNotWithItsOwnWords() {
        val case = each("talks").single { it.s("name") == "one word after a question of the answer runs its call" }
        assertEquals(8, each("answers").size)
        fun run(before: List<JsonObject>, word: String, over: Boolean): Boolean {
            val talk = RtTalk(config(case["config"]!!.jsonObject)); var ran = false
            for (e in case["events"]!!.jsonArray.map { it.jsonObject }) {
                val s = e["server"]?.jsonObject
                if (over && "played_all" in e) continue
                val now = if (s?.get("transcript") != null && s.s("item_id") == "u1") JsonObject(mapOf("server" to JsonObject(s + ("transcript" to JsonPrimitive(word))))) else e
                if (s?.str("type") == "input_audio_buffer.speech_started" && s.s("item_id") == "u1") before.forEach { talk.step(input(it)) }
                if (talk.step(input(now)).any { it is RtOut.Calls }) ran = true
            }
            return ran
        }
        for (c in each("answers")) assertEquals(c.s("name"), c["runs"]!!.jsonPrimitive.boolean, run(c["before"]!!.jsonArray.map { it.jsonObject }, c.s("word"), false))
        assertEquals("a word that began while the question still sounded", false, run(listOf(buildJsonObject { put("sounding", true) }), "Yes.", true))
    }

    /** Red while only the same letters were an echo, and while a letter off counted at any time. */
    @Test fun aWordLikeTheQuestionsLastIsItsEchoOnlyJustAfterIt() {
        assertEquals(8, each("repeats").size)
        for (c in each("repeats")) assertEquals(c.s("name"), c["repeats"]!!.jsonPrimitive.boolean, RtWire.repeats(c.s("heard"), c.s("said"), c["after_ms"]!!.jsonPrimitive.long))
    }

    @Test fun theProbeRulesMatchTheirSharedCases() {
        val probe = cases["probe"]!!.jsonObject
        for (c in probe["endpoint"]!!.jsonArray.map { it.jsonObject }) {
            val got = RtProbe.endpointAnswer(c["upgraded"]?.jsonPrimitive?.boolean ?: false, c["status"]?.jsonPrimitive?.int ?: 0,
                c["said"]?.jsonPrimitive?.contentOrNull.orEmpty(), c["timed_out"]?.jsonPrimitive?.boolean ?: false)
            assertEquals(c.s("name"), c.s("answer"), got.name.lowercase())
        }
        for (c in probe["model"]!!.jsonArray.map { it.jsonObject }) {
            val got = RtProbe.modelAnswer(c["session_created"]?.jsonPrimitive?.boolean ?: false, c["status"]?.jsonPrimitive?.int ?: 0, c["timed_out"]?.jsonPrimitive?.boolean ?: false, c["code"]?.jsonPrimitive?.content.orEmpty())
            assertEquals(c.s("name"), c.s("answer"), got.name.lowercase())
        }
        for (c in probe["order"]!!.jsonArray.map { it.jsonObject }) {
            val models = c["models"]!!.jsonArray.map { it.jsonObject }.map { m ->
                val kind = m["kind"]!!.jsonPrimitive.content
                RhModel(m["id"]!!.jsonPrimitive.content, kind, m["id"]!!.jsonPrimitive.content, false, audio = m["audio"]?.jsonPrimitive?.boolean ?: false)
            }
            assertEquals(c.s("name"), c["order"]!!.jsonArray.map { it.jsonPrimitive.content }, RtProbe.order(models).map { it.id })
        }
        for (c in probe["paths"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(c.s("chat"), c.s("realtime"), RtProbe.realtimePath(c.s("chat")))
        }
    }

    @Test fun aRealtimeModelIsFoundOnlyFromWhatTheListStates() {
        for (case in each("lists")) {
            val found = parseList(case["body"]!!.toString())!!.models.filter { it.realtime }.map { it.id }
            assertEquals(case.s("name"), case["candidates"]!!.jsonArray.map { it.jsonPrimitive.content }, found)
        }
    }

    @Test fun aChatToolBecomesARealtimeTool() {
        for (case in each("tools")) assertEquals(case.s("name"), case["realtime"], RtWire.tool(case["chat"]!!.jsonObject))
    }

    @Test fun callsWrittenIntoTheWordsAreTakenOut() {
        assertEquals(11, each("written").size)
        for (case in each("written")) {
            val lifted = TextCalls.lift(case.s("text"))
            assertEquals(case.s("name"), case.s("shown"), lifted.text)
            assertEquals(case.s("name"), case["calls"]!!.jsonArray.toList(), lifted.calls.map { c -> buildJsonObject { put("name", c.name); put("arguments", c.args) } })
            // The same in pieces, as the words of the chat model come. Only the blanks beside a block differ.
            if (case.s("text")[0] in ">a") continue
            val u = TextCalls.Unmarked(); val out = StringBuilder(); case.s("text").chunked(3).forEach { out.append(u.add(it)); assertTrue(out.toString(), !("<tool" in out || "<func" in out || "<par" in out)) }
            out.append(u.end()); assertEquals(case.s("name"), case.s("shown").filterNot(Char::isWhitespace), out.toString().replace("</func", "").replace("<tool_ca", "").filterNot(Char::isWhitespace))
        }
    }

    @Test fun aModelIsShownWithoutTheDetailsInBracketsAtItsEnd() {
        assertEquals(6, each("names").size)
        for (case in each("names")) assertEquals(case.s("name"), case.s("shown"), RtWire.shownName(case.s("name")))
    }

    @Test fun theTailIsTheSameBytesApartFromTheTime() {
        val tails = each("tails")
        assertEquals(2, tails.size)
        for (case in tails) assertEquals(case.s("tail"), RtSetup.tail(java.time.LocalDateTime.parse(case.s("now")).atZone(java.time.ZoneId.of(case.s("zone")))))
    }

    @Test fun theSessionAsksForHalfASecondOfSilenceAndForItsAnswers() {
        val td = RtWire.sessionUpdate(RtConfig("", JsonArray(emptyList()), emptyList(), maxRounds = 3))["session"]!!.jsonObject["audio"]!!.jsonObject["input"]!!.jsonObject["turn_detection"]!!.jsonObject
        assertEquals(500, td["silence_duration_ms"]!!.jsonPrimitive.int)
        assertEquals(false, td["create_response"]!!.jsonPrimitive.boolean)
    }

    @Test fun theSessionInstructionsSayThePersonIsSpoken() {
        val frozen = "You are Caboose."
        val c = RtSetup.config(frozen, listOf("user" to "Hi", "assistant" to "Hello."), app.caboose.agent.Budget.forCtx(32_768), null)!!
        assertTrue(c.instructions.startsWith(frozen + "\n\n"))
        assertTrue(c.instructions.endsWith(LiveText.INSTRUCTIONS))
        val sent = RtWire.sessionUpdate(c)["session"]!!.jsonObject["instructions"]!!.jsonPrimitive.content
        assertEquals(c.instructions + LiveText.earlier(c.history), sent)
    }

    @Test fun everySessionHasAskAloneWhateverTheWindow() {
        for (window in listOf(14_628, 131_072)) {
            val c = RtSetup.config("You are Caboose.", listOf("user" to "Hi", "assistant" to "Hello."), app.caboose.agent.Budget.forCtx(window), null)!!
            assertEquals(JsonArray(listOf(RtWire.askTool)), c.tools)
        }
        assertEquals(null, RtSetup.config("x ".repeat(20_000), emptyList(), app.caboose.agent.Budget.forCtx(8_192), null))
    }

    @Test fun theAskToolIsTheSameInBothApps() = assertEquals(cases["ask"], RtWire.askTool)

    /** While a call runs the screen shows the question it runs for, and the person's next line only once it is answered too. */
    @Test fun theNextLineIsNotShownAsTheQuestionThatIsWorkedOn() {
        val all = each("talks").filter { it.s("name").startsWith("words the server heard while a call waits") }
        assertEquals(2, all.size)
        for (case in all) {
            val name = case.s("name"); val talk = RtTalk(config(case["config"]!!.jsonObject)); val during = mutableSetOf<String>()
            for (e in case["events"]!!.jsonArray.map { it.jsonObject }) {
                talk.step(input(e))
                if (talk.asking && talk.question.isNotEmpty()) during += talk.question
                if ("results" in e) assertEquals(name, "Time in Tokyo? And in Lima?", talk.question)
            }
            assertEquals(name, setOf("Time in Tokyo?"), during)
        }
    }

    @Test fun whatTheModelSaysToItsOwnEchoIsNeverShown() {
        val case = each("talks").first { it.s("name").startsWith("an echo the server answered by itself") }
        val talk = RtTalk(config(case["config"]!!.jsonObject))
        for (e in case["events"]!!.jsonArray) { talk.step(input(e.jsonObject)); assertTrue(!talk.said.contains("look that up")) }
    }

    @Test fun wordsCloseToTheAnswerNearWhereItsSoundWasAreItsEcho() {
        assertEquals(14, each("echo").size)
        for (case in each("echo")) assertEquals(case.s("name"), case["echo"]!!.jsonPrimitive.boolean, RtWire.echo(case.s("heard"), case.s("said"), case["at"]!!.jsonPrimitive.int))
    }

    @Test fun wordsOverAnAnswerTheGuardLetThroughAreHeldWhenShortOrWeaklyClose() {
        assertEquals(6, each("heard").size)
        for (case in each("heard")) assertEquals(case.s("name"), case.s("heard_as"),
            RtWire.heard(case.s("heard"), case.s("said"), case["at"]!!.jsonPrimitive.int, case["over"]!!.jsonPrimitive.boolean).name.lowercase())
    }

    @Test fun theGuardSendsWhatItsCaseSays() {
        assertEquals(11, each("guard").size)
        for (case in each("guard")) {
            val g = EchoGuard(); val sent = StringBuilder(); val signals = mutableListOf<String>(); var part = 0
            for (f in case["frames"]!!.jsonArray.map { it.jsonObject }) repeat(f["n"]?.jsonPrimitive?.int ?: 1) {
                val pcm = byteArrayOf(1, 0)
                g.hear(pcm, f["mic"]!!.jsonPrimitive.float, f["out"]!!.jsonPrimitive.float, f["headset"]?.jsonPrimitive?.boolean ?: false)
                    .forEach { sent.append(if (it === pcm || it[0] == 1.toByte()) 'r' else 's') }
                sent.append('|')
                g.signal()?.let { signals += "${it.name.lowercase()} $part" }
                part++
            }
            if ("sent" in case) assertEquals(case.s("name"), case.s("sent"), sent.toString())
            assertEquals(case.s("name"), case["signals"]!!.jsonArray.map { it.jsonPrimitive.content }, signals)
            assertEquals(case.s("name"), case["turns"]!!.jsonPrimitive.boolean, g.turns)
        }
    }

    @Test fun theLevelOfAPartIsItsLoudnessInDbfs() {
        assertEquals(-100f, EchoGuard.db(ByteArray(1_920)), 0f)
        // A square wave at half of full scale.
        val half = ByteArray(1_920) { i -> if (i % 2 == 0) 0 else if (i / 2 % 2 == 0) 0x40 else 0xC0.toByte() }
        assertEquals(-6.02f, EchoGuard.db(half), 0.01f)
    }

    @Test fun aCutAnswerKeepsTheWholeWordsThatWereHeard() {
        for (case in each("cut")) assertEquals(case.s("text"), case.s("kept"), RtWire.kept(case.s("text"), case["played_ms"]!!.jsonPrimitive.long, case["received_ms"]!!.jsonPrimitive.long))
    }

    @Test fun realtimeAskPassesSpokenTrueAndLiveAction() = kotlinx.coroutines.runBlocking {
        val budget = app.caboose.agent.Budget.forCtx(32_768)
        val plan = app.caboose.agent.RtPlan(RtSetup.config("You are Caboose.", emptyList(), budget, null)!!, budget, "You are Caboose.")
        var gotUseTools = false
        var gotAction: app.caboose.agent.Action? = null
        var gotInChat = false
        var gotSpoken: Boolean? = null
        var gotLastContent = ""
        val reply = RtSetup.ask(
            plan = plan,
            chat = "c1",
            question = "What is on my list?",
            inChat = true,
            load = { emptyList() },
            run = { _, history, useTools, action, inChat, spoken, emit ->
                gotUseTools = useTools
                gotAction = action
                gotInChat = inChat
                gotSpoken = spoken
                gotLastContent = history.last().content
                emit(app.caboose.agent.AgentEvent.Text("Milk."))
            },
            emit = {},
        )
        assertEquals("Milk.", reply)
        assertEquals(true, gotUseTools)
        assertEquals(app.caboose.agent.Action.Live, gotAction)
        assertEquals(true, gotInChat)
        assertEquals(true, gotSpoken)
        assertEquals("What is on my list?", gotLastContent)
    }

    /** The voice model hears what was done, not only that something was. */
    @Test fun theAnswerOfAskSaysWhatTheToolsDid() {
        fun step(result: String, risk: String, status: String = "done") = app.caboose.agent.ToolStep("1", "reminder.add", "{}", status, result, risk = risk)
        val all = listOf(step("Nothing found.", "read"), step("Reminder set for Sun 27 Dec 2026, 10:00: Call the dentist\nIt can come late.", "act"), step("You said no.", "act", "denied"), step(app.caboose.surfaces.PhoneStart.pending("start a timer"), "act"))
        assertEquals("OK, it is set.\nReminder set for Sun 27 Dec 2026, 10:00: Call the dentist", RtSetup.withDone("OK, it is set.", all))
        assertEquals("Milk.", RtSetup.withDone("Milk.", all.take(1)))
        val own = "Reminder set for Sun 27 Dec 2026, 10:00: Call the dentist"
        assertEquals("what is the answer already is not said twice", own, RtSetup.withDone(own, all))
        assertEquals("the app says it without the line for the voice model", "OK, it is set.", RtSetup.aloud(RtSetup.withDone("OK, it is set.", all), all))
        assertEquals(own, RtSetup.aloud(own, all)); assertEquals("It did not work.\n\nTry again.", RtSetup.aloud("Error: It did not work.\n\nTry again.", emptyList()))
    }

    @Test fun thePickerRulesMatchTheirSharedCases() {
        val picker = cases["picker"]!!.jsonObject
        for (c in picker["sources"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(c.s("label"), RtPicker.from(c["probed"]!!.jsonPrimitive.boolean))
        }
        fun parse(arr: kotlinx.serialization.json.JsonArray) = arr.map { it.jsonObject }.map { m ->
            RhModel(
                id = m.s("id"), modality = "text", name = m.s("name"), alias = false,
                realtime = m["realtime"]!!.jsonPrimitive.boolean, probed = m["probed"]!!.jsonPrimitive.boolean,
            )
        }
        for (c in picker["options"]!!.jsonArray.map { it.jsonObject }) {
            val got = RtPicker.options(parse(c["models"]!!.jsonArray)).map { it.id }
            assertEquals(c.s("name"), c["ids"]!!.jsonArray.map { it.jsonPrimitive.content }, got)
        }
        for (c in picker["resolve"]!!.jsonArray.map { it.jsonObject }) {
            val models = parse(c["models"]!!.jsonArray)
            val picked = c.s("picked")
            val refused = c["refused"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
            val got = RtPicker.resolve(models, picked, refused)
            val wantModel = c["model"]?.takeUnless { it is kotlinx.serialization.json.JsonNull }?.jsonPrimitive?.contentOrNull
            assertEquals(c.s("name") + " model", wantModel, got.model?.id)
            assertEquals(c.s("name") + " gone", c.s("gone"), got.gone)
            assertEquals(c.s("name") + " note", c.s("note"), got.note)
            assertEquals(c.s("name") + " row", c.s("row"), RtPicker.rowValue(models, picked, got))
        }
        assertEquals(6, picker["refused_line"]!!.jsonArray.size)
        for (c in picker["refused_line"]!!.jsonArray.map { it.jsonObject })
            assertEquals(c.s("name"), c.s("line"), RtPicker.refusedLine(parse(c["models"]!!.jsonArray), c.s("picked"), c["refused"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet(), "turns" in c))
    }

    /** On a server-VAD Talk anytime session, an unknown truncate error stops retries silently without emitting Wait. */
    @Test fun serverVadIgnoresUnknownTruncateAfterOneTry() {
        val talk = RtTalk(RtConfig("You are Caboose.", JsonArray(listOf(RtWire.askTool)), emptyList(), maxRounds = 3, transcribe = "stt"))
        fun json(s: String) = RtIn.Server(Json.parseToJsonElement(s).jsonObject)
        fun send(s: String) = talk.step(json(s))
        send("""{"type":"session.created"}""")
        send("""{"type":"session.updated","session":{"audio":{"input":{"turn_detection":{"type":"server_vad","create_response":false}}}}}""")
        fun turn(u: String, r: String, i: String): List<RtOut> {
            val out = mutableListOf<RtOut>()
            out += send("""{"type":"input_audio_buffer.speech_started","item_id":"$u"}""")
            out += send("""{"type":"input_audio_buffer.speech_stopped","item_id":"$u"}""")
            out += send("""{"type":"input_audio_buffer.committed","item_id":"$u"}""")
            out += talk.step(RtIn.Tail(""))
            out += send("""{"type":"response.created","response":{"id":"$r"}}""")
            out += send("""{"type":"response.output_item.added","response_id":"$r","item":{"id":"$i","type":"message"}}""")
            out += send("""{"type":"response.output_audio.delta","response_id":"$r","item_id":"$i","delta":"AAAA"}""")
            out += send("""{"type":"response.output_audio_transcript.delta","response_id":"$r","item_id":"$i","delta":"One two three four."}""")
            return out
        }
        turn("u1", "r1", "i1")
        talk.step(RtIn.Played(10))
        val firstCut = talk.step(RtIn.Interrupt)
        assertEquals(1, firstCut.filterIsInstance<RtOut.Send>().count { it.event.str("type") == "conversation.item.truncate" })
        send("""{"type":"response.done","response":{"id":"r1","status":"cancelled","output":[]}}""")
        send("""{"type":"input_audio_buffer.speech_started","item_id":"u2"}""")
        send("""{"type":"input_audio_buffer.speech_stopped","item_id":"u2"}""")
        send("""{"type":"input_audio_buffer.committed","item_id":"u2"}""")
        talk.step(RtIn.Tail(""))
        send("""{"type":"response.created","response":{"id":"r2"}}""")
        val errOut = send("""{"type":"error","error":{"type":"invalid_request_error","code":null,"message":"unknown event type: conversation.item.truncate"}}""")
        assertTrue(errOut.none { it is RtOut.Wait || it is RtOut.Failed })
        send("""{"type":"response.output_item.added","response_id":"r2","item":{"id":"i2","type":"message"}}""")
        send("""{"type":"response.output_audio.delta","response_id":"r2","item_id":"i2","delta":"AAAA"}""")
        send("""{"type":"response.output_audio_transcript.delta","response_id":"r2","item_id":"i2","delta":"One two three four."}""")
        talk.step(RtIn.Played(10))
        val secondCut = talk.step(RtIn.Interrupt)
        assertEquals(0, secondCut.filterIsInstance<RtOut.Send>().count { it.event.str("type") == "conversation.item.truncate" })
    }

    /** Two simultaneous ask calls in one response run within MOST_CALLS; a third call is still stopped. */
    @Test fun aTimerAndReminderAskedTogetherAreNotBothRefused() {
        val talk = RtTalk(RtConfig("You are Caboose.", JsonArray(listOf(RtWire.askTool)), emptyList(), maxRounds = 3, transcribe = "stt"))
        fun send(s: String) = talk.step(RtIn.Server(Json.parseToJsonElement(s).jsonObject))
        send("""{"type":"session.created"}""")
        send("""{"type":"session.updated","session":{"audio":{"input":{"turn_detection":{"type":"server_vad","create_response":false}}}}}""")
        send("""{"type":"input_audio_buffer.speech_started","item_id":"u1"}""")
        send("""{"type":"input_audio_buffer.speech_stopped","item_id":"u1"}""")
        send("""{"type":"input_audio_buffer.committed","item_id":"u1"}""")
        talk.step(RtIn.Tail(""))
        send("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"u1","content_index":0,"transcript":"Set a timer for nine minutes and remind me to water the fern at 17:00."}""")
        send("""{"type":"response.created","response":{"id":"r1"}}""")
        val out = send("""{"type":"response.done","response":{"id":"r1","status":"completed","output":[""" +
            """{"type":"function_call","call_id":"c1","name":"ask","arguments":"{\"question\":\"set a timer for nine minutes\"}"},""" +
            """{"type":"function_call","call_id":"c2","name":"ask","arguments":"{\"question\":\"remind me to water the fern at 17:00\"}"}""" +
            """]}}""")
        val calls = out.filterIsInstance<RtOut.Calls>().single().calls
        assertEquals(listOf("c1", "c2"), calls.map { it.callId })
        assertTrue(out.filterIsInstance<RtOut.Send>().none { RtWire.NOT_RUN in it.event.toString() })
        talk.step(RtIn.Results(listOf("c1" to "Error: temporary", "c2" to "Error: temporary")))
        send("""{"type":"response.created","response":{"id":"r2"}}""")
        send("""{"type":"response.output_audio_transcript.delta","response_id":"r2","item_id":"i2","delta":"Trying again."}""")
        val third = send("""{"type":"response.done","response":{"id":"r2","status":"completed","output":[{"type":"function_call","call_id":"c3","name":"ask","arguments":"{\"question\":\"retry\"}"}]}}""")
        assertTrue(third.filterIsInstance<RtOut.Calls>().isEmpty())
        assertTrue(third.filterIsInstance<RtOut.Send>().any { RtWire.NOT_RUN in it.event.toString() })
    }
}
