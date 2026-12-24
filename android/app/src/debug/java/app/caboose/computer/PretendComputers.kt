package app.caboose.computer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import java.io.IOException

/**
 * Computers inside of the app, for its pages while there is no line to a real one. All of it is invented. [words] say what goes on, with a + between
 * them, see docs/reference/debug-flags.md. Nothing here goes by time: what happens at the computer happens when [yes] or [set] is called. What
 * stands after `then:` goes on once the computer is connected.
 */
class PretendComputers(words: String) : ComputerMeeting, ComputerStandIn {
    private fun words(s: String) = s.split('+').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    @Volatile private var going = words(words.substringBefore("then:"))
    @Volatile private var then = words.substringAfter("then:", "").takeIf { it.isNotEmpty() }?.let(::words)
    private val turns = MutableStateFlow(0)
    private val folders = mutableListOf(ComputerFolder("f-1", "Photos 2026", 1204), ComputerFolder("f-2", "Holiday \u202Eslides\n", 5000), ComputerFolder("f-3", "Tax and insurance papers of the whole family", 38))
    private var things = 12
    private var asked: CompletableDeferred<Boolean>? = null
    private var states = 0

    val withCamera get() = "camera" in going
    override val noCamera get() = "nocamera" in going
    /** The same id with the same key again is the same computer. */
    override val code get() = if ("othercode" in going) "https://caboose.example/menu" else "https://caboose.example/connect#v=1&host=" + if ("second" in going) SECOND else FIRST

    fun set(words: String) { going = words(words); states = 0; turns.value++ }

    override suspend fun meet(code: String): ComputerMeeting.Answer {
        val not = mapOf("used" to NotConnected.UsedByAnother, "over" to NotConnected.CodeOver, "nobody" to NotConnected.NoSuchComputer, "tries" to NotConnected.TooManyTries, "failed" to NotConnected.Other)
        not.entries.firstOrNull { it.key in going }?.let { return ComputerMeeting.Answer.Not(it.value) }
        if ("clock" in going) throw ComputerNotVerified()
        if ("early" in going) throw IOException("The line broke off.")
        if ("asking" in going) CompletableDeferred<Unit>().await()
        val id = code.substringAfter("host=").takeIf { it == SECOND } ?: FIRST
        val yes = CompletableDeferred<Boolean>().also { asked = it }
        return ComputerMeeting.Answer.Met(id, RequestId.new(), name(id), listOf("maple", "river", "lantern"), if ("otherkey" in going) "key-of-a-stranger" else "key-of-$id") {
            val said = yes.await()
            if ("lost" in going) throw IOException("The line broke off.")
            if ("notin" in going) throw ComputerRevoked()
            hello(id, if (said && "no" !in going) ComputerStanding.In else ComputerStanding.Unknown).also { if (it.standing == ComputerStanding.In) then?.let { next -> going = next; then = null; states = 0 } }
        }
    }

    /** Somebody at the computer says yes to the words. */
    override fun yes() { asked?.complete(true) }

    private fun name(id: ComputerId) = if (id == SECOND && "named" in going) "Studio" else null
    private fun hello(id: ComputerId, standing: ComputerStanding) =
        ComputerHello(if ("old" in going) ComputerVersions(0, 0) else if ("new" in going) ComputerVersions(9, 9) else ComputerVersions(1, 3), "0.4.0", if ("stranger" in going) "somebody-else" else id, name(id), "en", standing, listOf("folders", "jobs"))

    fun line(id: ComputerId): ComputerLine = Line(id)

