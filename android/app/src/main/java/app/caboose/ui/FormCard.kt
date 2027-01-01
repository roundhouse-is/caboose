package app.caboose.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Message
import app.caboose.data.PersonLanguage
import app.caboose.forms.*
import app.caboose.scan.Spot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Capped heading for form cards and sheets so headings stop growing before body text at largest text. */
@Composable
private fun FormHeading(text: String, sizeSp: Int = 20, modifier: Modifier = Modifier) {
    val sp = Adaptive.headingSp(sizeSp, LocalConfiguration.current.fontScale)
    Text(
        text,
        style = T.bold.copy(fontSize = sp.sp, lineHeight = (sp + 6f).sp),
        color = C.text,
        modifier = modifier.semantics { heading() },
    )
}

/** Where a new form comes from, opened from the **Fill a form** row in the + menu or Add page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormCaptureSheet(
    temporary: Boolean,
    onClose: () -> Unit,
    onCamera: () -> Unit,
    onPhotos: () -> Unit,
    onPdf: () -> Unit,
    title: String = FormSay.CAPTURE_TITLE,
) = ModalBottomSheet(
    onDismissRequest = onClose,
    sheetState = wholeSheet(),
    containerColor = C.bg,
    contentColor = C.text,
    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .navigationBarsPadding()
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FormHeading(title, 18)
        if (temporary) {
            PaperLine(FormSay.TEMPORARY_NOTICE, C.amber)
        }
        Text(FormSay.CAPTURE_HINT, style = T.body, color = C.text)
        PrimaryButton(FormSay.CAPTURE_CAMERA, Modifier.fillMaxWidth()) { onClose(); onCamera() }
        OutlineButton(FormSay.CAPTURE_PHOTOS, Modifier.fillMaxWidth()) { onClose(); onPhotos() }
        OutlineButton(FormSay.CAPTURE_PDF, Modifier.fillMaxWidth()) { onClose(); onPdf() }
        Text(FormSay.CAPTURE_PRIVACY, style = T.small, color = C.text2)
    }
}

/**
 * The chat card for one paper or PDF form. Matches the approved design: header, counts in words
 * plus segmented bar, optional split-pane photo beside cards on wide/landscape windows, fields in
 * printed order with crop, lamp+word state, translated label + printed original, answer, source,
 * and at most 3 actions per card.
 */
@Composable
fun FormCardRow(
    m: Message,
    desk: FormDesk,
    temporary: Boolean,
    snack: SnackbarHostState? = null,
    onChooseModel: () -> Unit = {},
    onOpenCameraForRetake: ((String) -> Unit)? = null,
    onOpenAddPage: (() -> Unit)? = null,
) {
    val note = remember(m.content) { FormNote.of(m) } ?: return
    val dir = remember(m.mediaPath) { m.mediaPath?.substringBeforeLast('/') }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val settings by desk.settings.collectAsStateWithLifecycle()
    val appLanguage = PersonLanguage.name(settings)
    var requestedLang by rememberSaveable(m.id) { mutableStateOf("") }
    val activelyTranslating = note.translationProgress != null && !note.translationProgress.stopped
    LaunchedEffect(m.id, note.extractionDone, note.setLanguage, appLanguage, activelyTranslating) {
        if (
            note.extractionDone &&
            !activelyTranslating &&
            !FormRules.sameLanguage(note.setLanguage, appLanguage) &&
            !FormRules.sameLanguage(requestedLang, appLanguage)
        ) {
            requestedLang = appLanguage
            desk.switchLanguage(m, appLanguage)
        }
    }

    var detailFieldId by rememberSaveable(m.id) { mutableStateOf<String?>(null) }
    var editFieldId by rememberSaveable(m.id) { mutableStateOf<String?>(null) }
    var teachFieldId by rememberSaveable(m.id) { mutableStateOf<String?>(null) }
    var selectedFieldId by rememberSaveable(m.id) { mutableStateOf(note.fields.firstOrNull()?.id) }
    var returnFocusId by remember { mutableStateOf<String?>(null) }
    var pendingRetakeId by rememberSaveable(m.id) { mutableStateOf<String?>(null) }

    val addPagePhotos = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(FormNote.MAX_PAGES),
    ) { uris ->
        if (uris.isNotEmpty()) desk.addPages(m, uris)
    }
    val retakePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        val fid = pendingRetakeId
        pendingRetakeId = null
        if (uri != null && fid != null) desk.retakeField(m, fid, uri)
    }

    fun copyPlain(value: String, fieldId: String?) {
        app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.COPY, temporary || note.temporary)
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("form field", value))
        view.announceForAccessibility(FormSay.copiedAnnouncement(value))
        if (fieldId != null) desk.copyField(m, fieldId)
    }

    fun openEdit(f: FormField) {
        val isNewTyped = f.value.isBlank() && f.sourceKind == FormSourceKind.None && f.state != FormState.AlreadyWritten
        if (isNewTyped && !(temporary || note.temporary)) teachFieldId = f.id
        else editFieldId = f.id
    }

    fun openAddPage() {
        if (onOpenAddPage != null) onOpenAddPage()
        else addPagePhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    val counts = remember(note.fields) { FormRules.counts(note.fields) }
    val missingPages = remember(note.pages, note.totalPages) { FormRules.missingPages(note) }
    val failedPages = remember(note.pages) { note.pages.filter { it.failed } }
    val hasTranslation = remember(note.fields, note.setLanguage) { FormRules.hasAnyTranslation(note.fields, note.setLanguage) }
    val win = rememberWin()
    val splitLayout = win.widthDp >= Adaptive.MEDIUM_DP && !win.bigFont && note.pages.any { it.file.isNotEmpty() && !it.failed }

    val detailField = detailFieldId?.let { id -> note.fields.firstOrNull { it.id == id } }
    val editField = editFieldId?.let { id -> note.fields.firstOrNull { it.id == id } }
    val teachField = teachFieldId?.let { id -> note.fields.firstOrNull { it.id == id } }

    FormReviewBody(
        note = note,
        dir = dir,
        counts = counts,
        missingPages = missingPages,
        failedPages = failedPages,
        hasTranslation = hasTranslation,
        temporary = temporary || note.temporary,
        splitLayout = splitLayout,
        selectedFieldId = selectedFieldId,
        returnFocusId = returnFocusId,
        onReturnFocusConsumed = { returnFocusId = null },
        onSelectField = { selectedFieldId = it },
        onOpenDetail = { id ->
            selectedFieldId = id
            detailFieldId = id
        },
        onCopyField = { f -> copyPlain(f.value, f.id) },
        onConfirmAndCopy = { f ->
            copyPlain(f.value, null)
            desk.confirmAndCopy(m, f.id)
        },
        onEditField = ::openEdit,
        onNotSure = { f -> desk.notSure(m, f.id) },
        onRetake = { f ->
            if (onOpenCameraForRetake != null) {
                onOpenCameraForRetake(f.id)
            } else {
                pendingRetakeId = f.id
                retakePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        },
        onMarkDone = { f -> desk.markDone(m, f.id) },
        onPickChild = { f, c -> desk.pickChild(m, f.id, c) },
        onAddPage = ::openAddPage,
        onToggleOriginal = { desk.toggleOriginal(m) },
        onRetry = { desk.retry(m, onlyPage = null) },
        onRetryPage = { pageNum -> desk.retry(m, onlyPage = pageNum) },
        onRetryField = { f -> desk.retryField(m, f.id) },
        onCancelTranslation = { desk.cancelTranslation(m) },
        onDownloadPack = { prompt -> desk.downloadLanguagePack(m, prompt) },
        onDismissPack = { prompt -> desk.dismissLanguagePack(m, prompt) },
        onChooseModel = onChooseModel,
        onSplitBatch = { desk.splitBatch(m) },
        onCopyAllReady = {
            val joined = FormRules.copyAllReadyText(note.fields, note.setLanguage, note.showOriginal)
            if (joined.isNotBlank()) {
                app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.COPY, temporary || note.temporary)
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("form fields", joined))
                view.announceForAccessibility(FormSay.copiedAnnouncement("${counts.ready} ready fields"))
                desk.copyAllReady(m)
                desk.tell("Copied ${counts.ready} ready fields.")
            }
        },
        onSaveFilledCopy = { desk.saveFilledCopy(m) },
        onShareSavedCopy = { desk.shareSavedCopy(m) },
    )

    if (detailField != null) {
        FormFieldDetailSheet(
            note = note,
            field = detailField,
            dir = dir,
            onClose = {
                val prev = detailField.id
                detailFieldId = null
                returnFocusId = prev
            },
            onToggleOriginal = { desk.toggleOriginal(m) },
            onCopy = { copyPlain(detailField.value, detailField.id) },
            onConfirmAndCopy = {
                copyPlain(detailField.value, null)
                desk.confirmAndCopy(m, detailField.id)
            },
            onEdit = {
                detailFieldId = null
                openEdit(detailField)
            },
            onNotSure = {
                val prev = detailField.id
                desk.notSure(m, detailField.id)
                detailFieldId = null
                returnFocusId = prev
            },
            onRetake = {
                detailFieldId = null
                if (onOpenCameraForRetake != null) onOpenCameraForRetake(detailField.id)
                else {
                    pendingRetakeId = detailField.id
                    retakePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            },
            onMarkDone = {
                desk.markDone(m, detailField.id)
            },
            onPickChild = { c ->
                desk.pickChild(m, detailField.id, c)
            },
            onAddPage = {
                detailFieldId = null
                openAddPage()
            },
        )
    }

    if (editField != null) {
        FormEditSheet(
            note = note,
            field = editField,
            temporary = temporary || note.temporary,
            onClose = {
                val prev = editField.id
                editFieldId = null
                returnFocusId = prev
            },
            onSave = { value, rememberNow ->
                editFieldId = null
                if (value.isNotBlank()) copyPlain(value, null)
                desk.edit(m, editField.id, value, remember = rememberNow, markCopied = value.isNotBlank()) { msg, undo ->
                    if (snack != null) {
                        scope.launch {
                            if (snack.offerUndo(ctx, msg)) undo()
                        }
                    } else {
                        desk.tell(msg)
                    }
                }
                returnFocusId = editField.id
            },
        )
    }

    if (teachField != null) {
        FormTeachSheet(
            note = note,
            field = teachField,
            onClose = {
                val prev = teachField.id
                teachFieldId = null
                returnFocusId = prev
            },
            onNotNow = { typed ->
                val prev = teachField.id
                teachFieldId = null
                if (typed.isNotBlank()) {
                    copyPlain(typed, null)
                    desk.edit(m, teachField.id, typed, remember = false, markCopied = true)
                }
                returnFocusId = prev
            },
            onKeep = { typed ->
                val prev = teachField.id
                teachFieldId = null
                if (typed.isNotBlank()) {
                    copyPlain(typed, null)
                    desk.edit(m, teachField.id, typed, remember = true, markCopied = true) { msg, undo ->
                        if (snack != null) {
                            scope.launch {
                                if (snack.offerUndo(ctx, msg)) undo()
                            }
                        } else {
                            desk.tell(msg)
                        }
                    }
                }
                returnFocusId = prev
            },
        )
    }
}

