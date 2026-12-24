package app.caboose.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.net.ServerKey
import app.caboose.data.searchWords
import app.caboose.agent.SearchFault
import app.caboose.agent.SearchHub
import app.caboose.agent.SearchKind
import app.caboose.agent.SearchProvider
import app.caboose.connections.SearchStatusKind
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.data.Settings
import app.caboose.net.KagiAuth
import app.caboose.net.KagiBuild
import app.caboose.net.KagiController
import app.caboose.net.KagiSignIn
import app.caboose.net.KagiSpike
import app.caboose.net.SpikeRowState
import app.caboose.share.ShareFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun KagiSearchPage(
    s: Settings,
    prefs: Prefs,
    initialKeyEntry: Boolean = false,
    initialSpike: Boolean = false,
    onBack: () -> Unit,
    onTitle: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember { KagiSignIn.controller(ctx) }
    val signInStatus by controller.status.collectAsStateWithLifecycle()
    val kagiSession by controller.session.collectAsStateWithLifecycle()
    val kagiShut by controller.shut.collectAsStateWithLifecycle()
    val signOutNote by controller.signOutNote.collectAsStateWithLifecycle()

    var keyMode by remember(initialKeyEntry) { mutableStateOf(initialKeyEntry) }
    var spikeMode by remember(initialSpike) { mutableStateOf(initialSpike && KagiBuild.spikeEnabled) }

    LaunchedEffect(keyMode, spikeMode) {
        onTitle(
            when {
                spikeMode -> "Kagi spike"
                keyMode -> "Kagi key"
                else -> "Kagi"
            }
        )
    }

    LaunchedEffect(Unit) { KagiSignIn.resume(ctx) }

    DisposableEffect(Unit) {
        onDispose {
            if ((ctx as? android.app.Activity)?.isChangingConfigurations != true) {
                KagiSignIn.resetStatus(ctx)
                KagiSignIn.dismissSignOutNote(ctx)
            }
        }
    }

    if (spikeMode && KagiBuild.spikeEnabled) {
        KagiSpikeView(controller = controller, s = s, onClose = { spikeMode = false })
        return
    }

    if (keyMode) {
        KagiGuidedKeyView(
            s = s,
            prefs = prefs,
            onBack = { keyMode = false },
            onSaved = {
                keyMode = false
                onBack()
            },
        )
        return
    }

    val own = s.searchKind == SearchKind.Kagi
    val savedKey = s.searchLogin(SearchKind.Kagi).key
    val signedIn = kagiSession?.signedIn == true
    val big = bigText()

    // Active OAuth flows (waiting, device code, working) take priority over the idle page.
    when (val st = signInStatus) {
        is KagiController.Status.Waiting -> {
            if (st.again) {
                KagiStatusCard(
                    tone = "amber",
                    title = "Caboose was closed while you signed in",
                    body = "Open Kagi's sign-in page again to finish.",
                )
            } else {
                KagiStatusCard(
                    tone = "amber",
                    title = "Kagi is open in your browser",
                    body = "When you have signed in there, this page goes on by itself.",
                )
            }
            OutlineButton("Open the page again", Modifier.fillMaxWidth()) { KagiSignIn.begin(ctx) }
            if (st.deviceOffered) {
                OutlineButton("The browser did not come back", Modifier.fillMaxWidth()) {
                    KagiSignIn.startDeviceCode(ctx)
                }
            }
            TextAction("Cancel", C.text2) { KagiSignIn.cancel(ctx) }
            return
        }
        is KagiController.Status.DeviceCode -> {
            Text(
                if (big) "No answer yet" else "The browser did not come back",
                style = T.bold,
                color = C.text,
            )
            Text(
                if (big) "Open this page, then type the code." else "Open this page in any browser and type the code. It works for 5 minutes.",
                style = T.small,
                color = C.text2,
            )
            Text(st.uri, style = T.monoB, color = C.text)
            val spokenCode = remember(st.code) { "Code: " + st.code.toCharArray().joinToString(", ") }
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .border(2.dp, C.edge, CardShape)
                    .padding(horizontal = 12.dp, vertical = 14.dp)
                    .semantics { contentDescription = spokenCode },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    st.code,
                    style = T.monoB.copy(fontSize = if (big) 22.sp else 26.sp, letterSpacing = 2.sp),
                    color = C.text,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                )
            }
            PrimaryButton("Open the page", Modifier.fillMaxWidth()) { openKagiUrl(ctx, st.uri) }
            Row(
                Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Lamp(C.amber, pulse = true)
                Text("Waiting for Kagi", style = T.small, color = C.text2)
            }
            TextAction("Cancel", C.text2) { KagiSignIn.cancel(ctx) }
            return
        }
        KagiController.Status.Working -> {
            KagiStatusCard(
                tone = "amber",
                title = "Signing in",
                body = "Checking Kagi's search tool. This sends no search.",
            )
            return
        }
        KagiController.Status.FamilyMember -> {
            KagiStatusCard(
                tone = "red",
                title = "Only the owner can sign in",
                body = "On a Kagi Family or Team plan, Kagi makes keys for the owner only. Ask the owner for a key.",
            )
            PrimaryButton("Use a key instead", Modifier.fillMaxWidth()) {
                KagiSignIn.resetStatus(ctx)
                keyMode = true
            }
            TextAction("Cancel", C.text2) { KagiSignIn.resetStatus(ctx) }
            if (KagiBuild.spikeEnabled) {
                TextAction("Kagi spike", C.text2) { spikeMode = true }
            }
            return
        }
        KagiController.Status.NoCredit -> {
            KagiStatusCard(
                tone = "amber",
                title = "Kagi took no more searches",
                body = "Your limit at Kagi may be reached, or Kagi needs a card on file: Settings, API, Billing. The built-in search answers meanwhile.",
            )
            OutlineButton("Try again", Modifier.fillMaxWidth()) { KagiSignIn.begin(ctx) }
            TextAction("Use a key instead", C.accentText) {
                KagiSignIn.resetStatus(ctx)
                keyMode = true
            }
            return
        }
        KagiController.Status.Cancelled -> {
            KagiStatusCard(
                tone = "amber",
                title = "Not signed in",
                body = "You came back without saying yes. Nothing was changed.",
            )
            PrimaryButton("Try again", Modifier.fillMaxWidth()) { KagiSignIn.begin(ctx) }
            TextAction("Use a key instead", C.accentText) {
                KagiSignIn.resetStatus(ctx)
                keyMode = true
            }
            return
        }
        KagiController.Status.ClientRefused -> {
            KagiStatusCard(
                tone = "red",
                title = "Kagi did not accept the sign-in",
                body = "Kagi refused this sign-in client. You can still paste a key from Kagi.",
            )
            PrimaryButton("Use a key instead", Modifier.fillMaxWidth()) {
                KagiSignIn.resetStatus(ctx)
                keyMode = true
            }
            TextAction("Try again", C.text2) { KagiSignIn.begin(ctx) }
            return
        }
        KagiController.Status.Offline -> {
            KagiStatusCard(
                tone = "amber",
                title = "No connection",
                body = "This phone cannot reach Kagi. Nothing was changed.",
            )
            PrimaryButton("Try again", Modifier.fillMaxWidth()) { KagiSignIn.begin(ctx) }
            TextAction("Use a key instead", C.accentText) {
                KagiSignIn.resetStatus(ctx)
                keyMode = true
            }
            return
        }
        is KagiController.Status.Failed -> {
            KagiStatusCard(tone = "amber", title = st.title, body = st.line)
        }
        KagiController.Status.Idle, KagiController.Status.SignedIn -> {}
    }

    if (signOutNote) {
        KagiStatusCard(
            tone = "",
            title = "Signed out of Kagi",
            body = "The key Kagi made for you stays at Kagi. You can delete it there: Settings, API.",
        )
    }

    if (own && (signedIn || savedKey.isNotEmpty())) {
        KagiStatusCard(
            tone = "green",
            title = "In use",
            body = if (signedIn && savedKey.isEmpty()) {
                "Signed in to Kagi. Every web search in chats, Live, runs and research goes to Kagi."
            } else {
                "Kagi key saved. Every web search in chats, Live, runs and research goes to Kagi."
            },
        )
        KagiCostCard(
            headline = null,
            body = "About 1.2 cents a search, billed by Kagi. A research plan says how many it makes before it starts.",
            limitLine = null,
        )
        SwitchRow(
            "When Kagi fails, use the free ones",
            s.searchFreeFallback,
            "Parallel, Tavily, Firecrawl, Exa, Wikipedia. Off: the search stops and says why.",
        ) { on -> prefs.update { it.copy(searchFreeFallback = on) } }

        val extra = kagiSession?.extraTools.orEmpty()
        if (extra.isNotEmpty()) {
            Stencil("Also from Kagi", C.text3, Modifier.padding(top = 6.dp))
            extra.forEach { t ->
                Panel {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(t.title.ifBlank { t.name }, style = T.bold, color = C.text)
                        Text(
                            t.description.ifBlank { "Extra tool from Kagi, billed by Kagi. Uses the same sign-in. Asks first each time." },
                            style = T.small,
                            color = C.text2,
                        )
                    }
                }
            }
        }

        Text(
            "If Kagi fails, the built-in search answers and Caboose says why. The sign-in stays on this phone and is never in a backup.",
            style = T.small,
            color = C.text3,
        )

        if (signedIn) {
            OutlineButton("Sign out", Modifier.fillMaxWidth()) {
                scope.launch { KagiSignIn.signOut(ctx, clearChoice = true) }
            }
        } else {
            OutlineButton("Remove Kagi", Modifier.fillMaxWidth()) {
                prefs.save { it.withoutSearch(SearchKind.Kagi.id).copy(searchBy = "") }?.let { ShareFiles.tell(ctx, it); return@OutlineButton }
                SearchHub.reset()
                onBack()
            }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TextAction("Use the built-in search", C.accentText) {
                prefs.update { it.copy(searchBy = "") }
                SearchHub.reset()
            }
        }
        if (KagiBuild.spikeEnabled) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextAction("Kagi spike", C.text2) { spikeMode = true }
            }
        }
        return
    }

    if (signedIn || savedKey.isNotEmpty()) {
        KagiStatusCard(
            tone = "",
            title = if (signedIn) "Signed in, not in use" else "Key saved, not in use",
            body = "The built-in search is in use right now. You can switch back to Kagi first at any time.",
        )
        PrimaryButton("Use Kagi first", Modifier.fillMaxWidth()) {
            prefs.update { it.copy(searchBy = SearchKind.Kagi.id) }
            SearchHub.reset()
        }
        if (signedIn) {
            OutlineButton("Sign out", Modifier.fillMaxWidth()) {
                scope.launch { KagiSignIn.signOut(ctx, clearChoice = false) }
            }
        } else {
            OutlineButton("Remove Kagi", Modifier.fillMaxWidth()) {
                prefs.save { it.withoutSearch(SearchKind.Kagi.id) }?.let { ShareFiles.tell(ctx, it); return@OutlineButton }
                SearchHub.reset()
            }
        }
        if (KagiBuild.spikeEnabled) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextAction("Kagi spike", C.text2) { spikeMode = true }
            }
        }
        return
    }

    // Before sign-in
    (s.searchWords() ?: KagiController.words(kagiShut))?.let { KagiStatusCard(tone = "red", title = "The saved key did not open", body = it) }
    KagiCostCard(
        headline = "$12 for 1,000 searches",
        body = "About 1.2 cents each. Kagi bills searches from apps apart from your Kagi plan, to the card on your Kagi account. A research report makes 10 to 30.",
        limitLine = "You can set a monthly limit at Kagi: Settings, API, Billing.",
    )
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Stencil("What leaves the phone", C.text3)
            Text(
                "The words searched for go from this phone to Kagi, never through your server. Your blocked and raised sites at Kagi apply.",
                style = T.small,
                color = C.text2,
            )
        }
    }
    if (KagiBuild.signInEnabled) {
        PrimaryButton(
            text = "Agree and sign in with Kagi",
            modifier = Modifier.fillMaxWidth(),
            spoken = "Agree and sign in with Kagi. Opens Kagi's sign-in page",
        ) {
            KagiSignIn.begin(ctx)
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TextAction("Use a key instead", C.accentText) { keyMode = true }
        }
    } else {
        PrimaryButton("Use a key", Modifier.fillMaxWidth()) { keyMode = true }
    }
    if (KagiBuild.spikeEnabled) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TextAction("Kagi spike", C.text2) { spikeMode = true }
        }
    }
}

