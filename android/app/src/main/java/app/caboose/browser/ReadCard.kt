package app.caboose.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.CalendarChange
import app.caboose.place.MapPlaces
import app.caboose.agent.ToolStep
import app.caboose.agent.Web
import app.caboose.ui.ButtonPair
import app.caboose.ui.C
import app.caboose.ui.CardShape
import app.caboose.ui.Lamp
import app.caboose.ui.OutlineButton
import app.caboose.ui.Panel
import app.caboose.ui.Rule
import app.caboose.ui.Stencil
import app.caboose.ui.T
import app.caboose.ui.TextAction
import app.caboose.ui.bigText
import app.caboose.ui.focusRing
import app.caboose.ui.plainAddress
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** Metadata for a one-shot page read card shown in the chat thread instead of the full browser panel. */
@Serializable
data class ReadPageCard(
    val url: String,
    val host: String,
    val title: String = "",
    val words: Int = 0,
    val excerpt: String = "",
    val readBy: String = "",
    val failed: Boolean = false,
    val reason: String = "",
    val privateTask: Boolean = false,
) {
    companion object {
        private const val EXCERPT_CHARS = 220
        private const val EXCERPT_LINES = 3
        private val imgLine = Regex("!\\[([^\\]]*)\\]\\([^\\s)]+\\)")
        private val mdLink = Regex("\\[([^\\]]+)\\]\\([^\\s)]+\\)")
        private val spaces = Regex("\\s+")

        /** Host only: never includes path, query string, fragment or credentials. */
        fun hostOf(raw: String): String =
            runCatching { BrowserUrl.check(raw).host.lowercase() }.getOrDefault("")

        fun wordCount(text: String): Int =
            text.replace(imgLine, " ")
                .replace(mdLink, "$1")
                .split(spaces)
                .count { w -> w.any { it.isLetterOrDigit() } }

        /** Up to 3 cleaned prose lines from [text], stripping markdown markup and control characters. */
        fun excerptOf(text: String): String {
            val cleaned = PageText.clean(text)
                .replace(imgLine) { it.groupValues[1] }
                .replace(mdLink, "$1")
            val lines = cleaned.lineSequence()
                .map { it.trim().trimStart('#').trim() }
                .filter { line -> line.any { it.isLetterOrDigit() } }
                .take(EXCERPT_LINES)
                .toList()
            if (lines.isEmpty()) return ""
            val joined = lines.joinToString("\n")
            return if (joined.length <= EXCERPT_CHARS) joined else joined.take(EXCERPT_CHARS).trimEnd() + "..."
        }

        /** Lines of the agent itself, not of the read: they say nothing about the page. */
        private val agentLines = setOf("Bad arguments.", "Tool is not available.", "It did not work.")
        /** The type of a file as a server names it, such as (application/zip): for the model, not for a person. */
        private val kind = Regex(" \\([a-z0-9.+-]+(?:/[a-z0-9.+-]+)?\\)(?=\\.?$)")
        private val answered = Regex("The page (?:answered |could not be opened \\()(\\d{3})")

        /** The reason a read failed, in words. The code's own message is shown when no status says more. */
        fun failureLine(status: Int, detail: String = ""): String {
            val code = if (status > 0) status else answered.find(detail)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val said = ownWords(detail)
            return when {
                code == 401 || code == 403 -> "Could not read this page. It needs a sign-in."
                code == 404 || code == 410 -> "Could not read this page. The address was not found."
                code == 429 || code == 503 -> "Could not read this page. The site turned the phone away."
                code in 500..599 -> "Could not read this page. The site had a fault."
                detail.contains("sign in", ignoreCase = true) || detail.contains("sign-in", ignoreCase = true) ->
                    "Could not read this page. It needs a sign-in."
                code in 400..499 -> "Could not read this page. The site did not let Caboose read it."
                said.isNotEmpty() -> "Could not read this page. $said"
                else -> "Could not read this page."
            }
        }

        /** One plain sentence of the app's own message, without the error mark or the hint meant for the model. */
        private fun ownWords(detail: String): String {
            val line = detail.trim().removePrefix("Error:").trim().substringBefore(app.caboose.agent.WebPages.BROWSER).replace(kind, "").trim()
            if (line.isEmpty() || answered.containsMatchIn(line) || line.length > 140 || '\n' in line) return ""
            // A sentence of the app's own, not a bare code or word.
            if (!line.first().isUpperCase() || ' ' !in line || line.any { it == '{' || it == '<' }) return ""
            if (line.startsWith("HTTP ", ignoreCase = true) || line in agentLines) return ""
            return if (line.endsWith('.')) line else "$line."
        }

        fun done(page: Web.Page, readBy: String = "", privateTask: Boolean = false): ReadPageCard = ReadPageCard(
            url = page.url,
            host = hostOf(page.url),
            title = PageText.clean(page.title).replace(spaces, " ").trim().take(120),
            words = wordCount(page.text),
            excerpt = excerptOf(page.text),
            readBy = readBy.trim(),
            failed = false,
            privateTask = privateTask,
        )

        fun failed(rawUrl: String, status: Int = 0, detail: String = "", privateTask: Boolean = false): ReadPageCard {
            val checked = runCatching { BrowserUrl.check(rawUrl).toString() }.getOrDefault(rawUrl.trim())
            return ReadPageCard(
                url = checked,
                host = hostOf(checked),
                failed = true,
                reason = failureLine(status, detail),
                privateTask = privateTask,
            )
        }

        private fun legacyReadCard(step: ToolStep): ReadPageCard? {
            val args = runCatching { Json.parseToJsonElement(step.args).jsonObject }.getOrNull() ?: return null
            val rawUrl = (args["url"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val url = runCatching { BrowserUrl.check(rawUrl).toString() }.getOrNull() ?: return null
            val priv = (args["private"] as? JsonPrimitive)?.booleanOrNull == true
            val body = step.result.removePrefix(QuietRead.READ).trim()
            return ReadPageCard(
                url = url,
                host = hostOf(url),
                words = wordCount(body),
                excerpt = excerptOf(body),
                readBy = step.readNote,
                failed = false,
                privateTask = priv,
            )
        }

        private fun parseArgs(step: ToolStep): Pair<String, Boolean>? {
            val args = runCatching { Json.parseToJsonElement(step.args).jsonObject }.getOrNull() ?: return null
            val rawUrl = ((args["url"] ?: args["source"]) as? JsonPrimitive)?.contentOrNull.orEmpty()
            val url = runCatching { BrowserUrl.check(rawUrl).toString() }.getOrNull() ?: return null
            val priv = (args["private"] as? JsonPrimitive)?.booleanOrNull == true
            return url to priv
        }

        private fun isOpenTool(name: String): Boolean = name == "browser.open" || name == "browser_open"
        private fun isReadTool(name: String): Boolean = isOpenTool(name) || name == "web.fetch" || name == "web_fetch" || name == "read.out" || name == "read_out"
        private fun isSearchTool(name: String): Boolean = name == "web.search" || name == "web_search"
        private fun isBrowserDriveTool(name: String): Boolean =
            name == "browser.read" || name == "browser_read" ||
                name == "browser.click" || name == "browser_click" ||
                name == "browser.type" || name == "browser_type"

        /** A map that could not be read, or a page whose address stands in the event, is no loss once the event is in the calendar. */
        private fun inEvent(url: String, steps: List<ToolStep>): Boolean = steps.any { (it.name == CalendarAdd.LABEL || it.name == CalendarChange.LABEL) && it.status == "done" && (MapPlaces.isMap(url) || url.trimEnd('/') in it.args) }

        private fun hasRecovery(steps: List<ToolStep>): Boolean = steps.any { s ->
            s.status == "done" && (
                (isReadTool(s.name) && s.readPage?.failed != true) ||
                    (isSearchTool(s.name) && s.searchProblem == null && s.sources.isNotEmpty())
                )
        }

        /** Failed card metadata for a page-read step, or null when the step did not fail reading a valid address. */
        fun failedCard(step: ToolStep): ReadPageCard? {
            if (!isReadTool(step.name)) return null
            val card = step.readPage?.takeIf { it.failed } ?: if (step.status == "failed") {
                parseArgs(step)?.let { (url, priv) -> failed(url, detail = step.result, privateTask = priv) }
            } else null
            return card?.takeIf { it.host.isNotBlank() }
        }

        private fun usedBrowser(steps: List<ToolStep>): Boolean = steps.any {
            it.status == "done" && (
                isBrowserDriveTool(it.name) ||
                    (isOpenTool(it.name) && it.readPage == null && !it.result.startsWith(QuietRead.READ))
                )
        }

        /** The last outcome of each address read in the turn, in the order they were read; empty when the full browser took over. */
        private fun outcomes(steps: List<ToolStep>): List<ReadPageCard> {
            if (usedBrowser(steps)) return emptyList()
            val byUrl = LinkedHashMap<String, ReadPageCard>()
            fun put(card: ReadPageCard) {
                byUrl.remove(card.url)
                byUrl[card.url] = card
            }
            for (step in steps) {
                if (!isReadTool(step.name)) continue
                when (step.status) {
                    "done" -> {
                        val card = step.readPage ?: if (isOpenTool(step.name) && step.result.startsWith(QuietRead.READ)) legacyReadCard(step) else null
                        if (card != null && card.host.isNotBlank()) put(card)
                    }
                    "failed" -> failedCard(step)?.let(::put)
                }
            }
            return byUrl.values.toList()
        }

        /** Pages read for the answer, in read order. They join the source line under the answer, never a card. */
        fun sources(steps: List<ToolStep>): List<ReadPageCard> = outcomes(steps).filterNot { it.failed }

        /**
         * Cards under an answer: only a failed read the person is left with. While the turn runs, or once an answer
         * came after another read or search worked, or the event it was for is written, the failure stays quiet in the step list.
         */
        fun fromSteps(steps: List<ToolStep>, hasAnswer: Boolean = false, finished: Boolean = true): List<ReadPageCard> {
            if (!finished || (hasAnswer && hasRecovery(steps))) return emptyList()
            return outcomes(steps).filter { it.failed && !(hasAnswer && inEvent(it.url, steps)) }.take(3)
        }

        /** Addresses already offered by the source line or a card, so the answer's page buttons skip them. */
        fun shownUrls(steps: List<ToolStep>, hasAnswer: Boolean = false, finished: Boolean = true): Set<String> =
            (sources(steps) + fromSteps(steps, hasAnswer, finished)).map { it.url }.toSet()
    }
}

/** Button decisions for [ReadCards], exposed as pure functions for unit tests. */
object ReadCardActions {
    enum class OpenDecision { Direct, Confirm, Invalid }

    fun openDecision(url: String): OpenDecision {
        if (runCatching { BrowserUrl.check(url) }.isFailure) return OpenDecision.Invalid
        return if (plainAddress(url)) OpenDecision.Direct else OpenDecision.Confirm
    }

    fun copyUrl(card: ReadPageCard): String? =
        runCatching { BrowserUrl.check(card.url).toString() }.getOrNull()
}

/** The card of a failed read the person is left with, with its reason. A page that was read joins the source line instead. */
@Composable
fun ReadCards(
    steps: List<ToolStep>,
    chat: String?,
    temporary: Boolean,
    modifier: Modifier = Modifier,
    hasAnswer: Boolean = false,
    finished: Boolean = true,
) {
    val cards = remember(steps, hasAnswer, finished) { ReadPageCard.fromSteps(steps, hasAnswer, finished) }
    if (cards.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cards.forEach { FailedReadCard(it, chat, temporary) }
    }
}

/**
 * One row of the sources under an answer: a page read for it or a search result. Tap opens it in Caboose's browser with the
 * person driving; hold gives Open in browser and Copy link, which a screen reader gets as actions. An address that cannot
 * be opened is plain text.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SourceRow(url: String, title: String, line: String, privateTask: Boolean, chat: String?, temporary: Boolean) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val big = bigText()
    val decision = remember(url) { ReadCardActions.openDecision(url) }
    val copyTarget = remember(url) { runCatching { BrowserUrl.check(url).toString() }.getOrNull() }
    var menu by remember { mutableStateOf(false) }
    var confirmUrl by remember { mutableStateOf<String?>(null) }
    fun open() {
        when (decision) {
            ReadCardActions.OpenDecision.Direct -> Browser.openForUser(ctx, chat.orEmpty(), url, privateTask || temporary)
            ReadCardActions.OpenDecision.Confirm -> confirmUrl = url
            ReadCardActions.OpenDecision.Invalid -> {}
        }
    }
    fun copy() { copyTarget?.let { clip.setText(AnnotatedString(it)) } }
    val words: @Composable () -> Unit = {
        Text(title, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.accentText, maxLines = if (big) 3 else 2, overflow = TextOverflow.Ellipsis)
        Text(line, style = T.small, color = C.text3)
    }
    if (decision == ReadCardActions.OpenDecision.Invalid) {
        Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp), verticalArrangement = Arrangement.Center) { words() }
        return
    }
    Box {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(CardShape)
                .combinedClickable(role = Role.Button, onLongClickLabel = "Open in browser or copy the link", onLongClick = { menu = true }, onClick = ::open)
                .semantics { if (copyTarget != null) customActions = listOf(CustomAccessibilityAction("Copy link") { copy(); true }) }
                .padding(vertical = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) { words() }
        DropdownMenu(menu, { menu = false }, shape = CardShape, containerColor = C.surface, tonalElevation = 0.dp, shadowElevation = 0.dp, border = BorderStroke(2.dp, C.edge)) {
            DropdownMenuItem(text = { Text("Open in browser", style = T.body, color = C.text) }, onClick = { menu = false; open() })
            if (copyTarget != null) DropdownMenuItem(text = { Text("Copy link", style = T.body, color = C.text) }, onClick = { menu = false; copy() })
        }
    }
    confirmUrl?.let { target ->
        OpenReadDialog(ReadPageCard(url, ReadPageCard.hostOf(url), privateTask = privateTask), target, chat, temporary) { confirmUrl = null }
    }
}

/** Quiet Open in browser and Copy link actions shown inside a failed page-read step detail. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReadStepActions(card: ReadPageCard, chat: String?, temporary: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    var copied by remember(card.url) { mutableStateOf(false) }
    var confirmUrl by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }
    val openDecision = remember(card.url) { ReadCardActions.openDecision(card.url) }
    val copyTarget = remember(card) { ReadCardActions.copyUrl(card) }
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (openDecision != ReadCardActions.OpenDecision.Invalid) {
            StepLinkAction("Open in browser", "Open ${card.host} in browser") {
                when (openDecision) {
                    ReadCardActions.OpenDecision.Direct -> Browser.openForUser(ctx, chat.orEmpty(), card.url, card.privateTask || temporary)
                    ReadCardActions.OpenDecision.Confirm -> confirmUrl = card.url
                    ReadCardActions.OpenDecision.Invalid -> {}
                }
            }
        }
        if (copyTarget != null) {
            StepLinkAction(
                if (copied) "Copied" else "Copy link",
                if (copied) "Copied link" else "Copy link for ${card.host}",
            ) {
                clip.setText(AnnotatedString(copyTarget))
                copied = true
            }
        }
    }
    confirmUrl?.let { target ->
        OpenReadDialog(card, target, chat, temporary) { confirmUrl = null }
    }
}

@Composable
private fun StepLinkAction(text: String, spoken: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClick = onClick).padding(end = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text,
            style = T.bold.copy(fontWeight = FontWeight.ExtraBold, fontSize = 14.sp),
            color = C.text,
            modifier = Modifier.semantics { contentDescription = spoken },
        )
    }
}

@Composable
internal fun OpenReadDialog(card: ReadPageCard, target: String, chat: String?, temporary: Boolean, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.bg,
        title = { Text("Open ${card.host} in browser?", style = T.bold, color = C.text) },
        text = { SelectionContainer { Text(target, style = T.mono, color = C.text) } },
        confirmButton = {
            TextAction("Open in browser") {
                onDismiss()
                Browser.openForUser(ctx, chat.orEmpty(), target, card.privateTask || temporary)
            }
        },
        dismissButton = { TextAction("Cancel", C.text, onClick = onDismiss) },
    )
}

@Composable
private fun FailedReadCard(card: ReadPageCard, chat: String?, temporary: Boolean) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val big = bigText()
    var copied by remember(card.url) { mutableStateOf(false) }
    var confirmUrl by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }
    Panel(border = C.accent) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                Modifier.clearAndSetSemantics {
                    contentDescription = buildString {
                        append("Read a page, failed")
                        if (card.privateTask) append(", private")
                        append(". ${card.host}")
                    }
                },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ReadHeader(lamp = C.accent, tag = "FAILED", privateTask = card.privateTask, big = big)
                Text(card.host, style = T.mono, color = C.text2, maxLines = if (big) 2 else 1, overflow = TextOverflow.Ellipsis)
            }
            Rule()
            Text(card.reason.ifBlank { "Could not read this page." }, style = T.small, color = C.text)
            Rule()
            val openDecision = remember(card.url) { ReadCardActions.openDecision(card.url) }
            val copyTarget = remember(card) { ReadCardActions.copyUrl(card) }
            ButtonPair {
                OutlineButton(
                    text = if (copied) "Copied" else "Copy link",
                    enabled = copyTarget != null,
                    spoken = if (copied) "Copied link" else "Copy link for ${card.host}",
                ) {
                    copyTarget?.let {
                        clip.setText(AnnotatedString(it))
                        copied = true
                    }
                }
                OutlineButton(
                    text = "Open in browser",
                    enabled = openDecision != ReadCardActions.OpenDecision.Invalid,
                    spoken = "Open ${card.host} in browser",
                ) {
                    when (openDecision) {
                        ReadCardActions.OpenDecision.Direct -> Browser.openForUser(ctx, chat.orEmpty(), card.url, card.privateTask || temporary)
                        ReadCardActions.OpenDecision.Confirm -> confirmUrl = card.url
                        ReadCardActions.OpenDecision.Invalid -> {}
                    }
                }
            }
        }
    }
    confirmUrl?.let { target ->
        OpenReadDialog(card, target, chat, temporary) { confirmUrl = null }
    }
}

@Composable
private fun ReadHeader(lamp: androidx.compose.ui.graphics.Color, tag: String, privateTask: Boolean, big: Boolean) {
    if (big) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Lamp(lamp)
                Stencil("READ A PAGE", color = C.text)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (privateTask) Stencil("PRIVATE", color = C.text2)
                Stencil(tag, color = C.text2)
            }
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Lamp(lamp)
            Stencil("READ A PAGE", color = C.text)
            if (privateTask) Stencil("PRIVATE", color = C.text2)
            Spacer(Modifier.weight(1f))
            Stencil(tag, color = C.text2)
        }
    }
}