/** Pure stateless body so UI and shot tests can render every state directly without a ViewModel. */
@Composable
fun FormReviewBody(
    note: FormNote,
    dir: String?,
    counts: FormCounts,
    missingPages: List<Int>,
    failedPages: List<FormPage>,
    hasTranslation: Boolean,
    temporary: Boolean,
    splitLayout: Boolean,
    selectedFieldId: String?,
    returnFocusId: String? = null,
    onReturnFocusConsumed: () -> Unit = {},
    onSelectField: (String) -> Unit = {},
    onOpenDetail: (String) -> Unit = {},
    onCopyField: (FormField) -> Unit = {},
    onConfirmAndCopy: (FormField) -> Unit = {},
    onEditField: (FormField) -> Unit = {},
    onNotSure: (FormField) -> Unit = {},
    onRetake: (FormField) -> Unit = {},
    onMarkDone: (FormField) -> Unit = {},
    onPickChild: (FormField, FormCandidate) -> Unit = { _, _ -> },
    onAddPage: () -> Unit = {},
    onToggleOriginal: () -> Unit = {},
    onRetry: () -> Unit = {},
    onRetryPage: (Int) -> Unit = {},
    onRetryField: (FormField) -> Unit = {},
    onCancelTranslation: () -> Unit = {},
    onDownloadPack: (FormLanguagePackPrompt) -> Unit = {},
    onDismissPack: (FormLanguagePackPrompt) -> Unit = {},
    onChooseModel: () -> Unit = {},
    onSplitBatch: () -> Unit = {},
    onCopyAllReady: () -> Unit = {},
    onSaveFilledCopy: () -> Unit = {},
    onShareSavedCopy: () -> Unit = {},
) {
    val big = bigText()
    val canSave = remember(note.fields) { FormRules.canSaveFilledCopy(note.fields) }
    val selectedField = note.fields.firstOrNull { it.id == selectedFieldId } ?: note.fields.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = gutter())
            .clip(CardShape)
            .background(C.surface)
            .border(2.dp, C.edge, CardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FormHeading(note.title, 18)
            Text(
                FormSay.pagesMeta(note.sourceKind, note.totalPages) +
                    if (note.extractionDone) " \u00B7 Layout cached" else "",
                style = T.small,
                color = C.text2,
            )
            val sourceHeader = FormSay.headerSource(note.translationSource)
            if (sourceHeader.isNotBlank()) {
                val subtitleLine = buildString {
                    if (note.subtitle.isNotBlank()) append(note.subtitle).append(". ")
                    append(sourceHeader)
                    append('.')
                    if (note.onDeviceHint) append(' ').append(FormSay.ON_DEVICE_CAVEAT)
                }
                Text(subtitleLine, style = T.small, color = C.text2)
            } else if (note.subtitle.isNotBlank()) {
                Text(
                    "${note.subtitle}. ${note.fields.size} ${if (note.fields.size == 1) "field" else "fields"}, in printed order.",
                    style = T.small,
                    color = C.text2,
                )
            }
        }

        FormReviewNotices(
            note = note,
            counts = counts,
            missingPages = missingPages,
            failedPages = failedPages,
            hasTranslation = hasTranslation,
            temporary = temporary,
            onToggleOriginal = onToggleOriginal,
            onAddPage = onAddPage,
            onRetryPage = onRetryPage,
            onChooseModel = onChooseModel,
            onRetry = onRetry,
            onCancelTranslation = onCancelTranslation,
            onDownloadPack = onDownloadPack,
            onDismissPack = onDismissPack,
            onSplitBatch = onSplitBatch,
        )

        val fieldListContent: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                note.fields.forEach { raw ->
                    val f = FormRules.enforcePrivacy(raw)
                    FormFieldCard(
                        note = note,
                        field = f,
                        dir = dir,
                        showCropInsideCard = !splitLayout,
                        selected = splitLayout && selectedField?.id == f.id,
                        focusOnReturn = returnFocusId == f.id,
                        onReturnFocusConsumed = onReturnFocusConsumed,
                        onOpenDetail = { onOpenDetail(f.id) },
                        onSelect = { onSelectField(f.id) },
                        onCopy = { onCopyField(f) },
                        onConfirmAndCopy = { onConfirmAndCopy(f) },
                        onEdit = { onEditField(f) },
                        onNotSure = { onNotSure(f) },
                        onRetake = { onRetake(f) },
                        onMarkDone = { onMarkDone(f) },
                        onRetryField = { onRetryField(f) },
                        onPickChild = { c -> onPickChild(f, c) },
                        onAddPage = onAddPage,
                    )
                }
            }
        }

        if (splitLayout) {
            val activePage = note.pages.firstOrNull { it.number == (selectedField?.page ?: 1) && it.file.isNotEmpty() }
                ?: note.pages.firstOrNull { it.file.isNotEmpty() && !it.failed }
            val paneH = (LocalConfiguration.current.screenHeightDp.dp - 160.dp).coerceIn(280.dp, 640.dp)
            Row(
                Modifier.fillMaxWidth().height(paneH),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(Modifier.weight(0.46f).fillMaxHeight()) {
                    FormPagePreview(
                        page = activePage,
                        dir = dir,
                        highlight = selectedField?.spot?.takeUnless { selectedField.state == FormState.Locked },
                    )
                }
                Box(Modifier.weight(0.54f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    fieldListContent()
                }
            }
        } else {
            fieldListContent()
        }

        FormReviewBottomActions(note, counts, temporary, big, canSave, onCopyAllReady, onSaveFilledCopy, onShareSavedCopy)
    }
}

