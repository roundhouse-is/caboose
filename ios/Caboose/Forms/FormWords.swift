import Foundation

/// Shared user-facing words for Fill a form (#461). Kept in one place so `FormWordsTests`
/// can verify the exact approved labels and confirm no action offers submit, send, upload,
/// file, auto-fill or sign.
nonisolated enum FormWords {
    // MARK: Entry and navigation

    static let menuTitle = "Fill a form"
    static let menuDetail = "Photo of a paper form"
    static let cameraNote = "Keep the whole page in the frame. Add up to 8 pages of one form. Words are read on this phone first. Your server gets the words, or the photo once if it has a seeing model, to read labels and translations. Saved answers stay on this phone. Nothing is sent to the form owner or signed."
    static let tempChatBeforeRead = "Temporary chat. Nothing is kept after it ends."
    static let takePhoto = "Take a photo"
    static let pickPhotos = "Pick photos of it"
    static let pickPdf = "Pick a PDF"
    static let readDraftButton = "Fill a form"
    static let back = "Back"
    static let openForm = "Open form"

    // MARK: Header and counts

    static func sourceLine(kind: FormCard.SourceKind, pages: Int) -> String {
        let what = kind == .pdf ? "PDF form" : "Photo of a paper form"
        let count = pages == 1 ? "1 page" : "\(pages) pages"
        return "\(what) · \(count)"
    }
    static func countReady(_ n: Int) -> String { "\(n) ready" }
    static func countCheck(_ n: Int) -> String { "\(n) to check" }
    static func countByHand(_ n: Int) -> String { "\(n) by hand" }
    static func printedOrderSummary(subtitle: String, total: Int) -> String {
        let fields = total == 1 ? "1 field" : "\(total) fields"
        return subtitle.isEmpty ? "\(fields), in printed order." : "\(subtitle). \(fields), in printed order."
    }
    static func fieldPosition(index: Int, total: Int, page: Int, pageCount: Int) -> String {
        pageCount > 1 ? "Page \(page) · Field \(index) of \(total)" : "Field \(index) of \(total)"
    }
    static func twoInHandsLine(_ count: Int, names: String) -> String {
        count == 1 ? "1 field stays in your hands" : "\(count) fields stay in your hands"
    }

    // MARK: States (exact words, always shown beside a lamp)

    static let stateReady = "Ready"
    static let stateCheck = "Check"
    static let stateUnknown = "Unknown"
    static let stateNeedsLook = "Needs a look"
    static let stateAlreadyWritten = "Already written"
    static let stateLocked = "Locked"
    static let stateSignByHand = "Sign by hand"
    static let stateNotInPhoto = "Not in the photo"

    // MARK: Tags and helpers

    static let handwrittenTag = "Handwritten"
    static let setLanguageTag = "set language"
    static let notTranslatedTag = "not translated yet"
    static let notTranslatedPill = "Not translated"
    static let checkTranslationPill = "Check translation"
    static let notSentToTranslate = "Not sent to translate"
    /// A language as a person reads it: `de` and `German` both show as German.
    static func languageName(_ raw: String) -> String {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.isEmpty ? "" : FormOnDeviceLanguage.displayName(for: t)
    }
    static func waitingTag(language: String) -> String {
        let name = languageName(language)
        return "\(name.isEmpty ? "Original" : name) · waiting"
    }
    static let sourceServer = "From your server"
    static let sourceOnDevice = "Translated on this iPhone"
    static let sourceOnDeviceCard = "On this iPhone"
    static let sourceMixed = "From your server and this iPhone"
    static let onDeviceNote = "Translated on this iPhone. Check short abbreviations against the paper."
    static func headerTranslatedProgress(_ done: Int, total: Int) -> String {
        "\(done) of \(total) translated."
    }
    static func savedLabelsHeader(_ kept: Int, total: Int) -> String {
        "\(kept) of \(total) labels saved on this phone."
    }
    static func translatingBatch(completed: Int, total: Int) -> String {
        "Translating labels\u{2026} \(completed) of \(total)"
    }
    static func translatingReady(done: Int, total: Int) -> String {
        "\(done) of \(total) labels ready. Use cards below now."
    }
    static let updatingTranslations = "Updating translations\u{2026}"
    static func checkingMissingLabels(_ count: Int) -> String {
        count == 1 ? "Checking 1 missing label. Zero images resent." : "Checking \(count) missing labels. Zero images resent."
    }
    static func translationStopped(kept: Int, total: Int) -> String {
        "Translation stopped. \(kept) of \(total) labels kept."
    }
    static func missingLabelsTitle(_ count: Int) -> String {
        count == 1 ? "1 label needs translation" : "\(count) labels need translation"
    }
    static let missingLabelsBody = "Text only. Other fields stay ready."
    static let packPromptTitle = "Offline translation available"
    static func packPromptBody(language: String) -> String {
        let name = languageName(language)
        return "Download the \(name.isEmpty ? "language" : name) pack to translate labels on this iPhone. No text leaves your phone."
    }
    static func actionGetPack(language: String) -> String {
        let name = languageName(language)
        return "Get \(name.isEmpty ? "language" : name) pack"
    }
    static let onDeviceSettingTitle = "Translate forms on this phone"
    static let onDeviceSettingNote = "Uses Apple Translation on this iPhone when a language pack is installed. Nothing leaves your phone."
    static let formTranslationTitle = "Form translation"
    static let translateAtOnceTitle = "Translate at once"
    static let modelOverrideTitle = "Override for this model"
    static let modelRolesTitle = "Model roles"
    static let translationWaiting = "Translation is waiting."
    static let noSavedAnswer = "No saved answer. You write this one."
    static let checkBeforeWriting = "Check this before you write it."
    static let blurryLine = "This line is blurry or cut off."
    static let alreadyWrittenNote = "This box already has your writing. Check it before you hand in the form."
    static let lockedHeader = "Locked field"
    static func lockedExplanation(kind: LockedKind) -> String {
        "Caboose does not read, keep or suggest \(kind.plural). Fill it from your document."
    }
    static let signatureExplanation = "Caboose never signs a form or fills a signature box."
    static let changeDoesNotEditPeople = "Changing it here does not change People unless you tap Remember."
    static let changeDoesNotEditAbout = "Changing it here does not change About me unless you tick Remember."
    static let rememberTitle = "Remember this answer"
    static let rememberNextTime = "Remember this for next time"
    static func rememberUpdates(_ label: String) -> String {
        "Updates \(label) in About me with today's date. Forms already read keep the old value."
    }
    static func rememberNew(_ answer: String, label: String) -> String {
        "Saves \"\(answer)\" in About me as your \(label.lowercased()), with this form and today's date as proof."
    }
    static let temporaryNoRemember = "This chat is temporary, so nothing is kept after it ends."
    static let typedBefore = "No saved answer before. You typed this."
    static let youTypedThis = "You typed this."
    static let copied = "Copied"
    static let saved = "Saved"
    static let saveFailed = "It could not be saved there."
    static let copyFirstHint = "Copy or confirm a field first to save a filled copy."
    static let filledCopyNote = "Filled copy for reference only. Not written on the photo or PDF."

    // MARK: Server, offline, missing page, split

    static func serverAway(language: String) -> String {
        let lang = language.isEmpty ? "the printed language" : language
        return "Your server is not answering. Your photo stays on this phone. Field words stay in \(lang) until it answers."
    }
    static let truncatedTitle = "The server cut its reply short."
    static func truncatedBody(kept: Int, total: Int) -> String {
        let missing = max(0, total - kept)
        if kept > 0 && missing > 0 {
            let word = missing == 1 ? "label" : "labels"
            return "\(kept) of \(total) labels are saved on this phone. Retrying checks only the \(missing) missing \(word)."
        }
        return "Retrying checks the missing labels in smaller steps."
    }
    static let noModelTitle = "No model is set up."
    static func noModelBody(language: String) -> String {
        let lang = language.isEmpty ? "the printed language" : language
        return "Field words stay in \(lang) until you choose a model."
    }
    static func phoneReadHeader(_ count: Int) -> String {
        count == 1 ? "Read on the phone · 1 field found" : "Read on the phone · \(count) fields found"
    }
    static func missingPageBanner(missing: Int, total: Int) -> String {
        "Page \(missing) of \(total) is not added yet."
    }
    static let missingPageSub = "Some fields may be missing."
    static func fieldOnMissingPage(_ page: Int) -> String {
        "This field is on page \(page), which is not added yet. Add the page to read it."
    }
    static func failedPageLine(_ page: Int) -> String {
        "Page \(page) could not be read. Other pages are ready."
    }
    static let splitQuestion = "These look like two forms. Split them into separate cards?"
    static let splitConfirm = "Split into 2 forms"
    static let splitKeepOne = "Keep as one form"
    static let maxPagesNote = "A form can hold up to 8 pages."
    static let pdfUnreadable = "This PDF could not be read."
    static let photosUnreadable = "The photos could not be read. Try again."

    // MARK: Sources

    static func fromAboutMe(_ label: String, addedDate: String? = nil) -> String {
        if let addedDate, !addedDate.isEmpty {
            return "From About me: \(label), added \(addedDate)"
        }
        return "From About me: \(label)"
    }
    static func fromPeople(_ name: String, relation: String?) -> String {
        if let relation, !relation.isEmpty {
            return "From People: \(name), \(relation)"
        }
        return "From People: \(name)"
    }
    static func fromEarlierForm(date: String) -> String {
        "From your last form, \(date)"
    }

    // MARK: Chooser

    static let whichChild = "Which child?"
    static let whichPerson = "Which person?"

    // MARK: Action labels (checked by FormWordsTests)

    static let actionCopy = "Copy"
    static let actionConfirmAndCopy = "Confirm and copy"
    static let actionEdit = "Edit"
    static let actionNotSure = "Not sure"
    static let actionTypeIt = "Type it"
    static let actionRetake = "Retake"
    static let actionAddPage = "Add page"
    static let actionKeep = "Keep"
    static let actionNotNow = "Not now"
    static let actionMarkDone = "Mark done"
    static let actionSaveFilledCopy = "Save filled copy"
    static let actionCopyAllReady = "Copy all ready"
    static func actionCopyReadyCount(_ n: Int) -> String {
        n > 0 ? "Copy \(n) ready" : actionCopyAllReady
    }
    static let actionShowOriginal = "Show original"
    static let actionShowTranslation = "Show translation"
    static let actionReadAgain = "Read again"
    static let actionReadThatPageAgain = "Read that page again"
    static let actionTryAgain = "Try again"
    static let actionTranslateAgain = "Translate again"
    static let actionRetry = "Retry"
    static let actionUsePhoneRead = "Use the phone read"
    static let actionChooseModel = "Choose a model"
    static let actionSaveAndCopy = "Save and copy"
    static let actionCancel = "Cancel"
    static let actionShare = "Share"
    static let actionClose = "Close"
    static let actionUndo = "Undo"

    /// Every interactive button/action label offered by the form filling feature.
    /// `FormWordsTests` verifies none of these offer submit, send, upload, file, auto-fill or sign.
    static let allActions: [String] = [
        actionCopy,
        actionConfirmAndCopy,
        actionEdit,
        actionNotSure,
        actionTypeIt,
        actionRetake,
        actionAddPage,
        actionKeep,
        actionNotNow,
        actionMarkDone,
        actionSaveFilledCopy,
        actionCopyAllReady,
        actionCopyReadyCount(5),
        actionShowOriginal,
        actionShowTranslation,
        actionReadAgain,
        actionReadThatPageAgain,
        actionTryAgain,
        actionTranslateAgain,
        actionRetry,
        actionGetPack(language: "German"),
        actionUsePhoneRead,
        actionChooseModel,
        actionSaveAndCopy,
        actionCancel,
        actionShare,
        actionClose,
        actionUndo,
        splitConfirm,
        splitKeepOne,
        openForm,
        menuTitle,
        takePhoto,
        pickPhotos,
        pickPdf,
        readDraftButton,
    ]
}
