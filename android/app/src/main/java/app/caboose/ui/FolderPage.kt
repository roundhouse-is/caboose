package app.caboose.ui

import android.app.Application
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.caboose.calendar.BringLines
import app.caboose.calendar.DayLookup
import app.caboose.calendar.MomentCard
import app.caboose.calendar.Moments
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.MailHub
import app.caboose.mail.MailPick

import app.caboose.mail.PickFor
import app.caboose.shop.ShopPage
import app.caboose.share.ShareFiles
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BringNoticeSheet(server: String, onCancel: () -> Unit, onPick: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onCancel, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(HealthWords.BRING_IN_PAPERS, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
            Text(HealthWords.bringNotice(server), style = T.body, color = C.text)
            ButtonPair {
                OutlineButton(HealthWords.CANCEL, Modifier.heightIn(min = 52.dp), onClick = onCancel)
                PrimaryButton(HealthWords.PICK_PAPERS, Modifier.heightIn(min = 52.dp), onClick = onPick)
            }
        }
    }
}

/** Lives as long as the page can be gone back to. A folder deleted on it is gone for good after that. */
class FolderVm(app: Application) : AndroidViewModel(app) {
    var id = 0L
    /** What was seen before this visit. What came after it stays pointed out until the page is left. */
    var since: Long? = null
    /** What the folder was before it was deleted here. */
    var was = Folder.KEPT
    override fun onCleared() = FolderDesk.purge(getApplication(), id)
}

/** Follows a notice entry id through the replacement chain to the entry the page shows now. */
internal fun resolveNoticeAt(at: String, entries: List<FolderEntry>?): String {
    if (!at.startsWith("e")) return at
    val byId = entries.orEmpty().associateBy { it.id }
    var e = at.removePrefix("e").toLongOrNull()?.let(byId::get) ?: return at
    val seen = HashSet<Long>()
    while (e.replacedBy != null && seen.add(e.id)) e = byId[e.replacedBy] ?: break
    return FolderSpot.entry(e.id)
}

