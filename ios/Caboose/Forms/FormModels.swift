import Foundation

/// Normalized upper-left rectangle in `[0, 1]` coordinates on a form page.
nonisolated struct FormRect: Codable, Equatable, Sendable {
    var x: Double, y: Double, width: Double, height: Double

    func clamped() -> FormRect {
        let cx = min(max(x, 0), 1)
        let cy = min(max(y, 0), 1)
        let cw = min(max(width, 0), 1 - cx)
        let ch = min(max(height, 0), 1 - cy)
        return FormRect(x: cx, y: cy, width: cw, height: ch)
    }

    func expanded(dx: Double, dy: Double) -> FormRect {
        FormRect(x: x - dx, y: y - dy, width: width + dx * 2, height: height + dy * 2).clamped()
    }
}

/// One OCR line with its normalized upper-left bounds and confidence.
nonisolated struct FormLineBox: Codable, Equatable, Sendable {
    var text: String
    var box: FormRect
    var confidence: Double = 1.0
    var blurry: Bool = false
    /// 1-based column index assigned by column-aware clustering (0 for spanning header/footer bands).
    var column: Int? = nil

    init(text: String, box: FormRect, confidence: Double = 1.0, blurry: Bool = false, column: Int? = nil) {
        self.text = text
        self.box = box
        self.confidence = confidence
        self.blurry = blurry
        self.column = column
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        text = try c.decode(String.self, forKey: .text)
        box = try c.decode(FormRect.self, forKey: .box)
        confidence = try c.decodeIfPresent(Double.self, forKey: .confidence) ?? 1.0
        blurry = try c.decodeIfPresent(Bool.self, forKey: .blurry) ?? false
        column = try c.decodeIfPresent(Int.self, forKey: .column)
    }
}

/// Lifecycle state for form label translation (independent of structure extraction).
nonisolated enum FormTranslationStatus: String, Codable, Sendable {
    case idle
    case extracting
    case translating
    case complete
    case partial
    case cancelled
    case truncated
    case offline
    case noModel = "no_model"
}

/// Origin of translated labels for honest header/per-card source labeling.
nonisolated enum FormTranslationSource: String, Codable, Sendable {
    case none
    case server
    case onDevice = "on_device"
    case mixed
}

/// On-device translation validation flag shown as a quiet pill on the card.
nonisolated enum FormValidationFlag: String, Codable, Equatable, Sendable {
    case none
    case notTranslated = "not_translated"
    case checkTranslation = "check_translation"

    var word: String? {
        switch self {
        case .none: nil
        case .notTranslated: FormWords.notTranslatedPill
        case .checkTranslation: FormWords.checkTranslationPill
        }
    }
}

/// Cached per-language translation for one stable field ID.
nonisolated struct FormFieldTranslation: Codable, Equatable, Sendable {
    var label: String
    var options: [String] = []
    var writtenTranslation: String? = nil
    var source: FormTranslationSource = .server
    var validationFlag: FormValidationFlag = .none
    var validationNote: String? = nil
    var attempts: Int = 0
    var updated: Date = .now

    init(
        label: String,
        options: [String] = [],
        writtenTranslation: String? = nil,
        source: FormTranslationSource = .server,
        validationFlag: FormValidationFlag = .none,
        validationNote: String? = nil,
        attempts: Int = 0,
        updated: Date = .now
    ) {
        self.label = label
        self.options = options
        self.writtenTranslation = writtenTranslation
        self.source = source
        self.validationFlag = validationFlag
        self.validationNote = validationNote
        self.attempts = attempts
        self.updated = updated
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        label = try c.decodeIfPresent(String.self, forKey: .label) ?? ""
        options = try c.decodeIfPresent([String].self, forKey: .options) ?? []
        writtenTranslation = try c.decodeIfPresent(String.self, forKey: .writtenTranslation)
        source = try c.decodeIfPresent(FormTranslationSource.self, forKey: .source) ?? .server
        validationFlag = try c.decodeIfPresent(FormValidationFlag.self, forKey: .validationFlag) ?? .none
        validationNote = try c.decodeIfPresent(String.self, forKey: .validationNote)
        attempts = try c.decodeIfPresent(Int.self, forKey: .attempts) ?? 0
        updated = try c.decodeIfPresent(Date.self, forKey: .updated) ?? .now
    }
}

/// One option line printed on a form (for checkbox/choice fields).
nonisolated struct FormOption: Codable, Equatable, Sendable, Hashable {
    var original: String
    var translated: String = ""

    func display(showOriginal: Bool) -> String {
        showOriginal || translated.isEmpty ? original : translated
    }
}

