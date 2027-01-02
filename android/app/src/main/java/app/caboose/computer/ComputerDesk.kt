package app.caboose.computer

import android.content.Context
import app.caboose.agent.ContextEngine
import app.caboose.data.Opened
import app.caboose.ui.PhonePickKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.time.Duration
import kotlin.time.TimeSource

/** A folder that this phone may see at the computer, as the pages show it. */
data class SharedFolder(val id: ComputerId, val name: String, val files: Int, /** It is not there now, such as one on a disk that was pulled out. */ val away: Gone? = null) {
    /** [since] is when the computer noticed. */
    data class Gone(val since: Long?)
}

/** A line that notices by itself when something is different at the computer. */
interface ComputerChanges {
    /**
     * The live line. [heard] gets the whole state first and then everything that happens, so nothing falls between a look and the wait. It returns
     * when the computer ends it, and throws when the line breaks. [after] is the last number of news that was seen.
     */
    suspend fun live(contract: Int, after: Long, heard: suspend (ComputerLive) -> Unit)
    /** Returns when the computer may stand otherwise than at the last answer of this line, such as when a line that broke is open again. It goes on dialing. */
    suspend fun changed()
}

/** What the pages know of one connected computer, and what they do there. What it said last stays when it is not reached. */
class ComputerDesk(
    private val store: ComputerStore,
    val id: ComputerId,
    private val line: (ComputerId, String) -> ComputerLine?,
    /** The longest that one answer may take, see [ComputerBound]. */
    private val bound: Duration = ComputerBound.ANSWER,
    /** So long the computer keeps an answer for a phone that is away. */
    private val kept: Duration = ComputerBound.KEPT,
    /** Hears of each work whose end is whole on this phone. */
    private val ended: suspend (ComputerId, ComputerWork) -> Unit = { _, _ -> },
    /** The key of this phone at this computer, see [PickKey.kept]. Without it the computer hears what the app can use only with a search. */
    private val hasKey: (suspend () -> PickKey.Kept?)? = null,
    /** What this phone says of itself, see [PhoneLacks.says]. Without it the computer hears nothing of that. */
    private val says: Flow<PhoneSays>? = null,
    private val now: () -> Long,
) {
    enum class Reach {
        /** Not heard since the app started. */ Asking, Here, NotHere, /** See [ComputerNotVerified]. */ NotChecked, /** See [ComputerTooMuch]. */ Later, UpdatePhone, UpdateComputer,
        /** It answers, and the answer cannot be read or could not be written down here. */ Failed;

        /** The same for somebody who wanted something of it. */
        val said get() = when (this) { NotChecked -> Said.NotChecked; Later -> Said.Later(null); UpdatePhone, UpdateComputer, Failed -> Said.Failed; Asking, Here, NotHere -> Said.NotReached }
    }

    /** [computer] is null when it is not connected any more. */
    data class View(val computer: KnownComputer?, val key: KeyIs, val reach: Reach = Reach.Asking,
        /** It may have a new key, and then only a new code helps: it could not be checked for more than a day, or at the third try by hand. */ val anew: Boolean = false) {
        val can get() = ComputerCan.offered(computer?.state?.can.orEmpty())
        /** Null as long as the computer has not said them, which is not the same as none. */
        val folders get() = computer?.state?.folders?.map { SharedFolder(it.folder, ComputerText.clean(it.name, ComputerText.NAME), it.files, it.away?.let { a -> SharedFolder.Gone(a.since) }) }
        /** What the computer asks this phone and waits for. The phone answers no question yet, so the pages say what to do instead. */
        fun question(now: Long) = computer?.state?.asks?.firstOrNull { it.until > now }?.about?.takeIf { reach == Reach.Here && computer.access == ComputerStanding.In }
        /** Whether this phone may fetch any file, which only somebody at the computer switches. Null when this computer has no such thing. */
        val allFiles get() = (computer?.state?.you?.may as? ComputerMay.OwnThings)?.content?.fetch?.takeIf { ComputerCan.Fetch in can }
        /** The services that this phone said no to. */
        val refused get() = WhoAnswers.refused(computer?.state)
        /** Where the person signed in there, null when this computer cannot say it or has not yet. */
        val sites get() = computer?.sites?.takeIf { ComputerCan.SignIns in can }
        /** Only connecting it again helps, and trying again does not. */
        val out get() = key == KeyIs.Gone || computer == null || computer.access != ComputerStanding.In && computer.access != ComputerStanding.Waiting
        val reached get() = reach != Reach.NotHere && reach != Reach.NotChecked && reach != Reach.Later
        /** Nothing new begins during it. */
        fun pause(now: Long) = standing(true, now) as? Standing.Paused
        fun standing(network: Boolean, now: Long, turn: ComputerTurn? = null) = computer?.let { Standing.of(it, network, reached, turn, key, now) }
    }

    /** What came of something that the person asked for. */
    sealed interface Said {
        /** Whether the same may come to something else in a moment. */
        val again get() = this != NotAllowed && this != NotThere && this != Removed && this != TooLarge && this != NotSwitchedOn && this != TooOld
        data object Done : Said
        /** The computer has a file ready, and its bytes come next. */
        data class Ready(val parcel: ComputerParcel) : Said
        /** This phone was taken out there. */
        data object Removed : Said
        /** The disk of the computer is full. */
        data object NoSpaceThere : Said
        /** More than a computer takes at once. */
        data object TooLarge : Said
        /** [more] asks for the next page. */
        data class Page(val items: List<ComputerItem>, val more: String?) : Said
        data class Found(val found: ComputerFound) : Said
        /** This phone may not fetch any file, see [View.allFiles]. */
        data object NotSwitchedOn : Said
        /** The computer has let go of what it found. */
        data object TooOld : Said
        /** The person did not say with face, finger or PIN that it is them. */
        data object NotConfirmed : Said
        /** This phone may not see the folder any more. */
        data object NotAllowed : Said
        data class FolderAway(val since: Long?) : Said
        /** A folder in it that is gone. */
        data object NotThere : Said
        data class Paused(val until: Long?) : Said
        data class Later(val seconds: Int?) : Said
        data object NotReached : Said
        data object NotChecked : Said
        data object Failed : Said
    }

    private val views = MutableStateFlow(View(store.book[id], store.keyIs(id)))
    val view: StateFlow<View> = views
    /** Its name, told apart from another computer with the same one, as on its page. */
    val name: String get() = store.book.computers.let { all -> all.indexOfFirst { it.id == id }.let { i -> if (i < 0) ComputerWords.name(null) else ComputerPageWords.names(all)[i] } }
    private val one = Mutex()
    /** How many looks have ended, so that one that had to wait sees that the answer came meanwhile. */
    @Volatile private var looks = 0
    private suspend fun <T> inRow(look: suspend () -> T): T = one.withLock { look().also { looks++ } }

    /** The tries by hand that could not check it, since it was checked last. */
    private var tries = 0
    private val hand = MutableStateFlow(false)
    /** The person asked for a try, and it is under way. */
    val trying: StateFlow<Boolean> = hand

    private val greetings = MutableStateFlow(0)
    /** How many times a new line to it began while a page is open. What broke off with the one before can go on then. */
    val greeted: StateFlow<Int> = greetings
    private val misses = MutableStateFlow(0)
    /** How many files were asked for that are not there any more. A list from before one of them is old. */
    val missing: StateFlow<Int> = misses

    /** Asks the computer anew. [byHand]: the person wants that. More taps while such a try is under way are the same try. */
    suspend fun refresh(byHand: Boolean = false) {
        if (byHand && !hand.compareAndSet(expect = false, update = true)) return
        try { withContext(Dispatchers.IO) { inRow { ask(byHand) } } } finally { if (byHand) hand.value = false }
    }

    /**
     * The app came to the front. A computer cannot call a phone, so one that was put back there hears of it only by asking. A computer that is
     * connected is not asked, and one that is being asked is not asked twice.
     */
    suspend fun wake() { val before = looks; if (!one.isLocked && !connected) askUnlessHeard(before) }
    /** Asks, unless a look has ended since [before]: the page and [wake] may both have seen that nobody asks. */
    private suspend fun askUnlessHeard(before: Int) = withContext(Dispatchers.IO) { one.withLock { if (looks == before) { ask(byHand = false); looks++ } } }
    private val connected get() = views.value.let { it.reach == Reach.Here && it.computer?.access == ComputerStanding.In }

    private val watching = Mutex()
    /** Goes on until the page is closed, and shows each thing that happens there. One line is enough for all who watch, and an answer that is awaited already will do. */
    suspend fun watch() = watching.withLock {
        try { stay() } finally {
            // Who watched has gone when the end came, and nobody hears its news any more.
            if (early.isNotEmpty()) { early.clear(); after.launch { refresh() } }
        }
    }
    /** The works whose end came over the live line, and their news not yet. Without the number of those the computer does not hear that the end is here. */
    private val early: MutableSet<ComputerId> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private suspend fun stay() {
        val before = looks
        withContext(Dispatchers.IO) {
            if (one.isLocked) one.withLock { }
            if (open() !is ComputerChanges) askUnlessHeard(before)
            while (true) {
                val line = open()
                if (line == null || line !is ComputerChanges) break
                follow(line, line)
                val out = views.value.let { it.reach == Reach.Here && it.computer?.access != ComputerStanding.In }
                if (out) withTimeoutOrNull(ComputerBound.OUT) { line.changed() } else line.changed()
            }
        }
    }

    /** Greets it, and then stays on the live line until that ends. */
    private suspend fun follow(line: ComputerLine, news: ComputerChanges) {
        val known = store.book[id] ?: return
        val contract = inRow {
            var use: Int? = null
            val reach = reach(known.pairing) { greet(line, known.pairing).also { use = it.contract }.reach }
            use.also { if (it == null) show(reach, known.pairing) }
        } ?: return
        greetings.update { it + 1 }
        sitesOld = true
        after.launch { introduce(line, known.pairing, contract) }
        val end = reach(known.pairing) {
            coroutineScope {
                val late = launch { delay(bound); throw SocketTimeoutException() }
                news.live(contract, store.book[id]?.seen ?: 0) { message ->
                    late.cancel()
                    inRow {
                        write(known.pairing) { it.hears(id, message, now()).book }
                        when (message) {
                            is ComputerLive.Turn -> if (message.content.request == onScreen) turns.value = message.content
                            is ComputerLive.State -> early.clear()
                            is ComputerLive.Work -> if (WorkRules.isOver(message.content)) early += message.content.work
                            is ComputerLive.News -> (message.content.news as? ComputerNews.WorkEnded)?.let { early -= it.content.work }
                            else -> Unit
                        }
                        show(Reach.Here, known.pairing)
                    }
                    if (message is ComputerLive.News) newest = maxOf(newest, message.content.n)
                    if ((message as? ComputerLive.News)?.content?.news == ComputerNews.WebsitesChanged) sitesOld = true
                    if (message !is ComputerLive.Turn) { after.launch { settle(line, known.pairing, contract) }; after.launch { sites(line, known.pairing, contract) } }
                }
                late.cancel()
            }
            Reach.Here
        }
        if (end != Reach.Here || store.key(id) == Opened.Gone) inRow { show(end, known.pairing) }
    }

    private fun open() = (store.key(id) as? Opened.Text)?.plain?.let { line(id, it) }

    private suspend fun ask(byHand: Boolean) {
        val known = store.book[id]
        var use: Int? = null
        val line = open()
        val reach = if (known == null || line == null) Reach.NotHere else reach(known.pairing) {
            val hello = greet(line, known.pairing)
            val contract = hello.contract ?: return@reach hello.reach
            val state = bounded { line.state(contract) } ?: return@reach Reach.Failed
            write(known.pairing) { it.hears(id, ComputerLive.State(state), now()).book }
            early.clear()
            use = contract
            sitesOld = true
            Reach.Here
        }
        show(reach, known?.pairing, byHand)
        use?.let { if (known != null && line != null) { after.launch { introduce(line, known.pairing, it) }; after.launch { settle(line, known.pairing, it) }; after.launch { sites(line, known.pairing, it) } } }
    }

    /** The newest news of the live line, which the state of before does not know. */
    @Volatile private var newest = 0L
    private val settling = Mutex()
    /**
     * Brings the end of each work onto the phone, and tells the computer so. Only then it lets go of them, and it takes no new work while 20 wait
     * for that. Nothing else of the news is lost with it: what is still so stands in the state.
     */
    private suspend fun settle(line: ComputerLine, pairing: String, contract: Int): Unit = settling.withLock {
        try {
            val c = store.book[id]?.takeIf { it.pairing == pairing } ?: return
            val state = c.state ?: return
            val over = state.works.filter(WorkRules::isOver)
            if (over.isEmpty() && c.ends.isEmpty() && c.seen <= c.confirmed) return
            val works = store.works(id, pairing)
            val ends = WorkEnds(works, now, { store.book[id]?.state?.works }) { work, after -> bounded { line.call(contract, ComputerCall.ShowList(ComputerCallShowListInner(work, after))) } }
            var all = true
            for (work in over) {
                val new = works[work.work]?.whole != true
                if (ends.fetch(work.work, work) != EndOf.Here) all = false else if (new) works[work.work]?.end?.let { ended(work.work, it) }
            }
            if (all) store.change(id, pairing) { it.shown(id, maxOf(state.news, newest)) }
            ComputerCatchUp.settle(store, id, pairing, contract, line, now)
        } catch (_: IOException) { /* With the next look. */ }
    }

    /** The websites there may be others than the ones that are kept. */
    @Volatile private var sitesOld = true
    private val listing = Mutex()
    /** The list of the websites comes by asking alone. The news of a change names none of them. */
    private suspend fun sites(line: ComputerLine, pairing: String, contract: Int): Unit = listing.withLock {
        if (!sitesOld || ComputerCan.SignIns.word !in store.book[id]?.takeIf { it.pairing == pairing }?.state?.can.orEmpty()) return
        sitesOld = false
        try { has(bounded { line.call(contract, ComputerCall.ShowWebsites) }, pairing) } catch (_: IOException) { sitesOld = true }
    }
    private suspend fun has(result: ComputerCallResult?, pairing: String): List<ComputerSignIn>? =
        (result as? ComputerCallResult.Websites)?.content?.sites?.also { s -> changes(pairing) { it.signedIn(id, s) } }

    /** The websites as they are there now. Anything but [Said.Done] says why the ones of before are still there. */
    suspend fun askSites(): Said {
        val pairing = store.book[id]?.pairing ?: return Said.Removed
        val heard = hear(ComputerCall.ShowWebsites)
        return if (has(heard.result, pairing) != null) Said.Done else heard.said
    }

    /** What the computer has kept of a work, also when it has let go of it. */
    fun work(work: ComputerId): ComputerWork? = view.value.computer?.let { c -> runCatching { store.works(id, c.pairing)[work]?.end }.getOrNull() ?: c.state?.works?.firstOrNull { it.work == work } }

    /** [result] is null when no answer came, and then [said] says why. */
    data class Heard(val result: ComputerCallResult?, val said: Said)
    /** A call whose whole answer counts. A work that comes with it stands in the [view] before this returns. */
    suspend fun hear(call: ComputerCall, within: Duration = bound): Heard {
        var result: ComputerCallResult? = null
        val pairing = store.book[id]?.pairing
        val said = withLine(minOf(within, bound)) { line, number ->
            result = if (call is ComputerCall.Start && pairing != null) bounded(within) { WorkStarts(store, id, pairing, number, line, now).start(call.content) } else bounded(within) { line.call(number, call) }
            said(result, inside = true, away = null)
        }
        (result as? ComputerCallResult.Work)?.let { r -> if (pairing != null) changes(pairing) { it.has(id, r.content) } }
        return Heard(result, said)
    }

    /** Which cards of which work were answered here. Null when it is not connected any more. */
    fun answers(): CardAnswers? = store.book[id]?.let { c -> CardAnswers(store.works(id, c.pairing), now) { hear(it).result } }

    @Synchronized private fun show(reach: Reach, pairing: String?, byHand: Boolean = false) {
        if (pairing != null && reach == Reach.NotChecked) {
            if (byHand) tries++
            // Disconnected in between, or the disk is full: the next look counts then.
            try { store.change(id, pairing) { it.notChecked(id, now()) } } catch (_: IOException) {}
        } else if (reach != Reach.NotHere && reach != Reach.Later) tries = 0
        val computer = store.book[id]
        val anew = reach == Reach.NotChecked && (tries >= TRIES || computer?.unchecked?.let { now() - it > Since.DAY } == true)
        views.value = View(computer, store.keyIs(id), reach, anew)
    }

    private class NotWritten : IOException("It could not be written down.")
    /** A full disk says nothing about the computer. */
    private fun write(pairing: String, f: (ComputerBook) -> ComputerBook) =
        try { store.change(id, pairing, f) } catch (e: PairingIsOver) { throw e } catch (_: IOException) { throw NotWritten() }

    private suspend fun reach(pairing: String, hear: suspend () -> Reach): Reach = try { hear() } catch (_: ComputerNotVerified) { Reach.NotChecked } catch (_: ComputerTooMuch) { Reach.Later } catch (_: ComputerRevoked) {
        // Disconnected or connected anew in between: then it was about the pairing of before.
        try { val line = open(); store.revoked(id, pairing, now()); line?.close(); Reach.Here } catch (_: PairingIsOver) { Reach.NotHere } catch (_: IOException) { Reach.Failed }
    } catch (_: NotWritten) { Reach.Failed } catch (_: ComputerUnreadable) { Reach.Failed } catch (_: IOException) { Reach.NotHere }

    /** [contract] is null when it does not go on after the greeting. */
    private class Greeting(val reach: Reach, val contract: Int? = null)
    private suspend fun greet(line: ComputerLine, pairing: String): Greeting {
        val hello = bounded { line.hello() } ?: return Greeting(Reach.Failed)
        if (hello.computer != id) return Greeting(Reach.NotChecked)
        write(pairing) { it.hears(id, hello, now()) }
        there = hello.app
        if (hello.standing != ComputerStanding.In) return Greeting(Reach.Here)
        return when (val c = ContractRules.common(ContractRules.SPEAKS, hello.contract)) {
            is CommonContract.Use -> Greeting(Reach.Here, c.number)
            is CommonContract.Update -> Greeting(if (c.who == ComputerWhy.UpdatePhone) Reach.UpdatePhone else Reach.UpdateComputer)
        }
    }

    private suspend fun <T> bounded(within: Duration = bound, ask: suspend () -> T): T = ComputerBound.within(within, ask)

    /** The folder goes from the list only when the computer took it off, or does not have it any more. */
    suspend fun remove(folder: ComputerId): Said {
        val pairing = store.book[id]?.pairing
        val said = call(ComputerCall.RemoveFolder(ComputerCallRemoveFolderInner(folder)), folder) { r -> Said.Done.takeIf { (r as? ComputerCallResult.Fault)?.content?.why == ComputerWhy.NotFound } }
        if (said == Said.Done && pairing != null) changes(pairing) { b -> b.copy(computers = b.computers.map { c -> if (c.id != id) c else c.copy(state = c.state?.let { s -> s.copy(folders = s.folders.filter { it.folder != folder }) }) }) }
        return said
    }

    /** Something changed by what the person did here. */
    private suspend fun changes(pairing: String, f: (ComputerBook) -> ComputerBook) = withContext(Dispatchers.IO) {
        one.withLock { runCatching { store.change(id, pairing, f) }; synchronized(this@ComputerDesk) { views.value = views.value.copy(computer = store.book[id]) } }
    }

    // Who answers, and the question itself

    /** The quiet line about this service was there. */
    suspend fun told(service: ComputerId) { changes(store.book[id]?.pairing ?: return) { it.hasRead(id, service) } }

    /** What the computer still hears when nobody here waits for it any more. */
    private val after = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The person has seen the name of this service and goes on. */
    suspend fun sees(service: ComputerId) { changes(store.book[id]?.pairing ?: return) { it.sees(id, service) } }

    /**
     * "Not this one", and with [yes] the way back, which shows its name as well. Then the state has who answers instead. A service that is not
     * there any more is as good as refused.
     */
    suspend fun use(service: ComputerId, yes: Boolean): Said {
        val said = call(ComputerCall.UseService(ComputerCallUseServiceInner(service, yes))) { r -> Said.Done.takeIf { (r as? ComputerCallResult.Fault)?.content?.why == ComputerWhy.Changed } }
        if (said == Said.Done) { if (yes) sees(service); refresh() }
        return said
    }

    /**
     * Asks this computer. [question] is the body for a usual AI server, without the model. The same [request] again is the same question. It goes only
     * to somebody at home or to whom the person said yes, and a [AskFor.Task] waits for that. [take] gets the answer as it comes, and nothing twice.
     * When the caller is cancelled, the computer stops too.
     */
    suspend fun ask(request: ComputerId, question: JsonObject, use: AskFor = AskFor.Question, take: suspend (ByteArray) -> Unit): Asked {
        val waits = Waits(); var gone = false
        if (use == AskFor.Question) { onScreen = request; turns.value = null }
        waits.holds(true)
        fun over() { if (gone && use.kept) after.launch { withLine(ComputerBound.GOODBYE) { line, number -> line.lets(number, request); Said.Done } } }
        val end = try { ComputerQuestion(question, use, { views.value.computer }, { refresh(); views.value.reach.said }, waits::another, waits::back) { body, from ->
            var bytes = 0L; var refusal: Refusal? = null; var fault: Asked.Fault? = null; var left = body == null
            val said = withLine { line, number ->
                left = true; gone = true
                try { if (line.question(number, request, body, from, use) { if (onScreen == request) turns.value = null; take(it); bytes += it.size } == true) Said.Done else Said.Failed } catch (e: ComputerRefused) { refusal = e.refusal; throw e }
                catch (e: ComputerServiceFault) { fault = Asked.Fault(e.status, e.body); Said.Failed }
                catch (e: ComputerNeverLeft) { left = false; throw e.why }
            }
            ComputerQuestion.Sent(bytes, said, refusal, fault, left && said != Said.TooLarge)
        }.ask() } catch (e: Throwable) { over(); throw e } finally { waits.holds(false); if (onScreen == request) { onScreen = null; turns.value = null } }
        // It is on the phone now, so nothing of it stays there.
        if (end == Asked.Whole) over()
        return if (end is Asked.Not && end.said == Said.NotReached && views.value.out) end.copy(said = Said.Removed) else end
    }

    /** The last question that somebody waits for, and its place as long as others are before it. */
    @Volatile private var onScreen: ComputerId? = null
    private val turns = MutableStateFlow<ComputerTurn?>(null)
    val turn: StateFlow<ComputerTurn?> = turns

    /** For work that nobody looks at. Its line remembers what it was told, so a computer that answers wrongly is not asked again and again. */
    private inner class Waits {
        private val line by lazy { open() }
        fun holds(yes: Boolean) { line?.holds(yes) }
        /** A line of a phone that is out has ended for good and returns at once, so nothing waits for that. */
        private val may get() = views.value.let { !it.out && it.computer?.access == ComputerStanding.In }
        suspend fun another(): Boolean {
            if (!may) return false
            // It may take until tomorrow, and nothing is on its way.
            holds(false)
            try {
                if (views.value.computer?.state != null) { views.first { !may || it.computer?.let(WhoAnswers::of) !is WhoAnswers.NotSeen }; return may }
                (line as? ComputerChanges ?: return false).changed()
            } finally { holds(true) }
            val line = line ?: return false
            try { bounded { line.hello() } } catch (_: IOException) { }
            refresh()
            return may
        }
        /** The line that lost a question may be there again. It took too long when the computer has let go of the answer by then. */
        private var until: TimeSource.Monotonic.ValueTimeMark? = null
        suspend fun back(first: Boolean): Boolean {
            if (!may) return false
            val line = line ?: return false
            // A line that comes and goes without a byte does not begin that time anew.
            val end = until.takeUnless { first } ?: (TimeSource.Monotonic.markNow() + kept).also { until = it }
            (line as? ComputerChanges ?: return false).let { withTimeoutOrNull(-end.elapsedNow()) { it.changed() } ?: return false }
            try { bounded { line.hello() } } catch (_: IOException) { }
            return true
        }
    }

    // Any file

    /** The key that the computer has of this phone, as far as this app told it since it started. */
    @Volatile private var told: String? = null

    /** Which computer: the pairing, and what runs there. And what it heard of this phone. */
    private data class Told(val pairing: String?, val contract: Int, val version: String, val says: PhoneSays)
    /** What was told since this app started, with what it can use. An update of the app starts it anew. */
    @Volatile private var knows: Told? = null
    /** The version of Caboose there, by its last greeting. */
    @Volatile private var there = ""
    /** One at a time, because the last key is the one that counts. */
    private val introducing = Mutex()
    private suspend fun introduce(line: ComputerLine, key: String?, now: Told): ComputerCallResult? =
        line.call(now.contract, ComputerCall.Introduce(ComputerIntroduce(ContractRules.SPEAKS, key, now.says.lacks, now.says.ownVoice, now.says.language, uses = ComputerCan.USES)))
            .also { if (it == ComputerCallResult.Done) { told = key; knows = now } }
    private suspend fun heard(pairing: String?, contract: Int) = Told(pairing, contract, there, says?.first() ?: PhoneSays())

    /**
     * Tells the computer once what this app can use, so that its pages offer only that, and what this phone lacks, so that it gets that ready. Each
     * such call replaces the key there too, so it brings the one of now.
     */
    private suspend fun introduce(line: ComputerLine, pairing: String, contract: Int): Unit = introducing.withLock {
        if (hasKey == null || contract < USES_SINCE) return
        val now = heard(pairing, contract)
        if (knows == now) return
        val key = hasKey.invoke() ?: return
        try { bounded { introduce(line, key.key, now) } } catch (_: IOException) { /* With the next greeting. */ }
    }

    init {
        // Something else is set up on this phone. A computer that is away hears it when it is there again.
        if (says != null) after.launch { says.distinctUntilChanged().collectLatest {
            views.first { connected }
            val pairing = views.value.computer?.pairing ?: return@collectLatest
            withLine { line, number -> introduce(line, pairing, number); Said.Done }
        } }
    }

    /** Looks for files by their names, anywhere at the computer. [pickKey] is the public key with which the person picks one of them, see [take]. */
    suspend fun find(words: String, pickKey: String): Said = withLine { line, number ->
        bounded {
            // Each time, because the computer keeps the last key alone, and this phone may have got a new one.
            val known = introducing.withLock { introduce(line, pickKey, heard(views.value.computer?.pairing, number)) }
            anyFile(if (known == ComputerCallResult.Done) line.call(number, ComputerCall.Find(ComputerFind(words.split(' ').filter { it.isNotBlank() }))) else known)
        }
    }

    /** Asks for one of the found files. [proof] is the signature of [ContractRules.pickText], made for this file alone. */
    suspend fun take(list: ComputerId, file: ComputerId, proof: String): Said =
        call(ComputerCall.Take(ComputerTake(list, file, proof)), within = bound * ComputerBound.READS) { r -> Said.TooOld.takeIf { (r as? ComputerCallResult.Fault)?.content?.let { it.why == ComputerWhy.TooMany && it.seconds == null } == true } ?: anyFile(r) }.also(::counts)

    /**
     * One of the found files, for which the person has searched with [words]. The computer lets go of a list after 10 minutes, or when it brought 200
     * files. Then the same is searched again without a word, and it has to be the same file in the same place. The same when the key is another by
     * now, because a new search brings it. [sign] is null when the person did not confirm it, or when the key is over: then [key] is a new one.
     */
    inner class Pick(private val words: String, private var list: ComputerId, private var file: ComputerFoundFile, private val key: suspend () -> String?, private val sign: suspend (String) -> String?) {
        suspend fun take(): Said {
            val said = once()
            if (said != Said.TooOld) return said
            val again = find(words, key() ?: return Said.NotConfirmed)
            val found = (again as? Said.Found)?.found ?: return again
            val same = found.files.filter { it.name == file.name && it.place == file.place }
            if (same.isEmpty() && found.notAll == null) return Said.NotThere.also(::counts)
            // Two that are also of one size and time are the same to the person too.
            file = same.singleOrNull() ?: same.firstOrNull { it.bytes == file.bytes && it.changed == file.changed } ?: return Said.TooOld
            list = found.list
            return once()
        }
        private suspend fun once(): Said {
            val proof = ContractRules.pickText(id, list, file.file)?.let { sign(it) } ?: return if (told != null && key().let { it != null && it != told }) Said.TooOld else Said.NotConfirmed
            return take(list, file.file, proof)
        }
    }

    suspend fun list(folder: ComputerId, path: String, find: String? = null, after: String? = null) =
        call(ComputerCall.List(ComputerList(folder, path, find?.takeIf { it.isNotBlank() }, after)), folder, inside = path.isNotEmpty())

    /** Asks for a file of a folder as it is now. [Said.Ready] when its bytes can come. The computer reads all of it before that. */
    suspend fun open(folder: ComputerId, path: String) = call(ComputerCall.Open(ComputerCallOpenInner(folder, path)), folder, inside = true, within = bound * ComputerBound.READS).also(::counts)
    private fun counts(said: Said) { if (said == Said.NotThere) misses.update { it + 1 } }

    /**
     * The bytes of a parcel from [from] on. [Said.Done] when the computer sent all that it has, [Said.NotThere] when it does not have the parcel any
     * more. Only the wait for the next piece has a bound, because a large file takes its time. What [take] throws goes through.
     */
    suspend fun bytes(parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit): Said = withLine { line, number ->
        coroutineScope {
            fun bell() = launch { delay(bound); throw SocketTimeoutException() }
            var late = bell()
            val whole = line.parcel(number, parcel, from) { late.cancel(); take(it); late = bell() }
            late.cancel()
            when (whole) { true -> Said.Done; false -> Said.NotThere; null -> Said.Failed }
        }
    }

    /** Whether a pause cut a file off. The bytes only end then, so the computer is asked how it stands. */
    suspend fun paused(): Said.Paused? {
        if (views.value.pause(now()) == null) refresh()
        return views.value.pause(now())?.let { Said.Paused(it.until) }
    }

    /** The parcel is on this phone. When the computer does not hear of it, it lets it go by itself after a while. */
    suspend fun have(parcel: ComputerId) { withLine { line, number -> bounded { line.have(number, parcel) }; Said.Done } }

    /**
     * Everything of it goes from this phone. False when the computer does not know that yet, so somebody has to take the phone out there. It goes on
     * when the page is left, because the computer may have forgotten this phone by then. [IOException] when this phone cannot take it away.
     */
    suspend fun disconnect(): Boolean = withContext(NonCancellable + Dispatchers.IO) {
        // A person waits for it, and the page says what to do when the computer was not told.
        val told = call(ComputerCall.Disconnect, within = minOf(bound, ComputerBound.GOODBYE)) == Said.Done
        val line = open()
        store.disconnect(id)
        line?.close()
        views.value = View(null, KeyIs.Gone)
        told
    }

    /** [but] is for a result that means something else to this call. */
    private suspend fun call(call: ComputerCall, folder: ComputerId? = null, inside: Boolean = false, within: Duration = bound, but: (ComputerCallResult?) -> Said? = { null }): Said = withLine(minOf(within, bound)) { line, number ->
        bounded(within) {
            val result = line.call(number, call)
            but(result)?.let { return@bounded it }
            said(result, inside, views.value.folders?.firstOrNull { it.id == folder }?.away)
        }
    }

    /** Checks first that it is this computer, and which contract both speak. */
    private suspend fun withLine(within: Duration = bound, go: suspend (ComputerLine, Int) -> Said): Said = withContext(Dispatchers.IO) {
        val line = open() ?: return@withContext Said.NotReached
        try {
            val hello = bounded(within) { line.hello() } ?: return@withContext Said.Failed
            if (hello.computer != id) return@withContext Said.NotChecked
            val number = (ContractRules.common(ContractRules.SPEAKS, hello.contract) as? CommonContract.Use)?.number ?: return@withContext Said.Failed
            recordHelloName(hello)
            go(line, number)
        } catch (_: ComputerNotVerified) { Said.NotChecked } catch (_: ComputerTooMuch) { Said.Later(null) } catch (_: ComputerRevoked) { Said.Removed } catch (e: ComputerRefused) { said(e.refusal.let { ComputerCallResult.Fault(ComputerFault(it.why, it.seconds, it.until)) }, true, null) } catch (_: ComputerUnreadable) { Said.Failed } catch (_: ComputerTooLarge) { Said.TooLarge } catch (_: IOException) { Said.NotReached }
    }

    @Synchronized private fun recordHelloName(hello: ComputerHello) {
        try {
            val stored = store.book[id] ?: return
            if (stored.name == hello.name) return
            val saved = store.change(id, stored.pairing) { it.hears(id, hello, now()) }[id] ?: return
            views.update { if (it.computer?.pairing == stored.pairing) it.copy(computer = saved) else it }
        } catch (_: PairingIsOver) {
        } catch (_: IOException) {
        }
    }

    companion object {
        private const val TRIES = 3
        /** An older computer has no ears for what an app can use. */
        private const val USES_SINCE = 3

        /** [inside]: it was asked about something below the folder. [away]: what the computer said last of this folder, for the time since when. */
        fun said(result: ComputerCallResult?, inside: Boolean, away: SharedFolder.Gone?): Said = when (result) {
            ComputerCallResult.Done -> Said.Done
            is ComputerCallResult.Page -> Said.Page(result.content.items, result.content.more)
            is ComputerCallResult.Parcel -> Said.Ready(result.content)
            is ComputerCallResult.Found -> Said.Found(result.content)
            is ComputerCallResult.Fault -> when (result.content.why) {
                ComputerWhy.Removed, ComputerWhy.PhoneNotKnown -> Said.Removed
                ComputerWhy.DiskFull -> Said.NoSpaceThere
                ComputerWhy.TooLong -> Said.TooLarge
                ComputerWhy.Paused -> Said.Paused(result.content.until)
                ComputerWhy.GettingReady, ComputerWhy.NoRoom, ComputerWhy.Busy -> Said.Later(result.content.seconds)
                // Without a time it is a limit, such as one of 500 files.
                ComputerWhy.TooMany -> result.content.seconds?.let { Said.Later(it) } ?: Said.Failed
                ComputerWhy.NotAllowed -> Said.NotAllowed
                ComputerWhy.NotFound -> if (inside) Said.NotThere else Said.NotAllowed
                ComputerWhy.FolderAway -> Said.FolderAway(away?.since)
                else -> Said.Failed
            }
            else -> Said.Failed
        }

        /** The same for [find] and [take], which are about no folder. */
        internal fun anyFile(result: ComputerCallResult?): Said = when ((result as? ComputerCallResult.Fault)?.content?.why) {
            ComputerWhy.NotAllowed -> Said.NotSwitchedOn
            // Changed: it was replaced since, or it is gone.
            ComputerWhy.Expired, ComputerWhy.PickNotProved, ComputerWhy.Changed -> Said.TooOld
            else -> said(result, inside = true, away = null)
        }

        /** Each time the app comes to the front, see [ComputerDesk.wake]. A file that cannot be read now waits for the next time. */
        fun wake(ctx: Context) {
            if (!ComputerSwitch.on) return
            ContextEngine.scope.launch(Dispatchers.IO) { runCatching { wake(ComputerStore.get(ctx)) { of(ctx, it) } } }
        }
        suspend fun wake(store: ComputerStore, desk: (ComputerId) -> ComputerDesk) = coroutineScope { for (c in store.book.computers) launch { desk(c.id).wake() } }

        private val desks = mutableMapOf<ComputerId, ComputerDesk>()
        /** One for each computer, so that every page shows the same. */
        fun of(ctx: Context, id: ComputerId) = synchronized(desks) {
            desks.getOrPut(id) { ComputerDesk(ComputerStore.get(ctx), id, ComputerBuild::line, ended = { work, end -> JobNotes.ended(ctx, work, end) }, hasKey = { (ComputerBuild.pickKey ?: PhonePickKey(ctx.applicationContext)).kept(id) }, says = PhoneLacks.says(ctx.applicationContext)) { System.currentTimeMillis() / 1000 } }
        }
    }
}

