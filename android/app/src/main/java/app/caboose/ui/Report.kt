package app.caboose.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.caboose.BuildConfig
import app.caboose.data.ChatFiles
import app.caboose.data.Message

/** A report about one answer. It holds the answer, the model and the app version, and nothing else of the chat. */
object Report {
    const val LABEL = "Report this answer"
    const val SUBJECT = "Report about an answer in Caboose"
    /** A share has to fit in one Android message between two apps. */
    const val MAX = 20_000

    fun offered(m: Message) = m.role == "assistant" && (m.kind == "text" || m.kind == "image") && splitDocs(m.content).first.isNotBlank()

    fun text(answer: String, model: String?, pictures: Int, version: String): String = listOf(
        "Model: ${model?.ifBlank { null } ?: "not recorded"}",
        "App: Caboose $version",
        "",
        when (pictures) { 0 -> "The answer:"; 1 -> "The picture is attached. It was made from this description:"; else -> "The $pictures pictures are attached. They were made from this description:" },
        if (answer.length > MAX) answer.take(MAX) + "\n(The rest is left out.)" else answer,
    ).joinToString("\n")

    /** [to] null is a plain share. Otherwise only mail apps answer, with a draft to that address. */
    fun intent(text: String, pictures: List<Uri>, to: String?): Intent {
        val i = if (to != null && pictures.isEmpty()) Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            else Intent(if (pictures.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).setType(if (pictures.isEmpty()) "text/plain" else "image/*")
        if (pictures.size == 1) i.putExtra(Intent.EXTRA_STREAM, pictures[0]) else if (pictures.size > 1) i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(pictures))
        if (pictures.isNotEmpty()) i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (to != null) { i.putExtra(Intent.EXTRA_EMAIL, arrayOf(to)); if (pictures.isNotEmpty()) i.selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")) }
        return i.putExtra(Intent.EXTRA_SUBJECT, SUBJECT).putExtra(Intent.EXTRA_TEXT, text)
    }
}

/** Shows the whole text first. Nothing leaves the app until the user sends it in the app they picked. [to] is blank unless the build set an address. */
@Composable
fun ReportDialog(m: Message, to: String = BuildConfig.REPORT_TO, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val pictures = remember(m) { if (m.kind != "image") emptyList() else ChatFiles.of(m).mapNotNull { uriOf(ctx, it) } }
    val text = remember(m) { Report.text(splitDocs(m.content).first, m.model, pictures.size, "${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR})") }
    fun go(mail: Boolean) { if (open(ctx, Report.intent(text, pictures, to.takeIf { mail }), mail)) onClose() }
    AlertDialog(onDismissRequest = onClose, containerColor = C.surface, title = { Text(Report.LABEL, style = T.bold, color = C.text) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("A model on the server you chose wrote this answer. The makers of Caboose do not run that server and cannot see your chats. " +
                    "To have the model changed, share the report with whoever runs the server.", style = T.small, color = C.text)
                Text("Nothing is sent by itself. This opens in an app you pick, and you can change it there first:", style = T.small, color = C.text2)
                Panel { SelectionContainer(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(12.dp)) { Text(text, style = T.small, color = C.text) } }
                if (to.isNotBlank()) Text("A mail goes to $to, the people who made this build. They get this report and your mail address, and nothing else of the chat.", style = T.small, color = C.text2)
            }
        },
        confirmButton = { Row { if (to.isNotBlank()) TextAction("Write a mail") { go(true) }; TextAction("Share") { go(false) } } },
        dismissButton = { TextAction("Cancel", C.text2, onClose) })
}

private fun open(ctx: Context, i: Intent, mail: Boolean): Boolean = runCatching { ctx.startActivity(if (mail) i else Intent.createChooser(i, Report.LABEL)) }
    .onFailure { Toast.makeText(ctx, if (mail) "No mail app on this phone." else "Nothing on this phone can share it.", Toast.LENGTH_LONG).show() }.isSuccess