/// Fixed code list of sensitive/locked field categories. Never determined by model judgment alone.
nonisolated enum LockedKind: String, Codable, CaseIterable, Sendable {
    case idNumber = "id_number"
    case passport = "passport"
    case tax = "tax"
    case socialSecurity = "social_security"
    case bankAccount = "bank_account"
    case health = "health"
    case password = "password"

    var plural: String {
        switch self {
        case .idNumber: "ID numbers"
        case .passport: "passport numbers"
        case .tax: "tax numbers"
        case .socialSecurity: "social security numbers"
        case .bankAccount: "bank accounts"
        case .health: "health details"
        case .password: "passwords"
        }
    }
}

/// Semantic kind of a form field, used for strict on-phone matching.
nonisolated enum FieldKind: String, Codable, Sendable {
    case fullName = "full_name"
    case firstName = "first_name"
    case lastName = "last_name"
    case birthDate = "birth_date"
    case address = "address"
    case phone = "phone"
    case email = "email"
    case childName = "child_name"
    case childBirthDate = "child_birth_date"
    case personName = "person_name"
    case choice = "choice"
    case experience = "experience"
    case notes = "notes"
    case text = "text"
    case locked = "locked"
    case signature = "signature"
}

/// Exact field review states from the approved design.
nonisolated enum FieldState: String, Codable, Sendable {
    case ready
    case check
    case unknown
    case needsLook = "needs_look"
    case alreadyWritten = "already_written"
    case locked
    case signByHand = "sign_by_hand"
    case notInPhoto = "not_in_photo"

    var word: String {
        switch self {
        case .ready: FormWords.stateReady
        case .check: FormWords.stateCheck
        case .unknown: FormWords.stateUnknown
        case .needsLook: FormWords.stateNeedsLook
        case .alreadyWritten: FormWords.stateAlreadyWritten
        case .locked: FormWords.stateLocked
        case .signByHand: FormWords.stateSignByHand
        case .notInPhoto: FormWords.stateNotInPhoto
        }
    }
}

/// Where a suggested or entered answer came from.
nonisolated struct AnswerSource: Codable, Equatable, Sendable {
    enum Kind: String, Codable, Sendable {
        case aboutMe = "about_me"
        case people
        case earlierForm = "earlier_form"
        case typed
        case handwritten
    }

    var kind: Kind
    /// For About me: "Home address", "Phone", "Preferred instrument". For People: short name ("Mila"). For earlier form: form title.
    var label: String
    /// For People: relation ("your daughter").
    var relation: String? = nil
    /// Formatted date string like "4 Nov 2026" or "30 Dec 2026".
    var date: String? = nil
    /// Optional local proof identifiers on this phone.
    var memoryId: UUID? = nil
    var personId: Int? = nil
    var entryId: UUID? = nil
    var proofDetail: String? = nil

    var displayLine: String {
        switch kind {
        case .aboutMe:
            return FormWords.fromAboutMe(label, addedDate: date)
        case .people:
            return FormWords.fromPeople(label, relation: relation)
        case .earlierForm:
            return FormWords.fromEarlierForm(date: date ?? "")
        case .typed:
            if let date, !date.isEmpty {
                return FormWords.fromAboutMe(label, addedDate: date)
            }
            return FormWords.youTypedThis
        case .handwritten:
            return FormWords.alreadyWrittenNote
        }
    }
}

/// One candidate when two or more people match a field (for example, two children).
nonisolated struct PersonChoice: Codable, Equatable, Sendable, Identifiable {
    var personId: Int
    var name: String
    var relation: String? = nil
    var detail: String = ""
    var birthValue: String? = nil

    var id: Int { personId }
}