@Composable
private fun KagiGuidedKeyView(
    s: Settings,
    prefs: Prefs,
    onBack: () -> Unit,
    onSaved: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val big = bigText()
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    suspend fun verifyKey(raw: String) {
        val candidate = ServerKey.clean(raw)
        if (!KagiAuth.looksLikeKey(candidate)) {
            result = false to (ServerKey.problem("", candidate) ?: "That does not look like a key")
            return
        }
        busy = true
        SearchHub.checking()
        result = when (val r = KagiAuth.checkKey(candidate)) {
            is KagiAuth.KeyCheck.Accepted -> {
                val login = SearchLogin(key = candidate)
                val why = prefs.save { it.copy(searchBy = SearchKind.Kagi.id, searchLogins = it.searchLogins + (SearchKind.Kagi.id to login)) }
                if (why == null) SearchHub.record(SearchStatusKind.Ok) else SearchHub.reset()
                if (why == null) true to "Kagi took the key" else false to why
            }
            is KagiAuth.KeyCheck.Refused -> {
                SearchHub.record(SearchStatusKind.KeyRefused)
                false to "Kagi did not accept the key"
            }
            is KagiAuth.KeyCheck.NoCredit -> {
                SearchHub.record(SearchStatusKind.Failed)
                false to "Kagi took no more searches"
            }
            is KagiAuth.KeyCheck.Failed -> {
                SearchHub.record(SearchStatusKind.Failed)
                false to r.why
            }
        }
        busy = false
        if (result?.first == true) onSaved()
    }

    Step(1, "Copy your key at Kagi") {
        Text(
            if (big) "Sign in, then copy the key." else "Sign in, then copy the key. On a Family or Team plan, ask its owner for one.",
            style = T.small,
            color = C.text2,
        )
        OutlineButton(
            if (big) "Open Kagi" else "Open kagi.com/api/keys",
            Modifier.fillMaxWidth(),
        ) { openKagiUrl(ctx, KagiAuth.KEY_PAGE) }
    }

    Step(2, "Bring it here") {
        Text(
            "A key works like a password. Caboose keeps it sealed on this phone.",
            style = T.small,
            color = C.text2,
        )
        PrimaryButton("Paste key", Modifier.fillMaxWidth(), enabled = !busy) {
            val clip = clipboard(ctx)
            scope.launch { verifyKey(clip) }
        }
        Field(
            typed,
            "Or type it here",
            secret = true,
            mono = true,
            label = "Kagi API key",
        ) {
            typed = it
            result = null
        }
        if (typed.isNotBlank()) {
            OutlineButton(if (busy) "Checking" else "Check this key", Modifier.fillMaxWidth(), enabled = !busy) {
                scope.launch { verifyKey(typed) }
            }
        }
    }

    result?.let { (ok, msg) ->
        if (ok) {
            KagiStatusCard(tone = "green", title = msg, body = "Kagi is in use for every web search. About 1.2 cents each.")
        } else {
            KagiStatusCard(
                tone = "red",
                title = msg.substringBefore(". "),
                body = if (msg == "That does not look like a key" || msg == ServerKey.BAD) "Copy it again at kagi.com/api/keys." else "Make a new key at kagi.com/api/keys and paste it.",
            )
        }
    }

    Text("The check sends no search, so it costs nothing.", style = T.small, color = C.text3)
    TextAction("Cancel", C.text2, onClick = onBack)
}

