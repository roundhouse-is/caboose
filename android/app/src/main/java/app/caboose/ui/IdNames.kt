package app.caboose.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import app.caboose.agent.IdWords
import app.caboose.agent.ToolStep
import app.caboose.folders.FolderDesk
import app.caboose.mail.MsgId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The names for the ids that [text] or the words and values of [steps] hold, see [IdWords]. Empty while none is there, so most answers look nothing up. */
@Composable
internal fun rememberIdNames(text: String, steps: List<ToolStep>): Map<String, String> {
    val ctx = LocalContext.current.applicationContext
    return produceState(emptyMap<String, String>(), text, steps) {
        if (!IdWords.any(text) && steps.none { IdWords.any(it.said) || IdWords.any(it.args) }) return@produceState
        value = withContext(Dispatchers.IO) {
            val dao = FolderDesk.dao(ctx)
            val folders = dao.allOnce()
            IdWords.subjects(steps.map { it.result }) +
                folders.flatMap { f -> dao.mailsOnce(f.id).map { MsgId(it.account, it.box, it.uid).toString() to it.subject } }.filter { it.second.isNotBlank() } +
                folders.map { "f${it.id}" to it.shown }
        }
    }.value
}