@Composable
fun FolderPage(id: Long, at: String = "", exchange: ChatVm? = null, appVm: AppVm? = null, onExplain: (FolderMail, List<FolderFile>) -> Unit = { _, _ -> }, onPay: (java.io.File?, String, BillsPage.Said, Boolean) -> Unit = { _, _, _, _ -> }, onOpenFolder: (Long) -> Unit = {}, onBack: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    // A folder that is opened from another one takes over its place in the navigation, with everything in it.
    val vm: FolderVm = viewModel(key = "folder $id"); vm.id = id
    val dao = remember { FolderDesk.dao(ctx) }
    val read by remember(id) { dao.flow(id) }.collectAsStateWithLifecycle(Folder(name = "", createdAt = -1))
    // Null until read, so that the place a reminder points at is looked for once the page has all its parts.
    val mailsGot by remember(id) { dao.mails(id) }.collectAsStateWithLifecycle(null)
    val entriesGot by remember(id) { dao.entries(id) }.collectAsStateWithLifecycle(null)
    val filesGot by remember(id) { dao.files(id) }.collectAsStateWithLifecycle(null)
    // Your bills can hold many hundred. They are worked out beside the screen, and the page draws only what belongs together.
    val isBills = read?.kind == Folder.BILLS; val worked = if (isBills) rememberBillsWork(id, mailsGot, entriesGot, filesGot, read?.let(FolderTold::of) ?: FolderTold()) else null
    fun <T> got(l: List<T>?, ofBills: List<T>?) = if (isBills) ofBills else l.takeIf { read?.createdAt != -1L }
    val mailsRead = got(mailsGot, worked?.mails); val mails = mailsRead.orEmpty()
    val entriesRead = got(entriesGot, worked?.entriesRead)
    val entries = worked?.entries ?: remember(mails, entriesRead) { FolderPapers.counted(mails, entriesRead.orEmpty()) }
    val filesRead = got(filesGot, worked?.files); val files = filesRead.orEmpty()
    val shopDao = remember { AppDb.get(ctx).shop() }
    val shopPage by remember(id) { shopDao.pageFlow(id) }.collectAsStateWithLifecycle(null)
    val shopRole = shopPage?.role
    val shopTrackId = shopPage?.trackId ?: 0L
    val spend = shopRole == app.caboose.shop.ShopPage.ORDER && shopPage?.spend == true
    // The mail accounts are unsealed from disk and the keystore, so they are read on IO and the page draws first. Null until read.
    val mailRead by produceState<Pair<Boolean, Boolean>?>(null, ctx) {
        val accounts = withContext(Dispatchers.IO) { MailHub.accounts(ctx) }
        accounts.flow.collect { list -> value = withContext(Dispatchers.IO) { list.isNotEmpty() to runCatching { MailHub.linkedAll(ctx).any { it.trouble == null } }.getOrDefault(false) } }
    }
    val hasMail = mailRead?.first == true
    val hasMailbox = mailRead?.second == true
    val busy by FolderDesk.busy.collectAsStateWithLifecycle()
    val bringMap by FolderDesk.bringState.collectAsStateWithLifecycle()
    val bring = bringMap[id]
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val chatServer = remember(settings) { settings.of(app.caboose.data.ModelJob.Chat).name.ifBlank { "your server" } }
    var bringNoticeOpen by rememberSaveable { mutableStateOf(false) }
    val bringLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) FolderDesk.bringPapers(ctx, id, uris)
    }
    fun startBring() {
        if (app.caboose.folders.HealthBring.needsNotice(settings.bringServer, chatServer)) {
            bringNoticeOpen = true
        } else {
            bringLauncher.launch(arrayOf("application/pdf", "image/*"))
        }
    }
    val lockRevision = AppLock.revision
    val isHealth = read?.kind == Folder.HEALTH
    val peopleNav = rememberPeopleNav(id)
    /** The person whose private notes show, 0 for none. That page stands under the lock as a health folder does. */
    val private = if (read?.isPeople == true) peopleNav.private else 0L
    val locks = isHealth || private > 0
    val lockActive = locks && AppLock.applies(ctx)
    val lockShut = lockActive && AppLock.shut(ctx)
    AppLockUi.ProtectRecents(lockActive)
    // One lock for the whole app: this screen shows as a locked screen, and leaving starts the five minutes.
    var lockGate by remember(id) { mutableStateOf(lockShut) }
    var lockAsk by remember(id) { mutableIntStateOf(if (lockShut) 1 else 0) }
    LifecycleResumeEffect(id, lockActive) {
        val counted = lockActive
        if (counted) {
            AppLock.enterScreen(ctx)
            val need = AppLock.shut(ctx)
            if (need && !lockGate) { lockGate = true; lockAsk++ }
            if (!need) { lockGate = false; if (isHealth) FolderDesk.look(ctx, id) }
        }
        onPauseOrDispose { if (counted) AppLock.leaveScreen(ctx) }
    }
    LaunchedEffect(lockShut) { if (!lockShut) lockGate = false }
    LaunchedEffect(lockAsk, id, lockShut) {
        if (lockShut && lockAsk > 0 && AppLock.hasScreenLock(ctx)) {
            lockAsk = 0
            AppLockUi.ask(ctx, if (isHealth) HealthWords.LOCK_REASON else HealthWords.PRIVATE_REASON) { ok -> if (ok) { AppLock.unlock(ctx); if (isHealth) FolderDesk.look(ctx, id) } }
        }
    }
    /** The mail that is open, with the sentence to show in it. */
    var open by rememberSaveable { mutableStateOf<Pair<Long, String>?>(null) }
    /** The mail or paper of [open] when it is private or of a medical bill, and lies under the lock like a health folder. */
    var medical by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(open == null) { if (open == null) medical = null }
    var fixing by rememberSaveable { mutableStateOf<Long?>(null) }
    val chips = rememberChips()
    /** What a held number is, and the rows of the folder for it, under the rows of its chip. */
    var heldNumber by remember { mutableStateOf<Pair<String, List<MsgAction>>?>(null) }
    var replying by rememberSaveable { mutableStateOf<Long?>(null) }
    var following by rememberSaveable(id, at) { mutableStateOf(at == FolderSpot.READ) }
    var moving by remember { mutableStateOf<MoveTarget?>(null) }
    var moved by remember { mutableStateOf<FolderMoveReceipt?>(null) }
    var movedSaid by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var mailsY by remember { mutableFloatStateOf(-1f) }
    var joinPick by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf<Folder?>(null) }
    val tidy: TidyHeld = viewModel()
    var addingAt by remember { mutableStateOf<Pair<AddChoice, LocalDate?>?>(null) }
    LaunchedEffect(id) { if (FolderDesk.addPaper.value == id) { FolderDesk.addPaper.value = null; addingAt = AddChoice.Photo to null } }
    // The question open in the sheet: "" for a new one, a chat id to go on with one, null when the sheet is shut. See docs/design/folder-work.md.
    var asking by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var askSeen by rememberSaveable(id) { mutableLongStateOf(Long.MAX_VALUE) }
    var askMic by remember(id) { mutableStateOf(false) }
    var askAgain by remember(id) { mutableStateOf(false) }
    var workAll by rememberSaveable(id) { mutableStateOf(false) }
    var pickMails by rememberSaveable(id) { mutableStateOf(false) }
    var packing by rememberSaveable(id) { mutableStateOf(false) }
    val work = rememberWork(if (private > 0) -private else id)
    fun ask(chat: String?, mic: Boolean = false, retry: Boolean = false) {
        val folder = read?.takeIf { it.createdAt >= 0 } ?: return
        if (exchange == null) return
        askSeen = if (chat == null) Long.MAX_VALUE else maxOf(settings.chatSeen[chat] ?: 0L, settings.seenFloor)
        askMic = mic; askAgain = retry; workAll = false
        exchange.openExchange(folder, chat, peopleNav.person, private > 0); asking = chat.orEmpty()
        // The box was tapped to write: the sheet opens with the keyboard.
        if (chat == null && !mic) ComposerFocus.wanted.value = true
    }
    // Close, back, a tap beside the sheet, or leaving the page end the question. Turning the phone does not.
    fun endAsk() { if (asking != null) exchange?.closeExchange(); asking = null; askMic = false; askAgain = false }
    val activity = androidx.activity.compose.LocalActivity.current
    DisposableEffect(id) { onDispose { if (activity?.isChangingConfigurations != true) exchange?.closeExchange() } }
    // A link to a question of the folder, "ask:<chat>", opens its sheet once, and "all" opens Show all.
    var linked by rememberSaveable(id, at) { mutableStateOf(false) }
    LaunchedEffect(at, read?.createdAt, private) {
        if (linked || read == null || read!!.createdAt < 0) return@LaunchedEffect
        val about = if (at.startsWith("ask:")) PrivateNotes.of(ctx, at.removePrefix("ask:")) else 0L
        // One about private notes opens over them, once the lock is open.
        if (about > 0 && private != about) { peopleNav.home(); peopleNav.go("person:$about"); peopleNav.go("private:$about"); return@LaunchedEffect }
        linked = true
        if (at.startsWith("ask:")) ask(at.removePrefix("ask:").ifEmpty { null }) else if (at == "all") workAll = true else if (at == FolderSpot.PACK) packing = true
    }
    // After Android ended the app the sheet comes back with its question.
    LaunchedEffect(asking, read) { val f0 = read; if (asking != null && exchange != null && f0 != null && f0.createdAt >= 0 && exchange.exchangeFolder != id) exchange.openExchange(f0, asking!!.ifEmpty { null }, peopleNav.person, private > 0) }
    LaunchedEffect(id, isHealth, lockShut) {
        if (isHealth && !lockShut) FolderDesk.resumeUnreadHealthPapers(ctx, id)
    }
    LaunchedEffect(id, isHealth, lockShut, entriesRead != null) {
        if (isHealth && !lockShut && entriesRead != null) {
            val now = System.currentTimeMillis()
            if (entries.any { it.kind == "candidate" && !it.gone && DoctorFind.expired(it.at, now, it.mine) }) {
                FolderDesk.word(ctx, id) { it.sweepCandidates(id, now) }
            }
        }
    }
    // Where the person is in Your bills stays while a mail or a paper of it is open over the page.
    val billsPath = rememberSaveable(id) { mutableStateOf("") }; val billsNav = remember(id) { BillsNav(billsPath) }
    var healthView by rememberSaveable(id) { mutableStateOf(HealthHub.VIEW_OVERVIEW) }
    var reviewSelectedRaw by rememberSaveable(id) { mutableStateOf("") }
    val reviewSelected = remember(reviewSelectedRaw) {
        reviewSelectedRaw.split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()
    }
    fun setReviewSelected(ids: Set<Long>) { reviewSelectedRaw = ids.joinToString(",") }
    LaunchedEffect(id, read?.kind, read?.createdAt, open != null, billsNav.at) {
        val f0 = read?.takeIf { it.createdAt >= 0 } ?: return@LaunchedEffect
        LastPages.at(when { open != null -> ReportPlace.MAIL; isBills && billsNav.at.startsWith("bill:") -> ReportPlace.BILL; else -> ReportPlace.ofFolder(f0.kind, shopDao.page(id)?.role.orEmpty()) })
    }
    BackHandler(peopleNav.path.isNotEmpty()) { peopleNav.back() }
    BackHandler(isHealth && healthView != HealthHub.VIEW_OVERVIEW && open == null && peopleNav.path.isEmpty()) { healthView = HealthHub.VIEW_OVERVIEW }
    BackHandler(open != null) { open = null }
    val settledCancels = remember(read?.told) { read?.let { FolderTold.of(it).cancels }.orEmpty() }
    val owed = remember(read?.told) { read?.let { FolderTold.of(it).owed } }
    val state = worked?.state ?: remember(mails, entries, settledCancels, owed) { FolderState(mails, entries, cancels = settledCancels, owed = owed) }
    /** The rows under the lock in a folder that is not: private papers, and in Your bills those of a medical bill. Each with the name that it shows. */
    val medicalMails = if (isBills) worked?.medical.orEmpty() else said(state, files).let { said -> remember(state, isHealth, said) { if (isHealth) emptyMap() else PaperLock.rows(state, emptyMap(), said) } }
    /** Those whose rows show no picture and no words now. */
    val lockedMails = if (AppLockUi.hides(medicalMails.isNotEmpty())) medicalMails else emptyMap()
    /** Opens a mail or a paper of this folder with the sentence to show in it. A private one asks for the lock first. */
    fun see(mail: Long, quote: String = "") {
        val under = mail in medicalMails
        AppLockUi.unlocked(ctx, under, PrivateWords.UNLOCK) { medical = mail.takeIf { under }; open = mail to quote }
    }
    val allRead = entriesRead != null && filesRead != null && read.let { it != null && it.createdAt >= 0 }
    /** Until all of them are read nobody knows what is under the lock, so nothing that was open before the app was ended is drawn. */
    val known = allRead && mailsRead != null && (worked == null || worked.turn == PrivatePapers.turn)
    /** True for a fact with a sentence out of a row under the lock. */
    fun under(e: FolderEntry) = !known || state.mail(e)?.id in medicalMails
    LaunchedEffect(mails.size, allRead) { if (allRead) FolderDesk.openPaper.value?.takeIf { p -> mails.any { it.id == p } }?.let { FolderDesk.openPaper.value = null; see(it) } }
    // The terms of an agreement are shown on a trip only.
    val termsResult = remember(mails, entries, settledCancels, isBills) { if (isBills) AgreementTerms.of(emptyList(), emptyList()) else AgreementTerms.of(entries, mails, told = settledCancels) }
    // Your health, for the visit of a medical bill in Your bills.
    val healthLink by produceState<HealthLink?>(null, read?.kind, entries) {
        value = if (read?.kind != Folder.BILLS) null else dao.keptOnce().firstOrNull { it.kind == Folder.HEALTH }?.let { h ->
            HealthLink(h.id, FolderPapers.counted(dao.mailsOnce(h.id), dao.entriesOnce(h.id)).filter { !it.gone && it.kind == "appointment" }.map { it.id to it.value })
        }
    }
    val scroll = rememberScrollState(); val snack = remember { SnackbarHostState() }
    val privacy = rememberPrivacy { snack.offerUndo(ctx, it) }
    fun mark(g: FolderPapers.Group, close: () -> Unit): MsgAction? =
        if (g.file?.mime == FolderFile.PASS || g.file == null && g.words == null) null
        else privacy.action(g.rows.any { it.id in medicalMails }, close) { g.rows.mapNotNull { PrivatePapers.key(ctx, it, files) }.distinctBy { it.hash } }
    LaunchedEffect(picking) { if (picking && mailsY >= 0f) scroll.scrollTo(mailsY.toInt()) }
    val spot = rememberSpot(id, at, scroll, mailsRead != null && entriesRead != null && filesRead != null, entriesRead); val remind = folderReminders(read, state)
    val f = read
    if (f?.createdAt == -1L) return
    if (vm.since == null && f != null) vm.since = f.seenAt
    val newest = mails.maxOfOrNull { it.news } ?: 0
    val viewed = rememberSaveable { mutableStateOf<Long?>(null) }
    // A mail or a paper that is open would lie over the ticket of a notice.
    LaunchedEffect(id) { FolderDesk.openTicket.collect { if (it?.first == id) { open = null; viewed.value = null } } }
    fun medical(file: FolderFile) = mails.filter { it.file == file.id }.let { l -> if (l.isEmpty()) file.mailId in medicalMails else l.any { it.id in medicalMails } }
    fun view(file: FolderFile) = AppLockUi.unlocked(ctx, medical(file), PrivateWords.UNLOCK) { viewed.value = file.id }
    val healthLocked = locks && lockShut && read?.state != Folder.REMOVED
    // The box at the foot, where Ask about this was. Hidden with no server to answer, and on a folder of Your shopping.
    val isPeople = f?.isPeople == true; val dayNow = app.caboose.agent.TripBuild.today()
    val book = remember(isPeople, entriesRead, dayNow) { if (isPeople && entriesRead != null) People.Book(entriesRead, dayNow) else null }
    val people = if (f != null && book != null) PeopleView(f, book, peopleNav, ctx, scope, snack) else null
    // A row of Your turn opens the page of the person that it is about.
    var toPerson by rememberSaveable(id, at) { mutableStateOf(personAt(at) != null) }
    LaunchedEffect(toPerson, book) { if (toPerson && book != null) { toPerson = false; book.of(personAt(at) ?: 0L)?.let { peopleNav.home(); peopleNav.go("person:${it.id}"); if (at.startsWith("private:")) peopleNav.go("private:${it.id}") } } }
    // Each page of it starts at its top.
    LaunchedEffect(peopleNav.path) { if (isPeople) scroll.scrollTo(0) }
    val asks = exchange != null && appVm != null && read?.state.let { it != null && it != Folder.REMOVED } && !healthLocked && shopRole == null && settings.servers.isNotEmpty()
    // Everything over this page goes through the one gate of the lock. A private paper closes for good, those of a health folder wait for the unlock.
    val covered = isHealth || open?.first?.let { it == medical || it in medicalMails } == true
    val shutPaper = { if (!isHealth) { if (covered) open = null; viewed.value = null } }
    if (known && !healthLocked) files.firstOrNull { it.id == viewed.value }?.let { AppLockUi.UnderLock(covered || medical(it), shutPaper) { FolderFileView(it) { viewed.value = null } } }
    val threads = worked?.threads ?: remember(state) { Conversations.of(state.inside + state.waiting.filter { !it.isPaper }) }
    if (known && !healthLocked) mails.firstOrNull { it.id == open?.first }?.let { row ->
        val m = if (row.isPaper) FolderPapers.speaker(row, mails) else row
        val t = threads.firstOrNull { c -> c.mails.any { it.id == m.id } }
        AppLockUi.UnderLock(covered, shutPaper) { if (t != null && !m.isPaper) ConversationPage(t, m.id, open?.second.orEmpty(), state.papers, files, { x -> entries.filter { it.sourceId == x.id } }, { view(it) }) { open = null }
        else MailPage(m, open?.second.orEmpty(), entries.filter { it.sourceId == m.id }, files.filter { if (m.isPaper) it.id == m.file else it.mailId == m.id && mails.any { p -> p.file == it.id && p.place == FolderMail.IN } }, { view(it) }, { FolderDesk.replacing.value = m.id; FolderDesk.shoot.value = id; open = null }) { open = null } }
        return
    }
    LaunchedEffect(newest) { if (newest > 0) dao.setSeen(id, newest) }
    val today = remember(f?.id) { app.caboose.agent.TripBuild.today() }
    val bills = rememberBillsView(f, worked)
    /** Does a decision that takes something away, with a way back. Without one nothing was kept, and nothing is said. */
    fun away(said: String, word: suspend (FolderWork) -> (suspend (FolderWork) -> Unit)?) = FolderDesk.word(ctx, id) { w ->
        val back = word(w)
        if (back != null) scope.launch { if (snack.offerUndo(ctx, said)) FolderDesk.word(ctx, id) { back(it) } }
    }
    var rereading by remember { mutableStateOf<Long?>(null) }
    fun reread(p: FolderMail) { if (rereading == null) scope.launch { rereading = p.id; try { FolderFiles.again(ctx, p)?.let { snack.showSnackbar(it) } } finally { rereading = null } } }
    fun notThis(m: FolderMail) = away("Taken out of this folder") { w -> val old = w.decide(id, m.id, false); { it.undo(id, mails = old) } }
    fun notThese(l: List<FolderMail>) = away("Taken out of this folder") { w -> val old = w.decide(id, l.map { it.id }.toSet(), false); { it.undo(id, mails = old) } }
    /** Reads a mail again that gave no bill: its entries go, and the next reading of the folder asks the server once more. */
    fun againMail(m: FolderMail) { scope.launch { withContext(Dispatchers.IO) { FolderDesk.work(ctx).readAgain(id, m.id) }; FolderDesk.look(ctx, id) } }
    fun startMove(mails: List<FolderMail> = emptyList(), entries: List<FolderEntry> = emptyList(), title: String = "") { moving = moveTargetFor(mails, entries, title) }
    fun togglePick(ids: List<Long>) { picked = if (ids.isNotEmpty() && ids.all { it in picked }) picked - ids.toSet() else picked + ids.toSet() }
    fun beginPick(initial: List<FolderMail> = emptyList()) { picking = true; picked = initial.map { it.id }.toSet() }
    fun pickedMails() = mails.filter { it.id in picked }
    fun finishMove(to: Folder?, newName: String? = null) {
        val t = moving ?: return; moving = null; picking = false; picked = emptySet()
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                val w = FolderDesk.work(ctx)
                if (to != null) w.move(id, t.mails, t.entries, to.id) else w.moveNew(id, t.mails, t.entries, newName.orEmpty())
            }
            if (r == null) { snack.showSnackbar("It could not be moved."); return@launch }
            val health = withContext(Dispatchers.IO) { FolderDesk.dao(ctx).one(r.to)?.kind == Folder.HEALTH }
            movedSaid = t.movedLine(r.toName, health)
            moved = r
            scroll.scrollTo(0)
        }
    }
    fun undoMoved(r: FolderMoveReceipt) { moved = null; scope.launch { withContext(Dispatchers.IO) { FolderDesk.work(ctx).undoMove(r) } } }
    fun performJoin(other: Folder, name: String) {
        joining = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { FolderDesk.work(ctx).join(id, other.id, name) }
            if (r == null) { snack.showSnackbar("These folders could not be put together."); return@launch }
            scroll.scrollTo(0)
            if (snack.offerUndo(ctx, "Put together as ${r.toName}")) withContext(Dispatchers.IO) { FolderDesk.work(ctx).undoMove(r) }
        }
    }
    LaunchedEffect(moved) { if (moved != null) { kotlinx.coroutines.delay(15_000); moved = null } }
    val copies by remember(id) { dao.filed(id) }.collectAsStateWithLifecycle(emptyList())
    /** Deletes the folder, where it can be undone. With [there] its copies in the drive go as well, once the page is left. */
    fun delete(there: Boolean) { vm.was = read?.state ?: Folder.KEPT; scope.launch { if (there) dao.setGone(copies.map { it.id }, true); dao.setState(id, Folder.REMOVED) } }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var where by rememberSaveable { mutableStateOf(false) }
    val launchStatement = rememberStatementLauncher(ctx, id, f?.id, scope, snack)
    LaunchedEffect(id, f?.id) {
        if (FolderDesk.openWhere.value == id) { FolderDesk.openWhere.value = null; where = true }
    }
    LaunchedEffect(read?.kind, f?.id, f?.boxes) { if (read?.kind == Folder.BILLS && f != null) FolderDesk.syncBillsReadStatus(ctx, f.id) }
    LaunchedEffect(isHealth, healthLocked, f?.id) { if (isHealth && !healthLocked && f?.state == Folder.KEPT) HealthPageRunner.dueOnOpen(ctx, id) }
    var sharing by rememberSaveable { mutableStateOf(false) }
    AppLockUi.UnderLock(isHealth) {
    if (deleting && f != null) DeleteFolder(f.shown, copies, { deleting = false }) { deleting = false; delete(it) }
    if (where && f != null && bills?.mail != null) BillsWhere(f, bills, state, today, onNone = { billsNav.go("nobill") }, onMissing = { addingAt = AddChoice.Menu to null }) { where = false }
    else if (where && f != null) FolderWhereToLook(f, shopping = shopRole == app.caboose.shop.ShopPage.SHOPPING) { where = false }
    }
    // The PDF can hold the private papers, and the mails of the medical bills. The gate counts as a screen under the lock, so it stands only while the sheet does.
    if (sharing && known && f != null) AppLockUi.UnderLock(isHealth || medicalMails.isNotEmpty(), { if (!isHealth) sharing = false }) { FolderShare(f, state, files) { sharing = false } }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var framing by rememberSaveable { mutableStateOf(false) }
    var termSource by remember { mutableStateOf<TermsView.Row?>(null) }
    var termAll by remember { mutableStateOf<AgreementTerms.Agreement?>(null) }
    var termCompare by remember { mutableStateOf<AgreementTerms.TermConflict?>(null) }
    // Both sheets show the sentence that a fact was read from, so one out of a private paper asks as the paper does.
    fun source(row: TermsView.Row) = AppLockUi.unlocked(ctx, under(row.line.entry), PrivateWords.UNLOCK) { termSource = row }
    fun compare(c: AgreementTerms.TermConflict) = AppLockUi.unlocked(ctx, under(c.first.entry) || under(c.second.entry), PrivateWords.UNLOCK) { termCompare = c }
    var medSheet by rememberSaveable { mutableStateOf<Long?>(null) }
    var medAdd by rememberSaveable { mutableStateOf(false) }
    var reviewEditing by remember { mutableStateOf<FolderEntry?>(null) }
    var reviewExcerpt by remember { mutableStateOf<FolderEntry?>(null) }
    fun addMedicine() { if (readsMedicinePictures(ctx)) medAdd = true else medSheet = 0L }
    var linking by remember { mutableStateOf<FolderEntry?>(null) }
    var ordering by remember { mutableStateOf<FolderEntry?>(null) }
    var practiceSheet by rememberSaveable { mutableStateOf(false) }
    var diagnosisSheet by remember { mutableStateOf<List<FolderEntry>?>(null) }
    var addingPerson by rememberSaveable { mutableStateOf(false) }
    var rolePerson by remember { mutableStateOf<FolderEntry?>(null) }
    var addingDoctor by rememberSaveable { mutableStateOf(false) }
    var doctorEntry by remember { mutableStateOf<FolderEntry?>(null) }
    var insteadOf by remember { mutableStateOf<Pair<FolderEntry, FolderEntry>?>(null) }
    val notForMe by remember(ctx) { app.caboose.notforme.NotSuggestedStore.places(ctx) }.collectAsStateWithLifecycle(emptyList())
    var findDoctorSheet by rememberSaveable { mutableStateOf(false) }
    var bookingEntry by remember { mutableStateOf<FolderEntry?>(null) }
    var bookingStep by rememberSaveable { mutableStateOf("ways") }
    var bookingTime by rememberSaveable { mutableStateOf("") }
    var bookingAddReason by rememberSaveable { mutableStateOf(false) }
    var bookingDraft by rememberSaveable { mutableStateOf(false) }
    var bookingPreviewMail by rememberSaveable { mutableStateOf(false) }
    var findInitialKind by rememberSaveable { mutableStateOf("") }
    val doctorStates by DoctorDesk.states.collectAsStateWithLifecycle()
    val findStatus = doctorStates[id]
    var atDone by rememberSaveable(id) { mutableStateOf("") }
    var paperAtDone by rememberSaveable(id, at) { mutableStateOf(false) }
    LaunchedEffect(mailsRead, at) {
        val mr = mailsRead ?: return@LaunchedEffect
        if (paperAtDone || !at.startsWith("paper:")) return@LaunchedEffect
        val target = at.removePrefix("paper:").toLongOrNull() ?: return@LaunchedEffect
        paperAtDone = true
        if (mr.any { it.id == target }) see(target)
    }
    LaunchedEffect(entriesRead, at) {
        val er = entriesRead ?: return@LaunchedEffect
        if (at.isBlank() || atDone == at) return@LaunchedEffect
        when {
            at == "review" -> { healthView = HealthHub.VIEW_REVIEW; atDone = at }
            at == "medicines" -> { healthView = HealthHub.VIEW_MEDICINES; atDone = at }
            at == "conditions" || at == "diagnoses" -> { healthView = HealthHub.VIEW_CONDITIONS; atDone = at }
            at == "care" -> { healthView = HealthHub.VIEW_CARE_TEAM; atDone = at }
            at == "documents" || at == "papers" -> { healthView = HealthHub.VIEW_DOCUMENTS; atDone = at }
            at.startsWith(HealthHub.VIEW_EPISODE_PREFIX) -> { healthView = at; atDone = at }
            at.startsWith("order:") -> {
                val target = at.removePrefix("order:").toLongOrNull()
                if (isHealth) healthView = HealthHub.VIEW_MEDICINES
                er.firstOrNull { it.id == target }?.let { ordering = it; atDone = at }
            }
            at.startsWith("medicine:") -> {
                if (isHealth) healthView = HealthHub.VIEW_MEDICINES
                er.firstOrNull { "medicine:${it.id}" == at }?.let { medSheet = it.id; atDone = at }
            }
            at == "add-person" -> { addingPerson = true; atDone = at }
            at == "add-doctor" -> { addingDoctor = true; atDone = at }
            at == "find" -> { findInitialKind = ""; findDoctorSheet = true; atDone = at }
            at.startsWith("find:") -> { findInitialKind = at.removePrefix("find:"); findDoctorSheet = true; atDone = at }
            at.startsWith("book") -> {
                val prefix = listOf("bookwhentime:", "bookwhen:", "bookmail:", "bookreason:").firstOrNull { at.startsWith(it) } ?: "book:"
                val target = at.removePrefix(prefix).toLongOrNull()
                er.firstOrNull { it.id == target }?.let {
                    bookingEntry = it
                    bookingStep = if (prefix == "bookwhen:" || prefix == "bookwhentime:") "when" else "ways"
                    bookingTime = if (prefix == "bookwhentime:") "10:30" else ""
                    bookingAddReason = prefix == "bookreason:"
                    bookingDraft = prefix == "bookmail:"
                    bookingPreviewMail = prefix == "bookmail:"
                    atDone = at
                }
            }
            at.startsWith("role:") -> {
                val target = at.removePrefix("role:").toLongOrNull()
                er.firstOrNull { it.id == target }?.let { rolePerson = it; atDone = at }
            }
        }
    }
    val region = HealthOrders.region()
    val canSearchPractice = remember(settings) { app.caboose.agent.Caps.of(app.caboose.agent.Catalog.models, settings).tools && app.caboose.agent.ToolLevels.level(settings, "web_search") != "off" }
    // Which lines of what to bring mean the same, for the next booking card, the terms and the tickets.
    val bringSame = remember(f?.id) { mutableStateOf(emptyMap<String, Boolean?>()) }
    val boarding = rememberBoardingSlot(
        ctx = ctx,
        folder = f,
        state = state,
        files = files,
        terms = termsResult,
        loaded = mailsRead != null && entriesRead != null,
        healthLocked = healthLocked,
        same = bringSame.value,
        onOpenPaper = { paperId -> see(paperId) },
    )
    val pack = rememberPack(id, f?.kind == Folder.TRIP && (f.state == Folder.KEPT || f.state == Folder.CLOSED), packing); val packAt = pack.view?.at
    val adds = FolderAddRows(
        remember(packAt, f?.kind, f?.state, shopRole, healthLocked, hasMail, people?.person == null) { if (f == null) emptyList() else FolderAdd.rows(f.kind, if (people?.person != null) People.PERSON else shopRole, f.state, healthLocked, hasMail, pack = packAt == Packing.At.NOWHERE) },
        listOfNotNull(
            FolderAdd.MAIL to { pickMails = true },
            FolderAdd.STATEMENT to launchStatement,
            FolderAdd.FILES to ::startBring,
            FolderAdd.MEDICINE to ::addMedicine,
            FolderAdd.DOCTOR to { addingDoctor = true },
            FolderAdd.PERSON to { addingPerson = true },
            FolderAdd.RECEIPT to { app.caboose.shop.ShopDesk.addReceipt.value = id },
            FolderAdd.WATCH to { app.caboose.shop.ShopDesk.addWatch.value = true },
            FolderAdd.PACK to { scope.launch { FolderDesk.pack(ctx, id) { it.copy(on = PackData.YES) }; packing = true }; Unit },
            FolderAdd.IDEA to { app.caboose.shop.GiftDesk.addIdea.value = id },
        ).toMap() + people?.ways().orEmpty(),
        remember(ctx, isPeople) { if (isPeople) mapOf(FolderAdd.PERSON to "A name is enough", FolderAdd.NOTE to "For next time, a promise, or what they like") else if (app.caboose.folders.HealthBring.hasDriveProvider(ctx)) emptyMap() else mapOf(FolderAdd.FILES to "${FolderAdd.FILES.note}. ${HealthWords.INSTALL_DRIVE}") },
    )
    // Under Show all or the sheet of a question the page is out of reach of a screen reader, as it is of a finger.
    val underneath = pickMails || workAll || packing || asking != null && asks
    Box(Modifier.fillMaxSize().background(C.bg)) { Column(Modifier.fillMaxSize().then(if (underneath) Modifier.clearAndSetSemantics { } else Modifier)) {
        val gone = f == null || f.state == Folder.REMOVED; val closed = f?.state == Folder.CLOSED
        fun reopen() { scope.launch { FolderDesk.reopen(ctx, id) } }
        val shopActs = FolderShopActs(ctx, id, scope, snack)
        val healthSubTitle = if (isHealth && !gone && !healthLocked && healthView != HealthHub.VIEW_OVERVIEW) when {
            healthView == HealthHub.VIEW_REVIEW -> HealthWords.CHECK_THESE
            healthView == HealthHub.VIEW_MEDICINES -> HealthWords.MEDICINES
            healthView == HealthHub.VIEW_CONDITIONS -> HealthWords.CONDITIONS_AND_FINDINGS
            healthView == HealthHub.VIEW_CARE_TEAM -> HealthWords.CARE_TEAM
            healthView == HealthHub.VIEW_DOCUMENTS -> HealthWords.DOCUMENTS
            healthView.startsWith(HealthHub.VIEW_EPISODE_PREFIX) -> HealthWords.DEST_EPISODE
            else -> ""
        } else ""
        val barTitle = when {
            people != null && !gone -> people.title
            healthSubTitle.isNotEmpty() -> healthSubTitle
            else -> folderTitle(shopPage, f, entries, mails)
        }
        val barBackLabel = when {
            healthSubTitle.isNotEmpty() -> "Back to ${f?.shown ?: HealthWords.TITLE}"
            peopleNav.path.isEmpty() || '/' in peopleNav.path -> "Back"
            else -> "Back to ${f?.shown}"
        }
        ScreenBar(barTitle, calm = true, fit = true, leading = { IconBtn(Ic.Back, barBackLabel) {
            if (healthSubTitle.isNotEmpty()) healthView = HealthHub.VIEW_OVERVIEW
            else if (peopleNav.path.isEmpty()) onBack()
            else peopleNav.back()
        } }) {
            if (adds.groups.isNotEmpty() && !picking && (people == null || people.adds)) BarAdd { if (people != null && people.book.people.isEmpty() && people.person == null) peopleNav.sheet = "new:0" else addingAt = AddChoice.Menu to null }
            if (!gone && spend) shopPage?.let { SpendMenu(f, it, mails, shopActs) }
            else if (!gone && people != null && peopleNav.path.isNotEmpty()) people.menu()?.takeIf { peopleNav.at.startsWith("person:") }?.let { l -> SheetMoreMenu(l, C.text, "More for ${people.title}", people.title) }
            else if (!gone) SheetMoreMenu(listOfNotNull(
                if (shopRole == app.caboose.shop.ShopPage.ORDER && shopTrackId > 0L) MsgAction("Open its folder", note = "The folder of its own in Library") { Links.wanted.value = Place.Folder(shopTrackId) }
                else if (shopRole == app.caboose.shop.ShopPage.ORDER && hasMailbox) MsgAction("Keep track of this", note = "A folder of its own in Library") {
                    scope.launch {
                        runCatching { app.caboose.shop.ShopTrack.keep(ctx, id) }
                            .onSuccess { snack.showSnackbar("Kept as its own folder") }
                            .onFailure { snack.showSnackbar(it.message.orEmpty().ifBlank { "The folder could not be made." }) }
                    }
                } else null,
                if (shopRole == app.caboose.shop.ShopPage.ORDER && !closed && (app.caboose.shop.OrderParcel.given(entries) != null || (shopPage?.receivedAt ?: 0L) == 0L && app.caboose.shop.OrderParcel.numbers(entries).isNotEmpty())) MsgAction("Change tracking", note = if (app.caboose.shop.OrderParcel.given(entries) != null) "The parcel number you added" else "The parcel number from the mail") {
                    app.caboose.shop.OrderParcelUi.open.value = id
                } else null,
                if (shopRole == app.caboose.shop.ShopPage.ORDER && (shopPage?.receivedAt ?: 0L) == 0L && (shopPage?.missingAt ?: 0L) == 0L && entries.none { it.kind == "stage" && it.value == "received" }) MsgAction("It did not come", note = "Caboose asks you to write to the shop") {
                    val now = System.currentTimeMillis()
                    val line = "You said it did not come, ${app.caboose.shop.ShopText.day(java.time.LocalDate.now())}"
                    scope.launch {
                        runCatching { app.caboose.shop.ShopDesk.dao(ctx).setMissingAt(id, now) }
                        FolderDesk.word(ctx, id) { w ->
                            w.add(id, listOf(FolderEntry(folderId = id, kind = "event", label = "not_come", words = line, quote = "You said it did not come", source = FolderEntry.SAID, sourceId = -now, at = now, fix = FolderEntry.MINE, fixedAt = now)))
                        }
                        snack.showSnackbar("It did not come")
                    }
                } else null,
                shopActs.foodRow(shopRole), shopActs.notMineRow(shopRole),
                if (isHealth && !lockGate && f.state != Folder.CLOSED) MsgAction(HealthWords.LOOK_IN_MAIL_MENU, note = "Search your mailboxes for health mails") {
                    if (f.boxIds().isNotEmpty()) { FolderDesk.look(ctx, id, now = true); scope.launch { scroll.scrollTo(0) } }
                    else if (hasMail) { where = true }
                    else { Links.wanted.value = Place.Mail() }
                } else null,
                if (hasMail && f.state != Folder.CLOSED && !isPeople) MsgAction("Where to look", note = "Turn mailboxes on or off for this folder") { where = true }
                // Without a mailbox there is no Where to look, and a paper that the person called no bill still has its way back.
                else if (f.kind == Folder.BILLS && f.state != Folder.CLOSED && BillsPage.noBill(state).isNotEmpty()) MsgAction("Read, but no bill", note = "Take one back if it is a bill") { billsNav.go("nobill") } else null,
                if (shopRole == null && !f.apart && tidyAvailable(ctx)) MsgAction("Tidy up this folder", note = "Caboose reads it again and shows what to change") { tidy.begin() } else null,
                if (shopRole == null && !f.apart) MsgAction("Move some to another folder", note = "Pick some to move or split") { beginPick() } else null,
                if (shopRole == null && !f.apart) MsgAction("Put together with another folder", note = "Combine both into one folder") { joinPick = true } else null,
                MsgAction("Rename", note = "Give it a name of your own", spoken = "Rename folder ${f.shown}") { renaming = true }.takeUnless { isHealth && lockGate },
                if (f.kind == Folder.TRIP) MsgAction("Not a trip", note = "It shows as an ordinary folder, and stays one") { scope.launch {
                    val old = FolderDesk.work(ctx).setTrip(id, false) ?: return@launch
                    if (snack.offerUndo(ctx, "Not a trip.")) { dao.setKind(id, old.first); FolderDesk.setTrip(ctx, id, TripData.of(old.second)) }
                } }
                else if (f.kind.isEmpty() && shopRole == null && !closed) MsgAction("This is a trip", note = "Days, stops and bookings in one place") { scope.launch {
                    val old = FolderDesk.work(ctx).setTrip(id, true) ?: return@launch
                    if (snack.offerUndo(ctx, "A trip now.")) { dao.setKind(id, old.first); FolderDesk.setTrip(ctx, id, TripData.of(old.second)) }
                } }
                else null,
                MsgAction("Share as PDF", note = "One document. You see it first") { AppLockUi.unlocked(ctx, medicalMails.isNotEmpty(), PrivateWords.UNLOCK) { sharing = true } }.takeUnless { isHealth && lockGate || isPeople },
                if (closed) MsgAction(if (shopRole == app.caboose.shop.ShopPage.SHOPPING) "Open Your shopping" else "Open again", note = if (isPeople) "" else "New mail comes in again") { reopen() }
                else MsgAction(if (shopRole == app.caboose.shop.ShopPage.SHOPPING) "Close Your shopping" else "Close folder", note = if (shopRole == app.caboose.shop.ShopPage.SHOPPING) "It stops reading mails for orders and checking watches" else if (isPeople) PEOPLE_CLOSE else "It stays here to read. No new mail comes in") { scope.launch { FolderDesk.close(ctx, id) } },
                MsgAction(if (shopRole == app.caboose.shop.ShopPage.SHOPPING) "Delete" else "Delete folder", note = if (isPeople) PEOPLE_DELETE else "Your mailbox and chats stay as they are", danger = true) { if (copies.any { !it.gone && it.source != Filed.DIR }) deleting = true else delete(false) }), C.text, "More for this folder", "Folder options")
        }
        // The page scrolls under the gesture bar, and its end stops above it.
        val onReviewBar = isHealth && !gone && !healthLocked && healthView == HealthHub.VIEW_REVIEW
        val reviewGroupsNow = remember(isHealth, state.mails, state.health) {
            if (isHealth) HealthHub.reviewGroups(state.mails, state.health, ZoneId.systemDefault()) else emptyList()
        }
        val waitingIdsNow = remember(reviewGroupsNow) { reviewGroupsNow.flatMap { g -> g.entries.map { it.id } }.toSet() }
        val activeSelectedIds = remember(reviewSelected, waitingIdsNow) { reviewSelected.filter { it in waitingIdsNow }.toSet() }
        val boxed = asks && appVm != null && !picking && !onReviewBar
        val solid = solidFoot(); var foot by remember { mutableIntStateOf(0) }; val high = if (boxed) with(LocalDensity.current) { foot.toDp() } else 0.dp; val under = if (solid) 0.dp else high
        Box(Modifier.weight(1f).fillMaxWidth()) {
        ClearOf(under) { UnderMessage(Modifier.fillMaxSize().padding(bottom = high - under), if (boxed) Modifier.padding(bottom = under) else if (picking) Modifier else Modifier.imePadding().navigationBarsPadding(), message = {
            if (moved != null && !picking && !healthLocked) Swiped({ moved = null }) { MovedBar(movedSaid, onUndo = { moved?.let(::undoMoved) }, onOpen = { moved?.let { r -> moved = null; Links.wanted.value = Place.Folder(r.to) } }) }
            PassingMessage(snack, Modifier.fillMaxWidth())
        }) { room ->
        Column(Modifier.fillMaxSize().then(spot.top).then(if (asks) Modifier else Modifier.navigationBarsPadding()).verticalScroll(scroll).padding(16.dp).padding(bottom = room + under), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (f == null) { Text("This folder is no longer here.", style = T.body, color = C.text); return@Column }
            if (healthLocked) {
                LockedFolder(
                    title = HealthWords.lockedTitle(if (isHealth) f.shown else PrivateNotes.NAME),
                    body = if (isHealth) HealthWords.LOCKED_BODY else HealthWords.privateBody(people?.person?.name ?: "them"),
                    onUnlock = { lockAsk++ },
                    hasScreenLock = AppLock.hasScreenLock(ctx),
                    onSettings = { runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) } },
                )
                return@Column
            }
            if (gone) {
                Text(if (isPeople) "This folder is deleted, with everybody in it. Your chats stay." else "This folder is deleted, with all copies in it. The mails in your mailbox and your chats stay.", style = T.body, color = C.text, modifier = Told)
                Text("You can undo it until you leave this page.", style = T.small, color = C.text2)
                PrimaryButton("Undo") { scope.launch { dao.setGone(copies.map { it.id }, false); dao.setState(id, vm.was) } }
                return@Column
            }
            // Your bills says on its own page how far the look is and when the mail was checked. A mailbox that fails stays on top.
            val calm = bills != null && FolderReadStatus.flow.collectAsStateWithLifecycle().value[id]?.state.let { it == null || it == ReadState.ALL_WELL || it == ReadState.READING || it == ReadState.NONE_ON && bills.cases.isEmpty() }
            if (!calm && !isPeople) FolderReadLine(id, onWhere = { where = true })
            RelookNote(id, mails, closed)
            val now = busy[id]?.takeIf { !closed }
            if (closed) Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (isPeople) "This folder is closed. Nothing can be added." else "This folder is closed. No new mail comes in.", style = T.body, color = C.text, modifier = Told)
                OutlineButton("Open again") { reopen() }
            } }
            if (now?.running == true && !(bills != null && (now.looking || bills.first))) TaskLine(if (now.looking) "Looking for new mails" else if (now.papers.isNotEmpty()) now.papers else if (now.of == 0) "Writing down where it stands" else "Read ${now.done} of ${FolderWords.mails(now.of)}", told = now.of == 0)
            else if (now != null && FolderReadStatus.one(id) == null && ReadLine.showFault(mailLoaded = mailRead != null, hasMail = hasMail, busyMail = now.mail, busyFault = now.fault)) Panel(border = C.amber, fill = C.amberBg) { Column(Modifier.padding(14.dp)) {
                Text(if (now.mail) now.fault + " New mails may be missing here." else now.fault, style = T.body, color = C.text, modifier = Told)
                TextAction("Try again", C.text) { FolderDesk.look(ctx, id, now = true) }
            } }
            val trip = state.journey(f)
            // Until all of a folder is read nobody knows which of its papers are under the lock.
            val known = f.kind != Folder.BILLS && !PrivatePapers.any(ctx) || mailsRead != null && entriesRead != null && filesRead != null
            val inside = worked?.inside ?: remember(state, known) { if (known) Conversations.of(state.inside) else emptyList() }
            val groups = worked?.papers ?: remember(state, files, known) { if (known) FolderPapers.groups(state.papers, files) else emptyList() }
            FolderShopTop(shopPage, id, f, state.mails, entries, files, closed, shopActs, snack, onOpenMail = { see(it) }, onOpenFile = { view(it) })
            val workPart: @Composable () -> Unit = { WorkPart(work, onOpen = { ask(it.id) }, onRetry = { ask(it.id, retry = true) }) { workAll = true } }
            // Until its entries are read nobody knows whether anybody is in it.
            if (isPeople && people == null) return@Column
            if (shopRole == null && !isHealth && RecipePage(f, bills, billsNav, state, files, today, closed, snack, scope, onAdd = { addingAt = AddChoice.Menu to null }, onWhere = { where = true },
                    covered = medicalMails.keys, onOpenPaper = { p -> see(p) }, onPay = onPay,
                    papers = { PapersPart(id, groups, 0, PaperActs(!closed, { view(it) }, { see(it.id) }, ::notThis, null, ::reread, rereading, medical = medicalMails.keys, locked = lockedMails, privacy = ::mark),
                        billLine = if (f.kind == Folder.BILLS) ({ m -> BillMail.mailLine(m, entries, today, mails) }) else null,
                        billAgain = if (f.kind == Folder.BILLS) ({ m -> againMail(m) }) else null) { snack.showSnackbar(it) } },
                    mails = { ThreadsPart(inside, !closed, { t -> see(t.latest.id) }, since = vm.since ?: 0, papers = mails, locked = lockedMails, shortDates = f.kind == Folder.BILLS, mailLine = if (f.kind == Folder.BILLS) ({ m -> BillMail.mailLine(m, entries, today, mails) }) else null, onAgain = if (f.kind == Folder.BILLS) ({ m: FolderMail -> againMail(m) }) else null) { t -> notThese(t.mails.filter { it.place == FolderMail.IN }) } },
                    work = workPart,
                    health = healthLink, onOpenFolder = onOpenFolder, onAgain = ::againMail, onNotThis = ::notThis, locked = lockedMails,
                    startCase = FolderSpot.billOf(at) ?: at.removePrefix("bill:").removePrefix("cancel:").toLongOrNull()?.takeIf { at.startsWith("bill:") || at.startsWith("cancel:") },
                    startCancel = at.startsWith("cancel:"), people = people)) return@Column
            val readsMail = FolderBill.readsMail(f, mails)
            val summary = if (entries.isNotEmpty()) FolderBill.page(f, state, today) ?: state.summary(f.said, hasMail = mailRead?.first != false) else null
            val empty = shopRole == null && !isHealth && f.kind.isBlank() && trip == null && !closed && now?.running != true && mailsRead != null && entriesRead != null && mails.isEmpty() && entries.isEmpty()
            if (empty) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Nothing in here yet", style = headText(), color = C.text)
                Text("Put in what you have about it. Caboose reads it and tells you what to do next.", style = T.body, color = C.text)
                Panel {
                    if (hasMail) { GoRow("Add a mail", "From your mailbox", "pick mails") { pickMails = true }; Rule() }
                    GoRow(if (hasMail) "Add something else" else "Add something", "A paper, a photo, an event or a note", "choose what") { addingAt = AddChoice.Menu to null }
                }
            } else if (trip == null && shopRole == null && !isHealth) Summary(summary, state.numbers, inside, groups.size, now?.running == true, hasMail && readsMail, if (closed) null else { e -> fixing = e.id },
                sure = if (closed) null else { e -> FolderDesk.word(ctx, id) { it.confirm(id, e.id) } })
            if (!closed && shopRole == null) ReminderParts(f, mails, entries, remind, spot, ::away) { following = true }
            // What came from a letter has no mail, so a tap shows its sentence where it can be put right.
            val show = { e: FolderEntry -> if (e.source != FolderEntry.LETTER) see(e.sourceId, e.quote) else if (!closed) fixing = e.id }
            val sure = { e: FolderEntry -> FolderDesk.word(ctx, id) { it.confirm(id, e.id) } }
            val does = RowActs(!closed, { state.mail(it)?.isPaper == true }, show, sure, { fixing = it.id }, { e -> startMove(entries = listOf(e)) }, { e -> beginPick(listOfNotNull(state.mail(e))) })
            val openChat: (Long) -> Unit = { msgId ->
                scope.launch {
                    val cid = withContext(Dispatchers.IO) { AppDb.get(ctx).dao().message(msgId)?.conversationId }
                    if (cid != null) Links.wanted.value = Place.Chat(cid)
                }
            }
            val keep = { e: FolderEntry, c: BookingCompare.Choice -> away(if (c.entry == null) "Kept" else "Changed") { w -> if (c.entry == null) w.confirm(id, e.id).let { old -> { it.undoWas(id, old) } } else w.choose(id, e.id, c).let { old -> { it.undo(id, entries = old) } } } }
            val acts = TripActs(!closed, show, { fixing = it.id }, { view(it) }, addOnDay = { d -> addingAt = AddChoice.Day to d }, openChat = openChat,
                plan = if (closed) null else ({ said, marks -> away(said) { w -> val old = w.plan(id, marks); { it.undo(id, entries = old) } } }),
                change = if (closed) null else ({ said, e -> away(said) { w -> val old = w.correct(id, e); { it.undo(id, entries = old) } } }),
                takeOut = if (closed) null else ({ e -> away("Taken out") { w -> val old = w.takeOut(id, e.id); { it.undo(id, entries = old) } } }),
                day = if (closed) null else DayActs(if (asks && appVm!!.caps.collectAsStateWithLifecycle().value.tools) ({ d, w -> ask(null); exchange?.send(FolderTool.planWords(d, w), emptyList(), "Text", FolderTool.planRef(d)); ComposerFocus.wanted.value = false }) else null,
                    { d -> away("The plan of ${FolderTrip.on(d).substringBefore(' ')} is off the day") { w -> val old = w.clearPlan(id, "$d"); { it.undo(id, entries = old) } } }, id),
                keep = keep, time = if (closed) null else ({ e, type, at -> away(MissingTime.saved(type, at)) { w -> w.writeTime(id, e, at).ifEmpty { null }?.let { old -> { it.undo(id, entries = old) } } } }), ask = if (asks) ({ q -> FolderDesk.question.value = id to q }) else null, close = { scope.launch { FolderDesk.close(ctx, id) } })
            // One booking alone makes no trip, but it has the same card.
            val booking = trip ?: state.dayTrip.takeIf { shopRole == null }
            val clock = if (booking != null) rememberNow() else null
            val next = rememberTripNext(f, booking, state, termsResult, clock, mailsRead != null && entriesRead != null, today, bringSame)
            val tripData = remember(f.trip) { TripData.of(f.trip) }
            val framed = (trip != null || f.kind == Folder.TRIP || f.trip.isNotBlank()) && !tripData.not
            // Not before the mails and entries are in, or a booking would say "You added this" for a moment.
            val bare = remember(state, f.trip, f.kind, f.shown, today) { if (framed && mailsRead != null && entriesRead != null) state.frame(tripData, f.shown, today) else null }
            // The calendar is read only with the person's switch for this folder, and only inside the days of the frame.
            val calendar by produceState(app.caboose.calendar.TripDays(), tripData.calendar, bare?.first, bare?.last) {
                val a = bare?.first; val b = bare?.last ?: a
                value = if (tripData.calendar && a != null && b != null) app.caboose.calendar.CalendarRead.trip(ctx, a, b, java.time.ZoneId.systemDefault()) else app.caboose.calendar.TripDays()
            }
            val frame = remember(bare, calendar) { if (calendar.events.isEmpty() || !framed) bare else state.frame(tripData, f.shown, today, calendar.events) }
            val booked = remember(trip) { trip?.booked().orEmpty() }
            val plan = remember(frame, booked, tripData.hidden) { frame?.let { TripPlan.of(it, booked, tripData.hidden) } }
            val phase = remember(frame, plan, today) { if (frame != null && plan != null) TripPlan.phase(frame, plan, today) else null }
            val card = remember(frame, tripData, f.checkedAt, mailRead) { if (closed || !framed) null else app.caboose.folders.TripSetup.card(tripData, frame, f.checkedAt > 0 || mailRead?.first == false) }
            if (card != null) TripSetupCard(card, frame, today, onDays = { a, b -> scope.launch { val old = FolderDesk.setTrip(ctx, id, tripData.copy(from = a, to = b)); if (snack.offerUndo(ctx, "The trip's days are set.")) FolderDesk.setTrip(ctx, id, old) } },
                onUnsure = { scope.launch { FolderDesk.setTrip(ctx, id, tripData.copy(unsure = true)) } },
                onKeep = { scope.launch { FolderDesk.setTrip(ctx, id, tripData.copy(returned = true)) } },
                onChange = { scope.launch { FolderDesk.setTrip(ctx, id, tripData.copy(returned = true)) }; framing = true })
            // A stop that a booking brought in gets a receipt once; the towns on the page are noted as seen.
            val receipts = remember(id) { mutableStateListOf<Pair<String, String>>() }
            LaunchedEffect(frame, closed) {
                if (frame == null || closed) return@LaunchedEffect
                frame.added(tripData).forEach { (t, words) -> if (receipts.none { it.first == t.key }) receipts += t.key to words }
                val towns = frame.stops.filter { !it.cancelled }.map { it.place }
                if (towns.any { p -> tripData.seen.none { TripFrame.same(it, p) } }) FolderDesk.setTrip(ctx, id, tripData.copy(seen = (tripData.seen + towns).distinct()))
            }
            // A trip that nothing is booked for yet has its days too, so that they can be planned.
            val byDay = remember(frame, plan, trip == null, f.kind) { if (frame != null && plan != null && plan.sections.isEmpty() && trip == null) TripPlan.bare(frame) else plan }
            val planned = rememberDayStops(entriesRead.orEmpty(), trip, byDay, today)
            MomentPart(f, next, remind, state, files, acts, spot, ::away, boarding.on(next.card), if (closed || today !in planned.days) null else planned to trip?.days?.firstOrNull { it.day == today }?.rows.orEmpty())
            BoardingCardHost(boarding, next.card)
            if (frame != null && phase != null) TripFrameLine(frame, phase, !closed && phase.name != TripPhase.AFTER, receipts, missed = calendar.missed, onUndo = { key -> receipts.removeAll { it.first == key }; scope.launch { FolderDesk.setTrip(ctx, id, TripData.of(f.trip).let { it.copy(dropped = it.dropped + key) }) } }, onChange = { framing = true }) { ask, yes ->
                val next = if (!yes) tripData.copy(hidden = tripData.hidden + ask.key) else if (ask.end) tripData.copy(to = ask.day.toString()) else tripData.copy(from = ask.day.toString())
                scope.launch { val old = FolderDesk.setTrip(ctx, id, next); if (snack.offerUndo(ctx, if (yes) "The trip's days changed." else "Kept your days.")) FolderDesk.setTrip(ctx, id, old) }
            }
            if (framing && frame != null && !closed) TripFrameSheet(frame, tripData, today, onClose = { framing = false }) { next ->
                framing = false
                scope.launch { val old = FolderDesk.setTrip(ctx, id, next); if (snack.offerUndo(ctx, "Your trip is changed.")) FolderDesk.setTrip(ctx, id, old) }
            }
            if (trip != null) TripTermsCards(trip, termsResult, today, next.same, asks, onRow = { row -> row.conflict?.let(::compare) ?: source(row) }, onAll = { a -> termAll = a }, onAsk = { ask(null) },
                onStands = if (closed) null else ({ a -> away("Not cancelled") { w -> val old = w.stands(id, a.key); { it.undoCancels(id, old) } } }), onSource = { see(it) })
            if (!closed && trip != null && termsResult.questions.isNotEmpty()) Part("You decide") { termsResult.questions.forEachIndexed { i, a ->
                if (i > 0) Rule()
                CancelAskRow(a, { see(a.mail.id) }) { t -> away(if (t == null) "None of these" else "Marked as cancelled") { w -> val old = w.cancels(id, a.mail.id, t); { it.undoCancels(id, old) } } }
            } }
            if (!closed && trip != null && state.rentalAsks.isNotEmpty()) Part("You decide") { state.rentalAsks.forEachIndexed { i, a ->
                if (i > 0) Rule()
                RentalAskRow(a, state.mail(a.entry), { show(a.entry) }) { part -> away(if (part == Leg.END) "One rental" else "Two rentals") { w -> val old = w.rental(id, a.entry.id, part); { it.undo(id, entries = old) } } }
            } }
            if (trip != null && clock != null) TripTop(trip, clock, files, acts, showNext = false)
            if (plan != null && phase != null) TripNotBooked(id, f, plan, phase, today, !closed, tripData, termsResult, state, snack)
            if (packAt == Packing.At.ABOVE) PackRow(pack.view!!) { packing = true }
            if (!isHealth) state.stepCards.forEachIndexed { i, e ->
                Column(if (i == 0) spot.mark(FolderSpot.NEXT) else Modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StepCard(e, show)
                    if (!closed && e.who == "person") {
                        val done: () -> Unit = { away("Done") { w ->
                            FolderCare(w).done(id, e.id)?.let { d -> { it.untell(id, listOf(d)) } }
                        } }
                        // The pay step of a bill is done by paying it, so its button says so.
                        if (state.bills.any { it.first.id == e.id }) PrimaryButton("I paid it", Modifier.fillMaxWidth(), spoken = "I paid it: ${e.words}") { done() }
                        else ButtonPair {
                            if (FolderReply.canReply(state, e)) PrimaryButton("Reply", spoken = "Reply: ${e.words}") { replying = e.id }
                            val word = CoverPart.button(e); OutlineButton(word, spoken = "$word: ${e.words}") { done() }
                        }
                        remind?.openTurn(e.id)?.let { turn -> TextAction("Later", C.text2, laterSpoken(remind.ends(turn))) { later(id, turn, remind.ends(turn), ::away) } }
                    }
                }
            }
            // What was asked here comes after what is the person's to do.
            if (!isHealth || healthView == HealthHub.VIEW_OVERVIEW) workPart()
            if (isHealth) {
                val healthTold = remember(f.told) { FolderTold.of(f) }
                val healthClosed = remember(state.health) { HealthOrders.closed(state.health) }
                val healthTrips = rememberAway(state)
                val episodeViews = remember(state.mails, state.health, healthTold, today) {
                    HealthHub.episodeViews(state.mails, state.health, healthTold, today, ZoneId.systemDefault())
                }
                val requestedEpisodeId = if (healthView.startsWith(HealthHub.VIEW_EPISODE_PREFIX)) {
                    healthView.removePrefix(HealthHub.VIEW_EPISODE_PREFIX).toLongOrNull()
                } else null
                LaunchedEffect(entriesRead != null, mailsRead != null, requestedEpisodeId, episodeViews) {
                    if (healthView.startsWith(HealthHub.VIEW_EPISODE_PREFIX) && entriesRead != null && mailsRead != null) {
                        val match = requestedEpisodeId != null && episodeViews.any { it.episode.sourceId == requestedEpisodeId }
                        if (!match) healthView = HealthHub.VIEW_OVERVIEW
                    }
                }
                when {
                    healthView == HealthHub.VIEW_REVIEW -> ReviewFromPapersBody(
                        groups = reviewGroupsNow,
                        selected = activeSelectedIds,
                        files = files,
                        onToggle = { eid -> setReviewSelected(if (eid in activeSelectedIds) activeSelectedIds - eid else activeSelectedIds + eid) },
                        onSelectAll = { setReviewSelected(waitingIdsNow) },
                        onClearAll = { setReviewSelected(emptySet()) },
                        onOpenPaper = { pid -> if (pid > 0L) see(pid) },
                        onExplain = onExplain,
                        onEdit = { e -> reviewEditing = e },
                        onSkip = { e ->
                            away(HealthWords.SKIPPED_SNACK) { w ->
                                val old = w.skipEntries(id, listOf(e.id))
                                if (old.isEmpty()) null else ({ it.undo(id, entries = old) })
                            }
                            setReviewSelected(activeSelectedIds - e.id)
                        },
                        onViewExcerpt = { e -> reviewExcerpt = e },
                    )
                    healthView == HealthHub.VIEW_MEDICINES -> MedicinesPart(
                        state = state,
                        region = region,
                        today = today,
                        onAdd = ::addMedicine,
                        onEdit = { medSheet = it.id },
                        onOrderNow = { ordering = it },
                        onCollected = { e -> away(HealthWords.COLLECTED_SNACK) { w -> val old = w.medicineCollected(id, e.id)?.let { listOf(it) } ?: emptyList(); { it.undo(id, entries = old) } } },
                        onPractice = { practiceSheet = true },
                        onLink = { linking = it },
                        onOpenPaper = { e -> if (e.sourceId > 0) see(e.sourceId) },
                        onMarkFinished = { e ->
                            away(HealthWords.MOVED_TO_PAST) { w ->
                                val next = HealthOrders.markFinished(HealthOrders.parseInfo(e), today)
                                val old = w.saveHealth(id, e, HealthOrders.encodeInfo(next), e.words, e.value)
                                if (old == null) null else ({ it.restoreEntry(id, old) })
                            }
                        },
                        onStopMedicine = { e ->
                            away(HealthWords.MOVED_TO_PAST) { w ->
                                val next = HealthOrders.markStopped(HealthOrders.parseInfo(e), today)
                                val old = w.saveHealth(id, e, HealthOrders.encodeInfo(next), e.words, e.value)
                                if (old == null) null else ({ it.restoreEntry(id, old) })
                            }
                        },
                        onRestart = { e ->
                            away(HealthWords.MED_SAVED) { w ->
                                val next = HealthOrders.restart(HealthOrders.parseInfo(e))
                                val old = w.saveHealth(id, e, HealthOrders.encodeInfo(next), e.words, e.value)
                                if (old == null) null else ({ it.restoreEntry(id, old) })
                            }
                        },
                        onRemove = { e ->
                            away(HealthWords.REMOVED_PAPER_STAYS) { w ->
                                val old = w.takeOut(id, e.id)
                                if (old.isEmpty()) null else ({ it.undo(id, entries = old) })
                            }
                        },
                    )
                    healthView == HealthHub.VIEW_CONDITIONS -> Box(spot.mark("diagnoses")) {
                        ConditionsAndFindingsView(
                            state = state,
                            files = files,
                            onOpenDiagnosis = { diagnosisSheet = it },
                            onConvertEntries = { list, target ->
                                val msg = if (target == "finding") HealthWords.CATEGORY_CHANGED_FINDING else HealthWords.CATEGORY_CHANGED_DIAGNOSIS
                                away(msg) { w ->
                                    val old = w.convertCategories(id, list.map { it.id }, target)
                                    if (old.isEmpty()) null else ({ it.undo(id, entries = old) })
                                }
                            },
                            onOpenPaper = { pid -> if (pid > 0L) see(pid) },
                            onExplain = onExplain,
                        )
                    }
                    healthView == HealthHub.VIEW_CARE_TEAM -> Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        YourDoctorsPart(state, onPractice = { practiceSheet = true }, onDoctor = { doctorEntry = it }, onAdd = { addingDoctor = true })
                        PracticePart(state, region, today,
                            onChangePage = { practiceSheet = true },
                            onNotRight = { e -> away(HealthWords.SKIPPED_SNACK) { w -> val old = w.notRightEntry(id, e.id); { it.undo(id, entries = old) } } },
                            onRemind = { e -> FolderDesk.word(ctx, id) { it.remindOffer(id, e) } })
                        PeoplePart(
                            state = state,
                            region = region,
                            today = today,
                            canSearch = canSearchPractice,
                            findStatus = findStatus,
                            onAddPerson = { addingPerson = true },
                            onRole = { rolePerson = it },
                            onFind = { kind -> findInitialKind = kind; findDoctorSheet = true },
                            notForMe = notForMe,
                            onMyDoctor = { e ->
                                val info = DoctorFind.decodeCandidate(e.plan)
                                val kind = info.searched.ifBlank { HealthWords.kindKey(info.kind) }.ifBlank { "doctor" }
                                scope.launch {
                                    val existing = FolderDesk.work(ctx).ownOfKind(id, kind)
                                    if (existing != null) insteadOf = e to existing
                                    else away(HealthWords.ADDED_TO_HEALTH) { w -> val was = w.myDoctor(id, e.id, false); { if (was != null) it.undoWas(id, was) } }
                                }
                            },
                            onBook = { e -> bookingEntry = e },
                            onNotForMe = { info ->
                                val p = DoctorFind.place(info)
                                scope.launch { val undo = app.caboose.notforme.NotSuggestedStore.add(ctx, p); if (snack.offerUndo(ctx, app.caboose.notforme.NotForMe.note(p.name))) undo() }
                            },
                            onSuggestAgain = { p ->
                                scope.launch { val undo = app.caboose.notforme.NotSuggestedStore.remove(ctx, p); if (snack.offerUndo(ctx, app.caboose.notforme.NotForMe.againNote(p.name))) undo() }
                            },
                            onSearchFurther = { any ->
                                val st = findStatus?.spec
                                if (st != null) DoctorDesk.find(ctx, id, st.copy(insurance = if (any) "" else st.insurance, depth = (st.depth * 2).coerceAtMost(20)), null)
                            },
                            onStopSearch = { DoctorDesk.stop(id) },
                            onSetPractice = {},
                        )
                    }
                    healthView.startsWith(HealthHub.VIEW_EPISODE_PREFIX) -> {
                        val sid = healthView.removePrefix(HealthHub.VIEW_EPISODE_PREFIX).toLongOrNull()
                        val epView = episodeViews.firstOrNull { it.episode.sourceId == sid }
                        if (epView != null) {
                            HealthEpisodeView(
                                view = epView,
                                region = region,
                                today = today,
                                files = files,
                                onOpenPaper = { pid -> if (pid > 0L) see(pid) },
                                onExplain = onExplain,
                                onEditMedicine = { medSheet = it.id },
                                onMarkBooked = { e ->
                                    away(HealthWords.MARKED_BOOKED) { w ->
                                        val old = w.markBooked(id, e.id)
                                        if (old == null) null else ({ it.restoreEntry(id, old) })
                                    }
                                },
                                onOpenConditions = { healthView = HealthHub.VIEW_CONDITIONS },
                                onHideSafetyNet = { eid, hidden ->
                                    away(if (hidden) HealthWords.STILL_ON_REPORT else HealthWords.SHOW_AGAIN) { w ->
                                        val old = w.setSafetyNetHidden(id, eid, hidden)
                                        if (old == null) null else ({ it.restoreTold(id, old) })
                                    }
                                },
                                onArchive = {
                                    away(HealthWords.EPISODE_ARCHIVED) { w ->
                                        val old = w.setEpisodeState(id, epView.episode.sourceId, archived = true, keptActive = false)
                                        if (old == null) null else ({ it.restoreTold(id, old) })
                                    }
                                },
                                onKeepActive = {
                                    FolderDesk.word(ctx, id) { w -> w.setEpisodeState(id, epView.episode.sourceId, archived = false, keptActive = true); Unit }
                                },
                                onRestoreActive = {
                                    FolderDesk.word(ctx, id) { w -> w.setEpisodeState(id, epView.episode.sourceId, archived = false, keptActive = true); Unit }
                                },
                            )
                        }
                    }
                    healthView == HealthHub.VIEW_DOCUMENTS -> Unit
                    else -> Box(spot.mark(FolderSpot.NEXT)) {
                        HealthOverviewHub(
                            state = state,
                            told = healthTold,
                            region = region,
                            today = today,
                            files = files,
                            trips = healthTrips,
                            closed = healthClosed,
                            onOpenView = { target -> healthView = target },
                            onAddMedicine = ::addMedicine,
                            onAddPapers = ::startBring,
                            onAddPractice = { practiceSheet = true },
                            onOrderNow = { ordering = it },
                            onCollected = { e -> away(HealthWords.COLLECTED_SNACK) { w -> val old = w.medicineCollected(id, e.id)?.let { listOf(it) } ?: emptyList(); { it.undo(id, entries = old) } } },
                            onMarkBooked = { e ->
                                away(HealthWords.MARKED_BOOKED) { w ->
                                    val old = w.markBooked(id, e.id)
                                    if (old == null) null else ({ it.restoreEntry(id, old) })
                                }
                            },
                            onAdminDone = { e ->
                                away(HealthWords.MARK_FINISHED) { w ->
                                    FolderCare(w).done(id, e.id)?.let { d -> { it.untell(id, listOf(d)) } }
                                }
                            },
                            onAdminReply = { e -> replying = e.id },
                            onArchiveEpisode = { sid ->
                                away(HealthWords.EPISODE_ARCHIVED) { w ->
                                    val old = w.setEpisodeState(id, sid, archived = true, keptActive = false)
                                    if (old == null) null else ({ it.restoreTold(id, old) })
                                }
                            },
                            onKeepEpisodeActive = { sid ->
                                FolderDesk.word(ctx, id) { w -> w.setEpisodeState(id, sid, archived = false, keptActive = true); Unit }
                            },
                            onOpenPaper = { pid -> if (pid > 0L) see(pid) },
                            onHideSafetyNet = { eid, hidden ->
                                away(if (hidden) HealthWords.STILL_ON_REPORT else HealthWords.SHOW_AGAIN) { w ->
                                    val old = w.setSafetyNetHidden(id, eid, hidden)
                                    if (old == null) null else ({ it.restoreTold(id, old) })
                                }
                            },
                        )
                    }
                }
            }
            if (!closed && state.asks.isNotEmpty()) Part("You decide") { state.asks.forEachIndexed { i, e -> if (i > 0) Rule(); AskRow(state, FolderTold.of(f).movedSame, e, { show(e) }, { away("Left as it was") { w -> val old = w.takeOut(id, e.id); { it.undo(id, entries = old) } } }) { sure(e) } } }
            val news = remember(state, vm.since) { state.news(vm.since ?: 0) }
            if (!closed && !news.none) Box(spot.mark(FolderSpot.NEWS)) { Part("Since you last looked") {
                Some(news.entries) { e -> if (e.kind == "number" || e.kind == "person") NumberRow(state, e, does) else TimelineRow(state, e, does, before = true) }
                if (news.entries.isNotEmpty() && news.mails.isNotEmpty()) Rule()
                Some(news.mails) { row -> val m = if (row.isPaper) FolderPapers.speaker(row, mails) else row; MailLines(m, "", Modifier.opens { see(m.id) }, mails) }
                if (news.waiting > 0) {
                    if (news.entries.isNotEmpty() || news.mails.isNotEmpty()) Rule()
                    Text(if (news.waiting == 1) "1 new mail waits under Not sure about." else "${news.waiting} new mails wait under Not sure about.", style = T.body, color = C.text, modifier = Modifier.padding(14.dp))
                }
            } }
            val expenses:@Composable () -> Unit = { ExpensesPart(f, state, files, closed = closed, busy = now?.running == true, onAddExpense = { addingAt = AddChoice.Expense to null }, onFix = { fixing = it.id }, onSnack = { scope.launch { snack.showSnackbar(it) } },
                onSame = { t, yes -> away(if (yes) "Counted once" else "Both are counted") { w -> FolderCare(w).samePayment(id, t.key, yes); { FolderCare(it).samePayment(id, t.key, null) } } }, covered = ::medical) }
            val afterTrip = phase?.name == TripPhase.AFTER
            if (afterTrip) expenses()
            val days = byDay != null && phase != null && byDay.sections.isNotEmpty() && (trip != null || f.kind == Folder.TRIP)
            if (trip != null || days || planned.days.isNotEmpty()) CompositionLocalProvider(LocalChips provides chips) {
                val mark = { eid: Long -> spot.mark(FolderSpot.entry(eid)) }; val at = clock ?: rememberNow()
                if (days) TripPlanDays(byDay, phase, today, trip, at, files, acts, planned, mark = mark) else TripDays(trip, at, files, acts, planned, mark = mark)
            }
            if (packAt == Packing.At.BELOW) PackRow(pack.view!!) { packing = true }
            // An order page says what was paid once, in its Paid row; an expense list there repeated it with the payment service as payee.
            if (!afterTrip && shopRole != app.caboose.shop.ShopPage.ORDER) expenses()
            if (trip != null && shopRole == null) TripSpend(trip)
            val old = !closed && f.checkedAt > 0L && System.currentTimeMillis() - f.checkedAt > 86_400_000L
            // A folder of papers only looks in no mailbox, so it has no line about mail; nor has a bill that no mailbox of its own is read for.
            val emptyWithoutMail = mailRead?.first == false && mails.isEmpty() && entries.isEmpty() && groups.isEmpty() && trip == null && !isHealth
            if (shopRole != null && mailRead?.first == false || emptyWithoutMail) {
                OutlineButton("Connect mail") { Links.wanted.value = Place.Mail() }
            } else when (ReadLine.folderBar(
                hasMail = hasMail,
                mailLoaded = mailRead != null,
                readsMail = readsMail,
                hasBoxIds = f.boxIds().isNotEmpty(),
                checkedAt = f.checkedAt,
                isClosed = closed,
                isShopping = shopRole == app.caboose.shop.ShopPage.SHOPPING,
                isHealth = isHealth,
                isTrip = f.kind == Folder.TRIP,
                hasBill = FolderBill.newest(state) != null,
                hasThreads = inside.isNotEmpty(),
                hasWaiting = state.waiting.isNotEmpty(),
            )) {
                FolderMailBar.CONNECT_TRIP -> FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(ReadLine.CONNECT_TRIP, style = T.small, color = C.text2, modifier = Modifier.padding(vertical = 4.dp))
                    TextAction("Connect mail", C.text) { Links.wanted.value = Place.Mail() }
                }
                FolderMailBar.CHECKED -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(FolderWords.checked(f.checkedAt), style = T.small, color = if (old) C.amberText else C.text2, modifier = Modifier.padding(vertical = 4.dp))
                    if (!closed && now?.running != true) Box(Modifier.offset(x = (-8).dp)) { TextAction("Look now", C.text, "Look for new mails now") { FolderDesk.look(ctx, id, now = true); scope.launch { scroll.scrollTo(0) } } }
                }
                FolderMailBar.LOOK_ONLY -> if (!closed && now?.running != true) TextAction("Look now", C.text, "Look for new mails now") { FolderDesk.look(ctx, id, now = true); scope.launch { scroll.scrollTo(0) } }
                FolderMailBar.NONE -> {}
            }
            if (!isHealth || healthView == HealthHub.VIEW_DOCUMENTS) {
            // The numbers of the summary are not repeated; a trip has no summary, so it keeps them all.
            val more = if (trip == null && shopRole == null) (if (isHealth) state.numbers.filter { it.kind != "person" } else state.numbers) - ManyWords.key(state.numbers).toSet() else if (trip != null) state.numbers else emptyList()
            // Said once for each paper whose reading went across its columns, in place of Compare on each of its rows.
            state.scrambled.forEach { (p, l) ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(FolderWords.scrambled(p, l.size), style = T.small, color = C.amberText)
                    OutlineButton("Open the paper", Modifier.fillMaxWidth(), spoken = "Open ${p.subject}") { see(p.id, l.first().quote) }
                }
            }
            FolderNumbers(state, trip, today, more, does, chips, { e -> away("Taken out") { w -> val old = w.takeOut(id, e.id); { it.undo(id, entries = old) } } }) { k, rows -> heldNumber = k to rows }
            // The bookings of a trip have their days above.
            // A folder drawn as a bill has the open step in its Your turn card, so the timeline does not say it again.
            val drawn = if (trip != null) state.timeline.filter { it.kind != Leg.KIND || !it.sure }
                else if (FolderBill.drawn(f, state)) state.timeline.filter { e -> state.stepCards.none { it.id == e.id } } else state.timeline
            val rest = if (shopRole == app.caboose.shop.ShopPage.ORDER) app.caboose.shop.OrderLines.newLines(drawn) else drawn
            if (rest.isNotEmpty()) Part("Timeline") { Some(rest, spot.room(rest, 5), whole = true) { e -> Box(spot.mark(FolderSpot.entry(e.id))) { TimelineRow(state, e, does) } } }
            val covered = if (isHealth) FolderTold.of(f).covered.toSet() else emptySet()
            fun referralFor(p: FolderMail): FolderEntry? = entries.firstOrNull { it.kind == "person" && it.label == "referral" && it.sourceId == p.id && !it.gone }
            val canFindOnPaper = isHealth && canSearchPractice && !closed
            val paperActs = PaperActs(!closed, { view(it) }, { see(it.id) }, ::notThis, if (isHealth) ({ p: FolderMail -> onExplain(p, files) }) else null, ::reread, rereading, medical = medicalMails.keys, locked = lockedMails, privacy = if (isHealth) null else ::mark, move = { l -> startMove(mails = l) },
                picking = picking, isPicked = { l -> l.isNotEmpty() && l.all { it.id in picked } }, pick = { l -> togglePick(l.map { it.id }) }, select = { l -> beginPick(l) }, covered = covered,
                findDoctor = if (canFindOnPaper) ({ p -> referralFor(p)?.let { ref -> findInitialKind = ref.value; findDoctorSheet = true } }) else null,
                findLabel = if (canFindOnPaper) ({ p -> referralFor(p)?.value?.takeIf { it.isNotBlank() }?.let { HealthWords.findKind(it) } }) else null)
            if (shopRole == null || groups.isNotEmpty()) PapersPart(
                id,
                groups,
                if (now?.running == true || closed) 0 else FolderFiles.missing(mails).size,
                paperActs,
                retakes = shopRole == null,
                bringState = if (isHealth) bring else null,
                replaced = { sw -> if (snack.offerUndo(ctx, "The new picture is in, and the poor one is out")) FolderDesk.word(ctx, id) { it.undo(id, mails = sw.undo) } },
                billLine = if (f.kind == Folder.BILLS) ({ m -> BillMail.mailLine(m, entries, today, mails) }) else null,
                billAgain = if (f.kind == Folder.BILLS) ({ m -> againMail(m) }) else null,
            ) { snack.showSnackbar(it) }
            Box(Modifier.onGloballyPositioned { mailsY = it.positionInParent().y }) {
                ThreadsPart(inside, !closed, { t -> see(t.latest.id) }, since = vm.since ?: 0, papers = mails, locked = lockedMails, shortDates = f.kind == Folder.BILLS, mailLine = if (f.kind == Folder.BILLS) ({ m -> BillMail.mailLine(m, entries, today, mails) }) else null, onMove = { t -> startMove(mails = t.mails.filter { it.place == FolderMail.IN }) },
                    picking = picking, isPicked = { t -> t.mails.filter { it.place == FolderMail.IN }.let { l -> l.isNotEmpty() && l.all { it.id in picked } } }, onPick = { t -> togglePick(t.mails.filter { it.place == FolderMail.IN }.map { it.id }) },
                    onSelect = { t -> beginPick(t.mails.filter { it.place == FolderMail.IN }) }) { t -> notThese(t.mails.filter { it.place == FolderMail.IN }) }
            }
            if (inside.isNotEmpty() && !closed && hasMail && !picking && FolderAdd.MAIL in adds.groups.flatten()) Panel { GoRow("Is a mail missing?", FolderWords.missing(FolderTold.of(f).backMore), "pick mails") { pickMails = true } }
            if (!closed && state.waiting.isNotEmpty()) Part("Not sure about") {
                Some(state.waiting) { row ->
                    val m = if (row.isPaper) FolderPapers.speaker(row, mails) else row; val called = if (m.isPaper) m.subject else Conversations.title(m, mails).ifEmpty { "No subject" }
                    Column(Modifier.fillMaxWidth()) {
                        MailLines(m, FolderWords.why(m), Modifier.opens { see(m.id) }, mails)
                        ButtonPair(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 4.dp)) {
                            OutlineButton("Not this", spoken = "Not this: $called") { notThis(m) }
                            OutlineButton("Belongs here", spoken = "Belongs here: $called") { FolderDesk.word(ctx, id) { it.decide(id, m.id, true) } }
                        }
                        // Another trip to the same place: the folder for it starts from the question's place and days.
                        if (m.why.startsWith(FolderFit.OTHER)) OutlineButton("Start a folder for it", Modifier.padding(start = 14.dp, end = 14.dp, bottom = 4.dp).fillMaxWidth(), spoken = "Start a folder for it: $called") {
                            FolderDesk.start.value = FolderStart(about = TripSearch.startLine(m.why.removePrefix(FolderFit.OTHER)))
                        }
                        OutlineButton("Move to another folder", Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp).fillMaxWidth(), spoken = "Move to another folder: $called") { startMove(mails = listOf(m)) }
                    }
                }
            }
            if (!closed && shopRole == null) NoticeParts(f, remind)
            if (shopRole == null && !isHealth) FilingPart(f, state, copies, ready = now?.running != true)
            }
        }
        } }
        if (boxed) MessageBox(solid, Modifier.align(Alignment.BottomCenter).onSizeChanged { foot = it.height }, appVm.caps.collectAsStateWithLifecycle().value.stt, onDictate = { ask(null, mic = true) }) { ask(null) }
        }
        if (onReviewBar && waitingIdsNow.isNotEmpty()) {
            ReviewStickyBar(
                selectedCount = activeSelectedIds.size,
                onSkipRest = {
                    val toSkip = waitingIdsNow.filterNot { it in activeSelectedIds }
                    val targets = if (toSkip.isNotEmpty()) toSkip else waitingIdsNow.toList()
                    away(HealthWords.SKIPPED_SNACK) { w ->
                        val old = w.skipEntries(id, targets)
                        if (old.isEmpty()) null else ({ it.undo(id, entries = old) })
                    }
                    setReviewSelected(emptySet())
                    if (targets.size >= waitingIdsNow.size) healthView = HealthHub.VIEW_OVERVIEW
                },
                onAddSelected = {
                    val chosen = reviewGroupsNow.flatMap { it.entries }.filter { it.id in activeSelectedIds }
                    if (chosen.isNotEmpty()) {
                        val dest = HealthHub.destinationFor(chosen)
                        val msg = HealthWords.addedTo(chosen.size, dest)
                        val chosenIds = chosen.map { it.id }
                        away(msg) { w ->
                            val old = w.keepEntries(id, chosenIds)
                            if (old.isEmpty()) null else ({ it.undo(id, entries = old) })
                        }
                        setReviewSelected(emptySet())
                        if (chosenIds.size >= waitingIdsNow.size) healthView = HealthHub.VIEW_OVERVIEW
                    }
                },
            )
        }
        if (picking) PickBar(picked.size, onMove = { if (picked.isNotEmpty()) moving = moveTargetFor(pickedMails()) }, onOut = { val l = pickedMails(); picking = false; picked = emptySet(); if (l.isNotEmpty()) notThese(l) }, onCancel = { picking = false; picked = emptySet() })
    }
        AppLockUi.UnderLock(locks) {
        val named = if (private > 0) people?.title ?: PrivateNotes.NAME else f?.shown.orEmpty()
        if (workAll && f != null) WorkAll(named, work, onOpen = { ask(it.id) }, onRetry = { ask(it.id, retry = true) }) { workAll = false }
        if (asks && exchange != null && appVm != null && asking != null && f != null) {
            // One sheet for as long as it shows, so that what it starts with runs once.
            val sheet = remember(asking, askSeen, askMic, askAgain, named) { ChatSheet(if (private > 0) "what you wrote about ${people?.person?.name ?: "them"}" else named, askSeen, askMic, askAgain, onClose = ::endAsk) { other -> exchange.closeExchange(); ask(other) } }
            ExchangeSheet(exchange, appVm, sheet)
        }
        }
        if (packing && f != null) PackPage(id, pack, onBack = { packing = false }) { see(it) }
        if (pickMails && f != null && !healthLocked) FolderMailPick(id, f, shopRole, state, medicalMails.keys, scope, snack) { pickMails = false }
        if (tidy.open()) Box(Modifier.fillMaxSize().background(C.bg)) { BackHandler { tidy.close() }; FolderTidyPage(id, tidy, onBack = tidy::close, onOpenFolder = { f -> if (f == id) tidy.close() else Links.wanted.value = Place.Folder(f) }, onOpenMail = { fid, mid -> if (fid == id) see(mid) else Links.wanted.value = Place.Folder(fid) }) }
    }
    AppLockUi.UnderLock(isHealth) {
    moving?.let { t -> MoveSheet(id, t, { moving = null }, { to -> finishMove(to) }) { name -> finishMove(null, name) } }
    if (joinPick) JoinPickSheet(id, f?.shown.orEmpty(), { joinPick = false }) { o -> joinPick = false; joining = o }
    joining?.let { o -> if (f != null) JoinSheet(f, o, { joining = null }, { joining = null; joinPick = true }) { name -> performJoin(o, name) } }
    if (renaming && f != null) RenameFolderSheet(f, onClose = { renaming = false }) { said, old ->
        renaming = false
        scope.launch { if (snack.offerUndo(ctx, said)) FolderDesk.restoreGiven(ctx, id, old) }
    }
    chips.held?.let { h -> ChipSheet(h, chips, heldNumber?.first.orEmpty(), heldNumber?.second.orEmpty()) { chips.held = null; heldNumber = null } }
    entries.firstOrNull { it.id == fixing }?.let { e ->
        // The calendar opens over this page with what stands on it, and leads back to it.
        val fixedStop = if (Leg.of(e) == null) null else f?.let(state::journey)?.stops?.firstOrNull { it.entry.id == e.id }
        val calendar = tripCalendarOn(); var adding by remember(e.id) { mutableStateOf<Stop?>(null) }
        adding?.let { s -> TripCalendar(listOf(s)) { adding = null } }
        FixSheet(e, state.mail(e), { fixing = null }, { fixing = null; away("Taken out") { w -> val old = w.takeOut(id, e.id); { it.undo(id, entries = old) } } }, covered = under(e),
            onCalendar = if (calendar && f?.state == Folder.KEPT && fixedStop != null && !fixedStop.leg.cancelled) ({ x -> adding = fixedStop.with(x) }) else null) { new ->
            fixing = null
            away("Saved") { w -> val old = w.correct(id, new); { it.undo(id, entries = old) } }
        }
    }
    if (following && f?.state == Folder.KEPT && shopRole == null) FollowPart(f, mails, entries, remind, { following = false }) { said -> following = false; scope.launch { snack.showSnackbar(said) } }
    replying?.let { eid ->
        ReplySheet(id, eid, { replying = null }) { said -> replying = null; scope.launch { snack.showSnackbar(said) } }
    }
    termSource?.let { row ->
        val s = row.line.entry.sourceId
        val m = mails.firstOrNull { it.id == s }
        val canOpen = s > 0L && m != null && !row.line.mine && row.line.entry.source != FolderEntry.LETTER
        AppLockUi.UnderLock(isHealth || under(row.line.entry), { if (!isHealth) termSource = null }) { TermsSourceSheet(row, row.line.fact.agreement_kind.ifEmpty { termAll?.kind ?: "other" }, openLabel = if (m?.isPaper == true) "Open the paper" else "Open the mail",
            onClose = { termSource = null }, onOpen = if (canOpen) ({ see(s, row.line.entry.quote); termSource = null }) else null) }
    }
    termAll?.let { a ->
        val kind = a.kind
        TermsAllSheet(a, kind, today, onClose = { termAll = null },
            onRow = { termAll = null; it.conflict?.let(::compare) ?: source(it) },
            onCompare = { termAll = null; compare(it) }, onAsk = if (!asks) null else ({ termAll = null; ask(null) }),
            onRetry = { mid -> termAll = null; scope.launch { FolderDesk.work(ctx).retryTerms(id, mid) } })
    }
    termCompare?.let { c ->
        AppLockUi.UnderLock(isHealth || under(c.first.entry) || under(c.second.entry), { if (!isHealth) termCompare = null }) { TermsCompareSheet(c, onClose = { termCompare = null },
            onUse = { keep -> termCompare = null; val drop = listOf(c.first, c.second).first { it.entry.id != keep.entry.id }.entry.id; scope.launch { FolderDesk.work(ctx).chooseTerm(id, keep.entry.id, drop) } },
            onKeepBoth = { termCompare = null; scope.launch { FolderDesk.work(ctx).keepBothTerms(id, c.first.entry.id, c.second.entry.id) } }) }
    }
    if (medAdd) {
        MedicineAddFlow(id, state, today, onType = { medSheet = 0L }, onClose = { medAdd = false },
            onFault = { scope.launch { snack.showSnackbar(it) } },
            onSaved = { scope.launch { snack.showSnackbar(HealthWords.MED_SAVED) } })
    }
    medSheet?.let { sid ->
        val initial = if (sid > 0L) entries.firstOrNull { it.id == sid } else null
        MedicineSheet(folderId = id, state = state, initial = initial, region = region, today = today,
            onClose = { medSheet = null },
            onSaved = { name, strength, info ->
                medSheet = null
                FolderDesk.word(ctx, id) { w ->
                    if (initial == null) {
                        w.addHealth(id, FolderEntry(folderId = id, kind = "medicine", value = name, words = strength, quote = "",
                            source = FolderEntry.ADDED, sourceId = 0, at = System.currentTimeMillis(), plan = HealthOrders.encodeInfo(info)))
                    } else {
                        w.saveHealth(id, initial, HealthOrders.encodeInfo(info), words = strength, value = name)
                    }
                    Unit
                }
            },
            onLink = { linking = it },
            onTakeOut = { e ->
                medSheet = null
                away(HealthWords.MOVED_TO_PAST) { w ->
                    val next = HealthOrders.markStopped(HealthOrders.parseInfo(e), today)
                    val old = w.saveHealth(id, e, HealthOrders.encodeInfo(next), e.words, e.value)
                    if (old == null) null else ({ it.restoreEntry(id, old) })
                }
            },
            onOpenPaper = { e -> medSheet = null; if (e.sourceId > 0) see(e.sourceId) },
            onPracticeUpdate = { next ->
                val cur = entries.firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone }
                FolderDesk.word(ctx, id) { it.savePracticeInfo(id, cur?.value ?: HealthWords.PRACTICE, next); Unit }
            },
            onMarkFinished = { e ->
                medSheet = null
                away(HealthWords.MOVED_TO_PAST) { w ->
                    val next = HealthOrders.markFinished(HealthOrders.parseInfo(e), today)
                    val old = w.saveHealth(id, e, HealthOrders.encodeInfo(next), e.words, e.value)
                    if (old == null) null else ({ it.restoreEntry(id, old) })
                }
            },
            onRestart = { e ->
                medSheet = null
                away(HealthWords.MED_SAVED) { w ->
                    val next = HealthOrders.restart(HealthOrders.parseInfo(e))
                    val old = w.saveHealth(id, e, HealthOrders.encodeInfo(next), e.words, e.value)
                    if (old == null) null else ({ it.restoreEntry(id, old) })
                }
            },
            onRemove = { e ->
                medSheet = null
                away(HealthWords.REMOVED_PAPER_STAYS) { w ->
                    val old = w.takeOut(id, e.id)
                    if (old.isEmpty()) null else ({ it.undo(id, entries = old) })
                }
            })
    }
    if (practiceSheet) {
        val current = entries.firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone }
        PracticeSheet(onClose = { practiceSheet = false }, current = current, folderId = id, canSearch = canSearchPractice, onSaved = { name, info ->
            practiceSheet = false
            FolderDesk.word(ctx, id) { it.savePracticeInfo(id, name, info); Unit }
            HealthPageRunner.schedule(ctx)
        })
    }
    linking?.let { med ->
        LinkMedicineSheet(med, state, today, onClose = { linking = null }) { diag ->
            linking = null
            FolderDesk.word(ctx, id) { it.linkMedicine(id, med.id, diag.id, today); Unit }
        }
    }
    if (bringNoticeOpen) {
        BringNoticeSheet(chatServer, onCancel = { bringNoticeOpen = false }) {
            Prefs.get(ctx).update { it.copy(bringServer = chatServer) }
            bringNoticeOpen = false
            bringLauncher.launch(arrayOf("application/pdf", "image/*"))
        }
    }
    ordering?.let { med ->
        val fresh = entries.firstOrNull { it.id == med.id } ?: med
        OrderNowSheet(fresh, state, region, today, hasMailbox = hasMailbox, onClose = { ordering = null }) {
            ordering = null
            away(HealthWords.ORDERED_SNACK) { w -> val old = w.medicineOrdered(id, med.id); { if (old != null) it.restoreEntry(id, old) } }
        }
    }
    if (addingPerson) {
        AddPersonSheet(onClose = { addingPerson = false }) { name, what, phone ->
            addingPerson = false
            FolderDesk.word(ctx, id) { it.addPerson(id, name, what, phone) }
        }
    }
    if (addingDoctor || doctorEntry != null) {
        val current = doctorEntry
        DoctorSheet(current, onClose = { addingDoctor = false; doctorEntry = null },
            onTakeOut = current?.let { e -> { doctorEntry = null; away(HealthWords.TAKE_OUT_DOCTOR) { w -> val old = w.takeOut(id, e.id); { it.undo(id, entries = old) } } } },
            paste = { t -> FolderDesk.work(ctx).pasteDoctor(t) },
        ) { d ->
            addingDoctor = false; doctorEntry = null
            away(if (current == null) HealthWords.ADDED_TO_HEALTH else HealthWords.MED_SAVED) { w -> val was = w.saveDoctor(id, current?.id, d.kind, d.name, d.words, d.address, d.phone, d.site); { it.undoWas(id, was) } }
        }
    }
    insteadOf?.let { (cand, existing) ->
        PickSheet(HealthWords.insteadOf(existing.value), { insteadOf = null }, caps = false) {
            SheetRow(HealthWords.KEEP_BOTH, "") { insteadOf = null; away(HealthWords.ADDED_TO_HEALTH) { w -> val was = w.myDoctor(id, cand.id, false); { if (was != null) it.undoWas(id, was) } } }
            SheetRow(HealthWords.REPLACE, "") { insteadOf = null; away(HealthWords.ADDED_TO_HEALTH) { w -> val was = w.myDoctor(id, cand.id, true); { if (was != null) it.undoWas(id, was) } } }
        }
    }
    rolePerson?.let { person ->
        PersonRoleSheet(person, onClose = { rolePerson = null }) { role ->
            rolePerson = null
            FolderDesk.word(ctx, id) { it.setPersonRole(id, person.id, role) }
        }
    }
    if (findDoctorSheet) {
        val practiceInfo = entries.firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone }?.let { HealthOrders.parsePractice(it) }
        FindDoctorSheet(region = region, initialKind = findInitialKind, initialInsurance = practiceInfo?.insurance.orEmpty(),
            onClose = { findDoctorSheet = false; findInitialKind = "" }) { spec, origin ->
            findDoctorSheet = false; findInitialKind = ""
            DoctorDesk.find(ctx, id, spec, origin)
        }
    }
    bookingEntry?.let { e ->
        val fresh = entries.firstOrNull { it.id == e.id } ?: e
        val info = remember(fresh.id, fresh.plan) { DoctorFind.decodeCandidate(fresh.plan) }
        val referral = entries.firstOrNull { HealthPeople.isReferral(it) && !it.gone }
        BookSheet(
            info = info,
            region = region,
            referralReason = referral?.words.orEmpty(),
            referralCode = referral?.let { HealthPeople.referralCode(it) }.orEmpty(),
            hasMailbox = hasMailbox || bookingPreviewMail,
            previewSenderAddress = if (bookingPreviewMail) "sam@example.org" else null,
            initialDraftOpen = bookingDraft,
            initialStep = bookingStep,
            initialAddReason = bookingAddReason,
            initialTime = bookingTime,
            onClose = { bookingEntry = null },
            onBooked = { value ->
                bookingEntry = null
                FolderDesk.word(ctx, id) { it.bookCandidate(id, fresh.id, value); Unit }
                scope.launch { snack.showSnackbar(HealthWords.APPOINTMENT_ADDED) }
            },
        )
    }
    diagnosisSheet?.let { list ->
        val fresh = list.mapNotNull { l -> entries.firstOrNull { it.id == l.id } ?: l }
        val paperEntry = fresh.firstOrNull { it.sourceId > 0 && state.mail(it) != null }
        val paper = paperEntry?.let { state.mail(it) }
        DiagnosisSheet(fresh, state, onClose = { diagnosisSheet = null },
            onChronic = { on -> diagnosisSheet = null; FolderDesk.word(ctx, id) { it.chronicDiagnosis(id, fresh.map { e -> e.id }, on); Unit } },
            onOpenPaper = { diagnosisSheet = null; paperEntry?.let { see(it.sourceId) } },
            onExplain = paper?.let { p -> { onExplain(p, files) } },
            onConvertToFinding = fresh.takeIf { it.isNotEmpty() }?.let { group ->
                {
                    diagnosisSheet = null
                    away(HealthWords.CATEGORY_CHANGED_FINDING) { w ->
                        val old = w.convertCategories(id, group.map { it.id }, "finding")
                        if (old.isEmpty()) null else ({ it.undo(id, entries = old) })
                    }
                }
            })
    }
    reviewEditing?.let { e ->
        ReviewEditSheet(
            entry = e,
            today = today,
            onClose = { reviewEditing = null },
            onSaveMedicine = { entry, nextInfo ->
                reviewEditing = null
                away(HealthWords.MED_SAVED) { w ->
                    val old = w.editWaitingHealth(id, entry, HealthOrders.encodeInfo(nextInfo))
                    if (old == null) null else ({ it.restoreEntry(id, old) })
                }
            },
            onConvertCategory = { entry, target ->
                reviewEditing = null
                val msg = if (target == "finding") HealthWords.CATEGORY_CHANGED_FINDING else HealthWords.CATEGORY_CHANGED_DIAGNOSIS
                away(msg) { w ->
                    val old = w.convertCategory(id, entry.id, target)
                    if (old == null) null else ({ it.restoreEntry(id, old) })
                }
            },
        )
    }
    reviewExcerpt?.let { e ->
        ReviewExcerptSheet(
            entry = e,
            onClose = { reviewExcerpt = null },
            onOpenPaper = if (e.sourceId > 0L) ({ see(e.sourceId, e.quote) }) else null,
        )
    }
    val addChoice = addingAt
    if (addChoice != null && f != null) {
        FolderAddHost(id, f, addChoice.first, addChoice.second, null, adds, { addingAt = null }, snack, state, people?.person?.name)
    }
    }
}