/// One field on a form card, kept in printed order.
nonisolated struct FormAnswerField: Codable, Equatable, Sendable, Identifiable {
    var id = UUID()
    var page: Int
    var number: Int
    /// Label in the app's set language. Equals `originalLabel` when already in the set language.
    var label: String
    /// Verbatim printed quote checked against the page words.
    var originalLabel: String
    var printedLanguage: String = ""
    var options: [FormOption] = []
    var handwrittenLabel: Bool = false
    var handwrittenValue: Bool = false
    /// Existing handwritten content on the paper (never overwritten by a saved answer).
    var writtenValue: String? = nil
    /// Optional English/set-language translation shown in brackets after `writtenValue`.
    var writtenTranslation: String? = nil
    var kind: FieldKind = .text
    var lockedKind: LockedKind? = nil
    var state: FieldState = .unknown
    /// Filename inside `store.media`. Masked for locked fields; never redrawn for blurry fields.
    var crop: String? = nil
    var cropBox: FormRect? = nil
    var blurry: Bool = false
    var missingFromPhoto: Bool = false
    var missingPageNote: String? = nil
    /// Never populated for `.locked` or `.signature`.
    var answer: String? = nil
    var source: AnswerSource? = nil
    var confirmed: Bool = false
    /// True after user taps `Not sure`: clears suggestion for this form and never offers it again here.
    var dismissed: Bool = false
    /// True after user taps `Mark done` for an `Already written` field.
    var done: Bool = false
    var remembered: Bool = false
    var copied: Bool = false
    /// True when the answer was typed on this form and has not been saved to About me yet.
    var pendingTeach: Bool = false
    /// Non-empty when two or more people match and the user must pick one.
    var chooserQuestion: String? = nil
    var peopleChoices: [PersonChoice] = []
    /// Stable bbox/occurrence identifier (`p1-c2-f14`), nil only on legacy stored forms.
    var fieldKey: String? = nil
    var column: Int? = nil
    var section: String? = nil
    var translationSource: FormTranslationSource = .none
    var validationFlag: FormValidationFlag = .none
    var validationNote: String? = nil
    var translationWaiting: Bool = false

    /// Stable merge/retry key; falls back to legacy `page|normalized(originalLabel)` for old stored forms.
    var stableId: String {
        if let fieldKey, !fieldKey.isEmpty { return fieldKey }
        return "\(page)|\(FormRules.normalized(originalLabel))"
    }

    var isTranslatable: Bool {
        state != .locked && lockedKind == nil && kind != .locked
            && state != .signByHand && kind != .signature
            && state != .notInPhoto
    }

    init(
        id: UUID = UUID(),
        page: Int,
        number: Int,
        label: String,
        originalLabel: String,
        printedLanguage: String = "",
        options: [FormOption] = [],
        handwrittenLabel: Bool = false,
        handwrittenValue: Bool = false,
        writtenValue: String? = nil,
        writtenTranslation: String? = nil,
        kind: FieldKind = .text,
        lockedKind: LockedKind? = nil,
        state: FieldState = .unknown,
        crop: String? = nil,
        cropBox: FormRect? = nil,
        blurry: Bool = false,
        missingFromPhoto: Bool = false,
        missingPageNote: String? = nil,
        answer: String? = nil,
        source: AnswerSource? = nil,
        confirmed: Bool = false,
        dismissed: Bool = false,
        done: Bool = false,
        remembered: Bool = false,
        copied: Bool = false,
        pendingTeach: Bool = false,
        chooserQuestion: String? = nil,
        peopleChoices: [PersonChoice] = [],
        fieldKey: String? = nil,
        column: Int? = nil,
        section: String? = nil,
        translationSource: FormTranslationSource = .none,
        validationFlag: FormValidationFlag = .none,
        validationNote: String? = nil,
        translationWaiting: Bool = false
    ) {
        self.id = id
        self.page = page
        self.number = number
        self.label = label
        self.originalLabel = originalLabel
        self.printedLanguage = printedLanguage
        self.options = options
        self.handwrittenLabel = handwrittenLabel
        self.handwrittenValue = handwrittenValue
        self.writtenValue = writtenValue
        self.writtenTranslation = writtenTranslation
        self.kind = kind
        self.lockedKind = lockedKind
        self.state = state
        self.crop = crop
        self.cropBox = cropBox
        self.blurry = blurry
        self.missingFromPhoto = missingFromPhoto
        self.missingPageNote = missingPageNote
        self.answer = answer
        self.source = source
        self.confirmed = confirmed
        self.dismissed = dismissed
        self.done = done
        self.remembered = remembered
        self.copied = copied
        self.pendingTeach = pendingTeach
        self.chooserQuestion = chooserQuestion
        self.peopleChoices = peopleChoices
        self.fieldKey = fieldKey
        self.column = column
        self.section = section
        self.translationSource = translationSource
        self.validationFlag = validationFlag
        self.validationNote = validationNote
        self.translationWaiting = translationWaiting
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(UUID.self, forKey: .id) ?? UUID()
        page = try c.decode(Int.self, forKey: .page)
        number = try c.decode(Int.self, forKey: .number)
        label = try c.decodeIfPresent(String.self, forKey: .label) ?? ""
        originalLabel = try c.decodeIfPresent(String.self, forKey: .originalLabel) ?? ""
        printedLanguage = try c.decodeIfPresent(String.self, forKey: .printedLanguage) ?? ""
        options = try c.decodeIfPresent([FormOption].self, forKey: .options) ?? []
        handwrittenLabel = try c.decodeIfPresent(Bool.self, forKey: .handwrittenLabel) ?? false
        handwrittenValue = try c.decodeIfPresent(Bool.self, forKey: .handwrittenValue) ?? false
        writtenValue = try c.decodeIfPresent(String.self, forKey: .writtenValue)
        writtenTranslation = try c.decodeIfPresent(String.self, forKey: .writtenTranslation)
        kind = try c.decodeIfPresent(FieldKind.self, forKey: .kind) ?? .text
        lockedKind = try c.decodeIfPresent(LockedKind.self, forKey: .lockedKind)
        state = try c.decodeIfPresent(FieldState.self, forKey: .state) ?? .unknown
        crop = try c.decodeIfPresent(String.self, forKey: .crop)
        cropBox = try c.decodeIfPresent(FormRect.self, forKey: .cropBox)
        blurry = try c.decodeIfPresent(Bool.self, forKey: .blurry) ?? false
        missingFromPhoto = try c.decodeIfPresent(Bool.self, forKey: .missingFromPhoto) ?? false
        missingPageNote = try c.decodeIfPresent(String.self, forKey: .missingPageNote)
        answer = try c.decodeIfPresent(String.self, forKey: .answer)
        source = try c.decodeIfPresent(AnswerSource.self, forKey: .source)
        confirmed = try c.decodeIfPresent(Bool.self, forKey: .confirmed) ?? false
        dismissed = try c.decodeIfPresent(Bool.self, forKey: .dismissed) ?? false
        done = try c.decodeIfPresent(Bool.self, forKey: .done) ?? false
        remembered = try c.decodeIfPresent(Bool.self, forKey: .remembered) ?? false
        copied = try c.decodeIfPresent(Bool.self, forKey: .copied) ?? false
        pendingTeach = try c.decodeIfPresent(Bool.self, forKey: .pendingTeach) ?? false
        chooserQuestion = try c.decodeIfPresent(String.self, forKey: .chooserQuestion)
        peopleChoices = try c.decodeIfPresent([PersonChoice].self, forKey: .peopleChoices) ?? []
        fieldKey = try c.decodeIfPresent(String.self, forKey: .fieldKey)
        column = try c.decodeIfPresent(Int.self, forKey: .column)
        section = try c.decodeIfPresent(String.self, forKey: .section)
        translationSource = try c.decodeIfPresent(FormTranslationSource.self, forKey: .translationSource) ?? .none
        validationFlag = try c.decodeIfPresent(FormValidationFlag.self, forKey: .validationFlag) ?? .none
        validationNote = try c.decodeIfPresent(String.self, forKey: .validationNote)
        translationWaiting = try c.decodeIfPresent(Bool.self, forKey: .translationWaiting) ?? false
    }

    /// True when the printed original differs from the translated label.
    var hasTranslation: Bool {
        !originalLabel.isEmpty && FormRules.normalized(label) != FormRules.normalized(originalLabel)
    }

    func shownLabel(showOriginal: Bool) -> String {
        showOriginal || label.isEmpty ? originalLabel : label
    }

    /// Displays handwritten value with optional translation in brackets: "Gitarre (Guitar)".
    var writtenDisplay: String? {
        guard let raw = writtenValue, !raw.isEmpty else { return nil }
        if let tr = writtenTranslation, !tr.isEmpty, FormRules.normalized(tr) != FormRules.normalized(raw) {
            return "\(raw) (\(tr))"
        }
        return raw
    }

    /// Whether this field can appear in the saved filled copy PDF.
    var includableInPdf: Bool {
        guard state != .locked, state != .signByHand, lockedKind == nil else { return false }
        guard let value = pdfValue, !value.isEmpty else { return false }
        return true
    }

    var pdfValue: String? {
        if state == .locked || state == .signByHand || lockedKind != nil { return nil }
        if state == .alreadyWritten { return writtenDisplay }
        guard let answer, !answer.isEmpty else { return nil }
        return answer
    }

    /// Spoken summary for VoiceOver when focused as one stop in form order.
    func spokenSummary(index: Int, total: Int, showOriginal: Bool, showSourceTag: Bool = false) -> String {
        var parts: [String] = ["field \(index) of \(total)", state.word]
        if let flagWord = validationFlag.word {
            parts.append(flagWord)
        }
        if translationWaiting {
            parts.append(FormWords.waitingTag(language: printedLanguage))
        }
        if showSourceTag, translationSource == .onDevice {
            parts.append(FormWords.sourceOnDeviceCard)
        } else if showSourceTag, translationSource == .server {
            parts.append(FormWords.sourceServer)
        }
        let primary = shownLabel(showOriginal: showOriginal)
        parts.append(primary)
        if !showOriginal, hasTranslation {
            let lang = FormWords.languageName(printedLanguage)
            parts.append("printed in \(lang.isEmpty ? "another language" : lang) as \(originalLabel)")
        }
        if let validationNote, !validationNote.isEmpty {
            parts.append(validationNote)
        }
        if handwrittenLabel { parts.append(FormWords.handwrittenTag) }
        if state == .locked {
            parts.append(FormWords.lockedExplanation(kind: lockedKind ?? .idNumber))
        } else if state == .signByHand {
            parts.append(FormWords.signatureExplanation)
        } else if state == .alreadyWritten, let w = writtenDisplay {
            parts.append("written value \(w)")
        } else if state == .needsLook {
            parts.append(FormWords.blurryLine)
        } else if state == .notInPhoto {
            parts.append(missingPageNote ?? FormWords.stateNotInPhoto)
        } else if let q = chooserQuestion, !peopleChoices.isEmpty {
            parts.append(q)
        } else if let answer, !answer.isEmpty {
            parts.append(state == .check ? "suggested answer to check \(answer)" : "suggested answer \(answer)")
            if let source { parts.append(source.displayLine) }
        } else {
            parts.append(FormWords.noSavedAnswer)
        }
        return parts.joined(separator: ", ")
    }

    /// Enforces locked and signature invariants in place so no sensitive value can persist.
    mutating func sanitizeSensitive() {
        if let lk = lockedKind ?? FormRules.lockedKind(label: label, original: originalLabel) {
            lockedKind = lk
            kind = .locked
            state = .locked
            answer = nil
            source = nil
            writtenValue = nil
            writtenTranslation = nil
            peopleChoices = []
            chooserQuestion = nil
            confirmed = false
            copied = false
            remembered = false
            pendingTeach = false
            translationSource = .none
            validationFlag = .none
            validationNote = nil
            translationWaiting = false
        } else if kind == .signature || FormRules.isSignature(label: label, original: originalLabel) {
            kind = .signature
            state = .signByHand
            answer = nil
            source = nil
            writtenValue = nil
            writtenTranslation = nil
            peopleChoices = []
            chooserQuestion = nil
            confirmed = false
            copied = false
            remembered = false
            pendingTeach = false
            translationSource = .none
            validationFlag = .none
            validationNote = nil
            translationWaiting = false
        }
    }
}

