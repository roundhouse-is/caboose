package app.caboose.ui

import app.caboose.data.NotStored
import app.caboose.share.ShareFiles
import androidx.compose.ui.text.style.TextOverflow
import android.accounts.AccountManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.ToolGroups
import app.caboose.calendar.CalDav
import app.caboose.calendar.CalDavFault
import app.caboose.calendar.CalendarAsk
import app.caboose.calendar.CalendarHub
import app.caboose.calendar.CalendarSeed
import app.caboose.calendar.Ical
import app.caboose.calendar.ProtonLinks
import app.caboose.agent.ToolLevels
import app.caboose.agent.ToolNames
import app.caboose.data.Prefs
import app.caboose.mail.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun tone(t: LampTone): Color = when (t) { LampTone.Green -> C.green; LampTone.Amber -> C.amber; LampTone.Red -> C.accent; LampTone.Grey -> C.text3 }

/** The mail rows in Connections: an offer to add one, one row named "Mail", or a row for each address. Callers show it only when Caps.email is true. */
@Composable
fun MailRows(onAdd: () -> Unit, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val all by remember { MailHub.accounts(ctx) }.flow.collectAsStateWithLifecycle()
    if (all.isEmpty()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onAdd).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.text3, 10.dp)
            Column(Modifier.weight(1f)) { Text("Mail", style = T.monoB, color = C.text); Text("Codes, reminders and alerts from your mailbox. It asks before it sends.", style = T.small.copy(fontSize = 13.sp), color = C.text2) }
            TextAction("Add mail", onClick = onAdd)
        }
        Rule()
        return
    }
    all.forEach { c -> key(c.id) { MailRow(c, several = all.size > 1) { onOpen(c.id) } } }
    TextAction("Add another mail account", onClick = onAdd)
}

@Composable
private fun MailRow(core: MailCore, several: Boolean, onOpen: () -> Unit) {
    val prefs by core.store.flow.collectAsStateWithLifecycle()
    val state = core.state() ?: return
    val a = core.auth.who()
    val v = MailLogic.rowView(core, System.currentTimeMillis())
    val name = MailLogic.name(a?.address.orEmpty(), several)
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onOpen).padding(vertical = 6.dp).clearAndSetSemantics { contentDescription = "$name, ${v.tag.lowercase()}, ${v.line}" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(tone(v.tone), 10.dp, pulse = v.pulse)
        Column(Modifier.weight(1f)) {
            Text(name, style = T.monoB, color = C.text, maxLines = upTo(2), overflow = TextOverflow.Ellipsis)
            // "Other" says nothing beside an address.
            if (!several || a != null && a.provider != "Other") Text(a?.label.orEmpty().ifBlank { "Mail account" }, style = T.small, color = C.text3, maxLines = upTo(1), overflow = TextOverflow.Ellipsis)
            Text(v.line, style = T.small.copy(fontSize = 13.sp), color = if (v.tone == LampTone.Red) C.accentText else C.text2)
        }
        Text(v.tag, style = T.label, color = if (v.tone == LampTone.Green) C.green else if (v.tone == LampTone.Red) C.accentText else if (v.tone == LampTone.Amber) C.amberText else C.text3)
    }
    Rule()
}

private sealed interface Step {
    data object Address : Step
    data class Password(val provider: Provider) : Step
    data object Other : Step
    data class OAuth(val provider: OAuthProvider) : Step
    data object ProtonLink : Step
    data object Working : Step
    /** [from]: the step to go back to. [refused]: the server answered and said no. */
    data class Fault(val line: String, val from: Step, val refused: Boolean) : Step
    data class Cert(val cert: OwnCert, val account: MailAccount, val from: Step) : Step
    data class Perms(val account: String) : Step
}

/**
 * The step as a line in the saved state, so that it is there again when Android closed Caboose while the person was in the browser or in
 * Gmail. A check that was running goes back to where it started; the password is never kept.
 */
private val StepSaver = Saver<Step, String>(
    save = { st ->
        fun line(s: Step): String = when (s) {
            is Step.Password -> "password:" + s.provider.name
            Step.Other -> "other"
            is Step.OAuth -> "oauth:" + s.provider.id
            Step.ProtonLink -> "proton"
            is Step.Fault -> line(s.from)
            is Step.Cert -> line(s.from)
            is Step.Perms -> "perms:" + s.account
            Step.Address, Step.Working -> "address"
        }
        line(st)
    },
    restore = { l ->
        val (kind, arg) = l.substringBefore(':') to l.substringAfter(':', "")
        when (kind) {
            "password" -> Providers.table.firstOrNull { it.name == arg }?.let { Step.Password(it) } ?: Step.Address
            "other" -> Step.Other
            "oauth" -> OAuthProvider.of(arg)?.let { Step.OAuth(it) } ?: Step.Address
            "proton" -> Step.ProtonLink
            "perms" -> Step.Perms(arg)
            else -> Step.Address
        }
    },
)

