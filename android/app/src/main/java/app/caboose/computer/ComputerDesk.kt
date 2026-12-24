package app.caboose.computer

import android.content.Context
import app.caboose.agent.ContextEngine
import app.caboose.data.Opened
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** A folder that this phone may see at the computer, as the pages show it. */
data class SharedFolder(val id: ComputerId, val name: String, val files: Int, /** It is not there now, such as one on a disk that was pulled out. */ val away: Gone? = null) {
    /** [since] is when the computer noticed. */
    data class Gone(val since: Long?)
}

/**
 * What the contract has a name for already and the types of this app do not: which folders are not there now. A line that knows it says it here.
 * Once the types have it, it is read from the state and this goes.
 */
interface ComputerFolderNews {
    suspend fun away(): Map<ComputerId, SharedFolder.Gone>
    /** Returns when the state of the computer is another one, and when the line opens or breaks. A line that is not open goes on dialing. */
    suspend fun changed()
}

/** What the pages know of one connected computer, and what they do there. What it said last stays when it is not reached. */
class ComputerDesk(private val store: ComputerStore, private val id: ComputerId, private val line: (ComputerId, String) -> ComputerLine?, private val now: () -> Long) {
    enum class Reach { /** Not heard since the app started. */ Asking, Here, NotHere, /** See [ComputerNotVerified]. */ NotChecked, /** See [ComputerTooMuch]. */ Later, UpdatePhone, UpdateComputer }

    /** [computer] is null when it is not connected any more. */
    data class View(val computer: KnownComputer?, val key: KeyIs, val reach: Reach = Reach.Asking, val away: Map<ComputerId, SharedFolder.Gone> = emptyMap(),
        /** It may have a new key, and then only a new code helps: it could not be checked for more than a day, or at the third try by hand. */ val anew: Boolean = false) {
        val can get() = ComputerCan.read(computer?.state?.can.orEmpty())
        /** Null as long as the computer has not said them, which is not the same as none. */
        val folders get() = computer?.state?.folders?.map { SharedFolder(it.folder, ComputerText.clean(it.name, ComputerText.NAME), it.files, away[it.folder]) }
        val reached get() = reach != Reach.NotHere && reach != Reach.NotChecked && reach != Reach.Later
        fun standing(network: Boolean, now: Long) = computer?.let { Standing.of(it, network, reached, null, key, now) }
    }

    /** What came of something that the person asked for. */
    sealed interface Said {
        /** Whether the same may come to something else in a moment. */
        val again get() = this != NotAllowed && this != NotThere
        data object Done : Said
        data object AtTheComputer : Said
        /** [more] asks for the next page. */
        data class Page(val items: List<ComputerItem>, val more: String?) : Said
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
    private val one = Mutex()

    /** The tries by hand that could not check it, since it was checked last. */
    private var tries = 0

    /** Asks the computer anew. [byHand]: the person wants that. */
    suspend fun refresh(byHand: Boolean = false) = withContext(Dispatchers.IO) { one.withLock { ask(byHand) } }

    /**
     * The app came to the front. A computer cannot call a phone, so one that was put back there hears of it only by asking. A computer that is
     * connected is not asked, and one that is being asked is not asked twice.
     */
    suspend fun wake() { if (!one.isLocked && !connected) refresh() }
    private val connected get() = views.value.let { it.reach == Reach.Here && it.computer?.access == ComputerStanding.In }

    /** Goes on until the page is closed, and asks anew each time something is different there. An answer that is awaited already will do. */
    suspend fun watch() {
        if (one.isLocked) one.withLock { } else refresh()
        while (true) { (open() as? ComputerFolderNews ?: return).changed(); refresh() }
    }

    private fun open() = (store.key(id) as? Opened.Text)?.plain?.let { line(id, it) }

    private suspend fun ask(byHand: Boolean) {
        val known = store.book[id]
        val reach = if (known == null) Reach.NotHere else try { hear(known.pairing) } catch (_: ComputerNotVerified) { Reach.NotChecked } catch (_: ComputerTooMuch) { Reach.Later } catch (_: ComputerRevoked) {
            // Disconnected or connected anew in between: then it was about the pairing of before.
            try { store.revoked(id, known.pairing, now()); Reach.Here } catch (_: PairingIsOver) { Reach.NotHere }
        } catch (_: IOException) { Reach.NotHere }
        val away = if (reach == Reach.Here) try { (open() as? ComputerFolderNews)?.away().orEmpty() } catch (_: IOException) { views.value.away } else views.value.away
        if (known != null && reach == Reach.NotChecked) {
            if (byHand) tries++
            // Disconnected in between, or the disk is full: the next look counts then.
            try { store.change(id, known.pairing) { it.notChecked(id, now()) } } catch (_: IOException) {}
        } else if (reach != Reach.NotHere && reach != Reach.Later) tries = 0
        val computer = store.book[id]
        val anew = reach == Reach.NotChecked && (tries >= TRIES || computer?.unchecked?.let { now() - it > Since.DAY } == true)
        views.value = View(computer, store.keyIs(id), reach, away, anew)
    }