@Composable
private fun FormReviewBottomActions(
    note: FormNote,
    counts: FormCounts,
    temporary: Boolean,
    big: Boolean,
    canSave: Boolean,
    onCopyAllReady: () -> Unit,
    onSaveFilledCopy: () -> Unit,
    onShareSavedCopy: () -> Unit,
) {
    val hasSavedPdf = note.savedPdfFile.isNotEmpty() && note.savedPdfName.isNotEmpty()
    if (hasSavedPdf) {
        Text(
            if (temporary) FormSay.COPY_READY_TEMP else "${FormSay.COPY_SAVED_PREFIX}${note.savedPdfName}",
            style = T.small,
            color = C.text2,
        )
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (big) {
            if (counts.ready > 0) {
                PrimaryButton(FormSay.copyReadyLabel(counts.ready), Modifier.fillMaxWidth(), onClick = onCopyAllReady)
            }
            if (hasSavedPdf) {
                OutlineButton(FormSay.SHARE_COPY, Modifier.fillMaxWidth(), onClick = onShareSavedCopy)
            } else {
                OutlineButton(FormSay.SAVE_FILLED_COPY, Modifier.fillMaxWidth(), enabled = canSave, onClick = onSaveFilledCopy)
            }
        } else {
            ButtonPair(gap = 8.dp, even = false) {
                if (hasSavedPdf) {
                    OutlineButton(FormSay.SHARE_COPY, onClick = onShareSavedCopy)
                } else {
                    OutlineButton(FormSay.SAVE_FILLED_COPY, enabled = canSave, onClick = onSaveFilledCopy)
                }
                if (counts.ready > 0) {
                    PrimaryButton(FormSay.copyReadyLabel(counts.ready), onClick = onCopyAllReady)
                }
            }
        }
    }
}

@Composable
private fun FormReviewNotices(
    note: FormNote,
    counts: FormCounts,
    missingPages: List<Int>,
    failedPages: List<FormPage>,
    hasTranslation: Boolean,
    temporary: Boolean,
    onToggleOriginal: () -> Unit,
    onAddPage: () -> Unit,
    onRetryPage: (Int) -> Unit,
    onChooseModel: () -> Unit,
    onRetry: () -> Unit,
    onCancelTranslation: () -> Unit,
    onDownloadPack: (FormLanguagePackPrompt) -> Unit,
    onDismissPack: (FormLanguagePackPrompt) -> Unit,
    onSplitBatch: () -> Unit,
) {
    if (temporary) {
        Row(
            Modifier.fillMaxWidth().clip(CardShape).background(C.amberBg).padding(10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.padding(top = 5.dp)) { Lamp(C.amber) }
            Text(FormSay.TEMPORARY_NOTICE, style = T.small, color = C.text)
        }
    }
    FormCountsBar(counts)
    if (hasTranslation) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
            Chip(
                text = if (note.showOriginal) FormSay.SHOW_TRANSLATION else FormSay.SHOW_ORIGINAL,
                on = note.showOriginal,
                onClick = onToggleOriginal,
            )
        }
    }
    note.splitBatch?.let { split ->
        Column(
            Modifier.fillMaxWidth().clip(CardShape).background(C.amberBg).border(2.dp, C.amber, CardShape).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(split.question, style = T.bold, color = C.text)
            Text(
                "${split.firstTitle} (pages ${split.firstPages.joinToString(", ")}) and ${split.secondTitle} (pages ${split.secondPages.joinToString(", ")}).",
                style = T.small,
                color = C.text,
            )
            PrimaryButton(FormSay.SPLIT_BOTH, Modifier.fillMaxWidth(), onClick = onSplitBatch)
        }
    }
    if (missingPages.isNotEmpty()) {
        Column(
            Modifier.fillMaxWidth().clip(CardShape).background(C.amberBg).border(2.dp, C.amber, CardShape).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.padding(top = 5.dp)) { Lamp(C.amber) }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(FormSay.missingPageBanner(missingPages, note.totalPages), style = T.bold, color = C.text)
                    Text("Some fields may be missing.", style = T.small, color = C.text)
                }
            }
            OutlineButton(FormSay.ADD_PAGE, Modifier.fillMaxWidth(), onClick = onAddPage)
        }
    }
    failedPages.forEach { fp ->
        Column(
            Modifier.fillMaxWidth().clip(CardShape).background(C.redBg).border(2.dp, C.accent, CardShape).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(FormSay.failedPageLine(fp.number), style = T.bold, color = C.text)
            OutlineButton(FormSay.READ_THAT_PAGE_AGAIN, Modifier.fillMaxWidth()) { onRetryPage(fp.number) }
        }
    }
    if (note.serverState == FormServerState.Away || note.serverState == FormServerState.NoModel || note.serverState == FormServerState.Truncated) {
        FormServerNotice(note, onChooseModel, onRetry)
    }
    note.packPrompt?.let { prompt ->
        FormLanguagePackNotice(prompt, onDownloadPack, onDismissPack)
    }
    val progress = note.translationProgress
    if (progress != null) {
        FormTranslationProgressStrip(progress, onCancelTranslation, onRetry)
    } else if (note.serverState == FormServerState.Ok) {
        val flagged = remember(note.fields, note.setLanguage, note.translations, note.translationProgress) {
            FormTranslate.flaggedCount(note)
        }
        if (flagged > 0) {
            Column(
                Modifier.fillMaxWidth().clip(CardShape).background(C.surface2).border(1.dp, C.edge, CardShape).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(FormSay.missingLabelsTitle(flagged), style = T.bold, color = C.text)
                    Text(FormSay.MISSING_LABELS_DETAIL, style = T.small, color = C.text2)
                }
                OutlineButton(FormSay.TRANSLATE_AGAIN, Modifier.fillMaxWidth(), onClick = onRetry)
            }
        }
    }
}