@Composable
private fun KagiSpikeView(
    controller: KagiController,
    s: Settings,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val report by KagiSpike.report.collectAsStateWithLifecycle()
    val session by controller.session.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }

    Text(
        "Runs against Kagi only when you tap below. Logs carry step ids and HTTP codes only, never tokens or queries.",
        style = T.small,
        color = C.text2,
    )

    report.rows.forEach { r ->
        val tone = when (r.state) {
            SpikeRowState.Passed -> "green"
            SpikeRowState.Fallback -> "amber"
            SpikeRowState.Failed -> "red"
            SpikeRowState.Pending -> ""
        }
        val statusText = buildString {
            append(r.state.label)
            r.httpStatus?.let { append(" · HTTP $it") }
            if (r.note.isNotBlank()) append(" · ${r.note}")
        }
        KagiStatusCard(
            tone = tone,
            title = r.title,
            body = "$statusText\n${r.fallback}",
        )
    }

    if (note.isNotBlank()) {
        Text(note, style = T.small, color = C.text2)
    }

    if (session?.signedIn == true) {
        PrimaryButton(if (busy) "Running" else "Run one MCP search", Modifier.fillMaxWidth(), enabled = !busy) {
            busy = true
            note = ""
            scope.launch {
                note = try {
                    val hits = SearchProvider(SearchKind.Kagi, SearchLogin(), bearer = controller.bearer()).hits("railway turntable")
                    "MCP search returned ${hits.size} results."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SearchFault) {
                    "MCP search failed: ${e.why}."
                } catch (e: Exception) {
                    "MCP search failed."
                }
                busy = false
            }
        }
        OutlineButton("Check token on REST API", Modifier.fillMaxWidth(), enabled = !busy) {
            busy = true
            note = ""
            scope.launch {
                val code = controller.runSpikeRestProbe()
                note = if (code != null) "REST API returned HTTP $code." else "REST API could not be reached."
                busy = false
            }
        }
        OutlineButton("Sign out", Modifier.fillMaxWidth(), enabled = !busy) {
            scope.launch { controller.signOut(clearChoice = true) }
        }
    } else {
        PrimaryButton("Agree and sign in with Kagi", Modifier.fillMaxWidth(), enabled = !busy) {
            KagiSignIn.begin(ctx)
        }
    }

    OutlineButton("Check refused key", Modifier.fillMaxWidth(), enabled = !busy) {
        busy = true
        note = ""
        scope.launch {
            val res = controller.runSpikeRefusedKeyProbe()
            note = when (res) {
                is KagiAuth.McpCheck.FamilyMember -> "Refused at ${res.stage} (HTTP ${res.httpStatus})."
                is KagiAuth.McpCheck.Refused -> "Refused at ${res.stage} (HTTP ${res.httpStatus})."
                is KagiAuth.McpCheck.Failed -> "Failed at ${res.stage} (HTTP ${res.httpStatus})."
                else -> "Check finished."
            }
            busy = false
        }
    }

    OutlineButton("Copy spike report", Modifier.fillMaxWidth()) {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("Kagi spike", report.summaryText()))
        note = "Spike report copied."
    }

    TextAction("Reset spike", C.text2) {
        KagiSpike.reset()
        note = ""
    }
    TextAction("Back to Kagi", C.accentText, onClick = onClose)
}

