package app.caboose.browser

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.agent.ToolStep
import app.caboose.agent.Web
import app.caboose.ui.ButtonPair
import app.caboose.ui.C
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
import java.text.NumberFormat
import java.util.Locale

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

        fun failureLine(status: Int, detail: String = ""): String = when {
            status == 401 || status == 403 -> "Could not read this page. It needs a sign-in."
            status == 404 || status == 410 -> "Could not read this page. The address was not found."
            status == 429 || status == 503 -> "Could not read this page. The site turned the phone away."
            detail.contains("sign in", ignoreCase = true) || detail.contains("sign-in", ignoreCase = true) ->
                "Could not read this page. It needs a sign-in."
            else -> "Could not read this page."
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
            val rawUrl = (args["url"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val url = runCatching { BrowserUrl.check(rawUrl).toString() }.getOrNull() ?: return null
            val priv = (args["private"] as? JsonPrimitive)?.booleanOrNull == true
            return url to priv
        }

        private fun isOpenTool(name: String): Boolean = name == "browser.open" || name == "browser_open"
        private fun isReadTool(name: String): Boolean = isOpenTool(name) || name == "web.fetch" || name == "web_fetch"
        private fun isSearchTool(name: String): Boolean = name == "web.search" || name == "web_search"
        private fun isBrowserDriveTool(name: String): Boolean =
            name == "browser.read" || name == "browser_read" ||
                name == "browser.click" || name == "browser_click" ||
                name == "browser.type" || name == "browser_type"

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

        /** Cards to show under an answer or live turn; empty when the full browser took over. */
        fun fromSteps(
            steps: List<ToolStep>,
            browserActive: Boolean = false,
            hasAnswer: Boolean = false,
            finished: Boolean = true,
        ): List<ReadCardItem> {
            val usedBrowser = steps.any {
                it.status == "done" && (
                    isBrowserDriveTool(it.name) ||
                        (isOpenTool(it.name) && it.readPage == null && !it.result.startsWith(QuietRead.READ))
                    )
            }
            if (usedBrowser) return emptyList()
            val byUrl = LinkedHashMap<String, ReadCardItem>()
            for (step in steps) {
                if (!isReadTool(step.name)) continue
                when (step.status) {
                    "running", "waiting" -> {
                        if (isOpenTool(step.name) && browserActive) continue
                        val (url, priv) = parseArgs(step) ?: continue
                        val host = hostOf(url).ifBlank { continue }
                        byUrl.remove(url)
                        byUrl[url] = ReadCardItem.Reading(url, host, priv)
                    }
                    "done" -> {
                        val card = step.readPage ?: if (isOpenTool(step.name) && step.result.startsWith(QuietRead.READ)) legacyReadCard(step) else null
                        if (card != null && card.host.isNotBlank()) {
                            byUrl.remove(card.url)
                            byUrl[card.url] = ReadCardItem.Ready(card)
                        }
                    }
                    "failed" -> {
                        val card = failedCard(step)
                        if (card != null) {
                            byUrl.remove(card.url)
                            byUrl[card.url] = ReadCardItem.Ready(card)
                        }
                    }
                }
            }
            val quietFailures = !finished || (hasAnswer && hasRecovery(steps))
            val items = if (quietFailures) {
                byUrl.values.filterNot { (it as? ReadCardItem.Ready)?.card?.failed == true }
            } else {
                byUrl.values.toList()
            }
            return items.take(3)
        }

        fun shownUrls(
            steps: List<ToolStep>,
            browserActive: Boolean = false,
            hasAnswer: Boolean = false,
            finished: Boolean = true,
        ): Set<String> =
            fromSteps(steps, browserActive, hasAnswer, finished).mapNotNull { (it as? ReadCardItem.Ready)?.card?.url }.toSet()
    }
}

sealed interface ReadCardItem {
    val url: String
    val host: String
    val privateTask: Boolean

