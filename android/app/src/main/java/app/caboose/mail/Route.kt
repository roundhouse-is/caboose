package app.caboose.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** One account as the tools use it. [trouble] says why it cannot be used now, null when it can. */
class Linked(val id: String, val address: String, val store: MailStore, val trouble: String? = null, val open: () -> MailBackend) {
    val name get() = address.ifBlank { "Mail account $id" }
    /** The provider name the account was added with, for the mailbox's name on screen. */
    var provider: String = "Other"
    fun named(all: List<Linked>): String = MailName.of(MailName.Box(address, provider), all.map { MailName.Box(it.address, it.provider) })
}

/** A message as the model knows it: `2-i57` is UID 57 in the inbox of account 2, `2-a57` the same in all mail and `2-s57` in sent mail. */
data class MsgId(val account: String, val folder: String, val uid: Long) {
    override fun toString() = "$account-${when (folder) { "all" -> "a"; "sent" -> "s"; else -> "i" }}$uid"

    companion object {
        private val form = Regex("(?:(\\d{1,6})-)?([ias])(\\d{1,18})")

        fun parse(raw: String, accounts: List<Linked>): Pair<MsgId, Linked> {
            val m = form.matchEntire(raw.trim()) ?: throw MailToolException("That is not a message id from a search.")
            val (account, kind, uid) = m.destructured
            // An id from before there could be several accounts. It means the first one, and is not guessed once there is another.
            if (account.isEmpty() && accounts.singleOrNull()?.id != MailKeys.FIRST) throw MailToolException("That message id does not say which mail account it is from. Search again.")
            val id = account.ifEmpty { MailKeys.FIRST }
            val l = accounts.firstOrNull { it.id == id } ?: throw MailToolException("That message is in a mail account that is no longer on this phone.")
            return MsgId(id, when (kind) { "a" -> "all"; "s" -> "sent"; else -> "inbox" }, uid.toLong()) to l
        }
    }
}

/** Which account a call is about. Code only: an account is never guessed for something that is written. */
object MailRoute {
    private fun JsonObject.str(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty().trim()

    private fun names(l: List<Linked>) = l.joinToString(", ") { it.name }

    /** What a model writes for "no account named". */
    private val every = setOf("", "all", "any", "every", "both", "none", "null", "*", "all accounts", "any account")

    /** The accounts [want] names: one by its address, or every one whose address or provider it is part of. All of them when it is blank. */
    fun named(accounts: List<Linked>, want: String): List<Linked> {
        if (accounts.isEmpty()) throw MailToolException("Mail is not connected.")
        accounts.firstOrNull { it.address.equals(want.trim(), true) }?.let { return listOf(it) }
        return (if (want.isBlank()) accounts else accounts.filter { it.address.contains(want.trim(), true) })
            .ifEmpty { if (want.trim().lowercase() in every) accounts else throw MailToolException("No mail account matches \"${want.take(80)}\". Accounts: ${names(accounts)}.") }
    }

    /** [l] if it works and the switch [on] allows it, else the reason as an error. */
    fun usable(l: Linked, off: String, on: (MailPrefs) -> Boolean): Linked {
        l.trouble?.let { throw MailToolException("${l.name} $it.") }
        if (!on(l.store.value)) throw MailToolException("$off is switched off for ${l.name}.")
        return l
    }

    /** The accounts that a call which reads may use, and those left out that the user would expect to be in. */
    class Readable(val use: List<Linked>, val out: List<Linked>)

    fun readable(accounts: List<Linked>, want: String, off: String, on: (MailPrefs) -> Boolean): Readable {
        val named = named(accounts, want)
        val use = named.filter { it.trouble == null && on(it.store.value) }
        if (use.isEmpty()) usable(named.first(), off, on)
        return Readable(use, named.filter { it.trouble == NEEDS_SIGN_IN })
    }

    /**
     * The account a draft or a send goes out from: the one named, the one that received the mail being answered, or the only one there is.
     * Anything else is an error that lists the accounts.
     */
    fun sender(a: JsonObject, accounts: List<Linked>, send: Boolean): Linked {
        if (accounts.isEmpty()) throw MailToolException("Mail is not connected.")
        val want = a.str("account")
        val named = if (want.isEmpty()) null else accounts.firstOrNull { it.address.equals(want, true) }
            ?: throw MailToolException("No mail account has the address \"${want.take(80)}\". Accounts: ${names(accounts)}.")
        val got = a.str("reply_to_id").takeIf { it.isNotEmpty() }?.let { MsgId.parse(it, accounts).second }
        if (named != null && got != null && named.id != got.id)
            throw MailToolException("That message came to ${got.name}, and a reply goes from there. Leave out account, or leave out reply_to_id to write a new mail from ${named.name}.")
        val from = named ?: got ?: accounts.singleOrNull()
            ?: throw MailToolException("There are several mail accounts: ${names(accounts)}. Give account the address to write from. Ask the user when it is not clear.")
        return if (send) usable(from, "Sending") { it.send } else usable(from, "Read and search") { it.read }
    }

    const val NEEDS_SIGN_IN = "needs the user to sign in again"
    const val SWITCHED_OFF = "is switched off"
}

/** Asks several accounts at the same time. One that fails or hangs is reported and holds up nobody. */
class Fan<T>(val got: List<Pair<Linked, T>>, val missed: List<Pair<Linked, String>>, /** Those that answered and only would not search. */ val noSearch: Set<String> = emptySet()) {
    companion object {
        const val LATE = "did not answer in time"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * With one account its error is thrown as it is. With several an error is thrown only when all fail. There is no budget over all
         * the work: a mailbox answers on its own step time, and finished steps are kept by its pass.
         */
        suspend fun <T> out(accounts: List<Linked>, limitMs: Long? = null, ask: (Linked) -> T): Fan<T> {
            accounts.singleOrNull()?.let { return Fan(listOf(it to ask(it)), emptyList()) }
            // Not children of the caller: a socket read cannot be cancelled, so a hung one is left to its own timeout.
            val jobs = accounts.map { l -> l to scope.async { runCatching { ask(l) } } }
            val got = ArrayList<Pair<Linked, T>>(); val missed = ArrayList<Pair<Linked, String>>(); val noSearch = HashSet<String>()
            val end = limitMs?.let { System.nanoTime() + it * 1_000_000 }
            for ((l, j) in jobs) {
                val r = if (j.isCompleted || end == null) j.await() else withTimeoutOrNull((end - System.nanoTime()) / 1_000_000) { j.await() }
                when {
                    r == null -> missed += l to LATE
                    r.isSuccess -> got += l to r.getOrThrow()
                    else -> missed += l to r.exceptionOrNull()!!.let {
                        if ((it as? MailException)?.fault == Fault.NoSearch) noSearch += l.id
                        if (it is MailToolException) it.message.orEmpty() else Faults.classify(it).message.orEmpty()
                    }.trimEnd('.')
                }
            }
            if (got.isEmpty()) throw MailToolException(missed.joinToString(". ") { "${it.first.name}: ${it.second}" } + ".")
            return Fan(got, missed, noSearch)
        }
    }
}