@Composable
private fun KagiCostCard(headline: String?, body: String, limitLine: String?) {
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Stencil("What it costs", C.text3)
            if (!headline.isNullOrBlank()) {
                Text(headline, style = T.bold.copy(fontSize = 20.sp, lineHeight = 25.sp), color = C.text)
            }
            Text(body, style = T.small, color = C.text2)
            if (!limitLine.isNullOrBlank()) {
                Text(limitLine, style = T.small, color = C.text2)
            }
        }
    }
}

@Composable
private fun KagiStatusCard(tone: String, title: String, body: String) {
    val lamp = when (tone) {
        "green" -> C.green
        "amber" -> C.amber
        "red" -> C.accent
        else -> C.text3
    }
    val fill = when (tone) {
        "green" -> C.greenBg
        "amber" -> C.amberBg
        "red" -> C.redBg
        else -> C.surface
    }
    val edge = when (tone) {
        "green" -> C.green
        "amber" -> C.amber
        "red" -> C.accent
        else -> C.line
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(fill)
            .border(2.dp, edge, CardShape)
            .padding(12.dp)
            .semantics(mergeDescendants = true) {
                if (tone == "green" || tone == "amber" || tone == "red") liveRegion = LiveRegionMode.Polite
            },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Lamp(lamp)
            Text(title, style = T.bold, color = C.text)
        }
        if (body.isNotBlank()) Text(body, style = T.small, color = C.text)
    }
}

private fun openKagiUrl(ctx: Context, url: String) {
    app.caboose.share.ShareFiles.startOrSay(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), false)
}