internal class BoardingSlot(val desk: TicketDesk, val files: List<FolderFile>, val open: (String) -> Unit, val openPaper: (Long) -> Unit) {
    /** The tickets that the next booking card shows, or null when it has none and keeps the button of its paper. */
    fun on(card: app.caboose.calendar.MomentCard.Card?): CardTickets? = desk.on(card).takeIf { it.isNotEmpty() }?.let { CardTickets(it, files, open, openPaper) }
}

/** The tickets that the next booking [card] does not show itself. */
@Composable
private fun BoardingCardHost(boarding: BoardingSlot, card: app.caboose.calendar.MomentCard.Card?) {
    val deck = boarding.desk.without(boarding.desk.on(card))
    if (deck.visible) BoardingPassCard(deck, boarding.files, boarding.open, boarding.openPaper)
}

/** The page to pick mails for the folder [id], see [MailPickPage]. */
@Composable
private fun FolderMailPick(id: Long, f: Folder, page: String?, state: FolderState, medical: Set<Long>, scope: kotlinx.coroutines.CoroutineScope, snack: SnackbarHostState, onClose: () -> Unit) {
    val ctx = LocalContext.current; val app = ctx.applicationContext
    val inside = remember(state) { state.mails.filter { !it.isPaper && it.place == FolderMail.IN } }; val none = remember(state) { if (f.kind == Folder.BILLS) BillsPage.noBill(state).mapTo(HashSet()) { it.id } else emptySet() }
    // A sender in Your health, or of a mail under the lock, is not offered.
    val known = remember(inside, medical) { if (f.kind == Folder.HEALTH) emptyList() else inside.filter { !it.own && it.id !in medical }.sortedByDescending { it.at }.map { MailPick.Sender(it.senderName, it.sender) } }
    val ask = remember(id) { PickAsk(when { f.kind == Folder.BILLS -> PickFor.BILLS; page == ShopPage.SHOPPING -> PickFor.SHOPPING; else -> PickFor.FOLDER }, id) }
    val orders = produceState(emptyList<FolderMail>(), id, page) { if (page == ShopPage.SHOPPING) value = withContext(Dispatchers.IO) { MailAdd.inOrders(app, id) } }.value
    fun List<FolderMail>.of(r: app.caboose.mail.PickRow) = firstOrNull { m -> if (r.header.messageId.isNotBlank()) m.messageId == r.header.messageId else m.account == r.box && m.uid == r.header.uid }
    MailPickPage(ask, here = { r -> inside.of(r)?.let { if (it.id in none) "Read, no bill found" else "In this folder" } ?: orders.of(r)?.let { "In an order" } },
        known = known, onSignIn = { box -> Links.wanted.value = Place.Mail(box) }, onAdd = { l, _, alive ->
            val added = withContext(Dispatchers.IO) { MailAdd.into(app, id, l.map { (r, m) -> r.box to m }, alive = alive) }
            if (added.any) MailAdd.follow(app, id, added)
            if (!added.nothing) scope.launch { if (!added.any) snack.showSnackbar(added.line) else if (snack.offerUndo(app, added.line)) FolderDesk.word(app, id) { MailAdd.undo(app, added, it) } }
        }, onBack = onClose)
}

