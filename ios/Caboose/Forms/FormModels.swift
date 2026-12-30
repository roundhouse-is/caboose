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
    func spokenSummary(index: Int, total: Int, showOriginal: Bool) -> String {
        var parts: [String] = ["field \(index) of \(total)", state.word]
        let primary = shownLabel(showOriginal: showOriginal)
        parts.append(primary)
        if !showOriginal, hasTranslation {
            let lang = printedLanguage.isEmpty ? "another language" : printedLanguage
            parts.append("printed in \(lang) as \(originalLabel)")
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

    var id: Int { number }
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
    enum ServerState: String, Codable, Sendable { case ok, offline, noModel = "no_model", phoneOnly = "phone_only" }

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
        updated: Date = .now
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
