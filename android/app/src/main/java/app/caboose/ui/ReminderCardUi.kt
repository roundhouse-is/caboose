package app.caboose.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.data.AppDb
import app.caboose.remind.PlainReminder
import app.caboose.remind.Reminders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** How the reminder of a card stands in the store of this phone. */
internal sealed interface Standing {
    /** Not read yet. */
    data object Unread : Standing
    data class Set(val at: Long) : Standing
    data object Out : Standing
    /** It has rung or its time is past. */
    data object Over : Standing
    /** A later answer gave it other words, or the chat comes from another phone, where the number belongs to another one. */
    data object Other : Standing

    companion object {
        fun of(c: FactCard, r: PlainReminder?, now: Long): Standing = when {
            r != null && r.text != c.title -> Other
            r != null -> if (r.shownAt > 0 || r.at <= now) Over else Set(r.at)
            c.state != FactCard.OUT && c.due <= now -> Over
            else -> Out
        }
    }
}

/** What the taps on the card do in the store, and the card after it. */
internal object ReminderTaps {
    private suspend fun held(ctx: Context, c: FactCard) = c.ref.toLongOrNull()?.let { Reminders.held(ctx, it, c.title) }

    suspend fun out(ctx: Context, c: FactCard, now: Long): FactCard? {
        val r = held(ctx, c) ?: return null
        Reminders.done(ctx, r.id)
        return c.copy(state = FactCard.OUT, due = r.at, was = 0, had = "", changedAt = now)
    }

    /** Takes a new reminder out, and gives a changed one its earlier time and words. Null when it is not there any more or is another one since, or when there is no way back. */
    suspend fun undo(ctx: Context, c: FactCard, now: Long): FactCard? {
        if (!FactCards.undoes(c, now)) return null
        // A later card or the person gave it another time, which stays.
        if (held(ctx, c)?.at != c.due) return null
        if (c.state != FactCard.CHANGED) return out(ctx, c, now)
        // Every reminder of this phone has a time.
        val r = held(ctx, c)?.takeIf { c.was > now } ?: return null
        val text = c.had.ifBlank { c.title }
        return if (Reminders.change(ctx, r.id, text, c.was)) c.copy(title = text, state = FactCard.SET, due = c.was, was = 0, had = "", changedAt = now) else null
    }

    suspend fun move(ctx: Context, c: FactCard, at: Long, now: Long): FactCard? {
        val r = held(ctx, c) ?: return null
        return if (Reminders.change(ctx, r.id, r.text, at)) c.copy(state = FactCard.CHANGED, due = at, was = r.at, had = r.text, changedAt = now) else null
    }

    suspend fun again(ctx: Context, c: FactCard, now: Long): FactCard? =
        if (c.due <= now) null else if (held(ctx, c) != null) c else c.copy(ref = "${Reminders.add(ctx, PlainReminder(text = c.title, at = c.due))}", state = FactCard.SET, was = 0, had = "", changedAt = now)
}

