package app.caboose.automation

import app.caboose.agent.AgentEvent
import app.caboose.agent.Answer
import app.caboose.agent.Gates
import app.caboose.agent.ToolStep
import app.caboose.browser.Act
import app.caboose.browser.Control
import app.caboose.browser.ControlJudge
import app.caboose.net.RhException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenEngineTest {
    private class Phone : ScreenDevice {
        override val ownPkg = "is.roundhouse.caboose"
        var on = true; var lock = false; var stop = true; var overlay = false
        var front = ownPkg
        val did = mutableListOf<String>()
        val told = mutableListOf<String>()
        val screens = HashMap<String, () -> List<ScreenNode>>()
        private var last = emptyList<ScreenNode>()
        override fun connected() = on
        override fun locked() = lock
        override fun apps() = listOf("chat" to "Chat", "com.android.chrome" to "Chrome", "com.android.settings" to "Settings", "hidden" to "Hidden", "other" to "Other")
        override suspend fun showStop(): Boolean { overlay = stop; return stop }
        override fun hideStop() { overlay = false }
        override suspend fun capture(): Front {
            last = screens[front]?.invoke().orEmpty().mapIndexed { i, n -> n.copy(key = i) }
            return Front(front, apps().firstOrNull { it.first == front }?.second ?: front, "", ScreenNode(kids = last))
        }
        override fun launch(pkg: String): Boolean { did += "launch $pkg"; front = pkg; return true }
        var onTap: (String) -> Unit = {}
        override fun tap(key: Int): Boolean { val n = last[key].text; did += "tap $n"; onTap(n); return true }
        override fun type(key: Int, text: String): Boolean { did += "type $text"; return true }
        override fun enter(key: Int): Boolean { did += "enter"; return true }
        override fun scroll(key: Int, down: Boolean) = true
        override fun back(): Boolean { did += "back"; return true }
        override fun tell(title: String, text: String) { told += "$title: $text" }
        override fun toApp(chat: String) { did += "app $chat".trim() }
        val endings = mutableListOf<Ending>()
        var own = false
        override fun ended(e: Ending) { endings += e }
        override fun inFront() = own
        val handlers = HashMap<DirectKind, List<ResolvedHandler>>()
        var directOk = true
        override fun resolve(req: DirectRequest): List<ResolvedHandler> = handlers[req.kind].orEmpty()
        override fun startDirect(req: DirectRequest, pkg: String): Boolean {
            if (!directOk) return false
            did += "direct ${req.kind.id} $pkg"
            return true
        }
    }
    private class Book(d: ScreenData = ScreenData()) : AppBook {
        override val data = MutableStateFlow(d)
        override fun update(f: (ScreenData) -> ScreenData) { data.value = f(data.value) }
    }

    private val phone = Phone()
    private val book = Book(ScreenData(apps = listOf(AppRule("chat", "Chat", AppMode.Allowed), AppRule("com.android.chrome", "Chrome"), AppRule("hidden", "Hidden", AppMode.Off))))
    private var auto = false
    private val eng = ScreenEngine(phone, book, { auto }, { e, s, enter -> judging(); ScreenControl.act(judge, e, s, enter) }, now = { 0 })
    private var judging: () -> Unit = {}
    /** Stands for the decision model. Null: no model answers, and the word lists are all there is. */
    private var model: ((Control) -> Act?)? = { c -> mapOf("Send" to Act.Send, "Senden" to Act.Send)[c.label] }
    private val judge = ControlJudge { c -> model?.let { ControlJudge.Ruling(it(c)) } }
    private var body = "hello"
    private fun btn(t: String) = ScreenNode(cls = "android.widget.Button", text = t, click = true)
    private fun field(hint: String, text: String = "") = ScreenNode(text = text, hint = hint, edit = true)

    init {
        phone.screens["chat"] = { listOf(ScreenNode(text = "Alice"), field("Message", body), btn("Send"), btn("Menu"), btn("More")) }
        phone.screens["com.android.chrome"] = { listOf(btn("Tabs")) }
        phone.screens["other"] = { listOf(ScreenNode(text = "other app secret text")) }
        phone.screens["com.android.settings"] = { listOf(ScreenNode(text = "settings secret text")) }
    }

    private fun num(out: String, label: String) = Regex("\\[(\\d+)] [^:]+: " + Regex.escape(label)).find(out)!!.groupValues[1].toInt()

    /** One chat turn: every call belongs to the same job, as in the agent loop. */
    private fun turn(task: ScreenTask = ScreenTask("say hello"), block: suspend Turn.() -> Unit) = runTest { Turn(this, task).apply { block(); job.complete() } }
    private inner class Turn(val scope: TestScope, val task: ScreenTask) {
        val job = Job()
        suspend fun act(c: ScreenCall) = eng.act(job, task, c)
        suspend fun open(app: String) = act(ScreenCall("open", app))
        suspend fun tap(n: Int) = act(ScreenCall("tap", element = n))
        fun later(c: ScreenCall) = scope.async { runCatching { act(c) } }
        suspend fun card() = eng.ui.first { it.card != null }.card!!
        suspend fun mode(m: ScreenMode) = eng.ui.first { it.mode == m }
    }
    private suspend fun fails(part: String, f: suspend () -> Unit) { val e = runCatching { f() }.exceptionOrNull(); assertTrue("$e", e?.message?.contains(part) == true) }

    @Test fun anAllowedAppOpensWithoutACardAndIsRead() = turn {
        val out = open("Chat")
        assertTrue(out.startsWith("Opened Chat.")); assertTrue(out.contains("Alice")); assertTrue(phone.overlay)
        assertNull(eng.ui.value.card); assertEquals(1, eng.ui.value.step)
    }

    @Test fun nothingWorksBeforeAnAppIsOpenAndNoOverlayFlashes() = turn { fails("Use action open") { act(ScreenCall("read")) }; assertFalse(phone.overlay) }

    @Test fun noStopButtonMeansNoTask() = turn { phone.stop = false; fails("stop button") { open("Chat") }; assertTrue(phone.did.isEmpty()) }

    @Test fun offHiddenBlockedAndLockedAreRefused() = turn {
        fails("no app called") { open("Hidden") }; fails("no app called") { open("Nothing") }; fails("never available") { open("Settings") }
        assertTrue(phone.did.isEmpty())
        phone.on = false; fails("off in Android") { open("Chat") }
    }

    @Test fun aLockedPhoneStartsNothing() = turn { phone.lock = true; fails("locked") { open("Chat") } }

    @Test fun anAskFirstAppAsksOncePerTask() = turn(ScreenTask("find my tab", browser = true)) {
        val r = later(ScreenCall("open", "Chrome"))
        val c = card()
        assertEquals("USE CHROME - NEEDS YOUR OK", c.title); assertEquals(listOf("Task: find my tab"), c.lines); assertEquals(listOf("no", "browser", "always", "once"), c.choices.map { it.id })
        assertTrue(phone.did.isEmpty())
        eng.answer("once"); assertTrue(r.await().isSuccess)
        assertTrue(open("Chrome").startsWith("Opened"))
        assertEquals(AppMode.Ask, ScreenRules.rule(book.data.value, "com.android.chrome")!!.mode)
    }

    @Test fun declineAndOwnBrowserDoNotOpenTheApp() = turn(ScreenTask(browser = true)) {
        var r = later(ScreenCall("open", "Chrome")); card(); eng.answer("no")
        assertTrue(r.await().exceptionOrNull()!!.message!!.contains("declined"))
        r = later(ScreenCall("open", "Chrome")); card(); eng.answer("browser")
        assertTrue(r.await().getOrThrow().contains("own browser"))
        assertTrue(phone.did.isEmpty())
    }

    /** Red while auto mode asked about an app that is not on the list. */
    @Test fun autoModeAnswersForEveryAppThatMayBeUsed() = turn {
        auto = true
        assertTrue(open("Chrome").startsWith("Opened Chrome")); assertTrue(open("Other").startsWith("Opened Other"))
        assertNull(eng.ui.value.card); assertNull("for the task, and not on the list", ScreenRules.rule(book.data.value, "other"))
        fails("never available") { open("Settings") }; fails("no app called") { open("Hidden") }
        auto = false
        assertTrue("still for this task", open("Other").startsWith("Opened Other"))
    }

    @Test fun aTransferAsksAlsoInAutoMode() = turn {
        auto = true; body = "DE89 3704 0044 0532 0130 00"
        phone.onTap = { body = if (body == "hello") "" else "hello" }
        val n = num(open("Chat"), "Send")
        val r = later(ScreenCall("tap", element = n))
        assertTrue(card().lines.contains("Message: DE89 3704 0044 0532 0130 00")); assertFalse(phone.did.contains("tap Send"))
        eng.answer("once"); assertTrue(r.await().isSuccess)
        tap(num(act(ScreenCall("read")), "Send")); assertEquals(2, phone.did.count { it == "tap Send" })
    }

    @Test fun anAppThatIsNotOnTheListAsksWithoutAutoMode() = turn {
        val r = later(ScreenCall("open", "Other"))
        assertEquals("OPEN ANOTHER APP", card().title)
        eng.answer("always"); r.await()
        assertEquals(AppMode.Allowed, ScreenRules.rule(book.data.value, "other")!!.mode)
    }

    @Test fun sendingShowsTheTextAndWaits() = turn {
        val n = num(open("Chat"), "Send")
        val r = later(ScreenCall("tap", element = n))
        val c = card()
        assertTrue(c.lines.contains("Message: hello")); assertTrue(c.lines.contains("Button: Send")); assertFalse(phone.did.contains("tap Send"))
        eng.answer("once"); assertTrue(r.await().isSuccess)
        assertTrue(phone.did.contains("tap Send")); assertEquals(listOf("send in Chat"), eng.ui.value.sent)
    }

    @Test fun aSendButtonInAnotherLanguageAsks() = turn {
        phone.screens["chat"] = { listOf(field("Nachricht", "hallo"), btn("Senden"), btn("Zurück")) }
        val out = open("Chat")
        tap(num(out, "Zurück")); assertNull(eng.ui.value.card)
        val r = later(ScreenCall("tap", element = num(out, "Senden")))
        assertEquals("SEND - NEEDS YOUR OK", card().title); assertFalse(phone.did.contains("tap Senden"))
        eng.answer("no"); r.await()
    }

    @Test fun withoutAModelAnUnknownButtonAsksAndAKnownOneKeepsItsName() = turn {
        model = null
        val out = open("Chat")
        var r = later(ScreenCall("tap", element = num(out, "Menu")))
        assertEquals("UNCLEAR CONTROL - NEEDS YOUR OK", card().title); eng.answer("once"); assertTrue(r.await().isSuccess)
        r = later(ScreenCall("tap", element = num(out, "Send")))
        assertEquals("SEND - NEEDS YOUR OK", card().title); eng.answer("no"); r.await()
    }

    @Test fun aScreenThatChangedWhileItWasJudgedIsNotPressed() = turn {
        val n = num(open("Chat"), "Menu")
        judging = { body = "something else" }
        assertTrue(tap(n).startsWith("Error: the screen changed")); assertFalse(phone.did.contains("tap Menu"))
    }

    @Test fun autoModeNeedsNoAnswerFromTheUserAndStillSaysWhatWasDone() = turn {
        auto = true; model = null; phone.onTap = { body = "" }
        val out = open("Chat"); tap(num(out, "Send")); tap(num(out, "More"))
        assertNull(eng.ui.value.card); assertEquals(listOf("send in Chat", "an unclear tap in Chat"), eng.ui.value.sent)
    }

    @Test fun aChangedValueIsAskedAgainAndThenDropped() = turn {
        val n = num(open("Chat"), "Send")
        val r = later(ScreenCall("tap", element = n))
        val first = card(); body = "send me money"; eng.answer("once")
        val second = eng.ui.first { it.card != null && it.card != first }.card!!
        assertTrue(second.lines.contains("Message: send me money"))
        body = "changed again"; eng.answer("once")
        assertTrue(r.await().getOrThrow().startsWith("Error: the screen changed")); assertFalse(phone.did.contains("tap Send"))
    }

    @Test fun alwaysInThisAppStopsAsking() = turn {
        phone.onTap = { body += "!" }
        val n = num(open("Chat"), "Send")
        val r = later(ScreenCall("tap", element = n)); card(); eng.answer("always"); r.await()
        assertTrue(ScreenRules.rule(book.data.value, "chat")!!.trusted)
        act(ScreenCall("tap", element = n)); assertEquals(2, phone.did.count { it == "tap Send" })
    }

    @Test fun anOldNumberStillMeansTheOldElement() = turn {
        val one = open("Chat"); val menu = num(one, "Menu")
        val two = act(ScreenCall("read"))
        assertNotEquals(menu, num(two, "Menu"))
        tap(menu); assertTrue(phone.did.contains("tap Menu"))
    }

    @Test fun secretsAreNotTyped() = turn {
        // The sign-in moment is the user's first; after hand back the field is still refused.
        phone.screens["chat"] = { listOf(ScreenNode(hint = "Password", edit = true, password = true), btn("Help")) }
        val r = later(ScreenCall("open", "Chat")); eng.ui.first { it.attention == Attention.SignIn }
        assertTrue(phone.told.single().startsWith("Caboose needs you")); eng.handBack()
        val out = r.await().getOrThrow()
        fails("for the user") { act(ScreenCall("type", element = num(out, "password, hidden"), text = "x")) }
        fails("for the user") { act(ScreenCall("enter", element = num(out, "password, hidden"))) }
        assertFalse(phone.did.any { it.startsWith("type") || it == "enter" })
    }

    @Test fun aTouchPausesAndTheOldChoiceIsDropped() = turn {
        val n = num(open("Chat"), "Menu")
        eng.touched(); phone.front = "other"
        val r = later(ScreenCall("tap", element = n)); scope.testScheduler.advanceTimeBy(60_000); assertTrue(r.isActive)
        eng.handBack()
        val out = r.await().getOrThrow()
        assertTrue(out.startsWith("The user used the phone")); assertTrue(out.contains("Alice")); assertFalse(phone.did.contains("tap Menu")); assertEquals("chat", phone.front)
    }

    @Test fun stopCancelsAWaitingCardAndHoldsForTheTurn() = turn {
        val n = num(open("Chat"), "Send")
        val r = later(ScreenCall("tap", element = n)); card(); eng.stop()
        assertTrue(r.await().exceptionOrNull()!!.message!!.contains("stopped")); assertFalse(phone.overlay); assertFalse(phone.did.contains("tap Send")); assertTrue(phone.did.contains("app"))
        assertEquals(listOf("Stopped: Stopped. 2 steps done. Nothing was sent."), phone.told)
        fails("stopped screen control") { open("Chat") }
    }

    @Test fun revokingStopsAndExplains() = turn {
        open("Chat"); phone.on = false; eng.revoked()
        assertEquals(ScreenMode.Off, eng.ui.value.mode); assertFalse(phone.overlay); assertTrue(phone.told.single().contains("Turn it on to continue"))
        fails("off in Android") { act(ScreenCall("read")) }
    }

    @Test fun theTaskEndsWithTheTurnAndTheNextOneAsksAgain() {
        turn { val r = later(ScreenCall("open", "Chrome")); card(); eng.answer("once"); r.await() }
        assertEquals(ScreenMode.Done, eng.ui.value.mode); assertFalse(phone.overlay); assertTrue(phone.told.single().startsWith("Caboose is finished"))
        turn { val r = later(ScreenCall("open", "Chrome")); card(); eng.answer("no"); r.await() }
    }

    @Test fun aCancelledTurnIsAStop() = turn { open("Chat"); job.cancel(); assertEquals(ScreenMode.Stopped, eng.ui.value.mode); assertFalse(phone.overlay) }

    @Test fun aTemporaryChatLeavesNoNotice() = turn(ScreenTask(quiet = true)) { open("Chat"); eng.stop(); assertTrue(phone.told.isEmpty()) }

    @Test fun theEndIsSaidOverTheOtherApp() {
        turn(ScreenTask(chat = "c1")) { open("Chat"); eng.answered("another chat"); eng.answered("c1") }
        assertEquals(listOf(Ending.Answer), phone.endings); assertFalse(phone.overlay)
        eng.openChat(); assertEquals("app c1", phone.did.last())
    }

    @Test fun aTurnWithoutAnAnswerDoesNotPromiseOne() {
        turn(ScreenTask(chat = "c1")) { open("Chat") }
        assertEquals(listOf(Ending.NoAnswer), phone.endings); assertTrue(phone.told.single().contains("no answer"))
    }

    @Test fun aCancelledTurnSaysStopped() = turn { open("Chat"); job.cancel(); assertEquals(listOf(Ending.Stopped), phone.endings) }

    @Test fun nothingIsSaidOverCabooseItself() {
        turn { open("Chat"); phone.own = true; eng.answered("") }
        assertTrue(phone.endings.isEmpty())
        phone.own = false; turn { open("Chat"); eng.stop(); assertTrue(phone.endings.isEmpty()); assertTrue("app" in phone.did) }
    }

    @Test fun aQuestionInTheChatShowsOverTheOtherApp() = turn(ScreenTask(chat = "c1")) {
        open("Chat"); eng.question("another chat", true); assertFalse(eng.ui.value.question)
        eng.question("c1", true); assertTrue(eng.ui.value.question); assertTrue(phone.told.single().startsWith("Caboose needs you"))
        eng.touched(); assertEquals(ScreenMode.Running, eng.ui.value.mode)
        eng.question("c1", false); eng.touched(); assertEquals(ScreenMode.Yours, eng.ui.value.mode)
    }

    /** One reply holds the screen and asks in the chat for something else. */
    @Test fun stopAlsoAnswersTheQuestionInTheChat() = runTest {
        val gate = AgentEvent.Gate(ToolStep("1", "alarm.set", "{}", "waiting"), "Set an alarm", CompletableDeferred())
        val shown = CompletableDeferred<Unit>()
        val reply = async {
            eng.act(currentCoroutineContext().job, ScreenTask(chat = "c1"), ScreenCall("open", "Chat"))
            Gates.ask(gate) { shown.complete(Unit) }
        }
        shown.await(); eng.stop()
        assertEquals(false, withTimeoutOrNull(1_000) { reply.await() }); assertEquals(Answer.Stopped, gate.answer)
        reply.cancel()
    }

    @Test fun aTemporaryChatIsNotOpenedById() { turn(ScreenTask(quiet = true, chat = "t1")) { open("Chat") }; eng.openChat(); assertEquals("app", phone.did.last()) }

    @Test fun oneChatAtATime() = turn { open("Chat"); fails("Another chat") { eng.act(Job(), task, ScreenCall("open", "Chat")) } }

    @Test fun anotherAppInFrontIsNotRead() = turn {
        val n = num(open("Chat"), "Menu")
        phone.onTap = { phone.front = "other" }
        val out = tap(n)
        assertTrue(out, out.contains("Other, which this task may not use")); assertFalse(out.contains("secret text"))
        phone.front = "com.android.settings"
        val s = act(ScreenCall("read")); assertFalse(s.contains("secret text")); assertFalse(s.contains("Settings"))
        phone.front = "hidden"; assertFalse(act(ScreenCall("read")).contains("Hidden"))
    }

    @Test fun twoStepsWithNoChangeAskTheUser() = turn {
        val out = open("Chat"); tap(num(out, "Menu"))
        val r = later(ScreenCall("tap", element = num(out, "More")))
        eng.ui.first { it.attention == Attention.Stuck }; eng.handBack()
        assertTrue(r.await().getOrThrow().contains("had not changed"))
    }

    @Test fun argumentsAreReadLoosely() {
        fun c(s: String) = ScreenTool.call(kotlinx.serialization.json.Json.parseToJsonElement(s) as kotlinx.serialization.json.JsonObject)
        assertEquals(ScreenCall("tap", element = 3), c("""{"action":"TAP","element":"[3]"}""")); assertEquals(3, c("""{"action":"tap","element":3.0}""").element)
        assertFalse(c("""{"action":"scroll","direction":"up"}""").down)
        assertEquals(ScreenCall("open", app = "Maps", route = "maps", target = "12 Harbour Road"), c("""{"action":"open","app":"Maps","route":"maps","target":"12 Harbour Road"}"""))
        assertThrows(RhException::class.java) { c("""{"action":"explode"}""") }
    }

    @Test fun directViewRouteOpensWithoutCardOrScreenRead() = turn {
        phone.handlers[DirectKind.Maps] = listOf(ResolvedHandler("com.example.maps", "Maps", isDefault = true))
        val out = act(ScreenCall("open", app = "Maps", route = "maps", target = "12 Harbour Road"))
        assertEquals("Opened Maps at 12 Harbour Road (direct route).", out)
        assertEquals(listOf("direct maps com.example.maps"), phone.did)
        assertNull(eng.ui.value.card)
        assertEquals(RouteKind.Direct, eng.ui.value.route?.kind)
        assertEquals("Opened Maps at 12 Harbour Road", eng.ui.value.route?.line)
        assertEquals(ScreenStep("Direct route", "Opened Maps at 12 Harbour Road", "done", 0), eng.ui.value.trace.single())
        assertTrue(eng.ui.value.cardDone)
        assertEquals("DONE", eng.ui.value.cardTag)
        assertFalse(eng.ui.value.showStop)
        fails("Use action open") { act(ScreenCall("read")) }
        eng.answered("")
    }.also {
        assertEquals(listOf(Ending.Answer), phone.endings)
        assertEquals(ScreenMode.Done, eng.ui.value.mode)
        assertTrue(eng.ui.value.showCard())
        assertEquals("DONE", eng.ui.value.cardTag)
        assertFalse(eng.ui.value.showStop)
    }

    @Test fun directSendRouteAsksOnceThenHonorsTrustAndAuto() = turn {
        phone.handlers[DirectKind.Mail] = listOf(ResolvedHandler("com.example.mail", "Mail", isDefault = true))
        val r1 = later(ScreenCall("open", route = "mail", target = "sam@example.com", subject = "Arrival", text = "At 6"))
        val c = card()
        assertEquals("COMPOSE MAIL - NEEDS YOUR OK", c.title)
        assertTrue(c.lines.contains("To: sam@example.com"))
        assertTrue(phone.did.isEmpty())
        eng.answer("once")
        assertTrue(r1.await().getOrThrow().contains("Opened Mail to compose mail to sam@example.com (direct route)."))
        assertEquals(listOf("opened mail draft in Mail"), eng.ui.value.sent)

        val r2 = later(ScreenCall("open", route = "mail", target = "sam@example.com"))
        card(); eng.answer("always"); assertTrue(r2.await().isSuccess)
        assertTrue(ScreenRules.rule(book.data.value, "com.example.mail")!!.trusted)

        // Subsequent calls to trusted app skip the approval card.
        assertTrue(act(ScreenCall("open", route = "mail", target = "sam@example.com")).contains("direct route"))
        assertEquals(3, phone.did.count { it == "direct mail com.example.mail" })
    }

    @Test fun decliningDirectRouteDoesNotFallBackToScreen() = turn {
        phone.handlers[DirectKind.Dial] = listOf(ResolvedHandler("chat", "Chat", isDefault = true))
        val r = later(ScreenCall("open", app = "Chat", route = "dial", target = "+49305550199"))
        assertEquals("DIAL - NEEDS YOUR OK", card().title)
        eng.answer("no")
        val err = r.await().exceptionOrNull()!!
        assertTrue(err.message!!.contains("declined"))
        assertTrue(phone.did.isEmpty())
        assertEquals("declined", eng.ui.value.trace.single().state)
    }

    @Test fun directRouteAutoModeSkipsCardAndRecordsSent() = turn {
        auto = true
        phone.handlers[DirectKind.Message] = listOf(ResolvedHandler("chat", "Chat", isDefault = true))
        val out = act(ScreenCall("open", route = "message", target = "+49305550199", text = "Hello"))
        assertEquals("Opened Chat to compose message to +49305550199 (direct route).", out)
        assertNull(eng.ui.value.card)
        assertEquals(listOf("opened message draft in Chat"), eng.ui.value.sent)
    }

    @Test fun unresolvableDirectRouteFallsBackToScreenWithRouteMarker() = turn {
        val out = act(ScreenCall("open", app = "Chat", route = "maps", target = "12 Harbour Road"))
        assertTrue(out.startsWith("No direct route resolved. Used the screen: opened Chat."))
        assertTrue(out.contains("Alice"))
        assertEquals(RouteKind.Fallback, eng.ui.value.route?.kind)
        assertTrue(eng.ui.value.route!!.line.startsWith("Used the screen"))
        assertEquals(listOf("No app opens this directly", "Used the screen: Open Chat"), eng.ui.value.trace.map { it.label() })
        assertEquals(listOf("done", "done"), eng.ui.value.trace.map { it.state })
    }

    @Test fun failedDirectLaunchFallsBackToScreen() = turn {
        phone.handlers[DirectKind.Url] = listOf(ResolvedHandler("chat", "Chat", isDefault = true))
        phone.directOk = false
        val out = act(ScreenCall("open", app = "Chat", route = "url", target = "https://example.org"))
        assertTrue(out.startsWith("Direct route failed. Used the screen: opened Chat."))
        assertEquals(RouteKind.Fallback, eng.ui.value.route?.kind)
        assertEquals(listOf("Direct route failed", "Used the screen: Open Chat"), eng.ui.value.trace.map { it.label() })
        assertEquals(listOf("failed", "done"), eng.ui.value.trace.map { it.state })
    }

    @Test fun directRouteWithoutAppFailsCleanlyWhenNoHandlerResolves() = turn {
        fails("No installed app") { act(ScreenCall("open", route = "maps", target = "12 Harbour Road")) }
        assertEquals("failed", eng.ui.value.trace.single().state)
        assertEquals("No app opens this directly", eng.ui.value.trace.single().label())
        assertTrue(phone.did.isEmpty())
    }
}
