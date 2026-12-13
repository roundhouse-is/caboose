package app.caboose.skills

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Writes what the tracker learned about the skills in use, at the end of a turn or when one is stopped. */
object SkillTurns {
    suspend fun record(repo: SkillRepo, done: List<UseTracker.Done>) = done.forEach { d ->
        runCatching { repo.updateUse(d.useId) { it.copy(steps = d.steps, outcome = d.outcome, corrected = if (d.weak && it.corrected == "NONE") "WEAK" else it.corrected) } }
    }

    /** Runs one turn. If it is cancelled, every use still being followed in [chat] is recorded as STOPPED before the cancellation goes on. */
    suspend fun <T> guard(chat: String, repo: () -> SkillRepo, onStopped: () -> Unit = {}, block: suspend () -> T): T = try { block() } catch (e: CancellationException) {
        val done = SkillSessions.of(chat).tracker.onStop()
        if (done.isNotEmpty()) withContext(NonCancellable) { runCatching { record(repo(), done); onStopped() } }
        throw e
    }
}