/** A reminder that this answer set. It shows how it stands now, also in an old chat. */
@Composable
internal fun ReminderCard(c: FactCard, acts: CardActs) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val zone = ZoneId.systemDefault()
    val rows by remember(c.ref) { AppDb.get(ctx).reminders().all().map { l -> l.filter { "${it.id}" == c.ref } } }.collectAsState(null)
    val stands = rows.let { if (it == null) Standing.Unread else Standing.of(c, it.firstOrNull(), System.currentTimeMillis()) }
    var moving by rememberSaveable { mutableStateOf(false) }; var busy by remember(c) { mutableStateOf(false) }
    val due = if (stands is Standing.Set) stands.at else c.due
    val state = when (stands) { Standing.Unread, Standing.Other -> ""; Standing.Out -> "Taken out"; Standing.Over -> "Over"; is Standing.Set -> if (c.state == FactCard.CHANGED || stands.at != c.due) "Changed" else "Set" }
    val at = FactCards.dueWords(due, LocalDateTime.now(), zone)
    fun work(none: String = FactCards.GONE, what: suspend (Long) -> FactCard?) {
        if (busy) return
        busy = true
        // It ends also when the card scrolls away, or the reminder would change and the card not know of it.
        scope.launch(NonCancellable) {
            val now = System.currentTimeMillis()
            val next = try { withContext(Dispatchers.IO) { what(now) } } catch (e: Exception) { busy = false; throw e }
            // Until the saved card is here, a second tap would do the same thing again.
            if (next == null || next == c) busy = false
            if (next == null) acts.say(none) else if (next != c) acts.change?.invoke(next)
        }
    }
    Column(Modifier.testTag("card-reminder").cardBox().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = listOf("Reminder", state, at, c.title).filter { it.isNotBlank() }.joinToString(". ") }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Stencil(listOf("Reminder", state).filter { it.isNotEmpty() }.joinToString(", "), color = C.text2)
            Text(at, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = if (stands is Standing.Out || stands is Standing.Over) C.text2 else C.text)
            Text(c.title, style = T.body, color = C.text)
        }
        // While the answer is still written there is nothing to keep the change in.
        if (acts.change != null) when (stands) {
            is Standing.Set -> ButtonPair {
                // What this card knows how to undo is only what it made itself.
                if (stands.at == c.due) FactCards.back(c, System.currentTimeMillis()).let { w ->
                    OutlineButton(w, spoken = "$w, ${c.title}") { work(FactCards.SINCE) { now -> if (!FactCards.undoes(c, now)) { if (w == "Undo") { acts.say(FactCards.PAST); c } else ReminderTaps.out(ctx, c, now) } else ReminderTaps.undo(ctx, c, now) } }
                }
                OutlineButton("Change the time", spoken = "Change the time, ${c.title}") { moving = true }
            }
            Standing.Out -> if (c.due > System.currentTimeMillis()) OutlineButton("Set it again", Modifier.fillMaxWidth(), spoken = "Set it again, ${c.title}") { work { ReminderTaps.again(ctx, c, it) } }
            else -> {}
        }
    }
    if (moving) ReminderTimeSheet(c.title, due, onClose = { moving = false }) { t -> moving = false; work { ReminderTaps.move(ctx, c, t, it) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderTimeSheet(text: String, due: Long, onClose: () -> Unit, onSet: (Long) -> Unit) {
    val ctx = LocalContext.current; val zone = ZoneId.systemDefault()
    var pick by rememberSaveable { mutableStateOf(Instant.ofEpochMilli(due).atZone(zone).toLocalDateTime().toString()) }
    val t = LocalDateTime.parse(pick); val at = t.atZone(zone).toInstant().toEpochMilli(); val now = System.currentTimeMillis()
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Display("Change the time", 28); Text(text, style = T.body, color = C.text)
            val day = FactCards.dayWords(t.toLocalDate(), LocalDate.now()); val clock = FactCards.clock(t)
            Stencil("Day"); OutlineButton(day, Modifier.fillMaxWidth(), spoken = "Day, $day") {
                DatePickerDialog(ctx, { _, y, m, d -> pick = LocalDateTime.of(LocalDate.of(y, m + 1, d), t.toLocalTime()).toString() }, t.year, t.monthValue - 1, t.dayOfMonth).apply { datePicker.minDate = now }.show()
            }
            Stencil("Time"); OutlineButton(clock, Modifier.fillMaxWidth(), spoken = "Time, $clock") {
                TimePickerDialog(ctx, { _, h, m -> pick = LocalDateTime.of(t.toLocalDate(), LocalTime.of(h, m)).toString() }, t.hour, t.minute, DateFormat.is24HourFormat(ctx)).show()
            }
            if (at <= now) Text("This time is over already.", style = T.body, color = C.text)
            ButtonPair { OutlineButton("Cancel", onClick = onClose); PrimaryButton("Change it", enabled = at > now && at != due) { onSet(at) } }
        }
    }
}
