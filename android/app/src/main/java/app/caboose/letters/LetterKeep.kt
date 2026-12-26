package app.caboose.letters

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderWatch
import app.caboose.remind.PlainReminder
import app.caboose.remind.Reminders
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Every change of a card goes through here, so that its notices, the title of its chat and its folder stay in line with it. */
object LetterKeep {
    private val lock = Mutex()

    /** Changes the card as it is now, also when two taps come close together. Gives it before and after, or null when nothing changed. */
    suspend fun change(ctx: Context, db: AppDb, id: Long, f: suspend (LetterNote) -> LetterNote): Pair<LetterNote, LetterNote>? = lock.withLock {
        val dao = db.dao(); val m = dao.message(id) ?: return null; val old = LetterNote.of(m) ?: return null; val next = f(old); if (next == old) return null
        val gone = old.reminders.map { it.id }.filter { AppDb.get(ctx).reminders().one(it) == null }.toSet()
        val plan = LetterSteps.follow(next, LocalDateTime.now(), gone, old.letter); val stay = plan.map { it.id }.toSet()
        old.reminders.filter { it.id !in stay }.forEach { Reminders.done(ctx, it.id) }
        val new = next.copy(reminders = plan.map { t -> if (t.id != 0L) t else t.copy(id = Reminders.add(ctx, PlainReminder(text = LetterSteps.notice(t.items.map(next.letter.items::get), t.time), at = t.time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()))) })
        dao.update(new.on(m))
        val today = LocalDate.now(); val was = LetterSay.chat(old.letter, today); val now = LetterSay.chat(new.letter, today)
        // A title that the person or a model gave stays.
        if (now != was && new.doneOn == null) dao.retitle(m.conversationId, was, now)
        if (new.kept) {
            val did = LetterSteps.did(new, id, System.currentTimeMillis())
            if (!old.kept || did.map { it.words to it.quote } != LetterSteps.did(old, id, 0).map { it.words to it.quote }) FolderDesk.work(ctx).letter(new.folder, -id, did)
            FolderWatch.refresh(ctx)
        }
        old to new
    }

    /** **Done** on the notice [id] of a letter. Nothing for a reminder of something else. */
    suspend fun done(ctx: Context, id: Long) {
        val db = AppDb.get(ctx); val m = db.dao().ofKind(LetterNote.KIND).firstOrNull { m -> LetterNote.of(m)?.reminders?.any { it.id == id } == true } ?: return
        change(ctx, db, m.id) { it.did(LetterSteps.ends(it, id), LocalDate.now()) }
    }

    /** What the cards say themselves about the days of the folder [id], see [LetterSteps.told]. */
    suspend fun told(ctx: Context, id: Long): Set<String> {
        val db = AppDb.get(ctx); val notes = kept(ctx, id).ifEmpty { return emptySet() }
        val live = db.reminders().allOnce().map { it.id }.toSet()
        return notes.flatMap { LetterSteps.told(it, live) }.toSet()
    }
    /** The days of [told] that are done on their card. */
    suspend fun ended(ctx: Context, id: Long): Set<String> = kept(ctx, id).flatMap(LetterSteps::ended).toSet()
    /** [told] and [ended] of every folder that has a letter, read once. */
    suspend fun all(ctx: Context): Map<Long, Pair<Set<String>, Set<String>>> {
        val db = AppDb.get(ctx); val notes = db.dao().ofKind(LetterNote.KIND).mapNotNull { LetterNote.of(it) }.filter { it.kept }.ifEmpty { return emptyMap() }
        val live = db.reminders().allOnce().map { it.id }.toSet()
        return notes.groupBy { it.folder }.mapValues { (_, l) -> l.flatMap { LetterSteps.told(it, live) }.toSet() to l.flatMap(LetterSteps::ended).toSet() }
    }
    private suspend fun kept(ctx: Context, id: Long) = AppDb.get(ctx).dao().ofKind(LetterNote.KIND).mapNotNull { LetterNote.of(it) }.filter { it.kept && it.folder == id }

    /** The chat of these cards is gone. A folder that has the letter takes over, and without one the reminders still come. */
    suspend fun forget(ctx: Context, all: List<Message>) {
        val notes = all.mapNotNull { LetterNote.of(it) }.filter { it.kept && AppDb.get(ctx).folders().one(it.folder)?.state == Folder.KEPT }.ifEmpty { return }
        notes.flatMap { it.reminders }.forEach { Reminders.done(ctx, it.id) }; FolderWatch.refresh(ctx)
    }
}