/** **Add** in the bar of a folder. Its words stop growing with those of the title, which needs the room beside it. */
@Composable
private fun BarAdd(onClick: () -> Unit) = CappedFont { OutlineButton("Add", onClick = onClick) }

@Composable
internal fun FolderAddHost(folderId: Long, folder: Folder, choice: AddChoice, day: LocalDate?, missing: TripTickets.Missing?, rows: FolderAddRows?, onClose: () -> Unit, snack: SnackbarHostState, state: FolderState? = null, /** What it is added to, when that is not the folder. */ to: String? = null) {
    // The scope of the page: this host goes with its sheet, and the line with Undo comes after it.
    val ctx = LocalContext.current; val scope = LocalLifecycleOwner.current.lifecycleScope
    FolderAddSheet(
        folderId = folderId,
        folderName = to ?: folder.shown,
        initialChoice = choice,
        dayPrefill = day,
        expenseDay = remember(folder, state) { state?.let { FolderExpenses.formDay(folder, it, LocalDate.now()) } },
        timePrefill = missing?.time?.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")).orEmpty(),
        titlePrefill = missing?.kind?.replaceFirstChar { it.uppercase() }.orEmpty(),
        bookingForm = missing != null,
        bookingType = missing?.kind ?: Leg.TRAIN,
        rows = rows ?: FolderAddRows(emptyList()),
        onClose = onClose,
        onAdded = { msg, undoId ->
            if (undoId != null) {
                scope.launch { if (snack.offerUndo(ctx, msg)) FolderDesk.word(ctx, folderId) { it.dropTyped(folderId, listOf(undoId)) } }
            } else {
                scope.launch { snack.showSnackbar(msg) }
            }
        },
        onLateFault = { scope.launch { snack.showSnackbar(it) } },
    )
}