@Composable
private fun FormTranslationProgressStrip(
    progress: FormTranslationProgress,
    onCancel: () -> Unit,
    onTranslateAgain: () -> Unit,
) {
    val big = bigText()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(C.surface2)
            .border(1.dp, C.edge, CardShape)
            .padding(12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (progress.stopped) {
            Text(FormSay.stoppedBanner(progress.keptFields, progress.totalTranslatable), style = T.bold, color = C.text)
            OutlineButton(FormSay.TRANSLATE_AGAIN, Modifier.fillMaxWidth(), onClick = onTranslateAgain)
        } else {
            val headingText = if (progress.updating) {
                FormSay.UPDATING_TRANSLATIONS
            } else {
                FormSay.translatingProgress(progress.doneBatches, progress.totalBatches)
            }
            val detailText = if (progress.updating) {
                FormSay.updatingDetail((progress.totalFields - progress.doneFields).coerceAtLeast(1))
            } else {
                FormSay.translatingReadyDetail(progress.doneFields, progress.totalFields)
            }
            if (big) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(headingText, style = T.bold, color = C.text)
                    Text(detailText, style = T.small, color = C.text2)
                }
                OutlineButton(FormSay.CANCEL, Modifier.fillMaxWidth(), onClick = onCancel)
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(headingText, style = T.bold, color = C.text)
                        Text(detailText, style = T.small, color = C.text2)
                    }
                    OutlineButton(FormSay.CANCEL, onClick = onCancel)
                }
            }
        }
    }
}

@Composable
private fun FormLanguagePackNotice(
    prompt: FormLanguagePackPrompt,
    onDownload: (FormLanguagePackPrompt) -> Unit,
    onDismiss: (FormLanguagePackPrompt) -> Unit,
) {
    val big = bigText()
    Column(
        Modifier.fillMaxWidth().clip(CardShape).background(C.surface2).border(1.dp, C.edge, CardShape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(FormSay.PACK_PROMPT_TITLE, style = T.bold, color = C.text)
        Text(FormSay.packPromptBody(prompt.language), style = T.small, color = C.text2)
        if (big) {
            PrimaryButton(FormSay.getLanguageButton(prompt.language), Modifier.fillMaxWidth()) { onDownload(prompt) }
            OutlineButton(FormSay.NOT_NOW, Modifier.fillMaxWidth()) { onDismiss(prompt) }
        } else {
            ButtonPair(gap = 8.dp, even = false) {
                OutlineButton(FormSay.NOT_NOW) { onDismiss(prompt) }
                PrimaryButton(FormSay.getLanguageButton(prompt.language)) { onDownload(prompt) }
            }
        }
    }
}

@Composable
private fun FormServerNotice(note: FormNote, onChooseModel: () -> Unit, onRetry: () -> Unit) {
    val printedLang = note.pages.firstOrNull { it.language.isNotBlank() }?.language.orEmpty()
    val totalTranslatable = remember(note.fields, note.setLanguage) {
        FormTranslate.translatableFields(note.fields, note.setLanguage).size
    }
    val savedCount = remember(note.fields, note.setLanguage, note.translations) {
        val cache = note.translations[FormTranslate.languageKey(note.setLanguage)].orEmpty()
        cache.values.count { it.status == TranslationStatus.Ready }
    }
    Column(
        Modifier.fillMaxWidth().clip(CardShape).background(C.amberBg).border(2.dp, C.amber, CardShape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (note.serverState) {
            FormServerState.NoModel -> {
                Text(FormSay.noModel(printedLang), style = T.bold, color = C.text)
                if (note.fields.isNotEmpty()) Text(FormSay.phoneReadHeader(note.fields.size), style = T.small, color = C.text2)
                PrimaryButton(FormSay.CHOOSE_A_MODEL, Modifier.fillMaxWidth(), onClick = onChooseModel)
            }
            FormServerState.Truncated -> {
                Text(FormSay.TRUNCATED_TITLE, style = T.bold, color = C.text)
                Text(FormSay.serverTruncated(savedCount, totalTranslatable, printedLang), style = T.small, color = C.text2)
                OutlineButton(FormSay.TRANSLATE_AGAIN, Modifier.fillMaxWidth(), onClick = onRetry)
            }
            else -> {
                Text(FormSay.serverAway(printedLang), style = T.bold, color = C.text)
                if (note.fields.isNotEmpty()) Text(FormSay.phoneReadHeader(note.fields.size), style = T.small, color = C.text2)
                PrimaryButton(FormSay.TRY_AGAIN, Modifier.fillMaxWidth(), onClick = onRetry)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormCountsBar(counts: FormCounts) {
    val spoken = FormSay.countsSpoken(counts)
    Column(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val parts = buildList {
            if (counts.ready > 0) add(Triple("${counts.ready} ready", C.green, counts.ready))
            if (counts.check > 0) add(Triple("${counts.check} to check", C.amber, counts.check))
            if (counts.byHand > 0) add(Triple("${counts.byHand} by hand", C.edge, counts.byHand))
            if (counts.done > 0) add(Triple("${counts.done} done", C.green, counts.done))
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            parts.forEach { (text, color, _) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Lamp(color, 8.dp)
                    Text(text, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text)
                }
            }
        }
        if (counts.total > 0) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(PillShape)
                    .background(C.surface2)
                    .clearAndSetSemantics {},
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                parts.forEach { (_, color, n) ->
                    Box(
                        Modifier
                            .weight(n.toFloat())
                            .fillMaxHeight()
                            .background(color),
                    )
                }
            }
        }
    }
}

@Composable
private fun FormPagePreview(page: FormPage?, dir: String?, highlight: Spot?) {
    val path = page?.file?.takeIf { it.isNotEmpty() && dir != null }?.let { "$dir/$it" }
    val bmp by produceState<Bitmap?>(null, path) {
        value = if (path == null) null else withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(path) }.getOrNull() }
    }
    val shape = CardShape
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(C.bg)
            .border(2.dp, C.edge, shape),
    ) {
        val image = bmp
        if (image != null) {
            val ratio = (image.width.toFloat() / image.height.coerceAtLeast(1).toFloat()).coerceIn(0.55f, 1.8f)
            Box(Modifier.fillMaxWidth().aspectRatio(ratio)) {
                Image(
                    image.asImageBitmap(),
                    contentDescription = "Page ${page?.number ?: 1} of the form",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
                if (highlight != null) {
                    val accent = C.amber
                    Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
                        drawRect(
                            color = accent,
                            topLeft = Offset(highlight.left * size.width, highlight.top * size.height),
                            size = Size(
                                ((highlight.right - highlight.left) * size.width).coerceAtLeast(4f),
                                ((highlight.bottom - highlight.top) * size.height).coerceAtLeast(4f),
                            ),
                            style = Stroke(width = 3.dp.toPx()),
                        )
                    }
                }
            }
        } else {
            Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                Text("Page ${page?.number ?: 1}", style = T.small, color = C.text2)
            }
        }
    }
}

