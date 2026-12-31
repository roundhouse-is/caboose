package app.caboose.forms

import app.caboose.data.Message
import app.caboose.data.PersonLanguage
import app.caboose.net.Json
import app.caboose.scan.Spot
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Fixed state words for every form field. Colour never carries state alone. */
@Serializable
enum class FormState(val label: String) {
    Ready("Ready"),
    Check("Check"),
    Unknown("Unknown"),
    NeedsLook("Needs a look"),
    AlreadyWritten("Already written"),
    Locked("Locked"),
    SignByHand("Sign by hand"),
}

/** Logical field types used for phone-side matching and privacy blocking. */
@Serializable
enum class FormKind {
    ChildName,
    Name,
    BirthDate,
    Address,
    Phone,
    Email,
    Choice,
    Text,
    Locked,
    Signature,
}

/** Fixed list of locked field types in code. Never decided by a model alone. */
@Serializable
enum class LockedType(val noun: String) {
    Id("ID numbers"),
    Passport("passport numbers"),
    Tax("tax numbers"),
    SocialSecurity("social security numbers"),
    Bank("bank account numbers"),
    Health("health details"),
    Password("passwords"),
}

@Serializable
enum class FormSourceKind {
    AboutMe,
    People,
    EarlierForm,
    Typed,
    None,
}

@Serializable
enum class FormServerState {
    Ok,
    Away,
    NoModel,
    PhoneOnly,
    Truncated,
}

/** Where a form's translated labels came from. */
@Serializable
enum class TranslationSource {
    None,
    Server,
    OnDevice,
    Mixed,
}

/** Translation lifecycle state for a language cache or single field. */
@Serializable
enum class TranslationStatus {
    Pending,
    Ready,
    Missing,
    Check,
    Failed,
    Skipped,
}

/** Quiet validation pill shown on a card when a label needs attention. */
@Serializable
enum class TranslationFlag {
    None,
    NotTranslated,
    CheckTranslation,
}

/** Machine-readable reason behind a [TranslationFlag] or failure. */
@Serializable
enum class TranslationReason {
    None,
    Empty,
    SameAsSource,
    ScriptMismatch,
    OptionCountMismatch,
    ServerError,
    Truncated,
    Cancelled,
    Offline,
}

/** One cached translation entry keyed by field id inside [FormNote.translations]. */
@Serializable
data class CachedTranslation(
    val label: String = "",
    val options: List<String> = emptyList(),
    val source: TranslationSource = TranslationSource.None,
    val status: TranslationStatus = TranslationStatus.Pending,
    val flag: TranslationFlag = TranslationFlag.None,
    val reason: TranslationReason = TranslationReason.None,
    val matchedOptions: Int = 0,
    val expectedOptions: Int = 0,
    val at: Long = 0,
)

/** One shared glossary term anchored across parallel translation batches and retries. */
@Serializable
data class GlossaryEntry(val source: String, val target: String)

/** Progress or stopped banner state for bounded parallel batch translation. */
@Serializable
data class FormTranslationProgress(
    val doneBatches: Int = 0,
    val totalBatches: Int = 0,
    val doneFields: Int = 0,
    val totalFields: Int = 0,
    val updating: Boolean = false,
    val stopped: Boolean = false,
    val keptFields: Int = 0,
    val totalTranslatable: Int = 0,
)

/** One-time non-blocking prompt offering to download an on-device language model. */
@Serializable
data class FormLanguagePackPrompt(
    val language: String,
    val sourceCode: String,
    val targetCode: String,
)

/** Stable bbox/column/occurrence field IDs (e.g. `p1-c2-f14`) so duplicate printed labels never collide. */
object FormIds {
    private val STABLE = Regex("^p\\d+-c\\d+-f\\d+$")

    fun make(page: Int, column: Int, indexOnPage: Int): String {
        val safePage = page.coerceAtLeast(1)
        val safeCol = if (column > 0) column else 1
        val safeIdx = indexOnPage.coerceAtLeast(1).toString().padStart(2, '0')
        return "p${safePage}-c${safeCol}-f$safeIdx"
    }

    fun isStable(id: String): Boolean = STABLE.matches(id)
}

/** One line of OCR text and its normalized bounding box on a page. */
@Serializable
data class FormLine(
    val text: String,
    val spot: Spot,
    val column: Int = 0,
    val row: Int = 0,
)

/** One page of a form kept in printed order (1-indexed). */
@Serializable
data class FormPage(
    val number: Int,
    val file: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val failed: Boolean = false,
    val poor: Boolean = false,
    val language: String = "",
    val by: String = "",
    val title: String = "",
    val lines: List<FormLine> = emptyList(),
    /** True for camera photos and scanned PDF pages; false for clean embedded-text PDFs. */
    val fromPicture: Boolean = true,
)

/** One matching person option for the plain "Which child?" chooser. */
@Serializable
data class FormCandidate(
    val label: String,
    val value: String,
    val sourceLabel: String,
    val proof: String = "",
    val birthDate: String = "",
    val personId: Long = 0,
)

/** One field in printed order on the paper form. */
@Serializable
data class FormField(
    val id: String,
    val page: Int,
    val number: Int,
    val printedLabel: String,
    val translatedLabel: String = "",
    val printedLanguage: String = "",
    val options: List<String> = emptyList(),
    val translatedOptions: List<String> = emptyList(),
    val handwrittenLabel: Boolean = false,
    val handwrittenValue: String = "",
    val handwrittenTranslation: String = "",
    val kind: FormKind = FormKind.Text,
    val lockedType: LockedType? = null,
    val state: FormState = FormState.Unknown,
    val spot: Spot? = null,
    val cropFile: String = "",
    val value: String = "",
    val sourceKind: FormSourceKind = FormSourceKind.None,
    val sourceLabel: String = "",
    val sourceProof: String = "",
    val sourceDate: String = "",
    val sourceMemoryId: Long = 0,
    val sourcePersonId: Long = 0,
    val choices: List<FormCandidate> = emptyList(),
    val chooserQuestion: String = "",
    val dismissedValues: List<String> = emptyList(),
    val confirmed: Boolean = false,
    val copied: Boolean = false,
    val typedNow: Boolean = false,
    val markedDone: Boolean = false,
    val notInPhoto: Boolean = false,
    val blurry: Boolean = false,
    val remembered: Boolean = false,
    val rememberedMemoryId: Long = 0,
    val canonicalKey: String = "",
    val column: Int = 0,
    val row: Int = 0,
    val section: String = "",
    val translationSource: TranslationSource = TranslationSource.None,
    val translationFlag: TranslationFlag = TranslationFlag.None,
    val translationReason: TranslationReason = TranslationReason.None,
    val matchedOptions: Int = 0,
    val expectedOptions: Int = 0,
)

/** One plain question when a batch of pages looks like two separate forms. */
@Serializable
data class FormBatchQuestion(
    val question: String,
    val firstTitle: String,
    val secondTitle: String,
    val firstPages: List<Int>,
    val secondPages: List<Int>,
)