/**
 * Add mail in four steps: address, sign-in, check, three switches. Send is off until the user turns it on.
 * With [account] it signs in again for that one, and the address is fixed, because its rules belong to that mailbox.
 * [onClose] gets the account to show next, blank for none. [onOpen] shows one that is there already.
 * Without [ownBack] back is that of the navigation, with its preview.
 */
@Composable
fun MailAddScreen(account: String, ownBack: Boolean = true, onOpen: (String) -> Unit = {}, onClose: (String) -> Unit) {
    val ctx = LocalContext.current
    val accounts = remember { MailHub.accounts(ctx) }
    val again = remember { accounts.get(account) }
    val old = remember { again?.auth?.who() }
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    var address by rememberSaveable { mutableStateOf(old?.address.orEmpty()) }
    var secret by remember { mutableStateOf("") }
    // Android may close the app behind the browser or Gmail. Whoever comes back goes on at the same step, with what was typed but the password.
    var step by rememberSaveable(stateSaver = StepSaver) { mutableStateOf(Step.Address) }
    var went by rememberSaveable { mutableStateOf(false) }
    var imapHost by rememberSaveable { mutableStateOf("") }
    var imapPort by rememberSaveable { mutableStateOf("993") }
    var smtpHost by rememberSaveable { mutableStateOf("") }
    var smtpPort by rememberSaveable { mutableStateOf("465") }
    var user by rememberSaveable { mutableStateOf("") }
    // Hosts that the domain named, in one line. Kept with the fields, or a return to this step would forget to ask.
    var named by rememberSaveable { mutableStateOf("") }
    var agreed by remember { mutableStateOf(emptySet<String>()) }
    var asking by remember { mutableStateOf(false) }
    var lookupState by remember { mutableStateOf<Pair<String, LookupResult>?>(null) }
    var busyLookup by remember { mutableStateOf(false) }
    var protonName by remember { mutableStateOf("Proton calendar") }
    var protonLink by remember { mutableStateOf("") }
    var protonBusy by remember { mutableStateOf(false) }
    var protonFault by remember { mutableStateOf("") }
    // Once saved, leaving shows the new account instead of nothing.
    val leave = { onClose((step as? Step.Perms)?.account ?: account) }
    BackHandler(ownBack, leave)
    val directRoute = MailLogic.route(address)
    val resolvedLookup = lookupState?.takeIf { it.first.equals(address.trim(), ignoreCase = true) }?.second
    val route: AddressRoute = when {
        directRoute != AddressRoute.Other -> directRoute
        resolvedLookup is LookupResult.Microsoft -> AddressRoute.Microsoft
        resolvedLookup is LookupResult.Known -> AddressRoute.Known(resolvedLookup.provider)
        resolvedLookup is LookupResult.Unsupported -> AddressRoute.Unsupported(resolvedLookup.service)
        else -> AddressRoute.Other
    }
    val there = if (route == AddressRoute.Invalid) null else accounts.find(address)?.takeIf { it.id != account }

    fun connect(a: MailAccount, from: Step = step) {
        step = Step.Working
        scope.launch {
            try {
                val (worked, n) = Providers.named(a) { MailHub.verify(it) }
                val now = System.currentTimeMillis()
                val core = accounts.save(worked, account, now)
                core.store.update { it.copy(inbox = n, checkedAt = now) }
                CalendarHub.syncAccount(ctx, core)
                MailHub.sync(ctx)
                step = Step.Perms(core.id)
            } catch (e: MailException) { step = e.cert?.let { Step.Cert(it, a, from) } ?: Step.Fault(if (e.fault == Fault.Offline) "No connection. Nothing was saved." else e.message.orEmpty(), from, e.fault in MailLogic.refusals) }
            catch (e: NotStored) { step = Step.Fault(e.message.orEmpty(), from, false) }
        }
    }

    fun lookupAndContinue() {
        val trimmed = address.trim()
        if (!Providers.valid(trimmed) || busyLookup) return
        busyLookup = true
        step = Step.Working
        scope.launch {
            val found = MailLookup.find(trimmed)
            busyLookup = false
            when (found) {
                is LookupResult.Microsoft, is LookupResult.Unsupported -> {
                    lookupState = trimmed to found
                    step = Step.Address
                }
                is LookupResult.Known -> {
                    lookupState = trimmed to found
                    step = if (found.fromRecords) Step.Address else Step.Password(found.provider)
                }
                is LookupResult.Other -> {
                    val p = found.provider
                    user = MailBuilder.wire(trimmed)
                    imapHost = p.imap
                    imapPort = p.imapPort.toString()
                    smtpHost = p.smtp
                    smtpPort = p.smtpPort.toString()
                    // Where the mailbox is already, the password went before.
                    named = MailAsk.named(p, MailBuilder.host(Providers.domain(trimmed))).filter { it != old?.imapHost && it != old?.smtpHost }.joinToString(" ")
                    asking = false
                    step = Step.Other
                }
            }
        }
    }

    // Google's accounts on the phone, in Android's own list. Caboose learns the one that is picked and no other, so this needs no permission.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.trim()?.takeIf(Providers::valid)?.let { a ->
            address = a; went = false
            if (accounts.find(a) == null) step = Step.Password(Providers.gmail)
        }
    }

    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar(if (again == null) "Add an account" else "Sign in to mail", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = leave) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val st = step) {
                Step.Address -> {
                    val big = bigText()
                    if (!big) Text("Caboose can read and search this account when you ask, and the text goes to your server. It asks before it sends.", style = T.body, color = C.text)
                    if (old != null) Text(address, style = T.mono, color = C.text) else Field(address, "you@example.com", singleLine = false, mono = true, label = "Your address") { address = it.replace("\n", "").trim() }
                    if (old == null && address.isBlank() && GoogleAccounts.offered(ctx)) OutlineButton("Choose a Google account", Modifier.fillMaxWidth()) { runCatching { pick.launch(GoogleAccounts.picker()) } }
                    if (there != null) {
                        Text("${there.address} is already added.", style = T.body, color = C.text)
                        PrimaryButton("Open it", Modifier.fillMaxWidth()) { onOpen(there.id) }
                    } else when (val r = route) {
                        is AddressRoute.Known -> {
                            val note = when {
                                resolvedLookup != null -> "Found from the mail records of ${Providers.domain(address)}."
                                r.provider == Providers.gmail -> "App password made only for Caboose."
                                else -> "One app password, made on ${r.provider.name}'s own page."
                            }
                            ServiceMatchCard(
                                title = r.provider.name,
                                mailYes = true,
                                mailLine = if (big) "Mail" else "Mail: read, search, send with your OK",
                                note = if (big) "" else note,
                                spoken = "${r.provider.name}. Mail: read, search, send with your OK.",
                            )
                            // An account that came in through Google can go on that way. For a new one it takes a client of one's own, offered further in.
                            if (old?.oauth == OAuthProvider.Google.id) {
                                PrimaryButton("Sign in with Google", Modifier.fillMaxWidth()) { MailSignIn.reset(); step = Step.OAuth(OAuthProvider.Google) }
                                OutlineButton("Use an app password", Modifier.fillMaxWidth()) { step = Step.Password(r.provider) }
                            }
                            else PrimaryButton("Continue with ${r.provider.name}", Modifier.fillMaxWidth()) { step = Step.Password(r.provider) }
                        }
                        AddressRoute.Microsoft -> {
                            val title = if (Providers.microsoft(address)) "Outlook" else "Microsoft 365"
                            val note = if (resolvedLookup != null) "Found from the mail records of ${Providers.domain(address)}. One sign-in with Microsoft." else "One sign-in with Microsoft."
                            ServiceMatchCard(
                                title = title,
                                mailYes = true,
                                mailLine = if (big) "Mail" else "Mail: read, search, send with your OK",
                                note = if (big) "" else note,
                                spoken = "$title. Mail: read, search, send with your OK.",
                            )
                            PrimaryButton("Sign in with Microsoft", Modifier.fillMaxWidth()) { MailSignIn.reset(); step = Step.OAuth(OAuthProvider.Microsoft) }
                        }
                        is AddressRoute.Unsupported -> {
                            val proton = r.service.name == "Proton"
                            ServiceMatchCard(
                                title = r.service.name,
                                mailYes = false,
                                mailLine = if (proton) "Mail: ${r.service.reason} Calendar: read, by the link you share from Proton" else "Mail: ${r.service.reason}",
                                note = if (proton) "In Proton Calendar on the web: the calendar's menu, Share, Share with anyone, then copy the link." else "",
                                spoken = "${r.service.name}. Mail cannot be reached from a phone. ${r.service.reason}" + if (proton) " A calendar can be read by its link." else "",
                            )
                            if (proton && old == null) PrimaryButton("Paste calendar link", Modifier.fillMaxWidth()) { protonName = "Proton calendar"; protonLink = ""; protonFault = ""; step = Step.ProtonLink }
                        }
                        AddressRoute.Other -> {
                            PrimaryButton("Continue", Modifier.fillMaxWidth()) { lookupAndContinue() }
                            OutlineButton("Sign in with Microsoft (work or school)", Modifier.fillMaxWidth()) { MailSignIn.reset(); step = Step.OAuth(OAuthProvider.Microsoft) }
                            OutlineButton("Google (work or school)", Modifier.fillMaxWidth()) { if (old?.oauth == OAuthProvider.Google.id) { MailSignIn.reset(); step = Step.OAuth(OAuthProvider.Google) } else step = Step.Password(Providers.gmail) }
                        }
                        else -> {}
                    }
                    if (route != AddressRoute.Invalid && route !is AddressRoute.Unsupported && there == null) OutlineButton("Other mail server", Modifier.fillMaxWidth()) {
                        val known = old?.takeIf { it.kind == AccountKind.imap_password }
                        user = known?.username ?: address
                        imapHost = known?.imapHost ?: ("imap." + address.substringAfter('@')); smtpHost = known?.smtpHost ?: ("smtp." + address.substringAfter('@'))
                        if (known != null) { imapPort = known.imapPort.toString(); smtpPort = known.smtpPort.toString() }
                        step = Step.Other
                    }
                }
                is Step.OAuth -> MailOAuthStep(st.provider, address, again, onBack = { step = if (st.provider == OAuthProvider.Google && old?.oauth != OAuthProvider.Google.id) Step.Password(Providers.gmail) else Step.Address }, onDone = { MailSignIn.reset(); step = Step.Perms(it) })
                is Step.Password -> {
                    Display(st.provider.name, 24, caps = false)
                    if (st.provider == Providers.gmail) GmailStep(address, went, { went = it }, onBack = { step = Step.Address }, onOwnClient = { MailSignIn.reset(); step = Step.OAuth(OAuthProvider.Google) }) { connect(Providers.account(address, it, st.provider)) }
                    else {
                        Text(st.provider.how.ifBlank { "${st.provider.name} needs an app password for this address. Make one in your account settings." }, style = T.small, color = C.text2)
                        if (st.provider.page.isNotBlank()) OutlineButton("Open ${st.provider.name}", Modifier.fillMaxWidth()) { browse(ctx, st.provider.page) }
                        Field(secret, "App password", secret = true, mono = true) { secret = it }
                        TextAction("Paste") { clip.getText()?.text?.let { secret = it.trim() } }
                        ButtonPair {
                            OutlineButton("Back") { step = Step.Address }
                            PrimaryButton("Connect", enabled = secret.isNotBlank()) { connect(Providers.account(address, secret, st.provider)) }
                        }
                    }
                }
                Step.Other -> {
                    Display("Mail server", 24, caps = false)
                    Text("Both connections use TLS. A certificate that does not check out is refused. One of a server in your own network is shown to you first.", style = T.small, color = C.text2)
                    Section("Incoming (IMAP)"); Field(imapHost, "imap.example.com", mono = true, label = "Incoming mail server") { imapHost = it.trim() }; Field(imapPort, "993", mono = true, label = "Port for incoming mail") { imapPort = it.filter(Char::isDigit) }
                    Section("Outgoing (SMTP)"); Field(smtpHost, "smtp.example.com", mono = true, label = "Outgoing mail server") { smtpHost = it.trim() }
                    Segmented(listOf("TLS 465", "STARTTLS 587"), if (smtpPort == "587") "STARTTLS 587" else "TLS 465") { smtpPort = if (it.startsWith("STARTTLS")) "587" else "465" }
                    Stencil("User name"); Field(user, "Usually the address", mono = true, label = "User name") { user = it.trim() }
                    Field(secret, "Password or app password", secret = true, mono = true) { secret = it }
                    val ok = imapHost.isNotBlank() && smtpHost.isNotBlank() && user.isNotBlank() && secret.isNotBlank() && imapPort.toIntOrNull() != null
                    val sure = MailAsk.of(address, listOf(imapHost, smtpHost), named.split(' '), agreed)
                    fun go() = connect(MailAccount(address = address, imapHost = imapHost, imapPort = imapPort.toInt(), smtpHost = smtpHost, smtpPort = smtpPort.toIntOrNull() ?: 465, smtpStarttls = smtpPort == "587", username = user, secret = secret, certs = old?.certs.orEmpty()))
                    if (asking && ok && sure != null) PasswordQuestion(sure.title, sure.line, onNo = { asking = false }) { agreed = agreed + sure.hosts; asking = false; go() }
                    else ButtonPair {
                        OutlineButton("Back") { step = Step.Address }
                        PrimaryButton("Connect", enabled = ok) { if (sure == null) go() else asking = true }
                    }
                }
                Step.ProtonLink -> {
                    Display("Proton calendar", 24, caps = false)
                    Text("Paste the link that Proton Calendar made when you chose Share with anyone. It is read only and kept sealed on this phone.", style = T.small, color = C.text2)
                    Field(protonName, "Calendar name", singleLine = true, label = "Calendar name") { protonName = it }
                    Field(protonLink, "https://calendar.proton.me/...", secret = true, mono = true, label = "Calendar link") { protonLink = it.trim() }
                    if (protonFault.isNotBlank()) Text(protonFault, style = T.small, color = C.accentText)
                    ButtonPair {
                        OutlineButton("Back") { step = Step.Address }
                        PrimaryButton(if (protonBusy) "Checking the link" else "Add calendar", enabled = !protonBusy && protonLink.startsWith("http")) {
                            protonBusy = true; protonFault = ""
                            scope.launch {
                                try {
                                    val ics = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CalDav().fetchIcs(protonLink) }
                                    if (!ics.contains("BEGIN:VCALENDAR")) throw CalDavFault("That link is not a calendar.")
                                    ProtonLinks.of(ctx).add(protonName, protonLink, System.currentTimeMillis())
                                    protonBusy = false
                                    leave()
                                } catch (e: CalDavFault) {
                                    protonBusy = false
                                    protonFault = if (e.refused) "Proton no longer shares this calendar, or the link is not for a calendar." else e.message ?: "That link did not answer."
                                } catch (e: Exception) {
                                    protonBusy = false
                                    protonFault = e.message ?: "That link is not a calendar."
                                }
                            }
                        }
                    }
                }
                Step.Working -> TaskLine(if (busyLookup) "Looking for the mail servers" else "Checking the account")
                is Step.Fault -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Lamp(C.accent, 10.dp); Text("FAULT", style = T.label, color = C.accentText) }
                    Text(st.line, style = T.body, color = C.text, modifier = Told)
                    if (st.refused && (st.from as? Step.Password)?.provider == Providers.gmail) NoAppPassword()
                    PrimaryButton("Try again", Modifier.fillMaxWidth()) { step = st.from }
                }
                is Step.Cert -> CertQuestion(st.cert, onNo = { step = st.from }) { connect(st.account.copy(certs = st.account.certs + (st.cert.place to st.cert.print)), st.from) }
                is Step.Perms -> accounts.get(st.account)?.let { core ->
                    accounts.nameOf(core.id)?.let { Text(it, style = T.mono, color = C.text3) }
                    MailPermissions(core, ctx); PrimaryButton("Done", Modifier.fillMaxWidth(), onClick = leave)
                }
            }
        }
    }
}

