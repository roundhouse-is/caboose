package app.caboose.mail

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderFound
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** What a mail notification is about. [uid] counts only when the mail has no Message-ID. [account] is the mailbox it came to. */
data class MailRef(val messageId: String, val uid: Long = 0, val account: String = MailKeys.FIRST)

object OpenMail {
    /** The message, wherever it was filed since. Null when the server no longer has it. */
    fun find(b: MailBackend, r: MailRef): Full? {
        if (r.messageId.isBlank()) return if (r.uid > 0) b.get("inbox", r.uid) else null
        for (folder in listOf("inbox", "all")) b.list(folder, ImapSearch.byId(r.messageId), 1).firstOrNull()?.let { return it }
        return null
    }

    fun pending(ctx: Context, code: Int, r: MailRef): PendingIntent = PendingIntent.getActivity(ctx, code,
        Intent(ctx, MailActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(X_MESSAGE, r.messageId).putExtra(X_UID, r.uid).putExtra(MailNotif.X_ACCOUNT, r.account),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    const val X_MESSAGE = "message"
    const val X_UID = "uid"
}

/** Shows the one mail a notification is about, read from the server on opening and kept nowhere. */
class MailActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val ref = MailRef(intent.getStringExtra(OpenMail.X_MESSAGE).orEmpty(), intent.getLongExtra(OpenMail.X_UID, 0), intent.getStringExtra(MailNotif.X_ACCOUNT) ?: MailKeys.FIRST)
        setContent {
            val s by Prefs.get(this).flow.collectAsStateWithLifecycle()
            CabooseTheme(s.theme) { MailScreen(ref) { finish() } }
        }
    }
}

/** The button that looks for the matter of this mail, and then the card with what was found. The search goes on when the screen is turned or left. */
@Composable
private fun KeepTrack(ref: MailRef, mail: Full) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    if (!remember { FolderDesk.offered(ctx) }) return
    val key = "${ref.account} ${ref.messageId.ifBlank { ref.uid.toString() }}"
    val all by FolderDesk.found.collectAsStateWithLifecycle(); val s = all[key] ?: FolderFound()
    when {
        s.card.isNotEmpty() -> FolderCard(s.card, onPage = { ctx.startActivity(Links.open(ctx, Links.of(Place.Folder(it)))) })
        s.line.isNotEmpty() -> TaskLine(s.line)
        else -> {
            if (s.fault.isNotEmpty()) Text(s.fault, style = T.body, color = C.text, modifier = Told)
            OutlineButton("Keep track of this") { FolderDesk.keepTrack(ctx, key, ref.account, mail) }
            AddToFolder(ref, mail)
        }
    }
}

/** Puts this mail into a folder that is open. Not there when none is. */
@Composable
private fun AddToFolder(ref: MailRef, mail: Full) {
    val ctx = androidx.compose.ui.platform.LocalContext.current; val scope = rememberCoroutineScope()
    val open = openFolders().orEmpty(); var picking by remember { mutableStateOf(false) }; var said by remember { mutableStateOf("") }
    if (open.isEmpty()) return
    if (said.isNotEmpty()) Text(said, style = T.body, color = C.text, modifier = Told)
    OutlineButton("Add to a folder") { picking = true }
    if (picking) FolderSheet(open, { picking = false }) { f -> scope.launch { said = FolderDesk.put(ctx, f.id, ref.account, mail) } }
}

@Composable
private fun MailScreen(ref: MailRef, onBack: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val core = remember { MailHub.accounts(ctx).get(ref.account) }
    val box = remember { MailHub.accounts(ctx).nameOf(ref.account) }
    var tries by remember { mutableIntStateOf(0) }
    var mail by remember { mutableStateOf<Result<Full?>?>(null) }
    LaunchedEffect(tries) {
        mail = null
        mail = withContext(Dispatchers.IO) { runCatching { OpenMail.find(MailHub.backend(core ?: throw MailException(Fault.Other, "The account of this mail is no longer on this phone.")), ref) } }
    }
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Mail", leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val r = mail; val f = r?.getOrNull()
            when {
                r == null -> Text("Reading the mail.", style = T.body, color = C.text2)
                f != null -> SelectionContainer { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(MailText.clean(f.header.subject).ifBlank { "No subject" }, style = T.bold, color = C.text)
                    Text(listOf(f.header.fromName, f.header.from).filter { it.isNotBlank() }.distinct().joinToString(", ") + "\n" + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(f.header.dateMs)) + box?.let { "\nIn $it" }.orEmpty(), style = T.small, color = C.text2)
                    KeepTrack(ref, f)
                    Rule()
                    Text(MailText.clean(f.parsed.text).ifBlank { "This mail has no text." }, style = T.body, color = C.text)
                } }
                r.isSuccess -> Text("The mail server no longer has this mail.", style = T.body, color = C.text)
                else -> { Text(Faults.classify(r.exceptionOrNull()!!).message.orEmpty(), style = T.body, color = C.text); OutlineButton("Try again") { tries++ } }
            }
        }
    }
}