@Composable
internal fun rememberBoardingSlot(
    ctx: android.content.Context,
    folder: Folder?,
    state: FolderState,
    files: List<FolderFile>,
    terms: AgreementTerms.Result,
    loaded: Boolean,
    healthLocked: Boolean,
    same: Map<String, Boolean?>,
    onOpenPaper: (Long) -> Unit,
): BoardingSlot {
    // The ticket that is open, by its id: the list behind it can change.
    var openPass by rememberSaveable { mutableStateOf<String?>(null) }
    // The lock closes it for good, so it does not come back by itself after the unlock.
    LaunchedEffect(healthLocked) { if (healthLocked) openPass = null }
    val wanted by FolderDesk.openTicket.collectAsStateWithLifecycle()
    LaunchedEffect(wanted, folder?.id) { wanted?.takeIf { it.first == folder?.id }?.let { openPass = it.second; FolderDesk.openTicket.value = null } }
    val isTripFolder = folder?.kind == Folder.TRIP
    // The codes that were read, and the papers whose file is not there any more.
    val read by produceState<Pair<Map<Long, List<DetectedCode>>, Set<Long>>>(
        emptyMap<Long, List<DetectedCode>>() to emptySet(),
        isTripFolder,
        state.papers,
        files,
    ) {
        value = if (isTripFolder && files.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                val kept = files.filter { FolderFiles.file(ctx, it).isFile }.map { it.id }.toSet()
                TravelCodeStore.forPapers(ctx, state.papers, files).also { FolderFiles.boarding(ctx, it) } to state.papers.filter { it.file !in kept }.map { it.id }.toSet()
            }
        } else {
            emptyMap<Long, List<DetectedCode>>() to emptySet()
        }
    }
    val now = if (isTripFolder && read.first.isNotEmpty()) rememberNow() else null
    val today = remember(now) { now?.atZone(java.time.ZoneId.systemDefault())?.toLocalDate() ?: app.caboose.agent.TripBuild.today() }
    val tripForPasses = remember(state, isTripFolder) { if (isTripFolder) state.dayTrip else state.trip }
    val frameForPasses = remember(state, folder?.trip, isTripFolder, folder?.shown, today, loaded) {
        if (isTripFolder && loaded && folder != null) state.frame(TripData.of(folder.trip), folder.shown, today) else null
    }
    val desk = remember(tripForPasses, frameForPasses, state, read, terms, now, today, same) {
        if (now == null) TicketDesk.NONE else TicketDesk.of(state, read.first, tripForPasses, frameForPasses, terms, now, today, read.second) { a, b -> same[BringLines.key(a, b)] }
    }
    val open = openPass
    // Codes that are read and give no ticket close it. While they are being read it waits.
    if (!healthLocked && open != null && now != null && loaded) {
        BoardingPassFullDialog(
            passes = desk.deck.passes,
            at = open,
            onTurn = { openPass = it },
            files = files,
            onOpenPaper = onOpenPaper,
            onDismiss = { openPass = null },
        )
    }
    return BoardingSlot(desk, files, { openPass = it }, onOpenPaper)
}