/// One scanned or imported page belonging to a form card.
nonisolated struct FormPaperPage: Codable, Equatable, Sendable, Identifiable {
    var number: Int
    var file: String? = nil
    var lines: [String] = []
    var lineBoxes: [FormLineBox] = []
    var language: String = ""
    var failed: Bool = false
    var failureReason: String = ""
    var poor: Bool = false
    var formGroup: Int = 0
    /// True for digital PDF pages whose embedded text was readable (skips page-image upload).
    var hasEmbeddedText: Bool = false

    var id: Int { number }

    init(
        number: Int,
        file: String? = nil,
        lines: [String] = [],
        lineBoxes: [FormLineBox] = [],
        language: String = "",
        failed: Bool = false,
        failureReason: String = "",
        poor: Bool = false,
        formGroup: Int = 0,
        hasEmbeddedText: Bool = false
    ) {
        self.number = number
        self.file = file
        self.lines = lines
        self.lineBoxes = lineBoxes
        self.language = language
        self.failed = failed
        self.failureReason = failureReason
        self.poor = poor
        self.formGroup = formGroup
        self.hasEmbeddedText = hasEmbeddedText
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        number = try c.decode(Int.self, forKey: .number)
        file = try c.decodeIfPresent(String.self, forKey: .file)
        lines = try c.decodeIfPresent([String].self, forKey: .lines) ?? []
        lineBoxes = try c.decodeIfPresent([FormLineBox].self, forKey: .lineBoxes) ?? []
        language = try c.decodeIfPresent(String.self, forKey: .language) ?? ""
        failed = try c.decodeIfPresent(Bool.self, forKey: .failed) ?? false
        failureReason = try c.decodeIfPresent(String.self, forKey: .failureReason) ?? ""
        poor = try c.decodeIfPresent(Bool.self, forKey: .poor) ?? false
        formGroup = try c.decodeIfPresent(Int.self, forKey: .formGroup) ?? 0
        hasEmbeddedText = try c.decodeIfPresent(Bool.self, forKey: .hasEmbeddedText) ?? false
    }
}