/** What a page shows of one folder: one look at a time, and an answer to an earlier one counts for nothing. */
class ComputerListing(private val ask: suspend (path: String, find: String, after: String?) -> ComputerDesk.Said) {
    /** [items] is null until there is a list, which is not the same as an empty one. [going]: more of it is on its way. */
    data class Shown(val items: List<ComputerItem>? = null, val more: String? = null, val said: ComputerDesk.Said? = null, val going: Boolean = false) {
        /** One that this phone may not see any more is off the list already. */
        val mayStop get() = said != ComputerDesk.Said.NotAllowed
    }
    private val now = MutableStateFlow(Shown())
    val shown: StateFlow<Shown> = now
    private var turn = 0
    /** The last ask was for the next page. */
    private var next = false
    private var path = ""; private var find = ""

    suspend fun look(path: String, find: String) {
        val mine = ++turn
        val before = now.value.takeIf { path == this.path && find == this.find }
        this.path = path; this.find = find; next = false
        now.value = Shown()
        val said = ask(path, find, null)
        // A pause says nothing about the list, so the one of before stays.
        if (mine == turn) now.value = taken(said, before?.takeIf { said is ComputerDesk.Said.Paused })
    }

    suspend fun more() {
        val before = now.value; val after = before.more ?: return
        if (before.going) return
        val mine = turn; next = true
        now.value = before.copy(going = true)
        val said = ask(path, find, after)
        if (mine == turn) now.value = taken(said, before)
    }

    private fun taken(said: ComputerDesk.Said, before: Shown?) =
        if (said is ComputerDesk.Said.Page) Shown(before?.items.orEmpty() + said.items, said.more, said) else Shown(before?.items, before?.more, said)

    /** A pause is over. Only what it refused is asked for again, and once. */
    suspend fun goesOn() { if (now.value.said is ComputerDesk.Said.Paused) { if (next) more() else look(path, find) } }

    /** Something else of this folder did not work, and the list stays. */
    fun says(said: ComputerDesk.Said) { now.value = now.value.copy(said = said) }
}