@Composable
private fun FormFieldCard(
    note: FormNote,
    field: FormField,
    dir: String?,
    showCropInsideCard: Boolean,
    selected: Boolean,
    focusOnReturn: Boolean,
    onReturnFocusConsumed: () -> Unit,
    onOpenDetail: () -> Unit,
    onSelect: () -> Unit,
    onCopy: () -> Unit,
    onConfirmAndCopy: () -> Unit,
    onEdit: () -> Unit,
    onNotSure: () -> Unit,
    onRetake: () -> Unit,
    onMarkDone: () -> Unit,
    onRetryField: () -> Unit,
    onPickChild: (FormCandidate) -> Unit,
    onAddPage: () -> Unit,
) {
    val big = bigText()
    val cardFocus = remember { FocusRequester() }
    LaunchedEffect(focusOnReturn) {
        if (focusOnReturn) {
            runCatching { cardFocus.requestFocus() }
            onReturnFocusConsumed()
        }
    }

    var copied by remember(field.id, field.value) { mutableStateOf(false) }
    var copyTicks by remember(field.id) { mutableIntStateOf(0) }
    LaunchedEffect(copyTicks) {
        if (copyTicks > 0) {
            delay(2_000)
            copied = false
        }
    }

    val (primaryLabel, printedBelow) = FormRules.displayLabel(field, note.setLanguage, note.showOriginal)
    val stateColor = when (field.state) {
        FormState.Ready -> C.green
        FormState.Check -> C.amber
        FormState.NeedsLook -> C.amber
        FormState.AlreadyWritten -> C.green
        FormState.Locked -> C.text2
        FormState.SignByHand -> C.text2
        FormState.Unknown -> C.edge
    }
    val borderColor = if (selected) C.amber else if (field.state == FormState.Check) C.amber else C.line
    val spoken = FormSay.fieldSpoken(field, note.fields.size, note.setLanguage, note.showOriginal)
    val pageMissing = remember(note.pages, field.page) { note.pages.none { it.number == field.page && !it.failed } }
    val stateLabel = when {
        field.markedDone -> FormSay.DONE
        field.notInPhoto -> FormSay.NOT_IN_PHOTO
        else -> field.state.label
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(C.bg)
            .border(if (selected) 3.dp else 2.dp, borderColor, CardShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FormFieldSummary(
            note = note,
            field = field,
            dir = dir,
            showCropInsideCard = showCropInsideCard,
            stateLabel = stateLabel,
            stateColor = stateColor,
            primaryLabel = primaryLabel,
            printedBelow = printedBelow,
            spoken = spoken,
            pageMissing = pageMissing,
            cardFocus = cardFocus,
            onSelect = onSelect,
            onOpenDetail = onOpenDetail,
        )

        FormFieldActions(
            note = note,
            field = field,
            big = big,
            copied = copied,
            primaryLabel = primaryLabel,
            pageMissing = pageMissing,
            onCopy = {
                copied = true
                copyTicks++
                onCopy()
            },
            onConfirm = {
                copied = true
                copyTicks++
                onConfirmAndCopy()
            },
            onEdit = onEdit,
            onNotSure = onNotSure,
            onRetake = onRetake,
            onMarkDone = onMarkDone,
            onRetryField = onRetryField,
            onPickChild = onPickChild,
            onAddPage = onAddPage,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormFieldSummary(
    note: FormNote,
    field: FormField,
    dir: String?,
    showCropInsideCard: Boolean,
    stateLabel: String,
    stateColor: Color,
    primaryLabel: String,
    printedBelow: String?,
    spoken: String,
    pageMissing: Boolean,
    cardFocus: FocusRequester,
    onSelect: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .focusRequester(cardFocus)
            .focusRing(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button) {
                onSelect()
                onOpenDetail()
            }
            .clearAndSetSemantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showCropInsideCard && !field.notInPhoto) {
            FormCropImage(field = field, dir = dir, large = false)
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Lamp(stateColor, 9.dp)
                Text(stateLabel, style = T.small.copy(fontWeight = FontWeight.ExtraBold), color = C.text)
            }
            if (field.handwrittenLabel) {
                Text(
                    FormSay.HANDWRITTEN,
                    style = T.label.copy(letterSpacing = 0.4.sp),
                    color = C.text2,
                    modifier = Modifier.border(1.dp, C.edge, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            val showPill = field.state != FormState.Locked && field.state != FormState.SignByHand &&
                (note.serverState == FormServerState.Ok || note.serverState == FormServerState.Truncated || note.translationProgress?.stopped == true) &&
                field.translationFlag != TranslationFlag.None
            if (showPill) {
                val pillText = if (field.translationFlag == TranslationFlag.NotTranslated) FormSay.PILL_NOT_TRANSLATED else FormSay.PILL_CHECK_TRANSLATION
                val pillBg = if (field.translationFlag == TranslationFlag.NotTranslated) C.amberBg else C.surface2
                Text(
                    pillText,
                    style = T.label.copy(letterSpacing = 0.2.sp),
                    color = C.text,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(pillBg).border(1.dp, C.edge, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (note.translationSource == TranslationSource.Mixed && field.translationSource != TranslationSource.None && field.state != FormState.Locked && field.state != FormState.SignByHand) {
                val cardTag = if (field.translationSource == TranslationSource.OnDevice) FormSay.CARD_TAG_ON_DEVICE else FormSay.CARD_TAG_SERVER
                Text(cardTag, style = T.small, color = C.text2)
            }
            if (note.totalPages > 1) {
                Text("P${field.page}", style = T.small, color = C.text2)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(primaryLabel, style = T.bold, color = C.text)
            val isWaiting = note.translationProgress != null && !note.translationProgress.stopped &&
                field.state != FormState.Locked && field.state != FormState.SignByHand &&
                field.translatedLabel.isBlank() && !FormRules.sameLanguage(field.printedLanguage, note.setLanguage)
            if (!printedBelow.isNullOrBlank()) {
                val belowText = if (field.translationReason == TranslationReason.OptionCountMismatch && field.expectedOptions > 0) {
                    "$printedBelow \u00B7 ${FormSay.optionsMatched(field.matchedOptions, field.expectedOptions)}"
                } else {
                    printedBelow
                }
                Text(belowText, style = T.small, color = C.text2)
            } else if (field.state == FormState.Locked) {
                Text(FormSay.LOCKED_NOT_SENT, style = T.small, color = C.text2)
            } else if (isWaiting) {
                Text(FormSay.waitingTag(field.printedLanguage), style = T.small, color = C.text2)
            } else if (note.serverState == FormServerState.Away || note.serverState == FormServerState.NoModel) {
                val tag = if (FormRules.sameLanguage(field.printedLanguage, note.setLanguage)) {
                    FormSay.setLanguageTag(field.printedLanguage)
                } else {
                    FormSay.translationWaiting(field.printedLanguage)
                }
                Text(tag, style = T.small, color = C.text2)
            } else if (field.translationReason == TranslationReason.OptionCountMismatch && field.expectedOptions > 0) {
                Text(FormSay.optionsMatched(field.matchedOptions, field.expectedOptions), style = T.small, color = C.text2)
            }
        }
        FormFieldAnswer(note, field, pageMissing)
        if (field.sourceLabel.isNotBlank() && field.state != FormState.Locked && field.state != FormState.SignByHand) {
            Text(field.sourceLabel, style = T.small, color = C.text2)
        }
    }
}

@Composable
private fun FormFieldAnswer(note: FormNote, field: FormField, pageMissing: Boolean) {
    when {
        field.state == FormState.Locked -> Text(FormSay.lockedBody(field.lockedType ?: LockedType.Id), style = T.small, color = C.text2)
        field.state == FormState.SignByHand -> Text(FormSay.SIGNATURE_BODY, style = T.small, color = C.text2)
        field.notInPhoto -> Text(if (pageMissing) FormSay.notInPhotoPage(field.page) else FormSay.NOT_IN_PHOTO_GENERIC, style = T.small, color = C.text2)
        field.blurry -> Text(FormSay.BLURRY_LINE, style = T.body, color = C.text)
        field.state == FormState.AlreadyWritten -> {
            Text(FormRules.displayHandwritten(field, note.showOriginal), style = T.bold.copy(fontSize = 17.sp), color = C.text)
            Text(FormSay.ALREADY_WRITTEN_NOTE, style = T.small, color = C.text2)
        }
        field.value.isNotBlank() -> {
            Text(field.value, style = T.bold.copy(fontSize = 17.sp), color = C.text)
            if (field.state == FormState.Check) Text(FormSay.CHECK_BEFORE_WRITING, style = T.small, color = C.text2)
        }
        field.chooserQuestion.isNotBlank() -> Text(field.chooserQuestion, style = T.bold, color = C.text)
        else -> Text(FormSay.NO_SAVED_ANSWER, style = T.small, color = C.text2)
    }
}

@Composable
private fun FormFieldActions(
    note: FormNote,
    field: FormField,
    big: Boolean,
    copied: Boolean,
    primaryLabel: String,
    pageMissing: Boolean,
    onCopy: () -> Unit,
    onConfirm: () -> Unit,
    onEdit: () -> Unit,
    onNotSure: () -> Unit,
    onRetake: () -> Unit,
    onMarkDone: () -> Unit,
    onRetryField: () -> Unit,
    onPickChild: (FormCandidate) -> Unit,
    onAddPage: () -> Unit,
) {
    // Keep per-field Retry strictly inside the existing action row (max 3 buttons total, never a 4th).
    val canRetryField = field.state != FormState.Locked &&
        field.state != FormState.SignByHand &&
        field.translationFlag != TranslationFlag.None &&
        (note.serverState == FormServerState.Ok || note.serverState == FormServerState.Truncated || note.translationProgress?.stopped == true)

    when {
        field.state == FormState.Locked || field.state == FormState.SignByHand -> Unit
        field.notInPhoto -> {
            if (pageMissing) {
                OutlineButton(FormSay.ADD_PAGE, Modifier.fillMaxWidth(), onClick = onAddPage)
            }
        }
        field.chooserQuestion.isNotBlank() && field.choices.isNotEmpty() -> {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                field.choices.forEach { candidate ->
                    OutlineButton(candidate.label, Modifier.fillMaxWidth()) { onPickChild(candidate) }
                }
            }
        }
        field.state == FormState.NeedsLook -> {
            val mod = if (big) Modifier.fillMaxWidth() else Modifier
            FormActionGroup(big = big) {
                PrimaryButton(FormSay.TYPE_IT, mod, onClick = onEdit)
                OutlineButton(FormSay.RETAKE, mod, onClick = onRetake)
                if (canRetryField) OutlineButton(FormSay.RETRY, mod, onClick = onRetryField)
            }
        }
        field.state == FormState.AlreadyWritten -> {
            val mod = if (big) Modifier.fillMaxWidth() else Modifier
            FormActionGroup(big = big) {
                PrimaryButton(if (field.markedDone) FormSay.DONE else FormSay.MARK_DONE, mod, onClick = onMarkDone)
                OutlineButton(FormSay.EDIT, mod, onClick = onEdit)
                if (canRetryField) OutlineButton(FormSay.RETRY, mod, onClick = onRetryField)
            }
        }
        field.state == FormState.Check -> {
            val mod = if (big) Modifier.fillMaxWidth() else Modifier
            FormActionGroup(big = big) {
                PrimaryButton(if (copied) FormSay.COPIED else FormSay.CONFIRM_AND_COPY, mod, onClick = onConfirm)
                OutlineButton(FormSay.EDIT, mod, onClick = onEdit)
                if (canRetryField) OutlineButton(FormSay.RETRY, mod, onClick = onRetryField)
                else FormNotSure(big, onNotSure)
            }
        }
        field.state == FormState.Ready -> {
            val mod = if (big) Modifier.fillMaxWidth() else Modifier
            FormActionGroup(big = big) {
                PrimaryButton(
                    if (copied) FormSay.COPIED else FormSay.COPY,
                    mod,
                    spoken = if (copied) FormSay.COPIED else "${FormSay.COPY} $primaryLabel",
                    onClick = onCopy,
                )
                OutlineButton(FormSay.EDIT, mod, onClick = onEdit)
                if (canRetryField) OutlineButton(FormSay.RETRY, mod, onClick = onRetryField)
                else FormNotSure(big, onNotSure)
            }
        }
        else -> {
            val mod = if (big) Modifier.fillMaxWidth() else Modifier
            if (canRetryField) {
                FormActionGroup(big = big) {
                    OutlineButton(FormSay.TYPE_IT, mod, onClick = onEdit)
                    OutlineButton(FormSay.RETRY, mod, onClick = onRetryField)
                }
            } else {
                OutlineButton(FormSay.TYPE_IT, mod, onClick = onEdit)
            }
        }
    }
}

@Composable
private fun FormNotSure(big: Boolean, onNotSure: () -> Unit) {
    if (big) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextAction(FormSay.NOT_SURE, C.text2, onClick = onNotSure) }
    else TextAction(FormSay.NOT_SURE, C.text2, onClick = onNotSure)
}

/** Side-by-side wrapping row at normal text; stacked full width with main first at largest text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormActionGroup(big: Boolean, content: @Composable () -> Unit) {
    if (big) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            content()
        }
    } else {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            content()
        }
    }
}

@Composable
private fun FormCropImage(field: FormField, dir: String?, large: Boolean) {
    val locked = field.state == FormState.Locked || field.lockedType != null
    val cropPath = field.cropFile.takeIf { it.isNotEmpty() && dir != null }?.let { "$dir/$it" }
    val bmp by produceState<Bitmap?>(null, cropPath, locked) {
        value = if (locked || cropPath == null) null else withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(cropPath) }.getOrNull()
        }
    }
    val height = if (large) 160.dp else 72.dp
    val shape = RoundedCornerShape(10.dp)
    val desc = FormSay.cropSpoken(field)

    if (locked) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(height)
                .clip(shape)
                .background(C.surface2)
                .border(1.dp, C.edge, shape)
                .semantics { contentDescription = desc },
            contentAlignment = Alignment.Center,
        ) {
            val stripe = C.edge.copy(alpha = 0.4f)
            Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
                var x = -size.height
                while (x < size.width + size.height) {
                    drawLine(stripe, Offset(x, size.height), Offset(x + size.height, 0f), 4.dp.toPx())
                    x += 18.dp.toPx()
                }
            }
            Row(
                Modifier
                    .clip(PillShape)
                    .background(C.surface)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Lamp(C.text2, 8.dp)
                Text(FormSay.MASKED_CROP, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
            }
        }
    } else if (bmp != null) {
        Image(
            bmp!!.asImageBitmap(),
            contentDescription = desc,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp, max = height)
                .clip(shape)
                .background(Color.White)
                .border(1.dp, C.edge, shape),
            contentScale = ContentScale.Fit,
        )
    }
}

/** Detail sheet with larger crop, proof, Show original toggle, and field actions. Moves focus to title on open. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FormFieldDetailSheet(
    note: FormNote,
    field: FormField,
    dir: String?,
    onClose: () -> Unit,
    onToggleOriginal: () -> Unit,
    onCopy: () -> Unit,
    onConfirmAndCopy: () -> Unit,
    onEdit: () -> Unit,
    onNotSure: () -> Unit,
    onRetake: () -> Unit,
    onMarkDone: () -> Unit,
    onPickChild: (FormCandidate) -> Unit,
    onAddPage: () -> Unit,
) {
    val safe = remember(field) { FormRules.enforcePrivacy(field) }
    val (primaryLabel, printedBelow) = FormRules.displayLabel(safe, note.setLanguage, note.showOriginal)
    val pageMissing = remember(note.pages, safe.page) { note.pages.none { it.number == safe.page && !it.failed } }
    val previewPage = remember(note.pages, safe.page) { note.pages.firstOrNull { it.number == safe.page && it.file.isNotEmpty() && !it.failed } }
    val canOpenFullPage = previewPage != null && !safe.notInPhoto && safe.state != FormState.Locked && safe.lockedType == null
    var showPagePreview by rememberSaveable(safe.id) { mutableStateOf(false) }
    val stateLabel = when {
        safe.markedDone -> FormSay.DONE
        safe.notInPhoto -> FormSay.NOT_IN_PHOTO
        else -> safe.state.label
    }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(safe.id) {
        runCatching { titleFocus.requestFocus() }
    }
    var copied by remember(safe.id) { mutableStateOf(false) }
    var ticks by remember(safe.id) { mutableIntStateOf(0) }
    LaunchedEffect(ticks) { if (ticks > 0) { delay(2_000); copied = false } }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = wholeSheet(),
        containerColor = C.bg,
        contentColor = C.text,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FormHeading(
                    primaryLabel,
                    20,
                    modifier = Modifier.focusRequester(titleFocus).focusTarget(),
                )
                Text(
                    FormSay.fieldPosition(safe.page, note.totalPages, safe.number, note.fields.size),
                    style = T.small,
                    color = C.text2,
                )
            }

            if (!safe.notInPhoto) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (canOpenFullPage) {
                                Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .focusRing(RoundedCornerShape(10.dp))
                                    .clickable(role = Role.Button, onClickLabel = "Open page ${safe.page} photo") {
                                        showPagePreview = true
                                    }
                            } else Modifier,
                        ),
                ) {
                    FormCropImage(field = safe, dir = dir, large = true)
                }
            }

            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                val color = when (safe.state) {
                    FormState.Ready, FormState.AlreadyWritten -> C.green
                    FormState.Check, FormState.NeedsLook -> C.amber
                    else -> C.edge
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Lamp(color, 10.dp)
                    Text(stateLabel, style = T.bold, color = C.text)
                }
                if (safe.printedLanguage.isNotBlank()) {
                    Text(FormSay.languageName(safe.printedLanguage), style = T.small, color = C.text2)
                }
            }

            if (FormRules.hasAnyTranslation(listOf(safe), note.setLanguage)) {
                Chip(
                    text = if (note.showOriginal) FormSay.SHOW_TRANSLATION else FormSay.SHOW_ORIGINAL,
                    on = note.showOriginal,
                    lines = 2,
                    onClick = onToggleOriginal,
                )
            }

            if (!printedBelow.isNullOrBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Printed", style = T.small, color = C.text2)
                    Text(printedBelow, style = T.body, color = C.text)
                }
            }

            if (safe.options.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Options", style = T.small, color = C.text2)
                    safe.options.forEachIndexed { idx, opt ->
                        val trans = if (note.showOriginal) "" else safe.translatedOptions.getOrNull(idx).orEmpty()
                        Text(
                            if (trans.isNotBlank() && !trans.equals(opt, true)) "$trans ($opt)" else opt,
                            style = T.small,
                            color = C.text,
                        )
                    }
                }
            }

            FormDetailAnswer(note, safe, pageMissing, onPickChild)
            FormDetailActions(
                safe = safe,
                pageMissing = pageMissing,
                copied = copied,
                onCopied = { copied = true; ticks++ },
                onClose = onClose,
                onAddPage = onAddPage,
                onRetake = onRetake,
                onEdit = onEdit,
                onMarkDone = onMarkDone,
                onConfirmAndCopy = onConfirmAndCopy,
                onCopy = onCopy,
                onNotSure = onNotSure,
            )
        }
    }

    if (showPagePreview && previewPage != null) {
        FullScreenDialog(C.bg, onDismiss = { showPagePreview = false }) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(C.bg)
                    .safeDrawingPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    FormHeading(primaryLabel, 18, modifier = Modifier.weight(1f))
                    OutlineButton(FormSay.CLOSE) { showPagePreview = false }
                }
                Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    FormPagePreview(page = previewPage, dir = dir, highlight = safe.spot)
                }
            }
        }
    }
}

@Composable
private fun FormDetailAnswer(note: FormNote, safe: FormField, pageMissing: Boolean, onPickChild: (FormCandidate) -> Unit) {
    when {
        safe.state == FormState.Locked -> Text(FormSay.lockedBody(safe.lockedType ?: LockedType.Id), style = T.body, color = C.text)
        safe.state == FormState.SignByHand -> Text(FormSay.SIGNATURE_BODY, style = T.body, color = C.text)
        safe.notInPhoto -> Text(if (pageMissing) FormSay.notInPhotoPage(safe.page) else FormSay.NOT_IN_PHOTO_GENERIC, style = T.body, color = C.text)
        safe.blurry -> Text(FormSay.BLURRY_LINE, style = T.body, color = C.text)
        safe.state == FormState.AlreadyWritten -> {
            Text(FormRules.displayHandwritten(safe, note.showOriginal), style = T.bold.copy(fontSize = 20.sp), color = C.text)
            Text(FormSay.ALREADY_WRITTEN_NOTE, style = T.small, color = C.text2)
        }
        safe.value.isNotBlank() -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Write this", style = T.small, color = C.text2)
                Text(safe.value, style = T.bold.copy(fontSize = 20.sp), color = C.text)
                if (safe.sourceLabel.isNotBlank()) Text(safe.sourceLabel, style = T.small, color = C.text2)
                if (safe.sourceProof.isNotBlank()) Text(safe.sourceProof, style = T.small, color = C.text2)
                Text(FormSay.EDIT_DOES_NOT_CHANGE, style = T.small, color = C.text2)
            }
        }
        safe.chooserQuestion.isNotBlank() -> {
            Text(safe.chooserQuestion, style = T.bold, color = C.text)
            safe.choices.forEach { c -> OutlineButton(c.label, Modifier.fillMaxWidth()) { onPickChild(c) } }
        }
        else -> Text(FormSay.NO_SAVED_ANSWER, style = T.body, color = C.text)
    }
}

@Composable
private fun FormDetailActions(
    safe: FormField,
    pageMissing: Boolean,
    copied: Boolean,
    onCopied: () -> Unit,
    onClose: () -> Unit,
    onAddPage: () -> Unit,
    onRetake: () -> Unit,
    onEdit: () -> Unit,
    onMarkDone: () -> Unit,
    onConfirmAndCopy: () -> Unit,
    onCopy: () -> Unit,
    onNotSure: () -> Unit,
) {
    when {
        safe.state == FormState.Locked || safe.state == FormState.SignByHand ->
            OutlineButton(FormSay.CLOSE, Modifier.fillMaxWidth(), onClick = onClose)
        safe.notInPhoto -> {
            if (pageMissing) OutlineButton(FormSay.ADD_PAGE, Modifier.fillMaxWidth(), onClick = onAddPage)
            else OutlineButton(FormSay.CLOSE, Modifier.fillMaxWidth(), onClick = onClose)
        }
        safe.state == FormState.NeedsLook -> {
            PrimaryButton(FormSay.TYPE_IT, Modifier.fillMaxWidth(), onClick = onEdit)
            OutlineButton(FormSay.RETAKE, Modifier.fillMaxWidth(), onClick = onRetake)
        }
        safe.state == FormState.AlreadyWritten -> {
            PrimaryButton(if (safe.markedDone) FormSay.DONE else FormSay.MARK_DONE, Modifier.fillMaxWidth(), onClick = onMarkDone)
            OutlineButton(FormSay.EDIT, Modifier.fillMaxWidth(), onClick = onEdit)
        }
        safe.state == FormState.Check -> {
            PrimaryButton(if (copied) FormSay.COPIED else FormSay.CONFIRM_AND_COPY, Modifier.fillMaxWidth()) { onCopied(); onConfirmAndCopy() }
            OutlineButton(FormSay.EDIT, Modifier.fillMaxWidth(), onClick = onEdit)
            TextAction(FormSay.NOT_SURE, C.text2, onClick = onNotSure)
        }
        safe.state == FormState.Ready -> {
            PrimaryButton(if (copied) FormSay.COPIED else FormSay.COPY, Modifier.fillMaxWidth()) { onCopied(); onCopy() }
            OutlineButton(FormSay.EDIT, Modifier.fillMaxWidth(), onClick = onEdit)
            TextAction(FormSay.NOT_SURE, C.text2, onClick = onNotSure)
        }
        else -> {
            PrimaryButton(FormSay.TYPE_IT, Modifier.fillMaxWidth(), onClick = onEdit)
            OutlineButton(FormSay.CLOSE, Modifier.fillMaxWidth(), onClick = onClose)
        }
    }
}

/** Edit sheet with explicit Remember tick (never updates About me silently). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormEditSheet(
    note: FormNote,
    field: FormField,
    temporary: Boolean,
    onClose: () -> Unit,
    onSave: (String, Boolean) -> Unit,
) {
    val safe = remember(field) { FormRules.enforcePrivacy(field) }
    val (primaryLabel, printedBelow) = FormRules.displayLabel(safe, note.setLanguage, false)
    var value by rememberSaveable(safe.id) {
        mutableStateOf(if (safe.state == FormState.AlreadyWritten) safe.handwrittenValue else safe.value)
    }
    var rememberIt by rememberSaveable(safe.id) { mutableStateOf(false) }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(safe.id) { runCatching { titleFocus.requestFocus() } }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = wholeSheet(),
        containerColor = C.bg,
        contentColor = C.text,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FormHeading(
                FormSay.EDIT_ANSWER,
                20,
                modifier = Modifier.focusRequester(titleFocus).focusTarget(),
            )
            Text(
                FormSay.fieldPosition(safe.page, note.totalPages, safe.number, note.fields.size),
                style = T.small,
                color = C.text2,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(primaryLabel, style = T.bold, color = C.text)
                if (!printedBelow.isNullOrBlank()) Text(printedBelow, style = T.small, color = C.text2)
            }
            Field(
                value = value,
                hint = primaryLabel,
                singleLine = false,
                label = FormSay.YOUR_ANSWER,
            ) { value = it }

            if (safe.value.isNotBlank() && safe.sourceLabel.isNotBlank()) {
                Text("Saved before: ${safe.value}. ${safe.sourceLabel}.", style = T.small, color = C.text2)
            } else {
                Text(FormSay.TYPED_SOURCE, style = T.small, color = C.text2)
            }

            if (temporary) {
                Text(FormSay.TEMPORARY_NOTICE, style = T.small, color = C.text2)
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(CardShape)
                        .toggleable(rememberIt, role = Role.Checkbox) { rememberIt = it }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = rememberIt,
                        onCheckedChange = null,
                        colors = CheckboxDefaults.colors(checkedColor = C.text, checkmarkColor = C.bg, uncheckedColor = C.edge),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(FormSay.REMEMBER_FOR_NEXT_TIME, style = T.bold, color = C.text)
                        Text(FormSay.rememberDetail(primaryLabel), style = T.small, color = C.text2)
                    }
                }
            }

            ButtonPair(gap = 10.dp) {
                OutlineButton(FormSay.CANCEL, onClick = onClose)
                PrimaryButton(FormSay.SAVE_AND_COPY, enabled = value.isNotBlank()) {
                    onSave(value, rememberIt && !temporary)
                }
            }
        }
    }
}

/** Single teach sheet for a brand-new typed answer: Keep saves to About me with proof, Not now saves nothing to About me. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormTeachSheet(
    note: FormNote,
    field: FormField,
    onNotNow: (String) -> Unit,
    onKeep: (String) -> Unit,
    onClose: () -> Unit = { onNotNow("") },
) {
    val safe = remember(field) { FormRules.enforcePrivacy(field) }
    val (primaryLabel, printedBelow) = FormRules.displayLabel(safe, note.setLanguage, false)
    var value by rememberSaveable(safe.id) { mutableStateOf(safe.value) }
    val today = remember { FormRules.formatDate(java.time.LocalDate.now()) }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(safe.id) { runCatching { titleFocus.requestFocus() } }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = wholeSheet(),
        containerColor = C.bg,
        contentColor = C.text,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FormHeading(
                primaryLabel,
                20,
                modifier = Modifier.focusRequester(titleFocus).focusTarget(),
            )
            Text(
                FormSay.fieldPosition(safe.page, note.totalPages, safe.number, note.fields.size),
                style = T.small,
                color = C.text2,
            )
            if (!printedBelow.isNullOrBlank()) {
                Text(printedBelow, style = T.small, color = C.text2)
            }
            Field(
                value = value,
                hint = primaryLabel,
                singleLine = false,
                label = FormSay.YOUR_ANSWER,
            ) { value = it }
            Text(FormSay.NO_SAVED_BEFORE, style = T.small, color = C.text2)
            FormHeading(FormSay.TEACH_TITLE, 18)
            if (value.isNotBlank()) {
                Text(FormSay.teachDetail(value.trim(), primaryLabel, note.title, today), style = T.small, color = C.text2)
            }
            ButtonPair(gap = 10.dp) {
                OutlineButton(FormSay.NOT_NOW) { onNotNow(value) }
                PrimaryButton(FormSay.KEEP, enabled = value.isNotBlank()) { onKeep(value) }
            }
        }
    }
}
