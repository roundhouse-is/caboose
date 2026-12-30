import Foundation

/// Pure on-phone matching against About me, Your people, and earlier saved forms.
/// Zero network calls, zero model guessing. Wrong-kind values are never suggested.
nonisolated enum FormMatch {
    struct Context: Sendable {
        var aboutMe: [AboutThing] = []
        var people: [People.Person] = []
        var earlierForms: [FormCard] = []
        var today: Day
        var now: Date = .now

        init(aboutMe: [AboutThing] = [], people: [People.Person] = [], earlierForms: [FormCard] = [], today: Day = Day(.now, .current), now: Date = .now) {
            self.aboutMe = aboutMe.filter { !$0.never && !AboutMe.packs($0) }
            self.people = people.filter { !$0.away }
            self.earlierForms = earlierForms.filter { !$0.temporary }
            self.today = today
            self.now = now
        }
    }

    /// One structured fact extracted from an About me row.
    struct Fact: Equatable, Sendable {
        var kind: FieldKind
        var label: String
        var value: String
        var created: Date
        var memoryId: UUID
        var addedByForm: Bool
    }

    /// Applies on-phone matching to every eligible field in `card`, leaving locked, signature,
    /// already-written, blurry/missing, dismissed, copied, confirmed, and user-typed fields untouched.
    static func apply(to card: FormCard, context: Context) -> FormCard {
        var next = card
        let facts = extractFacts(from: context.aboutMe)
        let children = collectChildren(from: context.people)
        let chosenChild = next.chosenChildId.flatMap { id in children.first { $0.personId == id } }

        for i in next.fields.indices {
            var field = next.fields[i]
            field.sanitizeSensitive()
            if [.locked, .signByHand, .alreadyWritten, .needsLook, .notInPhoto].contains(field.state) {
                next.fields[i] = field
                continue
            }
            if field.dismissed || field.done || field.confirmed || field.copied || field.source?.kind == .typed {
                next.fields[i] = field
                continue
            }
            if field.writtenValue != nil && !field.writtenValue!.isEmpty {
                field.state = .alreadyWritten
                next.fields[i] = field
                continue
            }

            // 1. People matching for child/person fields.
            if field.kind == .childName || field.kind == .childBirthDate {
                if let picked = chosenChild {
                    field = applyChild(picked, to: field, today: context.today)
                } else if children.count == 1 {
                    field = applyChild(children[0], to: field, today: context.today)
                } else if children.count >= 2 {
                    field.state = .unknown
                    field.answer = nil
                    field.source = nil
                    field.chooserQuestion = FormWords.whichChild
                    field.peopleChoices = children
                } else {
                    field.state = .unknown
                    field.answer = nil
                    field.source = nil
                    field.chooserQuestion = nil
                    field.peopleChoices = []
                }
                next.fields[i] = field
                continue
            }

            // 2. Exact About me matching by field kind or remembered custom label.
            if let fact = matchFact(for: field, in: facts) {
                field.state = .ready
                field.answer = fact.value
                field.chooserQuestion = nil
                field.peopleChoices = []
                let dateStr = fact.addedByForm ? formatDate(fact.created) : nil
                field.source = AnswerSource(
                    kind: .aboutMe,
                    label: fact.label,
                    date: dateStr,
                    memoryId: fact.memoryId,
                    proofDetail: fact.addedByForm ? "Saved from a form on \(formatDate(fact.created))." : "From About me."
                )
                next.fields[i] = field
                continue
            }

            // 3. Earlier saved form answer (shown as amber Check, never settled Ready).
            if let prev = matchEarlierForm(for: field, in: context.earlierForms) {
                field.state = .check
                field.answer = prev.value
                field.chooserQuestion = nil
                field.peopleChoices = []
                field.source = AnswerSource(
                    kind: .earlierForm,
                    label: prev.formTitle,
                    date: prev.date,
                    entryId: prev.formId,
                    proofDetail: "Answered on \(prev.formTitle), \(prev.date)."
                )
                next.fields[i] = field
                continue
            }

            // 4. No match -> Unknown, never guess or substitute a wrong-kind value.
            field.state = .unknown
            field.answer = nil
            field.source = nil
            field.chooserQuestion = nil
            field.peopleChoices = []
            next.fields[i] = field
        }

        next.sortFields()
        return next
    }

    /// Resolves a `Which child?` chooser selection and fills sibling child fields from the same child.
    static func choosePerson(_ choice: PersonChoice, for fieldId: UUID, in card: FormCard, today: Day) -> FormCard {
        var next = card
        next.chosenChildId = choice.personId
        for i in next.fields.indices {
            let f = next.fields[i]
            guard f.id == fieldId || f.kind == .childName || f.kind == .childBirthDate else { continue }
            guard f.state != .locked, f.state != .signByHand, f.state != .alreadyWritten, !f.dismissed else { continue }
            next.fields[i] = applyChild(choice, to: f, today: today)
        }
        next.updated = .now
        return next
    }

    /// Formats a memory string for `Remember this answer` in About me.
    static func memoryText(label: String, answer: String) -> String {
        let cleanLabel = label.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanAnswer = answer.trimmingCharacters(in: .whitespacesAndNewlines)
        return cleanLabel.isEmpty ? cleanAnswer : "\(cleanLabel): \(cleanAnswer)"
    }

    static func formatDate(_ date: Date) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_GB")
        f.dateFormat = "d MMM yyyy"
        return f.string(from: date)
    }

    /// Formats a `People` birth value (like `2019-05-12`) for writing on a form (like `12 May 2019`).
    static func formatBirth(_ value: String?) -> String? {
        guard let value, !value.isEmpty else { return nil }
        if let day = FolderCheck.date(value), let date = BillCheck.date(day.iso) {
            return formatDate(date)
        }
        return nil
    }

    // MARK: Internals

    private static func applyChild(_ choice: PersonChoice, to field: FormAnswerField, today: Day) -> FormAnswerField {
        var f = field
        f.chooserQuestion = nil
        f.peopleChoices = []
        let rel = choice.relation.map { $0.lowercased().hasPrefix("your ") ? $0.lowercased() : "your \($0.lowercased())" }
        if f.kind == .childBirthDate {
            if let dob = formatBirth(choice.birthValue) {
                f.state = .ready
                f.answer = dob
                f.source = AnswerSource(
                    kind: .people,
                    label: choice.name,
                    relation: rel,
                    personId: choice.personId,
                    proofDetail: "Born \(dob). Tap to open their page."
                )
            } else {
                f.state = .unknown
                f.answer = nil
                f.source = nil
            }
        } else {
            f.state = .ready
            f.answer = choice.name
            let dobLine = formatBirth(choice.birthValue).map { "Born \($0). Tap to open their page." }
            f.source = AnswerSource(
                kind: .people,
                label: choice.name,
                relation: rel,
                personId: choice.personId,
                proofDetail: dobLine
            )
        }
        return f
    }

    static func collectChildren(from people: [People.Person]) -> [PersonChoice] {
        var all: [PersonChoice] = []
        var seen = Set<Int>()

        func maybeAdd(_ p: People.Person) {
            guard !p.away, p.named, seen.insert(p.id).inserted else { return }
            let roleNorm = FormRules.normalized(p.entry.words + " " + p.role)
            let tokens = Set(roleNorm.split(separator: " ").map(String.init))
            let isChild = ["child", "daughter", "son", "kind", "tochter", "sohn"].contains { tokens.contains($0) }
            guard isChild else { return }
            let rel = p.role.isEmpty ? "your child" : p.role.lowercased()
            let detail = formatBirth(p.birthday?.value).map { "Born \($0)" } ?? p.role
            all.append(PersonChoice(
                personId: p.id,
                name: p.name,
                relation: rel,
                detail: detail,
                birthValue: p.birthday?.value
            ))
        }

        for p in people {
            maybeAdd(p)
            for c in p.close { maybeAdd(c) }
        }
        return all.sorted { (FormRules.normalized($0.name), $0.personId) < (FormRules.normalized($1.name), $1.personId) }
    }

    static func extractFacts(from memories: [AboutThing]) -> [Fact] {
        memories.compactMap { m in
            guard !m.never, !m.found else { return nil }
            let text = m.text.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty else { return nil }
            if let colon = text.firstIndex(of: ":") {
                let rawLabel = String(text[..<colon]).trimmingCharacters(in: .whitespaces)
                let rawVal = String(text[text.index(after: colon)...]).trimmingCharacters(in: .whitespaces)
                guard !rawLabel.isEmpty, !rawVal.isEmpty else { return nil }
                // Never treat sensitive About me entries as fillable form facts.
                guard FormRules.lockedKind(label: rawLabel) == nil, !FormRules.isSignature(label: rawLabel) else { return nil }
                let k = kindForAboutLabel(rawLabel)
                guard isValidValue(rawVal, for: k) else { return nil }
                return Fact(kind: k, label: rawLabel, value: rawVal, created: m.created, memoryId: m.id, addedByForm: m.saved)
            }
            let lower = text.lowercased()
            let patterns: [(String, FieldKind, String)] = [
                ("my home address is ", .address, "Home address"),
                ("home address is ", .address, "Home address"),
                ("my address is ", .address, "Home address"),
                ("my phone number is ", .phone, "Phone"),
                ("my phone is ", .phone, "Phone"),
                ("my email is ", .email, "Email"),
                ("my e-mail is ", .email, "Email"),
                ("my date of birth is ", .birthDate, "Date of birth"),
                ("my birthday is ", .birthDate, "Date of birth"),
                ("my full name is ", .fullName, "Name"),
                ("my name is ", .fullName, "Name"),
            ]
            for (prefix, kind, label) in patterns where lower.hasPrefix(prefix) {
                let val = String(text.dropFirst(prefix.count)).trimmingCharacters(in: .whitespaces.union(.init(charactersIn: ".")))
                guard !val.isEmpty, isValidValue(val, for: kind) else { return nil }
                return Fact(kind: kind, label: label, value: val, created: m.created, memoryId: m.id, addedByForm: m.saved)
            }
            return nil
        }
    }

    private static func kindForAboutLabel(_ rawLabel: String) -> FieldKind {
        let norm = FormRules.normalized(rawLabel)
        if norm.contains("address") || norm.contains("anschrift") { return .address }
        if norm.contains("phone") || norm.contains("telefon") || norm.contains("mobile") { return .phone }
        if norm.contains("email") || norm.contains("e mail") { return .email }
        if norm.contains("birth") || norm.contains("dob") || norm.contains("geburtsdatum") { return .birthDate }
        if norm.contains("first name") || norm.contains("vorname") { return .firstName }
        if norm.contains("last name") || norm.contains("nachname") { return .lastName }
        if norm == "name" || norm == "full name" { return .fullName }
        if norm.contains("experience") || norm.contains("erfahrung") { return .experience }
        return .text
    }

    /// Prevents wrong-kind values from ever being suggested (for example, an email in a phone field).
    static func isValidValue(_ value: String, for kind: FieldKind) -> Bool {
        let v = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !v.isEmpty else { return false }
        switch kind {
        case .email:
            return v.contains("@") && v.contains(".") && !v.contains(" ")
        case .phone:
            let digits = v.filter(\.isNumber)
            return digits.count >= 6 && !v.contains("@")
        case .birthDate, .childBirthDate:
            return v.contains(where: \.isNumber) && !v.contains("@")
        case .address:
            return v.count >= 5 && !v.contains("@")
        case .locked, .signature:
            return false
        default:
            return true
        }
    }

    private static func matchFact(for field: FormAnswerField, in facts: [Fact]) -> Fact? {
        let normFieldLabel = FormRules.normalized(field.label)
        let normOriginal = FormRules.normalized(field.originalLabel)
        // Exact custom label match wins (for remembered form answers like "Preferred instrument").
        if let exact = facts.first(where: {
            let nl = FormRules.normalized($0.label)
            return (!normFieldLabel.isEmpty && nl == normFieldLabel) || (!normOriginal.isEmpty && nl == normOriginal)
        }), compatible(factKind: exact.kind, fieldKind: field.kind), isValidValue(exact.value, for: field.kind) {
            return exact
        }
        guard ![FieldKind.text, .notes, .choice, .experience, .locked, .signature, .childName, .childBirthDate].contains(field.kind) else {
            return nil
        }
        return facts.first { $0.kind == field.kind && isValidValue($0.value, for: field.kind) }
    }

    private static func compatible(factKind: FieldKind, fieldKind: FieldKind) -> Bool {
        if factKind == fieldKind { return true }
        if factKind == .text && (fieldKind == .text || fieldKind == .experience || fieldKind == .choice || fieldKind == .notes) {
            return true
        }
        return false
    }

    private static func matchEarlierForm(for field: FormAnswerField, in earlier: [FormCard]) -> (value: String, formTitle: String, date: String, formId: UUID)? {
        guard field.kind != .locked, field.kind != .signature else { return nil }
        let normLabel = FormRules.normalized(field.label)
        let normOrig = FormRules.normalized(field.originalLabel)
        for form in earlier.sorted(by: { $0.created > $1.created }) {
            for prev in form.fields {
                guard prev.state != .locked, prev.state != .signByHand, prev.lockedKind == nil else { continue }
                guard !prev.dismissed, let val = prev.answer, !val.isEmpty else { continue }
                // Match by exact label/original or matching specific non-generic field kind.
                let sameLabel = (!normLabel.isEmpty && FormRules.normalized(prev.label) == normLabel)
                    || (!normOrig.isEmpty && FormRules.normalized(prev.originalLabel) == normOrig)
                let sameKind = prev.kind == field.kind
                    && ![FieldKind.text, .notes, .choice, .personName, .childName, .childBirthDate].contains(field.kind)
                guard (sameLabel && compatible(factKind: prev.kind, fieldKind: field.kind)) || sameKind else { continue }
                guard isValidValue(val, for: field.kind) else { continue }
                return (val, form.title, formatDate(form.created), form.id)
            }
        }
        return nil
    }
}
