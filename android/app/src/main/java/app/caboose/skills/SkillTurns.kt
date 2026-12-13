package app.caboose.skills

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Writes what the tracker learned about the skills in use, at the end of a turn or when one is stopped. */
object SkillTurns {
    suspend fun record(repo: SkillRepo, done: List<UseTracker.Done>) = done.forEach { d ->
        runCatching { repo.updateUse(d.useId) { it.copy(steps = d.steps, outcome = d.outcome, corrected = if (d.weak && it.corrected == "NONE") "WEAK" else it.corrected) } }
    }

    /** Runs one turn. If the user stops it, every use still being followed in [chat] is recorded as STOPPED before the cancellation goes on. Leaving the chat writes nothing. */
    suspend fun <T> guard(chat: String, repo: () -> SkillRepo, onStopped: () -> Unit = {}, block: suspend () -> T): T = try { block() } catch (e: CancellationException) {
        if (generateSequence<Throwable>(e) { it.cause }.none { it is UserStop }) throw e
        val done = SkillSessions.of(chat).tracker.onStop()
        if (done.isNotEmpty()) withContext(NonCancellable) { runCatching { record(repo(), done); onStopped() } }
        throw e
    }
}

/** Cancels a turn because the user pressed Stop. Any other cancellation means the chat was left or the app ended. */
class UserStop : CancellationException("stopped by the user")