@Composable
private fun rememberStatementLauncher(
    ctx: android.content.Context,
    id: Long,
    folderId: Long?,
    scope: kotlinx.coroutines.CoroutineScope,
    snack: SnackbarHostState,
): () -> Unit {
    var statement by remember { mutableStateOf<StatementUi?>(null) }
    val statementPick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            statement = StatementUi.Reading
            scope.launch {
                val res = FolderDesk.checkStatement(ctx, id, uri)
                statement = if (res.serverError) StatementUi.ServerError else StatementUi.Ready(res.matches)
            }
        }
    }
    LaunchedEffect(id, folderId) {
        FolderDesk.openStatement.value?.takeIf { it.first == id }?.let { (_, st) ->
            FolderDesk.openStatement.value = null
            statement = st
        }
    }
    statement?.let { st ->
        BillStatementSheet(st, onClose = { statement = null }) { chosen ->
            statement = null
            FolderDesk.word(ctx, id) { w ->
                val ids = w.applyStatementMatches(id, chosen)
                val msg = if (ids.size == 1) "Marked 1 bill paid" else "Marked ${ids.size} bills paid"
                scope.launch { if (snack.offerUndo(ctx, msg)) FolderDesk.word(ctx, id) { it.dropTyped(id, ids) } }
            }
        }
    }
    return { statementPick.launch(arrayOf("application/pdf", "image/*", "text/plain", "text/csv")) }
}

