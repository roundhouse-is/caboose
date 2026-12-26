package app.caboose.ui

import android.content.Intent
import android.provider.ContactsContract.Contacts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.caboose.calendar.CalendarAccess
import app.caboose.folders.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens the picker of the phone for one contact. It hands over that one alone, so no permission for the contacts is asked. */
@Composable
internal fun contactTaker(v: PeopleView): () -> Unit {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val launch = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data ?: return@rememberLauncherForActivityResult
        scope.launch { val found = withContext(Dispatchers.IO) { PeopleBooks.contact(ctx, uri, app.caboose.agent.TripBuild.today()) }
            if (found == null) v.say("That contact could not be read.") else v.take(listOf(found)) }
    }
    return { runCatching { launch.launch(Intent(Intent.ACTION_PICK, Contacts.CONTENT_URI)) }.onFailure { v.say("No contacts app was found on this phone.") } }
}

/** The birthdays of the calendar that are new, to tick. Nothing is kept before Add. */
@Composable
internal fun CalendarSheet(v: PeopleView, onClose: () -> Unit) {
    val ctx = LocalContext.current; var found by remember { mutableStateOf<List<PeopleTake.Found>?>(null) }; var off by remember { mutableStateOf(emptySet<String>()) }; var denied by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!CalendarAccess.has(ctx)) denied = !CalendarAccess.ensure(ctx, attended = true)
        val left = FolderTold.of(v.f).leftOut; val l = withContext(Dispatchers.IO) { PeopleTake.fresh(PeopleBooks.birthdays(ctx), v.book) }
        off = l.map { it.key }.filter { it in left }.toSet(); found = l
    }
    PickSheet("Birthdays from your calendar", onClose, caps = false) {
        val l = found; val today = app.caboose.agent.TripBuild.today()
        when {
            l == null -> TaskLine("Reading your calendars")
            l.isEmpty() -> Text(if (denied) "Caboose cannot read your calendars. Allow it on the Tools tab: Calendar, under Android access." else "There is no birthday that is not in Your people already.", style = T.body, color = C.text)
            else -> {
                Panel { l.forEachIndexed { i, x -> if (i > 0) Rule(); val on = x.key !in off
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Checkbox) { off = if (on) off + x.key else off - x.key }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Checkbox(on, null, Modifier.size(if (bigText()) 48.dp else 40.dp), colors = CheckboxDefaults.colors(checkedColor = C.text, checkmarkColor = C.bg, uncheckedColor = C.edge))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(x.name, style = T.bold, color = C.text); Text(People.typed(x.birth), style = T.small, color = C.text2) }
                    }
                } }
                val picked = l.filter { it.key !in off }
                ButtonPair { OutlineButton("Cancel", onClick = onClose); PrimaryButton(if (picked.isEmpty()) "Add" else "Add ${picked.size}", enabled = picked.isNotEmpty()) { onClose(); v.leaveOut(off); v.take(picked) } }
            }
        }
    }
}

/** What the calendar has and Your people has not, where Caboose may read the calendar already. */
@Composable
internal fun CalendarOffer(v: PeopleView) {
    val ctx = LocalContext.current; val told = remember(v.f.told) { FolderTold.of(v.f).leftOut }
    val found by produceState(emptyList<PeopleTake.Found>(), v.book) { value = withContext(Dispatchers.IO) { PeopleTake.fresh(PeopleBooks.birthdays(ctx), v.book) } }
    val l = found.filter { it.key !in told }; if (l.isEmpty()) return
    Panel { Column(Modifier.padding(horizontal = 14.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (l.size == 1) "${l[0].name} has a birthday in your calendar. Add it here?" else "${l.size} birthdays in your calendar are not here yet.", style = T.body, color = C.text)
        ButtonPair { OutlineButton("No thanks") { v.leaveOut(l.map { it.key }.toSet()) }; OutlineButton("Choose") { v.nav.sheet = "calendar" } }
    } }
}
