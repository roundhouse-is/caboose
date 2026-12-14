package app.caboose.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Catalog
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.net.Service
import app.caboose.net.ServiceFault.Why
import app.caboose.net.ServicePages

/** What a person can do when the service of [server] said no. [onPage] opens the page of a server, or of a service under [SERVICE_PAGE]. [onOther] asks another model once, and without it another server takes the chats. Nothing moves without a tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServiceChoices(why: Why, server: String, app: AppVm, onPage: (String) -> Unit, onRetry: () -> Unit, onOther: (() -> Unit)? = null, /** Only one question went there, so the usual model has no part in it. */ once: Boolean = false) {
    val ctx = LocalContext.current
    val s by app.settings.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val sv = s.server(server)
    val service = sv?.service
    var picking by remember { mutableStateOf(false) }
    // A list of models says nothing about credit, so only another server is another way.
    val others = remember(s, lists) { pickGroups(s, lists, ModelJob.Chat, without = server) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val plan = service == Service.ChatGpt
        if (why == Why.Usage) TextAction(MANAGE) { manageUsage(ctx) }
        if (plan && (why == Why.SignedOut || why == Why.PlanOff)) TextAction(CONTINUE) { onPage(chatGptPage(server)) }
        if (why == Why.SignedOut && service != null && !plan) TextAction(if (service == Service.OpenRouter) "Sign in again" else "Paste a new key") { onPage(SERVICE_PAGE + service.id) }
        if (why == Why.Limit) ServicePages.limit(sv?.key.orEmpty())?.takeIf { service == Service.OpenRouter }?.let { TextAction("Change limit") { browse(ctx, it) } }
        if (why == Why.Credit) ServicePages.credit(service)?.let { TextAction("Add credit") { browse(ctx, it) } }
        TextAction("Try again", onClick = onRetry)
        // For one question to another model the usual one stays as it is.
        if (onOther != null) TextAction("Ask another model", onClick = onOther)
        else if (why != Why.Busy && !once) TextAction(if (others.isEmpty()) "Add another server" else "Use another server") { if (others.isEmpty()) onPage(ADD_SERVER) else picking = true }
    }
    if (picking) PickSheet("Chat model", others, JobPick(server, s.chatModel), onClose = { picking = false }) { p ->
        app.prefs.update { it.choose(ModelJob.Chat, p.model, p.server) }; onRetry()
    }
}