/** What the rows of entries can do. Nothing is changed in a closed folder. */
private class RowActs(val open: Boolean, val paper: (FolderEntry) -> Boolean, val show: (FolderEntry) -> Unit, val sure: (FolderEntry) -> Unit, val fix: (FolderEntry) -> Unit, val move: (FolderEntry) -> Unit, val select: (FolderEntry) -> Unit) {
    fun menu(e: FolderEntry) = buildList {
        if (e.source == FolderEntry.MAIL) add(MsgAction(if (paper(e)) "Open its paper" else "Open its mail") { show(e) })
        add(MsgAction(if (e.source == FolderEntry.MAIL) "Move the mail it came from" else "Move to another folder", note = "Moves it, its dates and amounts to the folder you pick") { move(e) })
        if (e.source == FolderEntry.MAIL) add(MsgAction("Select", note = "Pick some to move together") { select(e) })
        if (open) add(MsgAction("Not right", note = "Correct it or take it out") { fix(e) })
    }
}

private fun opening(e: FolderEntry, paper: Boolean = false) = if (e.source == FolderEntry.LETTER) "put it right" else if (paper) "open its paper" else "open its mail"
internal fun Modifier.opens(what: String = "open this mail", run: () -> Unit) = fillMaxWidth().clickable(onClickLabel = what, role = Role.Button, onClick = run).line()
internal fun Modifier.line() = fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp)

/** A row with the rest of what can be done with it behind one button at its end. */
@Composable
internal fun WithMenu(actions: List<MsgAction>, label: String, row: @Composable (Modifier) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val picked = remember { mutableStateOf<MsgAction?>(null) }
    RunPicked(open, picked)
    val title = label.removePrefix("More for the conversation ").removePrefix("More for the paper ").removePrefix("More for ")
    Row(Modifier.fillMaxWidth().padding(end = 4.dp)) {
        Box(Modifier.weight(1f)) { row(Modifier) }
        Box(Modifier.padding(top = 4.dp)) { if (actions.isNotEmpty()) IconBtn(Ic.More, label, C.text2) { open = true } }
    }
    if (open) ActionSheet(title, actions, onClose = { open = false }, onRun = { a -> open = false; picked.value = a })
}

@Composable
internal fun Part(title: String, rows: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Section(title); Panel(content = rows) }

@Composable
private fun StepCard(e: FolderEntry, onOpen: (FolderEntry) -> Unit) {
    val yours = e.who == "person"
    val canOpen = e.source == FolderEntry.MAIL && !e.said
    Panel(Modifier.then(if (!canOpen) Modifier else Modifier.focusRing(CardShape).clickable(onClickLabel = opening(e, e.source == FolderEntry.MAIL), role = Role.Button) { onOpen(e) }), border = if (yours) C.amber else C.line, fill = if (yours) C.amberBg else C.surface) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Stencil(if (yours) "Your turn" else "Their turn", color = if (yours) C.text else C.text2)
            Text(e.words, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
            FolderCheck.date(e.due)?.let { Text((if (it < LocalDate.now()) "It was due by " else "By ") + FolderState.on(it), style = T.body, color = C.text) }
        }
    }
}

/** What is wrong with a doubtful entry, what to do about it, and the person's word that it is right. */
@Composable
private fun Doubt(state: FolderState, e: FolderEntry, does: RowActs) {
    if (e.said) Text(FolderWords.said(e), style = T.small, color = C.text2)
    if (e.mine && (!e.said || e.was.isNotEmpty())) Text("You wrote this", style = T.small, color = C.text2)
    if (e.sure || state.unchecked(e)) return
    // The warning on top of the folder speaks of this number and carries its This is right, so the row does not say it again.
    if (app.caboose.folders.RowKinds.warned(state.numbers).any { it.id == e.id }) return
    val new = e.doubt == FolderEntry.NEW
    Text(if (new) "New. Check it" else "Compare", style = T.small.copy(fontWeight = FontWeight.Bold), color = C.amberText)
    val dayless = !new && state.dayless(e)
    val payCheck = e.kind == "number" || e.kind == "money" || e.label == "pay" || (e.kind == "step" && app.caboose.scan.Amounts.money(e.quote))
    Text(when {
        !new -> FolderWords.compare(state.from(e), dayless)
        !payCheck -> "This came from a ${state.from(e)} and is not confirmed. Check it before acting."
        else -> state.known(e)?.let { "Anybody can ask for this in a mail. Call them on the number from ${FolderWords.day(it.at)}: ${it.value}" } ?: app.caboose.folders.RowKinds.CHECK
    }, style = T.small, color = C.text2)
    // A day that stands nowhere in the source is a guess, so it is put right, not confirmed.
    if (does.open && !dayless) OutlineButton("This is right", Modifier.padding(top = 4.dp), spoken = "This is right: ${e.words} ${FolderState.shown(e)}") { does.sure(e) }
}

/** The numbers part: by booking on a trip, as one group elsewhere. Its own function, as FolderPage would be too large for the JVM. */
@Composable
private fun FolderNumbers(state: FolderState, trip: FolderTrip?, today: java.time.LocalDate, more: List<FolderEntry>, does: RowActs, chips: ChipState, takeOut: (FolderEntry) -> Unit, onHold: (String, List<MsgAction>) -> Unit) {
    val acts = NumberActs(rows = { r ->
        val e = r.entry; val own = e.kind == "number" || e.kind == "person"
        listOfNotNull(MsgAction(if (does.paper(e)) "Open the paper" else "Open the mail") { does.show(e) }.takeIf { e.source == FolderEntry.MAIL },
            MsgAction("Edit") { does.fix(e) }.takeIf { does.open },
            MsgAction("Take it out", danger = true) { takeOut(e) }.takeIf { does.open && own })
    }, show = does.show, doubt = { e -> Doubt(state, e, does) })
    val hold = { r: NumberLine, g: NumberGroup -> onHold(r.kind(g), acts.rows(r)) }
    if (trip != null) {
        val numbers = remember(state, trip, today) { TripNumbers.of(state, trip, today) }
        if (numbers.groups.isNotEmpty() || numbers.over.isNotEmpty() || numbers.loose != null) NumbersPart(TripNumbers.PART, numbers.groups, numbers.over, numbers.loose, chips, acts, hold)
    } else if (more.isNotEmpty()) NumbersPart("Numbers and people", listOf(TripNumbers.plain(state, more)), emptyList(), null, chips, acts, hold)
}

@Composable
private fun NumberRow(state: FolderState, e: FolderEntry, does: RowActs) {
    val ctx = LocalContext.current
    val call = e.label == "phone" && e.sure
    WithMenu(does.menu(e), "More for ${FolderWords.label(e)} ${e.value}") { row ->
        Column(row.opens(if (!e.sure) (if (does.paper(e)) "open its paper" else "open its mail") else if (call) "call" else "copy") { if (!e.sure) does.show(e) else if (call) dial(ctx, e.value) else copyText(ctx, e.value) }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(FolderWords.label(e), style = T.small, color = C.text2)
            Text(e.value, style = T.bold, color = C.text)
            Doubt(state, e, does)
        }
    }
}

/** With [before] it also says what it took the place of. */
@Composable
private fun TimelineRow(state: FolderState, e: FolderEntry, does: RowActs, before: Boolean = false) {
    val changed = state.changed(e); val old = if (before) state.before(e) else null
    WithMenu(does.menu(e), "More for ${e.words.ifBlank { FolderWords.label(e) }}") { row ->
        Column(if (e.said || e.source == FolderEntry.LETTER && !does.open) row.line() else row.opens(opening(e, does.paper(e))) { does.show(e) }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(FolderWords.came(e, does.paper(e)), style = T.small, color = C.text2)
            Text(e.words.ifBlank { FolderWords.label(e) }, style = T.bold, color = if (changed != null) C.text2 else C.text)
            val value = FolderWords.value(e)
            val now = FolderWords.now(changed, e); val over = FolderWords.over(changed, e); val ink = if (changed != null) C.text2 else C.text
            if (value.isNotEmpty()) Text(value, style = T.body, color = ink, textDecoration = if (over) TextDecoration.LineThrough else null, modifier = if (over) Modifier.semantics { contentDescription = "No longer: $value" } else Modifier)
            now?.let { Text("Now: $it", style = T.small, color = C.text2) }
            FolderWords.struck(old, e)?.let { Text(it, style = T.small, color = C.text2, textDecoration = TextDecoration.LineThrough, modifier = Modifier.semantics { contentDescription = "Before: $it" }) }
            Doubt(state, e, does)
        }
    }
}