/** Counts shown in words and a segmented bar on top of the form card. */
data class FormCounts(
    val ready: Int,
    val check: Int,
    val byHand: Int,
    val done: Int,
    val total: Int,
)

/**
 * The card of one paper or PDF form, stored as JSON in a chat message like [app.caboose.bills.BillNote].
 * Photos and crops live beside [Message.mediaPath] in the chat's media directory so deleting the chat
 * deletes them and a locked backup keeps them sealed.
 */
@Serializable
data class FormNote(
    val title: String = "Paper form",
    val subtitle: String = "",
    val sourceKind: String = FormSay.SOURCE_PHOTO,
    val totalPages: Int = 1,
    val pages: List<FormPage> = emptyList(),
    val fields: List<FormField> = emptyList(),
    val setLanguage: String = "English",
    val showOriginal: Boolean = false,
    val serverState: FormServerState = FormServerState.Ok,
    val splitBatch: FormBatchQuestion? = null,
    val savedPdfFile: String = "",
    val savedPdfId: Long = 0,
    val savedPdfName: String = "",
    val temporary: Boolean = false,
    val selectedChildId: Long = 0,
    val createdAt: Long = 0,
    val extractionDone: Boolean = false,
    val sourceHash: String = "",
    val glossary: List<GlossaryEntry> = emptyList(),
    val translations: Map<String, Map<String, CachedTranslation>> = emptyMap(),
    val translationStatus: Map<String, TranslationStatus> = emptyMap(),
    val translationSource: TranslationSource = TranslationSource.None,
    val translationProgress: FormTranslationProgress? = null,
    val packPrompt: FormLanguagePackPrompt? = null,
    val onDeviceHint: Boolean = false,
) {
    fun row(chat: String, at: Long, file: String?): Message =
        Message(
            conversationId = chat,
            role = "system",
            content = Json.encodeToString(this),
            createdAt = at,
            kind = KIND,
            mediaPath = file,
        )

    fun on(m: Message): Message = m.copy(content = Json.encodeToString(this))

    companion object {
        const val KIND = "form"
        const val MAX_PAGES = 8

        fun of(m: Message): FormNote? =
            if (m.kind != KIND) null else runCatching { Json.decodeFromString<FormNote>(m.content) }.getOrNull()

        /** All files belonging to this form card (page photos, field crops, and saved copy if placed in the chat dir). */
        fun files(m: Message): List<String> {
            if (m.kind != KIND) return emptyList()
            val base = m.mediaPath?.takeIf { it.startsWith("/") } ?: return emptyList()
            val dir = base.substringBeforeLast('/')
            val note = of(m) ?: return listOf(base)
            val names = buildSet {
                add(base.substringAfterLast('/'))
                note.pages.forEach { if (it.file.isNotEmpty()) add(it.file) }
                note.fields.forEach { if (it.cropFile.isNotEmpty()) add(it.cropFile) }
            }
            return names.map { "$dir/$it" }
        }
    }
}

/** Exact UI words for Fill a form. Checked by FormWordsTest against forbidden actions. */
object FormSay {
    const val MENU_ROW = "Fill a form"
    const val MENU_DETAIL = "Photo of a paper form"
    const val SOURCE_PHOTO = "Photo of a paper form"
    const val SOURCE_PDF = "PDF form"
    const val CAPTURE_TITLE = "Fill a form"
    const val CAPTURE_HINT = "Keep the whole page in the frame. Add up to 8 pages of one form."
    const val CAPTURE_CAMERA = "Take photos"
    const val CAPTURE_PHOTOS = "Pick photos"
    const val CAPTURE_PDF = "Pick a PDF"
    const val CAPTURE_PRIVACY = "Caboose reads words on this phone first. Clean digital PDFs use text only. Photos and scanned pages go once when your server has a seeing model. Retrying checks only missing labels as text, with no images. Saved answers are matched on this phone."
    const val TEMPORARY_NOTICE = "Temporary chat. Nothing from this form is kept after this chat ends."

    const val COPY = "Copy"
    const val COPIED = "Copied"
    const val CONFIRM_AND_COPY = "Confirm and copy"
    const val EDIT = "Edit"
    const val NOT_SURE = "Not sure"
    const val TYPE_IT = "Type it"
    const val RETAKE = "Retake"
    const val ADD_PAGE = "Add page"
    const val REMEMBER_THIS_ANSWER = "Remember this answer"
    const val REMEMBER_FOR_NEXT_TIME = "Remember this for next time"
    const val KEEP = "Keep"
    const val NOT_NOW = "Not now"
    const val CANCEL = "Cancel"
    const val SAVE_AND_COPY = "Save and copy"
    const val MARK_DONE = "Mark done"
    const val DONE = "Done"
    const val SAVE_FILLED_COPY = "Save filled copy"
    const val SHARE_COPY = "Share copy"
    const val COPY_ALL_READY = "Copy all ready"
    const val SHOW_ORIGINAL = "Show original"
    const val SHOW_TRANSLATION = "Show translation"
    const val READ_AGAIN = "Read again"
    const val READ_THAT_PAGE_AGAIN = "Read that page again"
    const val TRY_AGAIN = "Try again"
    const val TRANSLATE_AGAIN = "Translate again"
    const val RETRY = "Retry"
    const val GET_LANGUAGE = "Get language"
    const val CHOOSE_A_MODEL = "Choose a model"
    const val USE_PHONE_READ = "Use the phone read"
    const val CLOSE = "Close"

    const val SOURCE_SERVER = "From your server"
    const val SOURCE_ON_DEVICE = "Translated on this phone"
    const val SOURCE_MIXED = "From your server and this phone"
    const val CARD_TAG_ON_DEVICE = "On this phone"
    const val CARD_TAG_SERVER = "From your server"
    const val ON_DEVICE_CAVEAT = "Check short abbreviations against the paper."
    const val LOCKED_NOT_SENT = "Not sent to translate"

    const val PILL_NOT_TRANSLATED = "Not translated"
    const val PILL_CHECK_TRANSLATION = "Check translation"
    const val TRUNCATED_TITLE = "The server cut its reply short."
    const val MISSING_LABELS_DETAIL = "Text only. Other fields stay ready."
    const val UPDATING_TRANSLATIONS = "Updating translations\u2026"
    const val PACK_PROMPT_TITLE = "Translate on this phone?"

    const val SETTINGS_SECTION = "Forms"
    const val ON_DEVICE_TITLE = "Translate forms on this phone"
    const val ON_DEVICE_DETAIL = "Translates form labels offline after a ~30 MB language download. Form text stays on this phone. Google Play services receives your device model, app version, an installation ID, timings and errors. Off uses your server only."
    const val ON_DEVICE_ABOUT_SECTION = "Translating forms on this phone"
    const val ON_DEVICE_ABOUT_BODY = "Google ML Kit Translation is proprietary software from Google. When it is on, Google gets your device model, app version, an installation ID, timings and errors. Form labels and answers stay on this phone."
    const val ON_DEVICE_TERMS_LABEL = "ML Kit translation terms"
    const val PARALLELISM_TITLE = "Translate at once"
    const val PARALLELISM_AUTO = "Auto"
    const val PARALLELISM_DETAIL = "Auto uses 3 batches on servers and 1 on local programs. Change only if a server is tight."
    const val MODEL_PARALLELISM_TITLE = "Model override"
    const val MODEL_ROLES_TITLE = "Model roles"

