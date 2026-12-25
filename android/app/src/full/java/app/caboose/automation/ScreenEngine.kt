package app.caboose.automation

import app.caboose.agent.Gates
import app.caboose.browser.Act
import app.caboose.net.RhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The phone as the engine sees it. The accessibility service is one; tests use another. Node keys are those of the last [capture]. */
interface ScreenDevice {
    val ownPkg: String
    fun connected(): Boolean
    fun locked(): Boolean
    /** Package to name, for every app with a launcher icon. */
    fun apps(): List<Pair<String, String>>
    /** Draws the stop control. False when Android refused, and then the task must not start. */
    suspend fun showStop(): Boolean
    fun hideStop()
    suspend fun capture(): Front?
    fun launch(pkg: String): Boolean
    fun tap(key: Int): Boolean
    fun type(key: Int, text: String): Boolean
    fun enter(key: Int): Boolean
    fun scroll(key: Int, down: Boolean): Boolean
    fun back(): Boolean
    /** A notification: the task stopped, finished, was cut off or needs the user. */
    fun tell(title: String, text: String)
    /** Says for a moment how the task ended. A tap calls [ScreenEngine.openChat]. */
    fun ended(e: Ending)
    /** Caboose itself is on the screen, so the chat already shows what there is to say. */
    fun inFront(): Boolean
    /** Brings Caboose to the front, at [chat] unless it is blank. */
    fun toApp(chat: String)
    /** Resolves activities from Android's PackageManager for a direct intent or deep link. */
    fun resolve(req: DirectRequest): List<ResolvedHandler> = emptyList()
    /** Launches a resolved direct route for [pkg] without using screen control. */
    fun startDirect(req: DirectRequest, pkg: String): Boolean = false
}

/** One call of the tool, already read from its arguments. */
data class ScreenCall(
    val action: String, val app: String = "", val element: Int? = null, val text: String = "", val down: Boolean = true,
    val route: String = "", val target: String = "", val subject: String = "", val time: String = "",
)

/** What the app knows about the request. [chat] asked for it. [browser]: Caboose's own browser could do it. [quiet]: a temporary chat, which leaves no closing notice. */
data class ScreenTask(val words: String = "", val browser: Boolean = false, val quiet: Boolean = false, val chat: String = "")

/**
 * Drives one app at a time for one turn of one chat. Stop, pause and the answers to cards are plain methods that the
 * overlay, the notification and the chat call; nothing the screen or the model says can reach them.
 */