/** The three switches. Read is on, Watch is on, Send is off. */
@Composable
private fun MailPermissions(core: MailCore, ctx: android.content.Context, detail: Boolean = false) {
    val send by app.caboose.data.Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val p by core.store.flow.collectAsStateWithLifecycle()
    var note by remember { mutableStateOf("") }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) MailHub.sync(ctx) else { core.store.update { it.copy(watchContinuously = false) }; note = "Caboose cannot show the notification, so it will not watch continuously. Allow notifications to use it." }
    }
    Display("What Caboose may do", 24, caps = false)
    @Composable fun row(title: String, line: String, on: Boolean, onChange: (Boolean) -> Unit) {
        SwitchRow(title, on, line, strong = true, onChange = onChange)
        Rule()
    }
    row("Read and search", "Codes, rules, digests", p.read) { v -> core.store.update { it.copy(read = v) }; MailHub.sync(ctx) }
    row("Watch for new mail", "About every 15 minutes" + if (!p.watch && p.read) ". Parcels to pick up" + (if (app.caboose.folders.FolderWatch.wanted(ctx)) " and your open folders are" else " are") + " looked for even when this is off" else "", p.watch) { v ->
        core.store.update { it.copy(watch = v, watchContinuously = it.watchContinuously && v) }
        MailHub.sync(ctx)
    }
    row("Send", MailLogic.sendLine(send.toolPerm["email_send"] ?: "ask", send.autoMode, p.askMailRecipients), p.send) { v ->
        val a = core.auth.who()
        val op = a?.takeIf { it.kind == AccountKind.imap_oauth }?.let { OAuthProvider.of(it.oauth) }
        // Microsoft grants sending as its own scope, so turning it on later means one more sign-in.
        if (v && a != null && op != null && !MailOAuth.covers(op, a.scope, true)) note = MailSignIn.begin(ctx, op, a.address, true, core.id) ?: "Finish the sign-in in the browser to allow sending."
        else core.store.update { it.copy(send = v) }
    }
    if (detail) {
        row("Watch continuously", "Keeps a connection open to see new mail at once. A notification stays while it runs, and it uses more battery.", p.watchContinuously && p.watch) { v ->
            core.store.update { it.copy(watchContinuously = v && it.watch) }
            note = ""
            if (v && MailIdle.plan(ctx, core) == IdleMachine.Plan.NeedsPermission) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS) else MailHub.sync(ctx)
        }
    }
    if (note.isNotBlank()) Text(note, style = T.small, color = C.accentText)
}

