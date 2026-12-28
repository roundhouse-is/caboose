package app.caboose.asks

import app.caboose.agent.ToolDef
import app.caboose.net.told
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

/**
 * The call that a card asks about, as the card shows it now. What runs after the yes is what [take] gives, so a yes for an older [Now.revision]
 * runs nothing. [remake] checks changed arguments like those of a new call and gives them with the words of the card. The same shape as
 * [app.caboose.calendar.EventCard], which is the state of an event's card.
 */
class GateCall(args: JsonObject, summary: String, /** The tool, for its parameters. Null where no spoken change is offered. */ val def: ToolDef? = null, private val remake: suspend (JsonObject) -> Pair<JsonObject, String>) {
    /** [given]: the arguments before the app settled them, which a change starts from. */
    data class Now(val args: JsonObject, val summary: String, val revision: Int = 0, val closed: Boolean = false, val given: JsonObject = args)

    constructor(given: JsonObject, args: JsonObject, summary: String, def: ToolDef, remake: suspend (JsonObject) -> Pair<JsonObject, String>) : this(args, summary, def, remake) { _state.value = Now(args, summary, given = given) }

    private val _state = MutableStateFlow(Now(args, summary))
    val state: StateFlow<Now> = _state
    private val one = Mutex()

    /** Null when the card shows [args] now, else why not. */
    suspend fun change(args: JsonObject): String? = one.withLock {
        val was = _state.value
        if (was.closed) return GONE
        val (made, words) = try { remake(args) } catch (e: CancellationException) { throw e } catch (e: Exception) { return e.told("That does not work.") }
        put(was, Now(made, words, was.revision + 1, given = args))
    }

    @Synchronized private fun put(was: Now, now: Now): String? = if (_state.value !== was) GONE else { _state.value = now; null }

    /** The yes to [revision], or to what the card shows now. From here on nothing changes it. Null when it is another card by now. */
    @Synchronized fun take(revision: Int? = null): JsonObject? {
        val now = _state.value
        if (revision != null && revision != now.revision) return null
        _state.value = now.copy(closed = true)
        return now.args
    }
    @Synchronized fun close() { _state.value = _state.value.copy(closed = true) }

    private companion object { const val GONE = "The card is answered already." }
}