    const val HANDWRITTEN = "Handwritten"
    const val NO_SAVED_ANSWER = "No saved answer. You write this one."
    const val NO_SAVED_BEFORE = "No saved answer before. You typed this."
    const val CHECK_BEFORE_WRITING = "Check this before you write it."
    const val BLURRY_LINE = "This line is blurry or cut off."
    const val NOT_IN_PHOTO = "Not in the photo"
    const val NOT_IN_PHOTO_GENERIC = "This field was not found in the photo."
    const val ALREADY_WRITTEN_NOTE = "This box already has your writing. Check it before you hand in the form."
    const val SIGNATURE_BODY = "Caboose never signs a form or fills a signature box."
    const val WHICH_CHILD = "Which child?"
    const val EDIT_ANSWER = "Edit answer"
    const val YOUR_ANSWER = "Your answer"
    const val TYPED_SOURCE = "You typed this."
    const val EDIT_DOES_NOT_CHANGE = "Changing it here does not change About me or People unless you tap Remember."
    const val TEACH_TITLE = "Remember this answer?"
    const val PDF_NOTE = "Reference copy made by Caboose. Copy or write on the original paper and sign by hand."
    const val COPY_SAVED_PREFIX = "Saved to Files as "
    const val COPY_READY_TEMP = "Copy ready to share (not kept after this chat ends)."
    const val SPLIT_BATCH_QUESTION = "These pages look like two different forms. Which one should stay on this card?"
    const val SPLIT_SECOND = "Keep second form separately"
    const val SPLIT_BOTH = "Split into two cards"

    const val MASKED_CROP = "Locked field"
    const val BLURRY_CROP = "too blurry to read"

    /** Exact action labels checked by FormWordsTest. */
    val ACTION_LABELS = listOf(
        COPY,
        CONFIRM_AND_COPY,
        EDIT,
        NOT_SURE,
        TYPE_IT,
        RETAKE,
        ADD_PAGE,
        REMEMBER_THIS_ANSWER,
        REMEMBER_FOR_NEXT_TIME,
        KEEP,
        NOT_NOW,
        CANCEL,
        SAVE_AND_COPY,
        MARK_DONE,
        SAVE_FILLED_COPY,
        SHARE_COPY,
        COPY_ALL_READY,
        SHOW_ORIGINAL,
        SHOW_TRANSLATION,
        READ_AGAIN,
        READ_THAT_PAGE_AGAIN,
        TRY_AGAIN,
        TRANSLATE_AGAIN,
        RETRY,
        GET_LANGUAGE,
        CHOOSE_A_MODEL,
        USE_PHONE_READ,
        CLOSE,
        CAPTURE_CAMERA,
        CAPTURE_PHOTOS,
        CAPTURE_PDF,
        SPLIT_BOTH,
    )

    /** Every fixed copy line shown on form screens, scanned by FormWordsTest. */
    val ALL_LINES = ACTION_LABELS + listOf(
        MENU_ROW,
        MENU_DETAIL,
        SOURCE_PHOTO,
        SOURCE_PDF,
        CAPTURE_HINT,
        CAPTURE_PRIVACY,
        TEMPORARY_NOTICE,
        HANDWRITTEN,
        NO_SAVED_ANSWER,
        NO_SAVED_BEFORE,
        CHECK_BEFORE_WRITING,
        BLURRY_LINE,
        NOT_IN_PHOTO,
        NOT_IN_PHOTO_GENERIC,
        ALREADY_WRITTEN_NOTE,
        SIGNATURE_BODY,
        WHICH_CHILD,
        EDIT_ANSWER,
        YOUR_ANSWER,
        TYPED_SOURCE,
        EDIT_DOES_NOT_CHANGE,
        TEACH_TITLE,
        PDF_NOTE,
        COPY_READY_TEMP,
        SPLIT_BATCH_QUESTION,
        MASKED_CROP,
        BLURRY_CROP,
        SOURCE_SERVER,
        SOURCE_ON_DEVICE,
        SOURCE_MIXED,
        CARD_TAG_ON_DEVICE,
        CARD_TAG_SERVER,
        ON_DEVICE_CAVEAT,
        LOCKED_NOT_SENT,
        PILL_NOT_TRANSLATED,
        PILL_CHECK_TRANSLATION,
        TRUNCATED_TITLE,
        MISSING_LABELS_DETAIL,
        UPDATING_TRANSLATIONS,
        PACK_PROMPT_TITLE,
        ON_DEVICE_TITLE,
        ON_DEVICE_DETAIL,
        ON_DEVICE_ABOUT_SECTION,
        ON_DEVICE_ABOUT_BODY,
        ON_DEVICE_TERMS_LABEL,
        PARALLELISM_TITLE,
        PARALLELISM_AUTO,
        PARALLELISM_DETAIL,
        MODEL_PARALLELISM_TITLE,
        MODEL_ROLES_TITLE,
    ) + FormState.entries.map { it.label } + LockedType.entries.map { lockedBody(it) }

    fun lockedBody(type: LockedType): String =
        "Caboose does not read, keep or suggest ${type.noun}. Fill it from your document."

    fun pagesMeta(sourceKind: String, totalPages: Int): String =
        "$sourceKind \u00B7 ${if (totalPages == 1) "1 page" else "$totalPages pages"}"

    fun fieldPosition(page: Int, totalPages: Int, number: Int, totalFields: Int): String =
        if (totalPages > 1) "Page $page \u00B7 Field $number of $totalFields" else "Field $number of $totalFields"

    fun copyReadyLabel(readyCount: Int): String =
        if (readyCount <= 0) COPY_ALL_READY else "Copy $readyCount ready"

    fun serverAway(language: String): String {
        val lang = languageName(language).ifBlank { "the original language" }
        return "Your server is not answering. Your photo stays on this phone. Field words stay in $lang until it answers."
    }

    fun noModel(language: String): String {
        val lang = languageName(language).ifBlank { "the original language" }
        return "No model is set up. Your photo stays on this phone. Field words stay in $lang until you choose one."
    }

    fun serverTruncated(savedCount: Int, totalCount: Int, language: String): String {
        val missing = (totalCount - savedCount).coerceAtLeast(0)
        return if (savedCount > 0 && missing > 0) {
            val missingWord = if (missing == 1) "1 missing label" else "$missing missing labels"
            "$savedCount of $totalCount labels are saved on this phone. Retrying checks only the $missingWord."
        } else {
            val lang = languageName(language).ifBlank { "the original language" }
            "Field words stay in $lang until you translate again."
        }
    }

    fun translatingProgress(doneBatches: Int, totalBatches: Int): String =
        if (totalBatches > 0) "Translating labels\u2026 ${doneBatches.coerceAtMost(totalBatches)} of $totalBatches"
        else "Translating labels\u2026"