    data class Reading(override val url: String, override val host: String, override val privateTask: Boolean) : ReadCardItem
    data class Ready(val card: ReadPageCard) : ReadCardItem {
        override val url: String get() = card.url
        override val host: String get() = card.host
        override val privateTask: Boolean get() = card.privateTask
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

/** Compact one-shot read cards shown in the chat thread for quiet reads when the full browser panel was not opened. */
@Composable
fun ReadCards(
    steps: List<ToolStep>,
    chat: String?,
    temporary: Boolean,
    modifier: Modifier = Modifier,
    hasAnswer: Boolean = false,
    finished: Boolean = true,
) {
    val modes by remember { Browser.modes }.collectAsState(emptyList())
    val browserActive = !chat.isNullOrBlank() && modes.any { it.first.chat == chat }
    val items = remember(steps, browserActive, hasAnswer, finished) { ReadPageCard.fromSteps(steps, browserActive, hasAnswer, finished) }
    if (items.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            when (item) {
                is ReadCardItem.Reading -> ReadingCard(item)
                is ReadCardItem.Ready -> ReadyReadCard(item.card, chat, temporary)
            }
        }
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
private fun OpenReadDialog(card: ReadPageCard, target: String, chat: String?, temporary: Boolean, onDismiss: () -> Unit) {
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
private fun ReadingCard(item: ReadCardItem.Reading) {
    val big = bigText()
    Panel(border = C.amber) {
        Column(
            Modifier.padding(14.dp).semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
                contentDescription = "Reading ${item.host}" + if (item.privateTask) ", private" else ""
            },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReadHeader(lamp = C.amber, pulse = true, tag = "READING", privateTask = item.privateTask, big = big)
            Text(item.host, style = T.mono, color = C.text2, maxLines = if (big) 2 else 1, overflow = TextOverflow.Ellipsis)
            Text("Reading the page.", style = T.small, color = C.text2)
        }
    }
}

@Composable
private fun ReadyReadCard(card: ReadPageCard, chat: String?, temporary: Boolean) {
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
    val lamp = if (card.failed) C.accent else C.green
    val tag = if (card.failed) "FAILED" else "DONE"
    val border = if (card.failed) C.accent else C.line
    val wordLine = remember(card.words, card.readBy) {
        val count = if (card.words > 0) "Read ${NumberFormat.getIntegerInstance(Locale.US).format(card.words)} word${if (card.words == 1) "" else "s"}." else ""
        listOf(count, card.readBy.takeIf { it.isNotBlank() }?.let { "$it." }.orEmpty()).filter { it.isNotBlank() }.joinToString(" ")
    }
    Panel(border = border) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                Modifier.clearAndSetSemantics {
                    contentDescription = buildString {
                        append("Read a page, ")
                        append(tag.lowercase())
                        if (card.privateTask) append(", private")
                        if (card.title.isNotBlank()) append(". ${card.title}")
                        append(". ${card.host}")
                    }
                },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ReadHeader(lamp = lamp, pulse = false, tag = tag, privateTask = card.privateTask, big = big)
                if (card.title.isNotBlank()) Text(card.title, style = T.bold, color = C.text, maxLines = if (big) 3 else 2, overflow = TextOverflow.Ellipsis)
                Text(card.host, style = T.mono, color = C.text2, maxLines = if (big) 2 else 1, overflow = TextOverflow.Ellipsis)
            }
            Rule()
            if (card.failed) {
                Text(card.reason.ifBlank { "Could not read this page." }, style = T.small, color = C.text)
            } else {
                if (wordLine.isNotBlank()) Text(wordLine, style = T.small, color = C.text2)
                if (card.excerpt.isNotBlank()) Text(card.excerpt, style = T.small, color = C.text, maxLines = if (big) 5 else 3, overflow = TextOverflow.Ellipsis)
            }
            Rule()
            val openDecision = remember(card.url) { ReadCardActions.openDecision(card.url) }
            val copyTarget = remember(card) { ReadCardActions.copyUrl(card) }
            ButtonPair {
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
            }
        }
    }
    confirmUrl?.let { target ->
        OpenReadDialog(card, target, chat, temporary) { confirmUrl = null }
    }
}

@Composable
private fun ReadHeader(lamp: androidx.compose.ui.graphics.Color, pulse: Boolean, tag: String, privateTask: Boolean, big: Boolean) {
    if (big) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Lamp(lamp, pulse = pulse)
                Stencil("READ A PAGE", color = C.text)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (privateTask) Stencil("PRIVATE", color = C.text2)
                Stencil(tag, color = C.text2)
            }
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Lamp(lamp, pulse = pulse)
            Stencil("READ A PAGE", color = C.text)
            if (privateTask) Stencil("PRIVATE", color = C.text2)
            Spacer(Modifier.weight(1f))
            Stencil(tag, color = C.text2)
        }
    }
}