    private suspend fun hear(pairing: String): Reach {
        val line = open() ?: return Reach.NotHere
        val hello = line.hello() ?: return Reach.NotHere
        if (hello.computer != id) return Reach.NotChecked
        store.change(id, pairing) { it.hears(id, hello, now()) }
        if (hello.standing != ComputerStanding.In) return Reach.Here
        val number = when (val c = ContractRules.common(ContractRules.SPEAKS, hello.contract)) {
            is CommonContract.Use -> c.number
            is CommonContract.Update -> return if (c.who == ComputerWhy.UpdatePhone) Reach.UpdatePhone else Reach.UpdateComputer
        }
        val state = line.state(number) ?: return Reach.NotHere
        store.change(id, pairing) { it.hears(id, ComputerLive.State(state), now()).book }
        return Reach.Here
    }

    suspend fun addFolder() = call(ComputerCall.AddFolder)

    /** The folder goes from the list only when the computer said so. One that was not seen any more is gone as well. */
    suspend fun remove(folder: ComputerId): Said {
        val pairing = store.book[id]?.pairing
        val said = call(ComputerCall.RemoveFolder(ComputerCallRemoveFolderInner(folder)), folder).let { if (it == Said.NotAllowed) Said.Done else it }
        if (said == Said.Done && pairing != null) withContext(Dispatchers.IO) {
            one.withLock {
                runCatching { store.change(id, pairing) { b -> b.copy(computers = b.computers.map { c -> if (c.id != id) c else c.copy(state = c.state?.let { s -> s.copy(folders = s.folders.filter { it.folder != folder }) }) }) } }
                views.value = views.value.copy(computer = store.book[id])
            }
        }
        return said
    }

    suspend fun list(folder: ComputerId, path: String, find: String? = null, after: String? = null) =
        call(ComputerCall.List(ComputerList(folder, path, find?.takeIf { it.isNotBlank() }, after)), folder, inside = path.isNotEmpty())

    /** Everything of it goes from this phone. False when the computer does not know that yet, so somebody has to take the phone out there. */
    suspend fun disconnect(): Boolean = withContext(Dispatchers.IO) {
        val told = call(ComputerCall.Disconnect) == Said.Done
        one.withLock { store.disconnect(id); views.value = View(null, KeyIs.Gone) }
        told
    }

    private suspend fun call(call: ComputerCall, folder: ComputerId? = null, inside: Boolean = false): Said = withContext(Dispatchers.IO) {
        val line = open() ?: return@withContext Said.NotReached
        try {
            val number = line.hello()?.let { ContractRules.common(ContractRules.SPEAKS, it.contract) as? CommonContract.Use }?.number ?: return@withContext Said.Failed
            val result = line.call(number, call)
            val away = if (result is ComputerCallResult.Fault && folder != null) (line as? ComputerFolderNews)?.away()?.get(folder) else null
            said(result, inside, away)
        } catch (_: ComputerNotVerified) { Said.NotChecked } catch (_: ComputerTooMuch) { Said.Later(null) } catch (_: IOException) { Said.NotReached }
    }

    companion object {
        private const val TRIES = 3

        /** [inside]: it was asked about something below the folder. [away]: the computer says that this folder is not there now. */
        fun said(result: ComputerCallResult?, inside: Boolean, away: SharedFolder.Gone?): Said = when (result) {
            ComputerCallResult.Done -> Said.Done
            ComputerCallResult.AtTheComputer -> Said.AtTheComputer
            is ComputerCallResult.Page -> Said.Page(result.content.items, result.content.more)
            is ComputerCallResult.Fault -> when (result.content.why) {
                ComputerWhy.Paused -> Said.Paused(result.content.until)
                ComputerWhy.GettingReady, ComputerWhy.NoRoom, ComputerWhy.Busy -> Said.Later(result.content.seconds)
                ComputerWhy.NotAllowed -> Said.NotAllowed
                ComputerWhy.NotFound -> if (inside) Said.NotThere else Said.NotAllowed
                else -> if (away != null) Said.FolderAway(away.since) else Said.Failed
            }
            else -> Said.Failed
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
            desks.getOrPut(id) { ComputerDesk(ComputerStore.get(ctx), id, ComputerBuild::line) { System.currentTimeMillis() / 1000 } }
        }
    }
}
