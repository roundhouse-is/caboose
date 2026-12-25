package app.caboose.mail

/**
 * The one way into a stored mailbox. Every job goes through it, so there is one sign-in at a time and one count of refusals.
 *
 * A server can say no to a good password: too many connections, a lock for a time, a fault of its own. So the first no marks nothing and the
 * second try comes [SECOND_MS] later. Only when that is refused too, the person has to do something.
 */
class MailDoor(private val core: MailCore, private val clock: () -> Long, private val connect: (MailAccount) -> ImapClient) {
    private val lock = Any()
    @Volatile private var tries = 0
    private var last: MailException? = null
    private var pause = 0L
    private var until = 0L

    /** Blocking. Throws [MailException]. With [tap] the person asked, and nobody waits for a time that has not come. */
    fun open(tap: Boolean = false): ImapClient {
        val seen = tries
        return synchronized(lock) {
            // Whoever waited here while another job was refused gets the same answer and does not ask again.
            if (!tap) last?.let { if (tries != seen || clock() < until) throw it }
            val p = core.store.value
            if (!tap && p.refusals == 1 && clock() - p.refusedAt in 0 until SECOND_MS) throw once()
            val began = core.epoch
            val a = MailTokens(core).fresh()
            tries++
            try { connect(a).also { worked(began) } } catch (e: Exception) { throw failed(Faults.classify(e), began).also { last = it } }
        }
    }

    /** A new password: what the old one met says nothing about it. */
    fun forget() = synchronized(lock) { last = null; pause = 0; until = 0 }

    /** Why the sealed record gave nothing. Not a refusal: the server was never asked. */
    fun shut(): MailException {
        if (core.auth.gone || !core.auth.present()) return MailException(Fault.NotConnected, if (core.auth.gone) "This phone can no longer open what it saved for this mailbox. Sign in again." else "Mail is not connected.")
        core.store.update { if (it.shutSince > 0) it else it.copy(shutSince = clock()) }
        return MailException(Fault.Locked, "This phone cannot open the saved password just now. Caboose tries again.")
    }

    private fun once() = MailException(Fault.RefusedOnce, "The mail server did not let Caboose in just now. Caboose tries again soon.")

    private fun worked(began: Int) {
        forget()
        val p = core.store.value
        // Whatever job got in: the page must not say that Caboose still tries.
        val waited = MailState.parse(p.state).let { it is MailState.Failed || it == MailState.Offline || it == MailState.Slow }
        if (p.refusals > 0 || p.silentSince > 0 || waited) core.result(began) {
            it.copy(refusals = 0, refusedAt = 0, silentSince = 0, state = if (waited) MailState.write(MailState.Connected) else it.state, checkedAt = if (waited) clock() else it.checkedAt, cert = if (waited) null else it.cert)
        }
    }

    private fun failed(f: MailException, began: Int): MailException {
        val now = clock()
        if (!f.fault.refused) {
            // A server that is only away is asked again whenever a job wants it; one that answered or hung up gets time.
            if (f.fault == Fault.Offline) { until = 0 } else { pause = (pause * 2).coerceIn(PAUSE_MS, PAUSE_MAX_MS); until = now + pause }
            if (f.fault == Fault.Other) core.result(began) { if (it.silentSince > 0) it else it.copy(silentSince = now) }
            return f
        }
        until = 0
        val p = core.store.value
        val first = p.refusals == 0 || p.refusals == 1 && now - p.refusedAt in 0 until SECOND_MS
        val told = if (first) once() else f
        val kept = core.fault(told, began) { it.copy(refusals = if (first) 1 else 2, refusedAt = if (it.refusals == 0) now else it.refusedAt, silentSince = 0) }
        // It was about a mailbox that is off or gone by now, or about the password before this one.
        return if (kept) told else MailException(Fault.NotConnected, "Mail is not connected.")
    }

    companion object {
        const val SECOND_MS = 30 * 60_000L
        /** After so long without an answer about the password, the page offers a new one too. */
        const val SILENT_MS = 4 * 3_600_000L
        private const val PAUSE_MS = 60_000L
        private const val PAUSE_MAX_MS = 15 * 60_000L
    }
}
