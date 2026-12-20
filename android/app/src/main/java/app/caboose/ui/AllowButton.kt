package app.caboose.ui

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.caboose.agent.ToolStep
import app.caboose.calendar.CalendarAccess
import app.caboose.place.LocationAccess
import app.caboose.place.Need

/** What Android keeps from Caboose, as far as an answer can ask for it. */
enum class Kept(val label: String, val missing: String) {
    Calendar("Allow calendar", CalendarAccess.MISSING),
    Contacts("Allow contacts", app.caboose.contacts.ContactsAccess.MISSING),
    Location("Allow location", LocationAccess.MISSING);

    fun open(ctx: Context) = when (this) {
        Calendar -> CalendarAccess.has(ctx)
        Contacts -> app.caboose.contacts.ContactsAccess.has(ctx)
        Location -> LocationAccess.has(ctx)
    }
    fun ask(ctx: Context) = when (this) {
        Calendar -> CalendarAccess.show(ctx)
        Contacts -> app.caboose.contacts.ContactsAccess.show(ctx)
        Location -> LocationAccess.show(ctx, Need.Position)
    }
}

/** What an answer went without. Null too when a step was approved by hand, because to answer again would do that step twice. */
fun keptFrom(steps: List<ToolStep>): Kept? = if (steps.any { it.decision.isNotBlank() }) null else Kept.entries.firstOrNull { k -> steps.any { it.result == k.missing } }

/** Under an answer that Android kept something from. Once it is allowed, the question is answered again. */
@Composable
internal fun AllowButton(steps: List<ToolStep>, onAllowed: () -> Unit) {
    val kept = remember(steps) { keptFrom(steps) } ?: return
    val ctx = LocalContext.current
    var tapped by remember { mutableStateOf(false) }
    LifecycleResumeEffect(kept) { if (tapped && kept.open(ctx)) { tapped = false; onAllowed() }; onPauseOrDispose { } }
    OutlineButton(kept.label) { if (kept.open(ctx)) onAllowed() else { tapped = true; kept.ask(ctx) } }
}