class ScreenEngine(
    private val dev: ScreenDevice, private val book: AppBook, private val auto: () -> Boolean,
    /** What a tap, or Enter when the last value is true, does on that screen. Null when it only opens, reads or moves. */
    private val judge: suspend (ScreenEl, Shot, Boolean) -> Act?,
    private val pollMs: Long = 250, private val now: () -> Long = System::currentTimeMillis,
) {
    private val _ui = MutableStateFlow(ScreenUi())
    val ui: StateFlow<ScreenUi> get() = _ui
    private fun on(e: ScreenEvent) = _ui.update { it.on(e) }

    private val lock = Mutex()
    @Volatile private var owner: Job? = null
    @Volatile private var signal = CompletableDeferred<Unit>()
    @Volatile private var pending: CompletableDeferred<String>? = null
    private var task = ScreenTask()
    private var target: Pair<String, String>? = null
    /** Apps the user allowed for this task. */
    private val allowed = HashSet<String>()
    /** Elements of the last few screens by the number the agent was shown. Numbers never repeat within a task. */
    private val shown = LinkedHashMap<Int, ScreenEl>()
    private var next = 1
    /** The kind of moment the user last handed back from, so that it is not raised again while it is still on screen. */
    private var handled: Attention? = null
    private var still = 0
    private var answered = false
    private var directUsed = false

    // ---- the user's controls ----

    fun stop(toApp: Boolean = true) = end(ScreenEvent.Stop, "Stopped", toApp)
    /** The service was switched off in Android, or the system took it away. */
    fun revoked() = end(ScreenEvent.Revoked, "Screen control is off", false)

    private fun end(e: ScreenEvent, title: String, toApp: Boolean) {
        val was = _ui.value.mode.active
        on(e)
        if (!was || _ui.value.mode.active) return
        signal.complete(Unit)
        pending?.complete("no")
        if (e == ScreenEvent.Stop) Gates.stop(owner)
        dev.hideStop()
        if (!task.quiet) dev.tell(title, _ui.value.endLine())
        if (toApp) openChat() else if (e == ScreenEvent.Stop && target != null && !dev.inFront()) dev.ended(Ending.Stopped)
    }

    /** Caboose, at the chat of the last task. A temporary chat is the one that is open, or it is gone. */
    fun openChat() = dev.toApp(if (task.quiet) "" else task.chat)

    /** The chat asks the user something while the task is in another app, or has its answer. */
    fun question(chat: String, open: Boolean) {
        if (owner == null || task.chat != chat) return
        on(ScreenEvent.Question(open))
        if (open && _ui.value.question && !dev.inFront()) dev.tell("Caboose needs you", "A question is waiting in the chat.")
    }
    /** The turn of [chat] wrote its answer. */
    fun answered(chat: String) { if (owner != null && task.chat == chat) answered = true }

    fun touched() = on(ScreenEvent.Touched)
    fun touchedOutside(at: Long) = on(ScreenEvent.Outside(at))
    fun chose(at: Long) = on(ScreenEvent.Chose(at))
    fun takeOver() = on(ScreenEvent.TakeOver)
    fun handBack() = on(ScreenEvent.HandBack)
    fun answer(id: String) { pending?.complete(id) }

    /** The turn that owned the screen is over. */
    private fun finish(job: Job, cancelled: Boolean) {
        if (owner !== job) return
        if (cancelled) stop(toApp = false)
        val was = _ui.value.mode.active
        on(ScreenEvent.Finish)
        // A task that never got into an app has nothing to report.
        val used = target != null || directUsed
        owner = null; target = null; directUsed = false
        if (!was) return
        dev.hideStop()
        if (!used) return
        if (!task.quiet) dev.tell("Caboose is finished", _ui.value.endLine() + if (answered) " Open Caboose for the answer." else " There is no answer. Open Caboose to see why.")
        if (!dev.inFront()) dev.ended(if (answered) Ending.Answer else Ending.NoAnswer)
    }

    // ---- one step of the agent ----

    suspend fun act(job: Job, t: ScreenTask, c: ScreenCall): String {
        if (!dev.connected()) throw RhException("Screen control is off in Android. The user can turn it on in Settings, Screen control.")
        if (owner != null && owner !== job) throw RhException("Another chat is using the screen. Try again when it has finished.")
        return lock.withLock {
            if (owner !== job) {
                if (c.action != "open") throw RhException(NO_APP)
                begin(job, t)
            }
            check()
            coroutineScope {
                val work = async { step(c) }
                val h = signal.invokeOnCompletion { work.cancel(CancellationException("stopped")) }
                try { work.await() }
                catch (e: CancellationException) { check(); throw e }
                finally { h.dispose() }
            }
        }
    }

    private suspend fun begin(job: Job, t: ScreenTask) {
        if (dev.locked()) throw RhException("The phone is locked. Ask the user to unlock it.")
        signal = CompletableDeferred(); pending = null; task = t; target = null
        allowed.clear(); shown.clear(); next = 1; handled = null; still = 0; answered = false; directUsed = false
        if (!dev.showStop()) throw RhException("The stop button could not be shown, so nothing was started.")
        on(ScreenEvent.Begin(now(), t.chat))
        owner = job
        job.invokeOnCompletion { finish(job, it is CancellationException) }
    }

    private fun check() {
        when (_ui.value.mode) {
            ScreenMode.Stopped -> throw RhException("The user stopped screen control. ${_ui.value.endLine()} Do not use it again in this reply.")
            ScreenMode.Off -> throw RhException("Screen control was turned off in Android. ${_ui.value.endLine()}")
            else -> Unit
        }
    }

    private suspend fun step(c: ScreenCall): String {
        // A pause ends here. What the agent wanted may no longer fit, so it only looks and is told to choose again.
        if (!clear() && c.action != "open" && c.action != "read") return resumed()
        return when (c.action) {
            "open" -> open(c)
            "read" -> { needApp(); timed("Read", target!!.second) { look() } }
            "tap" -> press(c, "Tap")
            "enter" -> press(c, "Enter")
            "type" -> type(c)
            "scroll" -> scroll(c.down)
            "back" -> back()
            else -> throw RhException("Unknown action. Use open, read, tap, type, enter, scroll or back.")
        }
    }

    private fun needApp() = target ?: throw RhException(NO_APP)

    /** True when the agent may act now. False after it had to wait for the user to hand back. */
    private suspend fun clear(): Boolean {
        check()
        if (_ui.value.mode != ScreenMode.Yours) return true
        _ui.first { it.mode != ScreenMode.Yours }
        check()
        return false
    }

    private suspend fun resumed(): String {
        toFront()
        return "The user used the phone while Caboose was paused. Nothing was done. Choose again from this screen.\n" + look()
    }

    private suspend fun timed(verb: String, what: String, body: suspend () -> String): String {
        on(ScreenEvent.Step(verb, what))
        val t0 = now()
        try { return body().also { on(ScreenEvent.StepEnd("done", now() - t0)) } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { on(ScreenEvent.StepEnd(if (e is Declined) "declined" else "failed", now() - t0)); throw e }
    }

    private class Declined(message: String) : Exception(message)
    /** The call did nothing because the screen moved. The agent gets the new screen instead of a bare error. */
    private suspend fun moved(): String = "Error: the screen changed, so nothing was done. Choose again from this screen.\n" + look()

    // ---- opening an app ----

    private suspend fun open(c: ScreenCall): String {
        val direct = ScreenIntents.parse(c)
        if (direct != null) return tryDirect(direct, c.app)
        return openScreen(c.app, null)
    }

    private suspend fun tryDirect(req: DirectRequest, preferredApp: String): String {
        on(ScreenEvent.Step("Direct route", ScreenIntents.attemptLabel(req)))
        val t0 = now()
        val picked = try {
            ScreenIntents.pick(dev.resolve(req), preferredApp, dev.apps(), book.data.value, dev.ownPkg)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            on(ScreenEvent.StepEnd("failed", now() - t0))
            throw e
        }
        if (picked == null) {
            if (preferredApp.isBlank()) {
                on(ScreenEvent.StepEnd("failed", now() - t0, verb = "No app opens this directly", target = ""))
                throw RhException("No installed app could handle that direct route.")
            }
            on(ScreenEvent.StepEnd("done", now() - t0, verb = "No app opens this directly", target = ""))
            return openScreen(preferredApp, "No direct route resolved")
        }
        if (req.kind.asks && !auto() && ScreenRules.rule(book.data.value, picked.pkg)?.trusted != true) {
            val choice = try {
                ask(ScreenIntents.card(req, picked))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                on(ScreenEvent.StepEnd("failed", now() - t0))
                throw e
            }
            when (choice) {
                "once" -> Unit
                "always" -> book.update { d -> ScreenRules.trust(ScreenRules.add(d, picked.pkg, picked.label), picked.pkg, true) }
                else -> {
                    on(ScreenEvent.StepEnd("declined", now() - t0))
                    throw Declined("The user declined. Do not try to do this another way.")
                }
            }
        }
        clear()
        if (!dev.startDirect(req, picked.pkg)) {
            on(ScreenEvent.StepEnd("failed", now() - t0, verb = "Direct route failed", target = ""))
            if (preferredApp.isBlank()) throw RhException("${picked.label} could not open that direct route.")
            return openScreen(preferredApp, "Direct route failed")
        }
        directUsed = true
        val summary = ScreenIntents.summary(req, picked.label)
        if (req.kind.asks) on(ScreenEvent.Acted(ScreenIntents.acted(req, picked.label)))
        on(ScreenEvent.Using(picked.label))
        on(ScreenEvent.Route(ScreenRoute(RouteKind.Direct, summary)))
        on(ScreenEvent.StepEnd("done", now() - t0, target = summary))
        return "$summary (direct route)."
    }

    private suspend fun openScreen(name: String, fallbackReason: String?): String {
        if (name.isBlank()) throw RhException("Say which app to open.")
        val app = ScreenRules.match(dev.apps(), name)
        val rule = app?.let { ScreenRules.rule(book.data.value, it.first) }
        // An app that is off and one that is not there read the same: the agent is not told the app exists.
        if (app == null || rule?.mode == AppMode.Off) throw RhException("There is no app called \"${name.take(40)}\" that Caboose can use.")
        if (ScreenPolicy.blocked(app.first, app.second, dev.ownPkg)) throw RhException("${app.second} is never available to screen control.")
        val verb = if (fallbackReason != null) "Used the screen" else "Open"
        val what = if (fallbackReason != null) "Open ${app.second}" else app.second
        return timed(verb, what) {
            if (!permit(app, rule)) return@timed "The user chose Caboose's own browser for this. Use the browser tools if this chat has them, otherwise say what you would need. Do not open ${app.second}."
            clear()
            target = app; on(ScreenEvent.Using(app.second))
            on(ScreenEvent.Route(ScreenRoute(if (fallbackReason != null) RouteKind.Fallback else RouteKind.Screen, if (fallbackReason != null) "Used the screen. $fallbackReason." else "Used the screen.")))
            if (!dev.launch(app.first)) throw RhException("${app.second} could not be opened.")
            waitFor(app.first)
            if (fallbackReason != null) "$fallbackReason. Used the screen: opened ${app.second}.\n" + look()
            else "Opened ${app.second}.\n" + look()
        }
    }

    /** Debug builds only: display a synthetic [ScreenUi] state for layout and screenshot checks. */
    internal fun debugSeed(ui: ScreenUi) { _ui.value = ui }

    /** False when the user would rather have Caboose's own browser. Declining throws. */
    private suspend fun permit(app: Pair<String, String>, rule: AppRule?): Boolean {
        if (app.first in allowed || rule?.mode == AppMode.Allowed) return true
        // Auto mode answers for this task, also for an app that is not on the list, and adds none to it. What may never be used is refused before.
        if (auto()) { allowed += app.first; return true }
        val web = ScreenPolicy.isBrowser(app.first)
        val honest = if (web) "Android does not let Caboose control ${app.second} directly. " else ""
        val card = ScreenCard(
            if (rule == null) "OPEN ANOTHER APP" else "USE ${app.second.uppercase()} - NEEDS YOUR OK", app.second,
            listOfNotNull(task.words.takeIf { it.isNotBlank() }?.let { "Task: " + it.take(160) }, if (rule == null) "The task wants to use ${app.second}. It is not on your list." else null),
            honest + "Caboose will look at the screen and tap and type." + (if (web) " Slower than its own browser." else "") + " You can stop any time.",
            buildList {
                add(Choice("no", "Not now"))
                if (web && task.browser) add(Choice("browser", "Use Caboose browser"))
                add(Choice("always", "Always allow this app"))
                add(Choice("once", "Allow for this task", main = true))
            },
        )
        when (ask(card)) {
            "once" -> allowed += app.first
            "always" -> book.update { d -> ScreenRules.mode(ScreenRules.add(d, app.first, app.second), app.first, AppMode.Allowed) }
            "browser" -> return false
            else -> throw Declined("The user declined to let Caboose use ${app.second}. Do not try to do this another way.")
        }
        return true
    }

    private suspend fun ask(card: ScreenCard): String {
        val d = CompletableDeferred<String>()
        pending = d
        // A touch may have paused the task a moment ago; the card waits for the hand back.
        while (true) {
            clear()
            on(ScreenEvent.Ask(card))
            if (_ui.value.mode == ScreenMode.Waiting) break
        }
        val r = d.await()
        pending = null
        on(ScreenEvent.Answered)
        check()
        return r
    }

    private suspend fun waitFor(pkg: String) { for (i in 0 until 32) { if (dev.capture()?.pkg == pkg) return; delay(pollMs) } }

    private suspend fun toFront() { val t = target ?: return; if (dev.capture()?.pkg != t.first) { dev.launch(t.first); waitFor(t.first) } }

    // ---- reading ----

    private class Elsewhere(val say: String) : Exception(say)

    /** Waits until two looks in a row match, for at most eight, so that a half-drawn screen is not read. */
    private suspend fun settled(): Front? {
        var last = dev.capture()
        for (i in 0 until 8) { delay(pollMs); val n = dev.capture(); if (n != null && n == last) return n; last = n }
        return last
    }

    private suspend fun observe(): Shot {
        while (true) {
            val f = settled()
            val t = needApp()
            val need = when {
                f == null -> Attention.Unreadable
                ScreenPolicy.permissionDialog(f.pkg) -> Attention.AndroidAsks
                f.pkg != t.first -> { if (!follow(f)) throw Elsewhere(elsewhere(f, t)); continue }
                else -> { val s = Screens.read(f); val a = ScreenPolicy.attention(s); if (a == null || a == handled) { if (a == null) handled = null; return s }; a }
            }
            if (need == Attention.AndroidAsks || need != handled) { you(need); handled = need }
            else throw RhException("This screen cannot be read. The user has been asked already.")
        }
    }

    /** A step inside one app may land in another. That app is used only if the user has allowed it. */
    private fun follow(f: Front): Boolean {
        val ok = !ScreenPolicy.blocked(f.pkg, f.label, dev.ownPkg) && (f.pkg in allowed || ScreenRules.rule(book.data.value, f.pkg)?.mode == AppMode.Allowed)
        if (ok) { target = f.pkg to f.label; on(ScreenEvent.Using(f.label)) }
        return ok
    }

    private fun elsewhere(f: Front, t: Pair<String, String>): String {
        val hide = ScreenPolicy.blocked(f.pkg, f.label, dev.ownPkg) || ScreenRules.rule(book.data.value, f.pkg)?.mode == AppMode.Off
        return if (hide) "The phone now shows something Caboose may not read. Use back, or open ${t.second} again."
        else "The phone now shows ${f.label}, which this task may not use. Use back, open ${t.second} again, or open ${f.label} to ask the user."
    }

    private suspend fun you(a: Attention) {
        on(ScreenEvent.Need(a))
        dev.tell("Caboose needs you", a.copy)
        clear()
        // The permission dialog closes into the app, so only a user who wandered off is brought back.
        toFront()
    }

    /** Numbers a screen for the agent and keeps the last three, so a number from an older one still means what it meant. */
    private fun show(s: Shot): String {
        val base = next
        s.els.forEach { shown[next++] = it }
        while (shown.size > Screens.MAX_ELEMENTS * 3) shown.remove(shown.keys.first())
        return Screens.render(s, base)
    }

    private suspend fun look(): String = try { show(observe()) } catch (e: Elsewhere) { e.say }

    // ---- acting ----

    private fun element(c: ScreenCall): ScreenEl {
        needApp()
        return shown[c.element ?: throw RhException("Give the element number from the screen.")] ?: throw RhException("There is no element ${c.element} on the last screens. Read the screen again.")
    }

    /** The element as it is now, with the screen it is on, or null when the agent's view is out of date. */
    private suspend fun fresh(e: ScreenEl): Pair<Shot, ScreenEl>? {
        val f = dev.capture() ?: return null
        if (f.pkg != target?.first) return null
        val s = Screens.read(f)
        return Screens.find(s, e)?.let { s to it }
    }

    private suspend fun press(c: ScreenCall, verb: String): String {
        val want = element(c)
        if (want.secret != null) throw RhException(SECRET)
        val enter = verb == "Enter"
        return timed(verb, want.label) {
            var (shot, e) = fresh(want) ?: return@timed moved()
            if (!e.enabled) throw RhException("That control is disabled.")
            if (enter && e.kind != "field") throw RhException("Enter works on a text field.")
            var act = judge(e, shot, enter)
            val app = target!!
            if (act != null && (!auto() || ScreenPolicy.transfers(shot)) && ScreenRules.rule(book.data.value, app.first)?.trusted != true) {
                var tries = 0
                while (true) {
                    val a = act!!
                    val facts = ScreenPolicy.facts(e, shot, a)
                    when (ask(actCard(a, e, app, facts, enter))) {
                        "once" -> Unit
                        "always" -> book.update { d -> ScreenRules.trust(ScreenRules.add(d, app.first, app.second), app.first, true) }
                        else -> throw Declined("The user declined. Do not try to do this another way.")
                    }
                    val again = fresh(e) ?: return@timed moved()
                    shot = again.first; e = again.second
                    if (ScreenPolicy.facts(e, shot, a) == facts) break
                    act = judge(e, shot, enter)
                    if (act == null || ++tries >= 2) return@timed moved()
                }
            } else {
                // Judging takes a moment, and what it judged must still be what is pressed.
                val again = fresh(e) ?: return@timed moved()
                if (ScreenPolicy.facts(again.second, again.first, act ?: Act.Submit) != ScreenPolicy.facts(e, shot, act ?: Act.Submit)) return@timed moved()
                shot = again.first; e = again.second
            }
            if (!clear()) return@timed resumed()
            if (!(if (enter) dev.enter(e.key) else dev.tap(e.key))) throw RhException(if (enter) "This field does not take Enter. Tap its button instead." else "That could not be tapped.")
            if (act != null) on(ScreenEvent.Acted(if (act == Act.Unsure) "an unclear tap in ${app.second}" else "${act.tag.lowercase()} in ${app.second}"))
            (if (enter) "Pressed Enter in \"${e.label}\".\n" else "Tapped \"${e.label}\".\n") + after(shot)
        }
    }

    private fun actCard(a: Act, e: ScreenEl, app: Pair<String, String>, facts: List<String>, enter: Boolean) = ScreenCard(
        (if (enter) "PRESS ENTER" else if (a == Act.Submit) "SUBMIT" else a.tag) + " - NEEDS YOUR OK", app.second,
        listOf((if (enter) "Field: " else "Button: ") + e.label) + facts,
        if (enter) "This may send what is typed." else ScreenPolicy.consequence(a),
        listOf(Choice("no", "Not now"), Choice("always", "Always in this app"), Choice("once", "Allow once", main = true)),
    )

    private suspend fun type(c: ScreenCall): String {
        val want = element(c)
        if (want.secret != null) throw RhException(SECRET)
        if (want.kind != "field") throw RhException("That is not a text field.")
        return timed("Type", "\"${c.text.take(60)}\" into ${want.label}") {
            val (shot, e) = fresh(want) ?: return@timed moved()
            if (!ScreenPolicy.mayType(e)) throw RhException("That field does not take text.")
            if (!clear()) return@timed resumed()
            if (!dev.type(e.key, c.text)) throw RhException("That field did not take the text.")
            "Typed ${c.text.length} characters into \"${e.label}\".\n" + after(shot, count = false)
        }
    }

    private suspend fun scroll(down: Boolean): String {
        needApp()
        return timed("Scroll", if (down) "down" else "up") {
            val f = dev.capture()
            if (f == null || f.pkg != target?.first) return@timed look()
            val s = Screens.read(f)
            val k = s.scrollKey ?: throw RhException("Nothing on this screen scrolls.")
            if (!clear()) return@timed resumed()
            if (!dev.scroll(k, down)) return@timed "Nothing more to show in that direction."
            "Scrolled ${if (down) "down" else "up"}.\n" + after(s, count = false)
        }
    }

    private suspend fun back(): String {
        needApp()
        return timed("Back", target!!.second) {
            val before = dev.capture()?.takeIf { it.pkg == target?.first }?.let { Screens.read(it) }
            if (!clear()) return@timed resumed()
            dev.back()
            "Went back.\n" + if (before != null) after(before) else look()
        }
    }

    /** Looks again after an action. Two actions in a row that change nothing are the user's to sort out. */
    private suspend fun after(before: Shot, count: Boolean = true): String {
        delay(pollMs)
        val s = try { observe() } catch (e: Elsewhere) { still = 0; return e.say }
        if (count) still = if (s.same == before.same) still + 1 else 0
        if (still < 2) return show(s)
        still = 0
        you(Attention.Stuck)
        return "The screen had not changed, so the user was asked.\n" + look()
    }

    private companion object {
        const val NO_APP = "No app is open. Use action open with the app's name first."
        const val SECRET = "That field is for the user. Passwords, codes and card details are never typed by Caboose. Ask the user to fill it in."
    }
}