@Composable
fun MailDetailScreen(app: AppVm, account: String, ownBack: Boolean = true, onBack: () -> Unit, onSignIn: () -> Unit) {
    val ctx = LocalContext.current
    val accounts = remember { MailHub.accounts(ctx) }
    val several = accounts.flow.collectAsStateWithLifecycle().value.size > 1
    val core = remember { accounts.get(account) } ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val scope = rememberCoroutineScope()
    val p by core.store.flow.collectAsStateWithLifecycle()
    val s by app.settings.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    var lookingAt by remember { mutableStateOf("") }
    var tryingCalendar by remember { mutableStateOf(false) }
    val state = core.state() ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val a = core.auth.who()
    val v = MailLogic.rowView(core, System.currentTimeMillis())
    val tryAgain = { scope.launch { runCatching { MailHub.check(core) { MailHub.sync(ctx) } } }; Unit }
    BackHandler(ownBack, onBack)
    LaunchedEffect(Unit) {
        if (CalendarSeed.active) return@LaunchedEffect
        if (state == MailState.Connected || state != MailState.Checking && core.away(60_000)) runCatching { MailHub.check(core, tap = false) { if (state != MailState.Connected) MailHub.sync(ctx) } }
        if (CalendarHub.due(core.store.value, System.currentTimeMillis())) runCatching { CalendarHub.syncAccount(ctx, core) }
    }

    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Mail", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) }) {
            CabooseSwitch(state != MailState.Disabled, "Mail on") { on ->
                if (on) { core.setState(MailState.Connected, System.currentTimeMillis()); MailHub.sync(ctx); scope.launch { runCatching { MailHub.check(core) } } }
                else { core.setState(MailState.Disabled, System.currentTimeMillis()); MailHub.sync(ctx) }
            }
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.clearAndSetSemantics { contentDescription = "Mail, ${v.tag.lowercase()}, ${v.line}" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Lamp(tone(v.tone), 10.dp, pulse = v.pulse); Text(v.tag, style = T.label, color = C.text); Text(v.line, style = T.small, color = C.text2, modifier = Modifier.weight(1f))
            }
            if (a != null) Text(a.address, style = T.mono, color = C.text3)
            // Without it a second refusal looks as if the tap had done nothing.
            if (v.again && v.action != null) Text("Last tried ${MailLogic.ago(System.currentTimeMillis(), p.checkedAt)}", style = T.small, color = C.text3)
            val act: (() -> Unit)? = when (v.action) {
                "Replace password", "Sign in" -> ({ MailSignIn.reset(); onSignIn() })
                "Learn more" -> ({ ShareFiles.startOrSay(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(MailLogic.LEARN_MORE_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), false) })
                else -> null
            }
            if (act != null && v.again) ButtonPair(even = false) { OutlineButton("Try again", onClick = tryAgain); PrimaryButton(v.action.orEmpty(), onClick = act) }
            else if (act != null) TextAction(v.action.orEmpty(), onClick = act)
            else if (v.again) Box(Modifier.offset(x = (-8).dp)) { TextAction("Try again", onClick = tryAgain) }
            p.cert?.takeIf { state == MailState.Failed(Fault.Cert) }?.let { c -> CertQuestion(c) { scope.launch { withContext(Dispatchers.IO) { core.trust(c) }; tryAgain() } } }
            Rule()
            MailPermissions(core, ctx, detail = true)

            // While the mailbox itself needs the person, a new try of the calendar could not go out.
            val refused = CalendarHub.refused(p)?.takeIf { core.ready() && state != MailState.Failed(Fault.RefusedOnce) }
            AccountCalendarsSection(core.id, p.caldavCalendars, p.calendarNote, s.remoteCalendarsOff, a?.let { CalendarHub.ask(it, p) }, lookingAt, onAnswer = { ask, yes ->
                scope.launch {
                    if (yes) lookingAt = ask.place
                    try { CalendarHub.answer(ctx, core, ask.place, yes) } finally { lookingAt = "" }
                }
            }, refused = refused, tryingAgain = tryingCalendar, onAgain = {
                scope.launch {
                    tryingCalendar = true
                    try { runCatching { CalendarHub.tryAgain(ctx, core) } } finally { tryingCalendar = false }
                }
            }) { off ->
                app.prefs.update { st -> st.copy(remoteCalendarsOff = off) }
            }

            val oauthProvider = a?.takeIf { it.kind == AccountKind.imap_oauth }?.let { OAuthProvider.of(it.oauth) }
            if (oauthProvider != null) {
                if (state == MailState.NeedsSignIn && p.signInNote.isNotBlank()) Text(p.signInNote, style = T.small, color = C.amberText)
                Section("Other ways to sign in", modifier = Modifier.padding(top = 12.dp))
                AccountClientFields(oauthProvider, core)
            }

            val tools = MailTools.offered(listOf(p))
            if (tools.isNotEmpty()) {
                Section(if (several) "Approvals, all mail accounts" else "Approvals", modifier = Modifier.padding(top = 12.dp))
                fun level(names: List<String>, lv: String) = app.prefs.update { ToolLevels.setAll(it, names, lv) }
                ToolGroups.of(ToolGroups.mail, tools).forEach { (name, some) -> key(name) {
                    Text(name, style = T.bold, color = C.text, modifier = Modifier.padding(top = 8.dp))
                    LevelPicker(ToolLevels.one(some.map { builtinLevel(s, it) }), some.size) { level(some.map { t -> t.name }, it) }
                    EachTool { some.forEach { t ->
                        val lv = builtinLevel(s, t)
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(ToolNames.plain(t.label), style = T.body, color = C.text, modifier = Modifier.weight(1f))
                            PermTag(lv) { level(listOf(t.name), ToolLevels.next(lv)) }
                        }
                        Rule()
                    } }
                } }
                Text("Auto mode in a chat also allows what asks first here, except a send to an address found only in mail text.", style = T.small, color = C.text3)
                SwitchRow("Ask about addresses from mail", p.askMailRecipients, "In auto mode, still ask before sending to an address that appeared only in mail text.", strong = true) { on -> core.store.update { it.copy(askMailRecipients = on) } }
            }

            Section("Rules", modifier = Modifier.padding(top = 12.dp))
            if (p.rules.isEmpty() && p.reminders.isEmpty()) Text("None yet. Ask in chat, for example: tell me when the visa office writes.", style = T.small, color = C.text2)
            p.rules.forEach { r ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.label, style = T.monoB, color = C.text); Text(Rules.sentence(r), style = T.small.copy(fontSize = 13.sp), color = C.text2)
                        if (r.textCondition.isNotBlank() && !(GatewayJudge(ctx).hasDecision || GatewayJudge(ctx).hasSmall)) Text("This rule needs a model that can judge mail. Your server has none.", style = T.small, color = C.amberText)
                    }
                    TextAction("Remove", C.accentText) { core.store.update { x -> x.copy(rules = x.rules.filter { it.id != r.id }) } }
                }
                Rule()
            }
            p.reminders.forEach { r ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(r.label.ifBlank { "No reply" }, style = T.monoB, color = C.text); Text("Reminder", style = T.small.copy(fontSize = 13.sp), color = C.text2) }
                    TextAction("Remove", C.accentText) { core.store.update { x -> x.copy(reminders = x.reminders.filter { it.id != r.id }) } }
                }
                Rule()
            }

            Section("Activity log", modifier = Modifier.padding(top = 12.dp))
            Segmented(listOf("7 days", "30 days", "90 days"), "${p.retentionDays} days") { l -> core.store.update { it.copy(retentionDays = l.substringBefore(' ').toInt()) } }
            p.activity.takeLast(5).reversed().forEach { Text("${MailLogic.ago(System.currentTimeMillis(), it.at)}  ${it.label}  ${it.event}", style = T.small, color = C.text3) }
            Text("Only the time, the rule name and the event. No senders, no subjects.", style = T.small, color = C.text3)
            Text("The app password, or the Google or Microsoft sign-in, is sealed on this phone and left out of backups. After a restore you sign in again.", style = T.small, color = C.text3, modifier = Modifier.padding(top = 12.dp))
            TextAction("Remove account", C.accentText) { confirm = true }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, containerColor = C.surface,
        title = { Text("Remove ${if (several) core.address.ifBlank { "this mail account" } else "this mail account"}, its rules and reminders from this phone? Nothing in the mailbox is touched.", style = T.bold, color = C.text) },
        confirmButton = { TextAction("Remove", C.accentText) { confirm = false; MailHub.remove(ctx, core.id); onBack() } },
        dismissButton = { TextAction("Cancel", C.text2) { confirm = false } })
}

