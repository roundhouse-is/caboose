package app.caboose.agent

import kotlinx.serialization.json.JsonObject
import java.util.Collections

/**
 * Offers the download of Python in the chat that needs it. It is asked for also when code may run without asking: that answers what a tool
 * may do, and this puts something on the phone. Auto mode answers it, and [NOTE] stands in the chat while it loads.
 */
object PyOffer {
    const val ASK = "Download Python for this?\nCaboose needs it to calculate here. It is 6.4 MB to download and takes 13.5 MB on this phone. You can remove it in Settings."
    const val YES = "Download"
    const val NOTE = "Downloading Python, 6.4 MB"
    private const val NO = "The user does not want to download Python. Use language js instead, and do not ask for Python again in this chat."
    /** Chats in which the person said no. They are not asked twice. */
    private val declined = Collections.synchronizedSet(mutableSetOf<String>())

    /** Whether [tool] needs the download first, with somebody there to ask. */
    fun needed(tool: String, a: JsonObject, chat: String, attended: Boolean, installed: () -> Boolean): Boolean =
        attended && tool == "code_run" && chat !in declined && runCatching { CodeRun.lang(a) }.getOrNull() == CodeLang.Python && !installed()

    /** What the model is told after anything but a yes. Only a person's own no is remembered. */
    fun refused(chat: String, answer: Answer): String = if (answer == Answer.No) NO.also { if (chat.isNotEmpty()) declined += chat } else answer.told
    /** The person asked for the skipped step again. */
    fun again(chat: String) { declined -= chat }
}