    fun translatingReadyDetail(doneFields: Int, totalFields: Int): String =
        "$doneFields of $totalFields labels ready. Use cards below now."

    fun updatingDetail(count: Int): String =
        if (count == 1) "Checking 1 missing label. Zero images resent."
        else "Checking $count missing labels. Zero images resent."

    fun stoppedBanner(kept: Int, total: Int): String =
        "Translation stopped. $kept of $total labels kept."

    fun missingLabelsTitle(count: Int): String =
        if (count == 1) "1 label needs translation" else "$count labels need translation"

    fun optionsMatched(matched: Int, expected: Int): String =
        "$matched of $expected options matched"

    /** A language as a person reads it: `de` and `German` both show as German. */
    fun languageName(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        return PersonLanguage.of(t).ifBlank { t }
    }

    fun packPromptBody(language: String): String {
        val lang = languageName(language).ifBlank { "this" }
        return "Download the $lang language model (~30 MB) to translate labels on this phone. Google gets basic diagnostics, not your form text."
    }

    fun getLanguageButton(language: String): String {
        val name = languageName(language)
        return if (name.isBlank()) GET_LANGUAGE else "Get $name"
    }

    fun waitingTag(language: String): String =
        "${languageName(language).ifBlank { "Original" }} \u00B7 waiting"

    fun headerSource(source: TranslationSource): String = when (source) {
        TranslationSource.Server -> SOURCE_SERVER
        TranslationSource.OnDevice -> SOURCE_ON_DEVICE
        TranslationSource.Mixed -> SOURCE_MIXED
        TranslationSource.None -> ""
    }

    fun phoneReadHeader(count: Int): String =
        "Read on the phone \u00B7 $count ${if (count == 1) "field" else "fields"} found"

    fun translationWaiting(language: String): String =
        "${languageName(language).ifBlank { "Original" }} \u00B7 not translated yet"

    fun setLanguageTag(language: String): String =
        "${languageName(language).ifBlank { "Original" }} \u00B7 set language"

    fun missingPageBanner(missing: List<Int>, totalPages: Int): String =
        if (missing.size == 1) "Page ${missing.first()} of $totalPages is not added yet."
        else "Pages ${missing.joinToString(", ")} of $totalPages are not added yet."

    fun notInPhotoPage(page: Int): String =
        "This field is on page $page, which is not added yet. Add the page to read it."

    fun failedPageLine(page: Int): String = "Page $page could not be read."

    fun copiedAnnouncement(value: String): String = "Copied, $value"

    fun fromAboutMe(label: String, dateFormatted: String = ""): String =
        if (dateFormatted.isBlank()) "From About me: $label" else "From About me: $label, added $dateFormatted"

    fun fromPeople(name: String, role: String): String =
        if (role.isBlank()) "From People: $name" else "From People: $name, ${role.replaceFirstChar(Char::lowercase)}"

    fun fromEarlierForm(dateFormatted: String): String =
        if (dateFormatted.isBlank()) "From your last form" else "From your last form, $dateFormatted"

    fun rememberDetail(label: String): String =
        "Updates $label in About me with today's date. Forms already read keep the old value."

    fun teachDetail(value: String, label: String, formTitle: String, dateFormatted: String): String =
        "Saves \"$value\" in About me as your ${label.replaceFirstChar(Char::lowercase)}, with $formTitle and $dateFormatted as proof."

    fun countsSpoken(c: FormCounts): String = buildList {
        if (c.ready > 0) add("${c.ready} ready")
        if (c.check > 0) add("${c.check} to check")
        if (c.byHand > 0) add("${c.byHand} by hand")
        if (c.done > 0) add("${c.done} done")
    }.joinToString(", ").ifEmpty { "No fields yet" }

    fun cropSpoken(f: FormField): String = when {
        f.lockedType != null || f.state == FormState.Locked -> MASKED_CROP
        f.blurry -> "Photo crop of ${f.printedLabel}, $BLURRY_CROP"
        else -> "Photo crop of ${f.printedLabel}"
    }

    fun fieldSpoken(f: FormField, total: Int, setLanguage: String, showOriginal: Boolean): String {
        val (primary, original) = FormRules.displayLabel(f, setLanguage, showOriginal)
        val stateWord = when {
            f.markedDone -> DONE
            f.notInPhoto -> NOT_IN_PHOTO
            else -> f.state.label
        }
        return buildList {
            add("field ${f.number} of $total")
            add(stateWord)
            if (f.translationFlag == TranslationFlag.NotTranslated) add(PILL_NOT_TRANSLATED)
            if (f.translationFlag == TranslationFlag.CheckTranslation) {
                add(PILL_CHECK_TRANSLATION)
                if (f.translationReason == TranslationReason.OptionCountMismatch && f.expectedOptions > 0) {
                    add(optionsMatched(f.matchedOptions, f.expectedOptions))
                }
            }
            add(primary)
            if (!original.isNullOrBlank()) {
                val lang = languageName(f.printedLanguage).ifBlank { "original" }
                add("printed in $lang as $original")
            }
            if (f.handwrittenLabel) add(HANDWRITTEN)
            when {
                f.state == FormState.Locked -> add(lockedBody(f.lockedType ?: LockedType.Id))
                f.state == FormState.SignByHand -> add(SIGNATURE_BODY)
                f.state == FormState.AlreadyWritten -> {
                    val shown = FormRules.displayHandwritten(f, showOriginal)
                    if (shown.isNotBlank()) add("written as $shown")
                }
                f.blurry -> add(BLURRY_LINE)
                f.notInPhoto -> Unit
                f.value.isNotBlank() -> add("suggested answer ${f.value}")
                f.chooserQuestion.isNotBlank() -> add(f.chooserQuestion)
                else -> add(NO_SAVED_ANSWER)
            }
            if (f.sourceLabel.isNotBlank() && f.state != FormState.Locked && f.state != FormState.SignByHand) {
                add(f.sourceLabel.replaceFirstChar(Char::lowercase))
            }
        }.joinToString(", ")
    }

    fun stayInHandsHeading(count: Int): String =
        if (count == 1) "1 field stays in your hands" else "$count fields stay in your hands"

    fun stayInHandsSummary(fields: List<FormField>): String =
        fields.map { f ->
            when {
                f.state == FormState.SignByHand -> "signature"
                f.lockedType == LockedType.Id -> "ID number"
                f.lockedType != null -> f.lockedType.noun
                else -> f.printedLabel
            }
        }.distinct().joinToString(" and ").replaceFirstChar(Char::uppercase)
}

/** Pure rules for form privacy, states, labels, quotes, copying, retrying, and PDF omission. */
object FormRules {
    private val DATE_OUT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    private val FORBIDDEN_ACTION_PATTERNS = listOf(
        Regex("\\bsubmit\\b", RegexOption.IGNORE_CASE),
        Regex("\\bsend\\b", RegexOption.IGNORE_CASE),
        Regex("\\bupload\\b", RegexOption.IGNORE_CASE),
        Regex("\\bfile\\s+(this|the|form|it|now)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bauto[- ]?fill\\b", RegexOption.IGNORE_CASE),
        Regex("^\\s*sign\\s*$", RegexOption.IGNORE_CASE),
        Regex("^\\s*file\\s*$", RegexOption.IGNORE_CASE),
        Regex("\\bsign\\s+(this|the|form|it|now)\\b", RegexOption.IGNORE_CASE),
    )