    private inner class Line(private val id: ComputerId) : ComputerLine, ComputerFolderNews {
        private fun here() { if ("clock" in going) throw ComputerNotVerified(); if ("revoked" in going) throw ComputerRevoked(); if ("full" in going) throw ComputerTooMuch(); if ("off" in going || "away" in going && states > 0) throw IOException("It is away.") }

        override suspend fun hello(): ComputerHello? {
            if ("quiet" in going) CompletableDeferred<Unit>().await()
            here()
            return if ("garbled" in going) null else hello(id, if ("removed" in going) ComputerStanding.Removed(ComputerStandingRemovedInner(NOW + 6 * 24 * 3600)) else if ("unknown" in going) ComputerStanding.Unknown else ComputerStanding.In)
        }

        override suspend fun state(contract: Int): ComputerState {
            here(); states++
            val paused = if ("paused" in going) ComputerPaused(System.currentTimeMillis() / 1000 / 3600 * 3600 + 7200) else null
            val none = "empty" in going
            return ComputerState(1, ComputerMachine(name(id), if (id == SECOND) ComputerSystem.Linux else ComputerSystem.Mac, paused), ComputerYou("Phone", ComputerMay.OwnThings(ComputerMayOwnThingsInner(false)), null, false),
                if ("others" in going) listOf(ComputerOther("Anna", false), ComputerOther("Ben", false)) else emptyList(),
                ComputerAi(ComputerAiState.NotTurnedOn, 0, ComputerDoer.Nobody, ComputerDoer.Nobody, ComputerDoer.Nobody, ComputerDoer.Nobody, ComputerDoer.Nobody),
                listOf("folders", "jobs"), emptyList(), if (none) emptyList() else folders.toList(),
                ComputerOwnFolder(if (none) 0 else things, if (none) 0 else 48_000_000, null, false), emptyList(), emptyList())
        }

        override suspend fun away() = if ("folderaway" in going) mapOf("f-2" to SharedFolder.Gone(System.currentTimeMillis() / 1000 / 3600 * 3600 - 3600)) else emptyMap()
        /** What was set when this line was asked last, so that nothing set since then is missed. */
        private var last = turns.value
        override suspend fun live(contract: Int, after: Long, heard: suspend (ComputerLive) -> Unit) {
            while (true) {
                last = turns.value
                val standing = hello()?.standing ?: return
                if (standing != ComputerStanding.In) { heard(ComputerLive.Standing(standing)); return }
                heard(ComputerLive.State(state(contract))); changed()
            }
        }
        override suspend fun changed() { val was = last; last = turns.first { it != was } }

        override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult {
            here()
            fun fault(why: ComputerWhy, seconds: Int? = null) = ComputerCallResult.Fault(ComputerFault(why, seconds))
            if ("later" in going && call != ComputerCall.Disconnect) return fault(ComputerWhy.Busy, 240)
            return when (call) {
                ComputerCall.Disconnect -> if ("deaf" in going) throw IOException("It does not hear.") else ComputerCallResult.Done
                ComputerCall.AddFolder -> ComputerCallResult.AtTheComputer
                is ComputerCall.RemoveFolder -> { folders.removeAll { it.folder == call.content.folder }; ComputerCallResult.Done }
                is ComputerCall.List -> when {
                    "notallowed" in going || "moved" in going && call.content.path.isNotEmpty() -> fault(ComputerWhy.NotFound)
                    // The word for it is not in the types yet, and one that they do not know is read as this.
                    call.content.folder in away() -> fault(ComputerWhy.Failed)
                    else -> page(call.content)
                }
                else -> fault(ComputerWhy.CallNotKnown)
            }
        }
    }

    private fun page(list: ComputerList): ComputerCallResult {
        val at = if (list.path.isEmpty()) "" else list.path + "/"
        fun item(name: String, files: Int?, bytes: Long) = ComputerItem(name, at + name, files, bytes, NOW)
        val all = when {
            list.folder == "own" && "empty" in going -> emptyList()
            list.path.isEmpty() -> listOf(item("Lake in summer", 212, 900_000_000), item("Old scans", 0, 0), item("Beach at sunset.jpg", null, 3_400_000), item("A letter to the insurance about the broken window in the kitchen.pdf", null, 182_000), item("Notes.txt", null, 900))
            list.path.endsWith("Old scans") -> emptyList()
            else -> (1..60).map { item("Picture $it.jpg", null, 2_000_000L + it) }
        }.filter { it.name.contains(list.find.orEmpty(), ignoreCase = true) }
        val from = list.after?.toIntOrNull() ?: 0
        return ComputerCallResult.Page(ComputerPage(all.drop(from).take(50), (from + 50).takeIf { it < all.size }?.toString()))
    }

    companion object { const val FIRST = "pretend-1"; const val SECOND = "pretend-2"; private const val NOW = 1_798_100_000L }
}