/** Whether the mail password may go to a host that the person did not name. */
@Composable
private fun PasswordQuestion(title: String, line: String, onNo: () -> Unit, onYes: () -> Unit) = Panel(Modifier.padding(vertical = 6.dp)) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = T.bold, color = C.text)
        Text(line, style = T.small, color = C.text2)
        ButtonPair {
            OutlineButton("No", Modifier.heightIn(min = 52.dp), onClick = onNo)
            PrimaryButton("Send password", onClick = onYes)
        }
    }
}

/** Whether to trust the certificate of a mail server at home. Without [onNo] it stays until the person says yes. Also shown on its own for tests. */
@Composable
fun CertQuestion(cert: OwnCert, onNo: (() -> Unit)? = null, onYes: () -> Unit) = Panel(Modifier.padding(vertical = 6.dp)) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(cert.title, style = T.bold, color = C.text, modifier = Told)
        Text(cert.line, style = T.small, color = C.text2)
        if (cert.name.isNotBlank()) Column { Text("Name in the certificate", style = T.small, color = C.text3); Text(cert.name, style = T.mono, color = C.text) }
        Column {
            Text("Fingerprint, SHA-256", style = T.small, color = C.text3)
            Text(cert.print.replace(":", ":\u200B"), style = T.mono, color = C.text, modifier = Modifier.clearAndSetSemantics { contentDescription = "Fingerprint " + cert.print.replace(':', ' ') })
        }
        if (onNo == null) PrimaryButton("Trust this certificate", Modifier.fillMaxWidth(), onClick = onYes)
        else ButtonPair {
            OutlineButton("No", Modifier.heightIn(min = 52.dp), onClick = onNo)
            PrimaryButton("Trust it", onClick = onYes)
        }
    }
}