/** A mail says something else than the person did. Theirs stands until they answer. */
@Composable
private fun AskRow(state: FolderState, same: Map<String, Boolean>, e: FolderEntry, onOpen: () -> Unit, onMine: () -> Unit, onTheirs: () -> Unit) {
    fun said(x: FolderEntry) = FolderWords.value(x).let { v -> if (v.isEmpty()) x.words else if (x.kind == "step") "${x.words}, ${v.replaceFirstChar(Char::lowercase)}" else listOf(x.words, v).filter { it.isNotBlank() }.joinToString(": ") }
    val mine = state.against(e, same); val from = state.mail(e)
    Column(Modifier.opens(if (from?.isPaper == true) "open its paper" else "open its mail", onOpen), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(if (mine != null) (if (mine.said) "You said" else "You wrote") else "You took this out", style = T.small, color = C.text2)
        Text(said(mine ?: e), style = T.bold, color = C.text)
        Text((from?.let { if (it.isPaper) PaperWords.from(it) else "${FolderWords.from(it)}, ${FolderWords.day(it.at)}" } ?: "A mail") + if (mine != null) "" else ", says it again", style = T.small, color = C.text2, modifier = Modifier.padding(top = 8.dp))
        if (mine != null) Text(said(e), style = T.bold, color = C.text)
    }
    ButtonPair(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
        OutlineButton(if (mine != null) "Keep mine" else "Leave it out", spoken = (if (mine != null) "Keep mine: " else "Leave it out: ") + said(mine ?: e), onClick = onMine)
        OutlineButton(if (mine != null) "Take theirs" else "Take it", spoken = (if (mine != null) "Take theirs: " else "Take it: ") + said(e), onClick = onTheirs)
    }
}

/** A mail that cancels a ticket without saying which: the tickets are the answers. It is asked once. */
@Composable
internal fun CancelAskRow(a: TicketCancel.Ask, onOpen: () -> Unit, onPick: (TicketCancel.Ticket?) -> Unit) {
    Column(Modifier.opens(if (a.mail.paper) "open its paper" else "open its mail", onOpen), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(TicketCancel.from(a.mail), style = T.small, color = C.text2)
        Text(TicketCancel.WHICH, style = T.bold, color = C.text)
    }
    Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        a.tickets.forEach { t -> OutlineButton(t.label, Modifier.fillMaxWidth(), spoken = "It cancels: ${t.label}") { onPick(t) } }
        OutlineButton(TicketCancel.NONE_OF_THESE, Modifier.fillMaxWidth(), spoken = "It cancels none of these") { onPick(null) }
    }
}

/** A rental that starts where and when another one ends: the return of that car, or another one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RentalAskRow(a: RentalEnd.Ask, mail: FolderMail?, onOpen: () -> Unit, onPick: (String) -> Unit) {
    Column(Modifier.opens(if (mail?.isPaper == true) "open its paper" else "open its mail", onOpen), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (mail != null) Text((if (mail.isPaper) "" else "Mail from ") + SourceLabel.of(mail, ZoneId.systemDefault()), style = T.small, color = C.text2)
        Text(RentalEnd.WHICH, style = T.bold, color = C.text)
        Text(a.line, style = T.body, color = C.text)
    }
    FlowRow(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlineButton(RentalEnd.IS_RETURN, evenButton()) { onPick(Leg.END) }
        OutlineButton(RentalEnd.OTHER_CAR, evenButton()) { onPick(Leg.OWN) }
    }
}

/** What is right in place of [e], or that it is not so at all. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FixSheet(e: FolderEntry, mail: FolderMail?, onClose: () -> Unit, onOut: () -> Unit, /** [mail] is under the lock though its folder is not. */ covered: Boolean = false, /** Shows the booking as it stands here for the calendar. */ onCalendar: ((FolderEntry) -> Unit)? = null, onSave: (FolderEntry) -> Unit) {
    val ctx = LocalContext.current; val shut = AppLockUi.hides(covered)
    val named = e.kind == "number" || e.kind == "person"; val plan = Leg.of(e); val dated = e.kind == "deadline" || e.kind == "appointment" || plan != null; val step = e.kind == "step"
    val isExpense = e.kind == "money" && (e.label == "paid" || FolderExpenses.parseInfo(e) != ExpenseInfo())
    val initialInfo = remember(e.id) { FolderExpenses.parseInfo(e) }
    var words by rememberSaveable(e.id) { mutableStateOf(if (plan != null) plan.title(e.words) else e.words) }
    var value by rememberSaveable(e.id) { mutableStateOf(e.value) }
    var label by rememberSaveable(e.id) { mutableStateOf(e.label) }
    var who by rememberSaveable(e.id) { mutableStateOf(e.who) }
    var due by rememberSaveable(e.id) { mutableStateOf(e.due) }
    var address by rememberSaveable(e.id) { mutableStateOf(plan?.from?.address.orEmpty()) }
    var expDay by rememberSaveable(e.id) { mutableStateOf(initialInfo.day.ifEmpty { Instant.ofEpochMilli(e.at).atZone(ZoneId.systemDefault()).toLocalDate().toString() }) }
    var paidWith by rememberSaveable(e.id) { mutableStateOf(initialInfo.paidWith) }
    /** The entry as it stands on the page. */
    fun changed(): FolderEntry {
        val nextPlan = when {
            plan != null -> PlanTime.of(plan.copy(name = words.trim().ifBlank { plan.name }, from = plan.from.copy(address = address.trim())), e.value, value.trim(), mail, ZoneId.systemDefault()).text
            isExpense -> FolderExpenses.encodeInfo(initialInfo.copy(day = expDay, merchant = words.trim(), paidWith = paidWith.trim()))
            else -> e.plan
        }
        return e.copy(plan = nextPlan, words = words.trim(), value = value.trim(), label = label, who = who, due = due)
    }
    fun day(now: String, set: (LocalDate) -> Unit) = (FolderCheck.date(now) ?: LocalDate.now()).let { d -> DatePickerDialog(ctx, { _, y, m, x -> set(LocalDate.of(y, m + 1, x)) }, d.year, d.monthValue - 1, d.dayOfMonth).show() }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Display("What is right?", 28)
                if (e.added) Text("You added this", style = T.small, color = C.text2)
                else if (e.said) Text(FolderWords.said(e), style = T.small, color = C.text2)
                if (mail != null && !shut && FolderCheck.find(mail.text, e.quote) != null) Text("${if (mail.isPaper) "The paper" else "The mail"} says: \"${e.quote}\"", style = T.small, color = C.text2)
                if (e.source == FolderEntry.LETTER && e.quote.isNotEmpty()) Text("From the letter: \"${e.quote}\"", style = T.small, color = C.text2)
                if (e.kind == "money" && e.doubt == FolderEntry.COMPARE && initialInfo.otherAmount.isNotEmpty()) {
                    Panel(border = C.amber, fill = C.amberBg) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Compare readings", style = T.bold, color = C.amberText)
                            Text("Server read ${e.value}; phone read ${initialInfo.otherAmount}", style = T.small, color = C.text)
                            ButtonPair {
                                OutlineButton("Use ${e.value}") { value = e.value }
                                OutlineButton("Use ${initialInfo.otherAmount}") { value = initialInfo.otherAmount }
                            }
                        }
                    }
                }
                if (plan != null) {
                    Stencil("Title"); Field(words, "Title", label = "Title") { words = it.replace("\n", " ") }
                    Stencil("Address"); Field(address, "Address", singleLine = false, label = "Address") { address = it.replace("\n", " ") }
                } else if (e.kind == "number" && label == "address") {
                    Stencil("Place"); Field(words, "Name", label = "Place") { words = it.replace("\n", " ") }
                } else if (isExpense) {
                    Stencil("Merchant"); Field(words, "Merchant", label = "Merchant") { words = it.replace("\n", " ") }
                } else if (!named) {
                    Stencil(if (step) "What to do" else "What it is"); Field(words, "Words", singleLine = false, label = "What it is") { words = it.replace("\n", " ") }
                }
                if (named || e.kind == "money") {
                    if (e.kind == "number") KindPick(label) { label = it }
                    // Of another kind the number is shown by its name, which the person may know better, such as the complaint ID.
                    if (e.kind == "number" && label !in FolderWords.kinds) { Stencil("Name"); Field(words, "Like: Claim number", label = "Name") { words = it.replace("\n", " ") } }
                    val title = when {
                        e.kind == "person" -> "Name"
                        e.kind == "money" -> "Amount"
                        e.kind == "number" && label == "address" -> "Address"
                        else -> "Number"
                    }
                    Stencil(title); Field(value, if (e.kind == "money") "89.00 EUR" else title, label = title) { value = it }
                }
                if (isExpense) {
                    val pickedDay = FolderCheck.date(expDay) ?: LocalDate.now()
                    Stencil("Day"); OutlineButton(FolderState.on(pickedDay), spoken = "Day, ${FolderState.on(pickedDay)}") { day(expDay) { d -> expDay = d.toString() } }
                    Stencil("Paid with"); Field(paidWith, "Card ending 4417", label = "Paid with") { paidWith = it.replace("\n", " ") }
                }
                if (step) {
                    Stencil("Whose turn"); Segmented(listOf("Yours", "Theirs"), if (who == "person") "Yours" else "Theirs") { who = if (it == "Yours") "person" else "them" }
                    Stencil("Last day"); ButtonPair {
                        (FolderCheck.date(due)?.let(FolderState::on) ?: "None").let { OutlineButton(it, spoken = "Last day, $it") { day(due) { d -> due = d.toString() } } }
                        if (due.isNotEmpty()) OutlineButton("No last day") { due = "" }
                    }
                }
                if (dated) {
                    val time = FolderCheck.time(value)
                    Stencil("Day"); ButtonPair {
                        (FolderCheck.date(value)?.let(FolderState::on) ?: "Choose a day").let { OutlineButton(if (plan == null) it else FolderCheck.date(value)?.let(TripFrame::short) ?: it, spoken = "Day, $it") { day(value) { d -> value = d.toString() + (time?.let { t -> "T$t" } ?: "") } } }
                        OutlineButton(time?.toString() ?: "Add time", spoken = "Time") {
                            val t0 = time ?: LocalTime.of(12, 0)
                            TimePickerDialog(ctx, { _, h, m -> value = value.take(10) + "T%02d:%02d".format(h, m) }, t0.hour, t0.minute, true).show()
                        }
                    }
                    if (plan != null && time != null) TextAction("No time", C.text2) { value = value.take(10) }
                    if (onCalendar != null && plan != null && FolderCheck.date(value) != null) OutlineButton("Add to your calendar") { onCalendar(changed()) }
                }
                Spacer(Modifier.height(2.dp))
            }
            val whole = when { e.kind == "money" -> FolderCheck.amount(value) != null; named -> value.isNotBlank(); dated -> FolderCheck.date(value) != null && words.isNotBlank(); else -> words.isNotBlank() }
            if (bigText()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Save", Modifier.fillMaxWidth(), enabled = whole) { onSave(changed()) }
                    OutlineButton("Take it out", Modifier.fillMaxWidth(), onClick = onOut)
                    OutlineButton("Cancel", Modifier.fillMaxWidth(), onClick = onClose)
                }
            } else {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ButtonPair {
                        OutlineButton("Take it out", Modifier.heightIn(min = 52.dp), onClick = onOut)
                        PrimaryButton("Save", enabled = whole) { onSave(changed()) }
                    }
                    TextAction("Cancel", C.text2, onClose)
                }
            }
        }
    }
}

/** What kind of number it is. A model takes one for another now and then. */
@Composable
private fun KindPick(label: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Stencil("Kind")
    Box {
        OutlineButton(FolderWords.kinds[label] ?: "Other", spoken = "Kind, ${FolderWords.kinds[label] ?: "Other"}") { open = true }
        DropdownMenu(open, { open = false }, shape = CardShape, containerColor = C.surface, tonalElevation = 0.dp, shadowElevation = 0.dp, border = BorderStroke(2.dp, C.edge)) {
            (FolderWords.kinds + ("other" to "Other")).forEach { (k, v) -> DropdownMenuItem(text = { Text(v, style = T.body, color = C.text) }, onClick = { open = false; onPick(k) }) }
        }
    }
}

internal fun copyText(ctx: Context, text: String) {
    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", text))
    // Newer versions of Android say it themselves.
    if (android.os.Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(ctx, "Copied", android.widget.Toast.LENGTH_SHORT).show()
}

/** The line when an old picture was looked at again, with Undo. */
@Composable
internal fun RelookNote(id: Long, mails: List<FolderMail>, closed: Boolean) {
    if (closed) return
    val n = remember(mails) { mails.filter { it.isPaper && it.photoBy == app.caboose.scan.PictureLook.BY_OLD && it.place == FolderMail.IN }.distinctBy { it.file }.size }
    if (n == 0) return
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    RelookLine(if (n == 1) "Some words on an older picture no longer count here." else "Some words on $n older pictures no longer count here.") {
        scope.launch { withContext(Dispatchers.IO) { FolderDesk.work(ctx).undoOldLook(id) } }
    }
}

/** The line when an old picture was looked at again, with Undo. At the largest text the button stands under the words on a solid ground. */
@Composable
internal fun RelookLine(said: String, onUndo: () -> Unit) {
    val large = bigText() || LocalDensity.current.fontScale > 1.3f
    Panel(Modifier.fillMaxWidth(), border = C.inv, fill = C.inv) {
        if (large) Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(said, style = T.body, color = C.onInv)
            TextAction("Undo", C.onInv) { onUndo() }
        } else Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(said, style = T.body, color = C.onInv, modifier = Modifier.weight(1f).padding(start = 4.dp, end = 6.dp))
            TextAction("Undo", C.onInv) { onUndo() }
        }
    }
}

/** The dialer opens with the number, and the person taps Call there. */
internal fun dial(ctx: Context, number: String) { if (!ShareFiles.start(ctx, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)), false)) copyText(ctx, number) }

/** The copy of a mail, at [quote]. Its links are words here and lead nowhere. */
@Composable
private fun MailPage(m: FolderMail, quote: String, mailEntries: List<FolderEntry>, files: List<FolderFile>, onFile: (FolderFile) -> Unit, onTake: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scroll = rememberScrollState(); val mark = C.amberBg
    val at = remember(m.id, quote) { FolderCheck.find(m.text, quote) }
    var laid by remember { mutableStateOf<TextLayoutResult?>(null) }; var top by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(laid != null, at) { val l = laid; if (l != null && at != null) scroll.scrollTo((top + l.getLineTop(l.getLineForOffset(at.first)) - l.size.width / 4).toInt().coerceAtLeast(0)) }
    val kind = m.photoKind
    val picture = if (m.isPaper) files.firstOrNull { it.mime.startsWith("image/", true) } else null
    val shownName = FolderPapers.title(m) ?: m.subject.ifBlank { if (m.isPaper) "Paper" else "No subject" }
    val noWords = m.isPaper && !app.caboose.scan.PictureLook.usesWords(kind)
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar(if (m.isPaper) app.caboose.scan.PictureLook.pageName(kind) else "Mail", calm = true, leading = { IconBtn(Ic.Back, "Back to the folder", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (picture != null) {
                val file = FolderFiles.file(ctx, picture)
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.bg), contentAlignment = Alignment.Center) {
                    FileImage(file.path, Modifier.fillMaxWidth(), 1800, desc = if (noWords) m.shows.ifBlank { "Picture" } else shownName, ground = C.bg)
                }
            }
            Column {
                Text(shownName, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
                if (m.isPaper) Text(PaperWords.from(m), style = T.bold, color = C.text) else {
                    Text(FolderWords.from(m), style = T.bold, color = C.text)
                    Text(app.caboose.mail.MailCard.breakable(m.sender), style = T.small, color = C.text2)
                    Text(FolderWords.day(m.at), style = T.small, color = C.text2)
                }
                if (m.place == FolderMail.WAITS) Text(FolderWords.why(m), style = T.small, color = C.amberText)
            }
            val poor = m.isPaper && m.reader == app.caboose.scan.Reader.POOR
            if (poor) {
                Text("The phone could not read this picture well, so its words are not shown. Nothing was made from it.", style = T.body, color = C.text)
                PrimaryButton("Take it again", Modifier.fillMaxWidth(), onClick = onTake)
            } else if (m.isPaper && !noWords && !FolderWords.notLookedAt(m)) {
                app.caboose.scan.Reader.line(m.reader)?.let { Text(it, style = T.small, color = C.text2) }
                Text("These are the words that ${if (m.reader == app.caboose.scan.Reader.SERVER) "were" else "the phone"} read in it. A letter of a photo can be misread.", style = T.small, color = C.text2)
            }
            if (files.isNotEmpty() && !noWords) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { files.forEach { x -> FileAction(x, named = true, onFile) } }
            if (picture == null && noWords) Text(m.shows.ifBlank { "Picture" }, style = T.body, color = C.text)
            if (quote.isNotEmpty() && at == null) Text(FolderWords.missing(m, quote), style = T.body, color = C.amberText)
            if (!poor && !m.isPaper) MailLookView(m, mailEntries, quote) { mark ->
                val hit = remember(m.id, mark) { FolderCheck.find(m.text, mark) }
                SelectionContainer { Text(buildAnnotatedString { append(m.text.ifBlank { "This mail has no text." }); hit?.let { addStyle(SpanStyle(background = C.amberBg, fontWeight = FontWeight.Bold), it.first, it.last + 1) } }, style = T.body, color = C.text) }
            }
            if (!poor && m.isPaper && !noWords) SelectionContainer(Modifier.onGloballyPositioned { top = it.positionInParent().y }) {
                Text(buildAnnotatedString { append(FolderWords.paperText(m)); at?.let { addStyle(SpanStyle(background = mark, fontWeight = FontWeight.Bold), it.first, it.last + 1) } }, style = T.body, color = C.text, onTextLayout = { laid = it })
            }
        }
    }
}