/// Shown when two distinct forms are detected inside one batch.
nonisolated struct FormSplitPrompt: Codable, Equatable, Sendable {
    var firstTitle: String
    var secondTitle: String
    var secondPages: [Int]
}

/// Summary counts displayed in words and a proportional bar (never color alone).
nonisolated struct FormCounts: Equatable, Sendable {
    var ready: Int
    var check: Int
    var byHand: Int
    var locked: Int
    var signatures: Int

    var total: Int { ready + check + byHand }
    var spokenLine: String {
        [FormWords.countReady(ready), FormWords.countCheck(check), FormWords.countByHand(byHand)].joined(separator: ", ")
    }
}

/// Complete persisted card for one paper or PDF form, stored as JSON in `Entry.text`.
nonisolated struct FormCard: Codable, Equatable, Sendable, Identifiable {
    enum SourceKind: String, Codable, Sendable { case photo, pdf }
    enum ServerState: String, Codable, Sendable {
        case ok, offline, noModel = "no_model", phoneOnly = "phone_only", truncated
    }

    static let maxPages = 8

    var id = UUID()
    var title: String
    var subtitle: String = ""
    var sourceKind: SourceKind = .photo
    var expectedPages: Int = 1
    var pages: [FormPaperPage] = []
    var fields: [FormAnswerField] = []
    var language: String = ""
    var setLanguage: String = "English"
    var showOriginal: Bool = false
    var serverState: ServerState = .ok
    var splitPrompt: FormSplitPrompt? = nil
    var copiedOrConfirmedAny: Bool = false
    var savedCopyName: String? = nil
    var savedCopyFile: String? = nil
    /// Selected person from a `Which child?` chooser, reused for sibling child fields on this form.
    var chosenChildId: Int? = nil
    var temporary: Bool = false
    var created: Date = .now
    var updated: Date = .now
    /// True after structure extraction has succeeded once for `sourceHash` (reused across retries and language changes).
    var extractionDone: Bool = false
    var sourceHash: String = ""
    /// Cached per-language translations keyed by normalized language key, then stable field ID.
    var translations: [String: [String: FormFieldTranslation]] = [:]
    /// Cached per-language glossary maps keyed by normalized language key.
    var glossaries: [String: [String: String]] = [:]
    var translationStatus: FormTranslationStatus = .idle
    var translationSource: FormTranslationSource = .none
    /// Non-nil when a downloadable on-device language pack should be offered once.
    var packPromptLanguage: String? = nil

    init(
        id: UUID = UUID(),
        title: String,
        subtitle: String = "",
        sourceKind: SourceKind = .photo,
        expectedPages: Int = 1,
        pages: [FormPaperPage] = [],
        fields: [FormAnswerField] = [],
        language: String = "",
        setLanguage: String = "English",
        showOriginal: Bool = false,
        serverState: ServerState = .ok,
        splitPrompt: FormSplitPrompt? = nil,
        copiedOrConfirmedAny: Bool = false,
        savedCopyName: String? = nil,
        savedCopyFile: String? = nil,
        chosenChildId: Int? = nil,
        temporary: Bool = false,
        created: Date = .now,
        updated: Date = .now,
        extractionDone: Bool = false,
        sourceHash: String = "",
        translations: [String: [String: FormFieldTranslation]] = [:],
        glossaries: [String: [String: String]] = [:],
        translationStatus: FormTranslationStatus = .idle,
        translationSource: FormTranslationSource = .none,
        packPromptLanguage: String? = nil
    ) {
        self.id = id
        self.title = title
        self.subtitle = subtitle
        self.sourceKind = sourceKind
        self.expectedPages = max(expectedPages, pages.map(\.number).max() ?? 1)
        self.pages = pages.sorted { $0.number < $1.number }
        self.fields = fields.map { var f = $0; f.sanitizeSensitive(); return f }.sorted { ($0.page, $0.number) < ($1.page, $1.number) }
        self.language = language
        self.setLanguage = setLanguage
        self.showOriginal = showOriginal
        self.serverState = serverState
        self.splitPrompt = splitPrompt
        self.copiedOrConfirmedAny = copiedOrConfirmedAny
        self.savedCopyName = savedCopyName
        self.savedCopyFile = savedCopyFile
        self.chosenChildId = chosenChildId
        self.temporary = temporary
        self.created = created
        self.updated = updated
        self.extractionDone = extractionDone
        self.sourceHash = sourceHash
        self.translations = translations
        self.glossaries = glossaries
        self.translationStatus = translationStatus
        self.translationSource = translationSource
        self.packPromptLanguage = packPromptLanguage
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(UUID.self, forKey: .id) ?? UUID()
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        subtitle = try c.decodeIfPresent(String.self, forKey: .subtitle) ?? ""
        sourceKind = try c.decodeIfPresent(SourceKind.self, forKey: .sourceKind) ?? .photo
        pages = try c.decodeIfPresent([FormPaperPage].self, forKey: .pages) ?? []
        expectedPages = max(try c.decodeIfPresent(Int.self, forKey: .expectedPages) ?? 1, pages.map(\.number).max() ?? 1)
        fields = try c.decodeIfPresent([FormAnswerField].self, forKey: .fields) ?? []
        language = try c.decodeIfPresent(String.self, forKey: .language) ?? ""
        setLanguage = try c.decodeIfPresent(String.self, forKey: .setLanguage) ?? "English"
        showOriginal = try c.decodeIfPresent(Bool.self, forKey: .showOriginal) ?? false
        serverState = try c.decodeIfPresent(ServerState.self, forKey: .serverState) ?? .ok
        splitPrompt = try c.decodeIfPresent(FormSplitPrompt.self, forKey: .splitPrompt)
        copiedOrConfirmedAny = try c.decodeIfPresent(Bool.self, forKey: .copiedOrConfirmedAny) ?? false
        savedCopyName = try c.decodeIfPresent(String.self, forKey: .savedCopyName)
        savedCopyFile = try c.decodeIfPresent(String.self, forKey: .savedCopyFile)
        chosenChildId = try c.decodeIfPresent(Int.self, forKey: .chosenChildId)
        temporary = try c.decodeIfPresent(Bool.self, forKey: .temporary) ?? false
        created = try c.decodeIfPresent(Date.self, forKey: .created) ?? .now
        updated = try c.decodeIfPresent(Date.self, forKey: .updated) ?? .now
        extractionDone = try c.decodeIfPresent(Bool.self, forKey: .extractionDone) ?? false
        sourceHash = try c.decodeIfPresent(String.self, forKey: .sourceHash) ?? ""
        translations = try c.decodeIfPresent([String: [String: FormFieldTranslation]].self, forKey: .translations) ?? [:]
        glossaries = try c.decodeIfPresent([String: [String: String]].self, forKey: .glossaries) ?? [:]
        translationStatus = try c.decodeIfPresent(FormTranslationStatus.self, forKey: .translationStatus) ?? .idle
        translationSource = try c.decodeIfPresent(FormTranslationSource.self, forKey: .translationSource) ?? .none
        packPromptLanguage = try c.decodeIfPresent(String.self, forKey: .packPromptLanguage)
    }

    /// True when `field` needs translation into `targetLanguage` (or `setLanguage`).
    /// Excludes locked, signature, missing-page, and fields already printed in that language.
    func needsTranslation(_ field: FormAnswerField, targetLanguage: String? = nil) -> Bool {
        guard field.isTranslatable else { return false }
        let printed = field.printedLanguage.trimmingCharacters(in: .whitespacesAndNewlines)
        let effectiveSource = printed.isEmpty ? language : printed
        let srcKey = FormRules.languageKey(effectiveSource)
        let dstKey = FormRules.languageKey(targetLanguage ?? setLanguage)
        if !srcKey.isEmpty, !dstKey.isEmpty, srcKey == dstKey {
            return false
        }
        return true
    }

    var translatableFields: [FormAnswerField] { fields.filter { needsTranslation($0) } }

    var translatedCount: Int {
        translatableFields.count { field in
            guard field.validationFlag == .none, !field.translationWaiting else { return false }
            return field.translationSource != .none || field.hasTranslation
        }
    }

    var missingTranslationCount: Int {
        translatableFields.count { field in
            field.validationFlag != .none
                || (extractionDone && field.translationSource == .none && !field.translationWaiting)
        }
    }

    var hasMixedTranslationSources: Bool {
        let sources = Set(translatableFields.map(\.translationSource).filter { $0 == .server || $0 == .onDevice })
        return sources.count >= 2
    }

    var headerTranslationSource: FormTranslationSource {
        let sources = Set(translatableFields.map(\.translationSource).filter { $0 == .server || $0 == .onDevice })
        if sources.count >= 2 { return .mixed }
        return sources.first ?? translationSource
    }

    mutating func refreshTranslationSource() {
        let sources = Set(translatableFields.map(\.translationSource).filter { $0 == .server || $0 == .onDevice })
        if sources.count >= 2 {
            translationSource = .mixed
        } else {
            translationSource = sources.first ?? .none
        }
    }

    /// Applies cached translations for `language` without calling the server or re-extracting.
    /// Resets fields to `originalLabel` when already in `targetLanguage` or when no cache exists.
    /// Returns true when every translatable field has a valid cached translation.
    @discardableResult
    mutating func applyCachedTranslations(for targetLanguage: String) -> Bool {
        let key = FormRules.languageKey(targetLanguage)
        setLanguage = targetLanguage
        let cache = translations[key] ?? [:]
        var allReady = true
        for i in fields.indices {
            guard fields[i].isTranslatable else { continue }
            if !needsTranslation(fields[i], targetLanguage: targetLanguage) {
                fields[i].label = fields[i].originalLabel
                for j in fields[i].options.indices { fields[i].options[j].translated = "" }
                fields[i].writtenTranslation = nil
                fields[i].translationSource = .none
                fields[i].validationFlag = .none
                fields[i].validationNote = nil
                fields[i].translationWaiting = false
                continue
            }
            guard let cached = cache[fields[i].stableId] else {
                fields[i].label = fields[i].originalLabel
                for j in fields[i].options.indices { fields[i].options[j].translated = "" }
                fields[i].writtenTranslation = nil
                fields[i].translationSource = .none
                fields[i].validationFlag = .none
                fields[i].validationNote = nil
                fields[i].translationWaiting = false
                allReady = false
                continue
            }
            fields[i].label = cached.label.isEmpty ? fields[i].originalLabel : cached.label
            for j in fields[i].options.indices {
                if j < cached.options.count {
                    let optTr = cached.options[j]
                    let same = FormRules.normalized(optTr) == FormRules.normalized(fields[i].options[j].original)
                    fields[i].options[j].translated = same ? "" : optTr
                } else {
                    fields[i].options[j].translated = ""
                }
            }
            if fields[i].state == .alreadyWritten {
                fields[i].writtenTranslation = cached.writtenTranslation
            }
            fields[i].translationSource = cached.source
            fields[i].validationFlag = cached.validationFlag
            fields[i].validationNote = cached.validationNote
            fields[i].translationWaiting = false
            if cached.label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || cached.validationFlag != .none {
                allReady = false
            }
        }
        refreshTranslationSource()
        return allReady
    }

    /// JSON encoding matching `Bill` conventions.
    init?(_ text: String) {
        let d = JSONDecoder()
        d.dateDecodingStrategy = .millisecondsSince1970
        guard var decoded = try? d.decode(FormCard.self, from: Data(text.utf8)) else { return nil }
        for i in decoded.fields.indices { decoded.fields[i].sanitizeSensitive() }
        self = decoded
    }

    var text: String {
        let e = JSONEncoder()
        e.dateEncodingStrategy = .millisecondsSince1970
        e.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return (try? e.encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? ""
    }

    /// Non-sensitive title used for the chat row (avoids exposing field answers in chat search lists).
    static func chatTitle(_ now: Date = .now) -> String { "Form of \(now.formatted(BillWords.dayMonth))" }

    /// Every file stored in `store.media` for this form card (deleted with the chat, kept locked in backups).
    var files: [String] {
        (pages.compactMap(\.file) + fields.compactMap(\.crop) + [savedCopyFile].compactMap(\.self))
            .filter { !$0.isEmpty }
    }

    /// Drops references to media files missing after a backup restore without images.
    mutating func keep(_ there: Set<String>) {
        for i in pages.indices {
            if let f = pages[i].file, !there.contains(f) { pages[i].file = nil }
        }
        for i in fields.indices {
            if let c = fields[i].crop, !there.contains(c) { fields[i].crop = nil }
        }
        if let s = savedCopyFile, !there.contains(s) { savedCopyFile = nil }
    }

    var counts: FormCounts {
        var ready = 0, check = 0, byHand = 0, locked = 0, signatures = 0
        for f in fields {
            switch f.state {
            case .ready: ready += 1
            case .check: check += 1
            case .locked: locked += 1; byHand += 1
            case .signByHand: signatures += 1; byHand += 1
            case .unknown, .needsLook, .alreadyWritten, .notInPhoto: byHand += 1
            }
        }
        return FormCounts(ready: ready, check: check, byHand: byHand, locked: locked, signatures: signatures)
    }

    var pageCount: Int { max(expectedPages, pages.map(\.number).max() ?? 1) }

    var missingPages: [Int] {
        let present = Set(pages.map(\.number))
        return (1...pageCount).filter { !present.contains($0) }
    }

    var failedPages: [FormPaperPage] { pages.filter(\.failed) }

    /// Keeps fields in printed order: page ascending, then number ascending.
    mutating func sortFields() {
        for i in fields.indices { fields[i].sanitizeSensitive() }
        fields.sort { ($0.page, $0.number) < ($1.page, $1.number) }
    }

    /// Plain text for `Copy all ready`: joins ready answers in printed form order with their labels.
    /// Does not mark the form done.
    var copyAllReadyText: String {
        fields.filter { $0.state == .ready && !($0.answer ?? "").isEmpty }
            .sorted { ($0.page, $0.number) < ($1.page, $1.number) }
            .map { "\($0.shownLabel(showOriginal: showOriginal)): \($0.answer ?? "")" }
            .joined(separator: "\n")
    }

    /// Plain filename without extension, e.g. `"Music school enrolment, 30 Dec 2026"`.
    func filledCopyFileName(now: Date = .now) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_GB")
        f.dateFormat = "d MMM yyyy"
        let base = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let safeTitle = base.isEmpty ? "Filled form" : base
        return DocExport.fileName("\(safeTitle), \(f.string(from: now))", or: "Filled form")
    }

    /// Fields allowed into the filled copy PDF (never locked fields, never signatures, never unanswered fields).
    var pdfFields: [FormAnswerField] {
        fields.filter(\.includableInPdf).sorted { ($0.page, $0.number) < ($1.page, $1.number) }
    }

    /// Words indexed by in-app chat search (excludes answers of locked/signature fields, which are never stored).
    var searchableWords: String {
        ([title, subtitle] + fields.flatMap { [$0.label, $0.originalLabel] })
            .filter { !$0.isEmpty }
            .joined(separator: "\n")
    }

    /// Short description of fields that stay in the person's hands (e.g. "ID number and signature").
    var handsOnlySummary: String {
        var names: [String] = []
        if fields.contains(where: { $0.state == .locked }) {
            let kinds = Set(fields.compactMap(\.lockedKind))
            if kinds.count == 1, let k = kinds.first {
                names.append(k == .idNumber ? "ID number" : k.plural)
            } else {
                names.append("locked fields")
            }
        }
        if fields.contains(where: { $0.state == .signByHand }) {
            names.append("signature")
        }
        return names.joined(separator: " and ")
    }
}