    private val LANG_ALIASES = mapOf(
        "en" to "english",
        "eng" to "english",
        "english" to "english",
        "de" to "german",
        "deu" to "german",
        "ger" to "german",
        "german" to "german",
        "deutsch" to "german",
        "fr" to "french",
        "fra" to "french",
        "fre" to "french",
        "french" to "french",
        "es" to "spanish",
        "spa" to "spanish",
        "spanish" to "spanish",
        "it" to "italian",
        "ita" to "italian",
        "italian" to "italian",
        "nl" to "dutch",
        "nld" to "dutch",
        "dutch" to "dutch",
    )

    fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    fun formatDate(date: LocalDate): String = DATE_OUT.format(date)

    fun formatSourceDate(iso: String): String {
        val trimmed = iso.trim()
        if (trimmed.isEmpty()) return ""
        return runCatching { LocalDate.parse(trimmed).format(DATE_OUT) }.getOrDefault(trimmed)
    }

    fun pdfFileName(title: String, date: LocalDate): String {
        val cleanTitle = title.trim()
            .replace(Regex("[/\\\\:*?\"<>|]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { "Paper form" }
        return "$cleanTitle, ${formatDate(date)}"
    }

    private fun canonicalLanguage(raw: String): String {
        val lower = raw.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return ""
        LANG_ALIASES[lower]?.let { return it }
        val base = lower.substringBefore('-').substringBefore('_')
        LANG_ALIASES[base]?.let { return it }
        val display = PersonLanguage.of(base).trim().lowercase(Locale.ROOT)
        return if (display.isNotEmpty()) display else base
    }

    fun sameLanguage(a: String, b: String): Boolean {
        val nx = canonicalLanguage(a)
        val ny = canonicalLanguage(b)
        return nx.isNotEmpty() && ny.isNotEmpty() && nx == ny
    }

    /** Fixed list of locked field types in code. Checked against both printed and translated labels. */
    fun lockedTypeOf(label: String): LockedType? {
        val n = normalize(label)
        if (n.isEmpty()) return null
        fun has(vararg terms: String) = terms.any { t ->
            val nt = normalize(t)
            Regex("(^| )$nt( |$)").containsMatchIn(n)
        }
        fun hasStem(vararg stems: String) = stems.any { n.contains(normalize(it)) }
        return when {
            hasStem("password", "passwort", "kennwort", "passcode", "geheimzahl") ||
                has("pin", "pin code", "secret code", "mot de passe") ->
                LockedType.Password
            hasStem("passport", "reisepass", "passnummer", "passeport") ||
                has("passport number", "passport no") ->
                LockedType.Passport
            hasStem("sozialversicherung", "rentenversicherung") ||
                has("social security", "ssn", "sv nummer", "national insurance", "ahv", "avs", "securite sociale") ->
                LockedType.SocialSecurity
            hasStem("steuer") ||
                has("tax", "tax id", "tax number", "tax no", "tin", "tax identification", "numero fiscal") ->
                LockedType.Tax
            hasStem("kontonummer", "bankkonto", "bankverbindung", "kreditkarte", "kartennummer") ||
                has("iban", "bic", "swift", "bank", "bank account", "bank details", "account number", "account no", "sort code", "routing number", "credit card", "card number", "compte bancaire") ->
                LockedType.Bank
            hasStem("krankenversicherung", "krankenkasse", "gesundheit", "diagnose", "diagnosis", "medikament", "allergie", "blutgruppe") ||
                has("health", "health insurance", "health detail", "health details", "medical", "medication", "allergy", "blood group", "sante") ->
                LockedType.Health
            hasStem("personalausweis", "ausweisnummer", "identitatskarte", "dokumentennummer") ||
                has("id number", "id no", "id document", "id document number", "identity card", "national id", "ausweis", "carte d identite", "ausweis nr") ->
                LockedType.Id
            else -> null
        }
    }

    /** Fixed signature detection in code. */
    fun isSignature(label: String): Boolean {
        val n = normalize(label)
        if (n.isEmpty()) return false
        return listOf("signature", "unterschrift", "signatur", "sign here", "hier unterschreiben", "autograph", "handzeichen")
            .any { t -> Regex("(^| )${normalize(t)}( |$)").containsMatchIn(n) }
    }

    fun classifyKind(printedLabel: String, translatedLabel: String = "", hasOptions: Boolean = false): FormKind {
        val combined = "$printedLabel $translatedLabel"
        if (isSignature(printedLabel) || isSignature(translatedLabel)) return FormKind.Signature
        if (lockedTypeOf(printedLabel) != null || lockedTypeOf(translatedLabel) != null) return FormKind.Locked
        val n = normalize(combined)
        fun has(vararg terms: String) = terms.any { t -> Regex("(^| )${normalize(t)}( |$)").containsMatchIn(n) }
        return when {
            has("child s name", "childs name", "child name", "name des kindes", "name of child", "vorname des kindes", "kind name", "schulername", "schuler name", "student name", "pupil name", "nom de l enfant") ->
                FormKind.ChildName
            has("date of birth", "birth date", "birthdate", "dob", "geburtsdatum", "geboren am", "birthday", "date de naissance", "geburtstag") ->
                FormKind.BirthDate
            has("e mail", "email", "e mail adresse", "email address", "mailadresse", "courriel") ->
                FormKind.Email
            has("phone", "telephone", "telefon", "telefonnummer", "mobil", "handy", "handynummer", "mobilnummer", "tel", "mobile") ->
                FormKind.Phone
            has("address", "anschrift", "adresse", "home address", "wohnanschrift", "street", "strasse", "wohnort", "postal address") ->
                FormKind.Address
            has("full name", "your name", "parent name", "guardian", "erziehungsberechtigte", "erziehungsberechtigter", "vor und nachname", "familienname", "nachname", "vorname") ->
                FormKind.Name
            hasOptions -> FormKind.Choice
            else -> FormKind.Text
        }
    }

    /** Enforces locked and signature blocking in code, wiping any value, suggestion, or handwritten text. */
    fun enforcePrivacy(field: FormField): FormField {
        val locked = lockedTypeOf(field.printedLabel) ?: lockedTypeOf(field.translatedLabel) ?: field.lockedType
        if (locked != null || field.kind == FormKind.Locked || field.state == FormState.Locked) {
            return field.copy(
                kind = FormKind.Locked,
                lockedType = locked ?: LockedType.Id,
                state = FormState.Locked,
                value = "",
                handwrittenValue = "",
                handwrittenTranslation = "",
                sourceKind = FormSourceKind.None,
                sourceLabel = "",
                sourceProof = "",
                sourceDate = "",
                sourceMemoryId = 0,
                sourcePersonId = 0,
                choices = emptyList(),
                chooserQuestion = "",
                confirmed = false,
                copied = false,
                typedNow = false,
                markedDone = false,
                remembered = false,
                rememberedMemoryId = 0,
            )
        }
        if (isSignature(field.printedLabel) || isSignature(field.translatedLabel) || field.kind == FormKind.Signature || field.state == FormState.SignByHand) {
            return field.copy(
                kind = FormKind.Signature,
                lockedType = null,
                state = FormState.SignByHand,
                value = "",
                handwrittenValue = "",
                handwrittenTranslation = "",
                sourceKind = FormSourceKind.None,
                sourceLabel = "",
                sourceProof = "",
                sourceDate = "",
                sourceMemoryId = 0,
                sourcePersonId = 0,
                choices = emptyList(),
                chooserQuestion = "",
                confirmed = false,
                copied = false,
                typedNow = false,
                markedDone = false,
                remembered = false,
                rememberedMemoryId = 0,
            )
        }
        return field
    }

    /** Returns (primaryLabel, printedOriginalBelowOrNull). Same-language lines are shown once. */
    fun displayLabel(field: FormField, setLanguage: String, showOriginal: Boolean): Pair<String, String?> {
        if (showOriginal) return field.printedLabel to null
        val trans = field.translatedLabel.trim()
        if (trans.isEmpty()) return field.printedLabel to null
        if (trans.equals(field.printedLabel.trim(), ignoreCase = true)) return field.printedLabel to null
        if (sameLanguage(field.printedLanguage, setLanguage)) return field.printedLabel to null
        return trans to field.printedLabel
    }

    /** Handwritten value keeps the original first and adds translation in brackets when present. */
    fun displayHandwritten(field: FormField, showOriginal: Boolean): String {
        val raw = field.handwrittenValue.trim()
        if (raw.isEmpty()) return ""
        val trans = field.handwrittenTranslation.trim()
        return if (showOriginal || trans.isEmpty() || trans.equals(raw, ignoreCase = true)) raw else "$raw ($trans)"
    }

    /** Verifies a printed quote stands on the page text (whitespace-normalized whole-word check). */
    fun verifyPrintedQuote(pageText: String, quote: String): Boolean {
        val words = quote.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty() || pageText.isBlank()) return false
        val pattern = Regex(
            "(?<![\\p{L}\\d])" + words.joinToString("\\s+") { Regex.escape(it) } + "(?![\\p{L}\\d])",
            RegexOption.IGNORE_CASE,
        )
        return pattern.containsMatchIn(pageText)
    }

    /** Counts in words matching the approved design: ready, to check, by hand (unknown/needs-look/already-written/locked/signature), done. */
    fun counts(fields: List<FormField>): FormCounts {
        var ready = 0
        var check = 0
        var byHand = 0
        var done = 0
        fields.forEach { raw ->
            val f = enforcePrivacy(raw)
            when {
                f.markedDone -> done++
                f.state == FormState.Ready -> ready++
                f.state == FormState.Check -> check++
                else -> byHand++
            }
        }
        return FormCounts(ready = ready, check = check, byHand = byHand, done = done, total = fields.size)
    }

    /** Missing page numbers between 1 and [totalPages]. */
    fun missingPages(note: FormNote): List<Int> {
        val have = note.pages.filter { !it.failed }.map { it.number }.toSet()
        return (1..note.totalPages).filter { it !in have }
    }

    /** Ready fields in printed order joined with labels. Never marks anything done on the paper. */
    fun copyAllReadyText(fields: List<FormField>, setLanguage: String, showOriginal: Boolean): String =
        fields.asSequence()
            .map(::enforcePrivacy)
            .filter { it.state == FormState.Ready && it.value.isNotBlank() && !it.notInPhoto && !it.blurry }
            .sortedWith(compareBy({ it.page }, { it.number }))
            .joinToString("\n") { f ->
                val label = displayLabel(f, setLanguage, showOriginal).first
                "$label: ${f.value}"
            }

    /** Enabled after at least one non-locked, non-signature field is copied or confirmed. */
    fun canSaveFilledCopy(fields: List<FormField>): Boolean =
        fields.map(::enforcePrivacy).any { f ->
            f.state != FormState.Locked && f.state != FormState.SignByHand && (f.copied || f.confirmed) && f.value.isNotBlank()
        }

    /** Fields written to the saved copy PDF. Locked fields and signature boxes are always omitted. */
    fun pdfFields(fields: List<FormField>): List<FormField> =
        fields.asSequence()
            .map(::enforcePrivacy)
            .filter { f ->
                f.state != FormState.Locked &&
                    f.state != FormState.SignByHand &&
                    !f.notInPhoto &&
                    (f.value.isNotBlank() || f.handwrittenValue.isNotBlank())
            }
            .sortedWith(compareBy({ it.page }, { it.number }))
            .toList()

    fun hasAnyTranslation(fields: List<FormField>, setLanguage: String): Boolean =
        fields.any { f ->
            displayLabel(f, setLanguage, false).second != null ||
                (f.handwrittenValue.isNotBlank() && f.handwrittenTranslation.isNotBlank() && !f.handwrittenTranslation.equals(f.handwrittenValue, true))
        }

    private fun FormNote.clearSavedPdf(): FormNote =
        if (savedPdfFile.isEmpty() && savedPdfId == 0L && savedPdfName.isEmpty()) this
        else copy(savedPdfFile = "", savedPdfId = 0, savedPdfName = "")

    fun applyCopy(note: FormNote, fieldId: String): FormNote =
        note.copy(fields = note.fields.map { raw ->
            if (raw.id != fieldId) raw
            else enforcePrivacy(raw).let { f ->
                if (f.state == FormState.Locked || f.state == FormState.SignByHand || f.value.isBlank()) f
                else f.copy(copied = true)
            }
        })

    /** Marks all ready non-locked, non-signature fields as copied without marking anything done on the paper. */
    fun applyCopyAllReady(note: FormNote): FormNote =
        note.copy(fields = note.fields.map { raw ->
            val f = enforcePrivacy(raw)
            if (f.state == FormState.Ready && f.value.isNotBlank() && !f.notInPhoto && !f.blurry) {
                f.copy(copied = true)
            } else {
                f
            }
        })

    fun applyConfirmAndCopy(note: FormNote, fieldId: String): FormNote =
        note.copy(fields = note.fields.map { raw ->
            if (raw.id != fieldId) raw
            else enforcePrivacy(raw).let { f ->
                if (f.state == FormState.Locked || f.state == FormState.SignByHand || f.value.isBlank()) f
                else f.copy(state = FormState.Ready, confirmed = true, copied = true)
            }
        }).clearSavedPdf()

    /** Clears the suggestion for this form only, saves nothing, and remembers not to offer it again here. */
    fun applyNotSure(note: FormNote, fieldId: String): FormNote =
        note.copy(fields = note.fields.map { raw ->
            if (raw.id != fieldId) raw
            else enforcePrivacy(raw).let { f ->
                if (f.state == FormState.Locked || f.state == FormState.SignByHand) f
                else {
                    val dismissed = if (f.value.isNotBlank()) (f.dismissedValues + f.value.trim()).distinct() else f.dismissedValues
                    f.copy(
                        state = FormState.Unknown,
                        value = "",
                        sourceKind = FormSourceKind.None,
                        sourceLabel = "",
                        sourceProof = "",
                        sourceDate = "",
                        sourceMemoryId = 0,
                        sourcePersonId = 0,
                        confirmed = false,
                        copied = false,
                        typedNow = false,
                        remembered = false,
                        dismissedValues = dismissed,
                    )
                }
            }
        }).clearSavedPdf()

    /** Saves an edit or typed value on this form. About me is updated only when [remember] is true. */
    fun applyEdit(
        note: FormNote,
        fieldId: String,
        newValue: String,
        remember: Boolean,
        today: LocalDate,
        memoryId: Long = 0,
        markCopied: Boolean = true,
    ): FormNote {
        val cleaned = newValue.trim()
        val dateStr = formatDate(today)
        return note.copy(fields = note.fields.map { raw ->
            if (raw.id != fieldId) raw
            else enforcePrivacy(raw).let { f ->
                if (f.state == FormState.Locked || f.state == FormState.SignByHand) f
                else if (cleaned.isEmpty()) f.copy(value = "", state = FormState.Unknown, sourceKind = FormSourceKind.None, sourceLabel = "", sourceProof = "", typedNow = false, confirmed = false, copied = false)
                else {
                    val label = displayLabel(f, note.setLanguage, false).first
                    val isAlready = f.state == FormState.AlreadyWritten
                    f.copy(
                        value = cleaned,
                        handwrittenValue = if (isAlready) cleaned else f.handwrittenValue,
                        handwrittenTranslation = if (isAlready && cleaned != f.handwrittenValue) "" else f.handwrittenTranslation,
                        state = if (isAlready) FormState.AlreadyWritten else FormState.Ready,
                        blurry = false,
                        typedNow = true,
                        confirmed = true,
                        copied = markCopied || f.copied,
                        remembered = remember,
                        rememberedMemoryId = if (remember) memoryId else f.rememberedMemoryId,
                        sourceKind = if (remember) FormSourceKind.AboutMe else FormSourceKind.Typed,
                        sourceLabel = if (remember) FormSay.fromAboutMe(label, dateStr) else FormSay.TYPED_SOURCE,
                        sourceDate = today.toString(),
                        sourceProof = if (remember) "Saved from ${note.title} on $dateStr" else "",
                        choices = emptyList(),
                        chooserQuestion = "",
                    )
                }
            }
        }).clearSavedPdf()
    }

    /** Undoes remembering an answer while keeping the form field consistent. */
    fun applyUndoRemember(note: FormNote, fieldId: String, previous: FormField): FormNote =
        note.copy(fields = note.fields.map { if (it.id == fieldId) enforcePrivacy(previous) else it }).clearSavedPdf()

    fun applyPickChild(note: FormNote, fieldId: String, candidate: FormCandidate): FormNote =
        note.copy(
            selectedChildId = candidate.personId.takeIf { it > 0 } ?: note.selectedChildId,
            fields = note.fields.map { raw ->
                if (raw.id != fieldId) raw
                else enforcePrivacy(raw).copy(
                    value = candidate.value,
                    state = FormState.Ready,
                    sourceKind = FormSourceKind.People,
                    sourceLabel = candidate.sourceLabel,
                    sourceProof = candidate.proof,
                    sourcePersonId = candidate.personId,
                    choices = emptyList(),
                    chooserQuestion = "",
                )
            },
        ).clearSavedPdf()

    fun applyMarkDone(note: FormNote, fieldId: String): FormNote =
        note.copy(fields = note.fields.map { raw ->
            if (raw.id != fieldId) raw
            else enforcePrivacy(raw).let { f ->
                if (f.state == FormState.AlreadyWritten) f.copy(markedDone = !f.markedDone) else f
            }
        }).clearSavedPdf()

    fun toggleOriginal(note: FormNote): FormNote = note.copy(showOriginal = !note.showOriginal).clearSavedPdf()

    /**
     * Merges a retry read without duplicating fields and without dropping typed answers,
     * edits, confirmed choices, dismissed suggestions, or mark-done state.
     */
    fun mergeRetry(existing: FormNote, fresh: FormNote, onlyPage: Int? = null): FormNote {
        val mergedPages = if (onlyPage == null) {
            (existing.pages.associateBy { it.number } + fresh.pages.filter { !it.failed }.associateBy { it.number })
                .values.sortedBy { it.number }
        } else {
            val replacement = fresh.pages.firstOrNull { it.number == onlyPage }
            existing.pages.map { p -> if (p.number == onlyPage && replacement != null) replacement else p }
                .let { list -> if (replacement != null && list.none { it.number == onlyPage }) (list + replacement).sortedBy { it.number } else list }
        }

        val existingKeys = keyFields(existing.fields)
        val oldByKey = existingKeys.toMap()
        val oldById = existing.fields.associateBy { it.id }
        val oldLegacyByBase = existing.fields
            .filterNot { FormIds.isStable(it.id) }
            .groupBy { legacyBaseKey(it) }
        val kept = mutableListOf<FormField>()
        val seenExistingIds = mutableSetOf<String>()
        val seenFreshKeys = mutableSetOf<String>()

        val incomingPairs = keyFields(fresh.fields.filter { onlyPage == null || it.page == onlyPage })
        incomingPairs.forEach { (key, incomingRaw) ->
            val incoming = enforcePrivacy(incomingRaw)
            if (!seenFreshKeys.add(key)) return@forEach
            val old = (if (FormIds.isStable(incoming.id)) oldById[incoming.id] else null)?.takeIf { it.id !in seenExistingIds }
                ?: oldByKey[key]?.takeIf { it.id !in seenExistingIds }
                ?: oldById[incoming.id]?.takeIf {
                    it.id !in seenExistingIds &&
                        FormRules.normalize(it.printedLabel) == FormRules.normalize(incoming.printedLabel) &&
                        it.page == incoming.page
                }
                ?: if (FormIds.isStable(incoming.id)) {
                    // Match pre-upgrade non-stable IDs (e.g. p1-f1) to incoming stable IDs by (page, label) occurrence.
                    oldLegacyByBase[legacyBaseKey(incoming)]?.firstOrNull { it.id !in seenExistingIds }
                } else {
                    null
                }
            if (old == null) {
                kept += incoming
            } else {
                seenExistingIds += old.id
                val preserveUser = old.typedNow || old.confirmed || old.markedDone || old.dismissedValues.isNotEmpty() || old.copied || old.remembered || old.value.isNotBlank() || old.handwrittenValue.isNotBlank()
                kept += if (preserveUser) {
                    enforcePrivacy(
                        old.copy(
                            translatedLabel = incoming.translatedLabel.ifBlank { old.translatedLabel },
                            printedLanguage = incoming.printedLanguage.ifBlank { old.printedLanguage },
                            options = incoming.options.ifEmpty { old.options },
                            translatedOptions = incoming.translatedOptions.ifEmpty { old.translatedOptions },
                            cropFile = incoming.cropFile.ifBlank { old.cropFile },
                            spot = incoming.spot ?: old.spot,
                            column = if (incoming.column > 0) incoming.column else old.column,
                            row = if (incoming.row > 0) incoming.row else old.row,
                            section = incoming.section.ifBlank { old.section },
                            notInPhoto = false,
                        ),
                    )
                } else {
                    enforcePrivacy(
                        incoming.copy(
                            id = old.id,
                            cropFile = incoming.cropFile.ifBlank { old.cropFile },
                            spot = incoming.spot ?: old.spot,
                            column = if (incoming.column > 0) incoming.column else old.column,
                            row = if (incoming.row > 0) incoming.row else old.row,
                            section = incoming.section.ifBlank { old.section },
                            dismissedValues = old.dismissedValues,
                        ),
                    )
                }
            }
        }

        existing.fields.forEach { old ->
            if (old.id !in seenExistingIds) kept += enforcePrivacy(old)
        }

        val ordered = kept.sortedWith(compareBy({ it.page }, { it.number }))
            .mapIndexed { idx, f -> f.copy(number = idx + 1) }

        return existing.copy(
            title = if (existing.title == "Paper form" && fresh.title.isNotBlank()) fresh.title else existing.title,
            subtitle = existing.subtitle.ifBlank { fresh.subtitle },
            pages = mergedPages,
            totalPages = maxOf(existing.totalPages, fresh.totalPages, mergedPages.maxOfOrNull { it.number } ?: 1),
            fields = ordered,
            extractionDone = existing.extractionDone || fresh.extractionDone,
            sourceHash = fresh.sourceHash.ifBlank { existing.sourceHash },
            glossary = existing.glossary.ifEmpty { fresh.glossary },
            serverState = if (onlyPage != null && fresh.pages.any { it.number == onlyPage && !it.failed }) existing.serverState else fresh.serverState,
        ).clearSavedPdf()
    }

    /** Adds a newly scanned page (up to [FormNote.MAX_PAGES]) in order, replacing missing-page placeholders. */
    fun mergeAddedPage(existing: FormNote, page: FormPage, newFields: List<FormField>): FormNote {
        if (existing.pages.size >= FormNote.MAX_PAGES && existing.pages.none { it.number == page.number }) return existing
        val pages = (existing.pages.filterNot { it.number == page.number } + page).sortedBy { it.number }
        val dropPlaceholders = existing.fields.filterNot { it.notInPhoto && it.page == page.number }
        val oldKeys = keyFields(dropPlaceholders).map { it.first }.toSet()
        val oldIds = dropPlaceholders.map { it.id }.toSet()
        val added = keyFields(newFields).map { (k, f) -> k to enforcePrivacy(f) }
            .filter { (k, f) -> if (FormIds.isStable(f.id)) f.id !in oldIds else k !in oldKeys }
            .map { it.second }
        val ordered = (dropPlaceholders + added)
            .sortedWith(compareBy({ it.page }, { it.number }))
            .mapIndexed { idx, f -> f.copy(number = idx + 1) }
        return existing.copy(
            pages = pages,
            totalPages = maxOf(existing.totalPages, pages.maxOfOrNull { it.number } ?: 1),
            fields = ordered,
        ).clearSavedPdf()
    }

    /** Detects when a batch holds two clearly different form titles, keeping untitled continuation pages with their form. */
    fun detectTwoForms(pages: List<FormPage>): FormBatchQuestion? {
        val usable = pages.filter { !it.failed }.sortedBy { it.number }
        if (usable.size < 2) return null
        val groups = linkedMapOf<String, MutableList<FormPage>>()
        val leadingUntitled = mutableListOf<FormPage>()
        var currentKey: String? = null
        for (p in usable) {
            if (p.title.isNotBlank()) {
                val key = normalize(p.title)
                currentKey = key
                val bucket = groups.getOrPut(key) { mutableListOf() }
                if (leadingUntitled.isNotEmpty()) {
                    bucket.addAll(leadingUntitled)
                    leadingUntitled.clear()
                }
                bucket += p
            } else if (currentKey != null) {
                groups.getValue(currentKey) += p
            } else {
                leadingUntitled += p
            }
        }
        if (groups.size < 2) return null
        val orderedKeys = groups.keys.toList()
        val first = groups.getValue(orderedKeys[0])
        val second = orderedKeys.drop(1).flatMap { groups.getValue(it) }
        return FormBatchQuestion(
            question = FormSay.SPLIT_BATCH_QUESTION,
            firstTitle = first.first { it.title.isNotBlank() }.title,
            secondTitle = groups.getValue(orderedKeys[1]).first { it.title.isNotBlank() }.title,
            firstPages = first.map { it.number }.sorted(),
            secondPages = second.map { it.number }.sorted(),
        )
    }

    /** Splits a two-form batch into two standalone cards, renumbering pages and remapping field page numbers. */
    fun splitBatch(note: FormNote, secondCreatedAt: Long): Pair<FormNote, FormNote>? {
        val split = note.splitBatch ?: return null
        fun renumber(title: String, pageNums: List<Int>, createdAt: Long): FormNote {
            val chosen = pageNums.toSet()
            val sortedPages = note.pages.filter { it.number in chosen }.sortedBy { it.number }
            val pageMap = sortedPages.mapIndexed { idx, p -> p.number to (idx + 1) }.toMap()
            val newPages = sortedPages.mapIndexed { idx, p -> p.copy(number = idx + 1) }
            val newFields = note.fields.filter { it.page in chosen }
                .sortedWith(compareBy({ it.page }, { it.number }))
                .mapIndexed { idx, f -> f.copy(page = pageMap[f.page] ?: 1, number = idx + 1) }
            return note.copy(
                title = title,
                totalPages = newPages.size.coerceAtLeast(1),
                pages = newPages,
                fields = newFields,
                splitBatch = null,
                createdAt = createdAt,
            ).clearSavedPdf()
        }
        val firstNote = renumber(split.firstTitle.ifBlank { note.title }, split.firstPages, note.createdAt)
        val secondNote = renumber(split.secondTitle.ifBlank { "Paper form" }, split.secondPages, secondCreatedAt)
        return firstNote to secondNote
    }

    /** Returns true if [text] offers a forbidden action (submit, send, upload, file, auto-fill, sign). */
    fun offersForbiddenAction(text: String): Boolean =
        FORBIDDEN_ACTION_PATTERNS.any { it.containsMatchIn(text) }

    private fun legacyBaseKey(f: FormField): String =
        "${f.page}:${normalize(f.printedLabel).ifEmpty { f.id }}"

    /** Keys stable bbox/column IDs directly; legacy IDs include occurrence index so duplicate labels survive. */
    private fun keyFields(fields: List<FormField>): List<Pair<String, FormField>> {
        val counts = mutableMapOf<String, Int>()
        return fields.map { f ->
            if (FormIds.isStable(f.id)) {
                "id:${f.id}" to f
            } else {
                val base = legacyBaseKey(f)
                val occ = counts.getOrDefault(base, 0)
                counts[base] = occ + 1
                "legacy:$base#$occ" to f
            }
        }
    }
}
