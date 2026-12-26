package app.caboose.computer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A password or a code for one field of a website, as the person types it on the card that asks. It is only in here until [take] gives it to
 * the line to the computer: no chat, no draft, no notice, no log and no model has it. So this prints nothing of it.
 */
class TypedSecret(/** A code, not a password. */ val code: Boolean) {
    private val _text = MutableStateFlow("")
    val text: StateFlow<String> = _text
    val ready get() = _text.value.isNotEmpty()

    fun type(new: String) { _text.value = new.take(MOST) }
    /** Gives it once and forgets it. */
    fun take(): String = _text.value.also { _text.value = "" }
    override fun toString() = "TypedSecret"

    companion object { /** The contract takes no more. */ const val MOST = 2_000 }
}