/**
 * The calendars found with a mail account, each with a switch, and before them the question whether its login may go to another host.
 * [lookingAt] is the host that is being looked at after a yes. [refused] is a calendar server that does not take the password. Also shown on
 * its own for screenshots and tests.
 */
@Composable
fun AccountCalendarsSection(accountId: String, calendars: List<app.caboose.calendar.RemoteCalendar>, note: String, off: Set<String>, ask: CalendarAsk? = null, lookingAt: String = "", onAnswer: (CalendarAsk, Boolean) -> Unit = { _, _ -> },
    refused: app.caboose.calendar.CalendarRefusal? = null, tryingAgain: Boolean = false, onAgain: () -> Unit = {}, onChange: (Set<String>) -> Unit) {
    if (calendars.isEmpty() && note.isBlank() && ask == null && lookingAt.isBlank() && refused == null) return
    Section("Calendar", modifier = Modifier.padding(top = 12.dp))
    if (lookingAt.isNotBlank()) TaskLine("Looking for calendars at $lookingAt")
    else if (ask != null) PasswordQuestion(ask.title, ask.line, onNo = { onAnswer(ask, false) }) { onAnswer(ask, true) }
    else if (tryingAgain) TaskLine("Trying the calendar server again")
    else if (refused != null) System.currentTimeMillis().let { now ->
        Text(MailLogic.calendarRefused(refused.since, now), style = T.small, color = C.amberText)
        // Without it a second refusal looks as if the tap had done nothing.
        Text("Last tried ${MailLogic.ago(now, refused.last)}", style = T.small, color = C.text3)
        Box(Modifier.offset(x = (-8).dp)) { TextAction("Try again", onClick = onAgain) }
    } else if (calendars.isEmpty() && note.isNotBlank()) Text(note, style = T.small, color = C.accentText, modifier = Modifier.padding(bottom = 4.dp))
    calendars.forEach { c ->
        val key = CalendarHub.calendarKey(accountId, c.id)
        SwitchRow(c.name, key !in off, if (c.writable) "Through this account" else "Shared with you, read only") { v ->
            onChange(if (v) off - key else off + key)
        }
    }
    if (calendars.isNotEmpty()) {
        val writable = calendars.any { it.writable }
        Text(if (writable) "Adding events asks you first. Caboose picks the calendar and names it in the question." else "This account's calendars are read only.", style = T.small, color = C.text3, modifier = Modifier.padding(top = 6.dp))
    }
    Rule()
}

@Composable
private fun ServiceMatchCard(title: String, mailYes: Boolean, mailLine: String, note: String, spoken: String) {
    Panel {
        Column(
            Modifier.padding(14.dp).semantics(mergeDescendants = true) { contentDescription = spoken },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = T.bold, color = C.text)
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Image(
                    rememberVectorPainter(if (mailYes) Ic.Check else Ic.Close),
                    null,
                    colorFilter = ColorFilter.tint(if (mailYes) C.green else C.text3),
                    modifier = Modifier.padding(top = 2.dp).size(18.dp),
                )
                Text(mailLine, style = T.small, color = C.text)
            }
            if (note.isNotBlank()) Text(note, style = T.small, color = C.text2)
        }
    }
}
